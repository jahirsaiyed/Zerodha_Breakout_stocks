package com.trading.portfolio.jobs;

import lombok.RequiredArgsConstructor;
import org.aspectj.lang.ProceedingJoinPoint;
import org.aspectj.lang.annotation.Around;
import org.aspectj.lang.annotation.Aspect;
import org.springframework.stereotype.Component;

/** Routes every {@link RecordedJob} method through {@link JobRunRecorder#record}. */
@Aspect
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
