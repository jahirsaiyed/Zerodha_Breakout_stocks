# =============================================================================
# Stage 1: Build — compile and package the Spring Boot application
# =============================================================================
FROM eclipse-temurin:21-jdk-alpine AS build

WORKDIR /app

# Copy Maven wrapper and project descriptor first (layer cache)
COPY .mvn/ .mvn/
COPY mvnw pom.xml ./

# Make mvnw executable and download dependencies (cached if pom.xml unchanged)
RUN chmod +x mvnw && ./mvnw dependency:go-offline -B

# Copy source and build the fat JAR, skipping tests (tests run in CI)
COPY src/ src/
RUN ./mvnw package -DskipTests -B

# =============================================================================
# Stage 2: Runtime — minimal JRE image
# =============================================================================
FROM eclipse-temurin:21-jre-alpine AS runtime

WORKDIR /app

# Create a non-root user for security
RUN addgroup -S appgroup && adduser -S appuser -G appgroup

# Copy the executable JAR from the build stage
COPY --from=build /app/target/*.jar app.jar

# Switch to non-root user
USER appuser

EXPOSE 9006

# JVM tuned for a small container (Render free: 512 MB, a fraction of one CPU). The whole
# process, not just the heap, must fit in the container or it is killed, so the heap is half of
# memory and the other big areas are capped. Measured at startup: metaspace ~74 MB, total ~290 MB
# committed; with the heap full, ~415 MB.
#   MaxRAMPercentage=50        max heap 256 MB on 512 MB (the JVM default of 25% gave 128 MB and ran out)
#   InitialRAMPercentage=25    start at 128 MB so startup doesn't GC repeatedly while the heap grows
#   UseSerialGC                least memory and CPU overhead on one small CPU; pauses are tiny at this heap size
#   TieredStopAtLevel=1        C1 compiler only: faster startup and less CPU and code cache; this app is I/O bound
#   Xss512k                    half the default 1 MB stack per platform thread (Tomcat can run up to 200)
#   MaxMetaspaceSize=160m      cap class metadata (uses ~74 MB) so a leak fails fast, not by container kill
#   ReservedCodeCacheSize=48m  C1-only code needs far less than the 240 MB default reservation
#   MaxDirectMemorySize=32m    cap NIO buffers (default would be another 256 MB)
#   ExitOnOutOfMemoryError     exit on OOM so the platform restarts the service instead of leaving it half-alive
# Override on the host by setting JAVA_TOOL_OPTIONS (it replaces this whole list), e.g. on a larger plan.
ENV JAVA_TOOL_OPTIONS="-XX:MaxRAMPercentage=50 -XX:InitialRAMPercentage=25 -XX:+UseSerialGC -XX:TieredStopAtLevel=1 -Xss512k -XX:MaxMetaspaceSize=160m -XX:ReservedCodeCacheSize=48m -XX:MaxDirectMemorySize=32m -XX:+ExitOnOutOfMemoryError"

ENTRYPOINT ["java", "-jar", "app.jar"]
