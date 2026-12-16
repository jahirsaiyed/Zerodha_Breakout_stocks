package com.trading.portfolio.jobs;

import lombok.RequiredArgsConstructor;
import org.aspectj.lang.ProceedingJoinPoint;
import org.aspectj.lang.annotation.Around;
import org.aspectj.lang.annotation.Aspect;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

/**
 * Routes every {@link RecordedJob} method through {@link JobRunRecorder#record}.
 * Order 0 puts it <i>outside</i> any {@code @Transactional} on the job (transaction advice defaults to
 * lowest precedence), so the run row is saved in its own transaction — never inside a read-only one or
 * rolled back with a failed job. Not HIGHEST_PRECEDENCE: that would run before Spring's
 * ExposeInvocationInterceptor and break argument binding.
 */
@Aspect
@Order(0)
@Component
@RequiredArgsConstructor
public class RecordedJobAspect {

    private final JobRunRecorder recorder;

    @Around("@annotation(recordedJob)")
    public Object around(ProceedingJoinPoint pjp, RecordedJob recordedJob) {
        recorder.record(recordedJob.value(), () -> {
            try {
                pjp.proceed();
            } catch (RuntimeException | Error e) {
                throw e;
            } catch (Throwable t) {
                throw new IllegalStateException(t);
            }
        });
        return null; // only applied to void @Scheduled methods
    }
}
