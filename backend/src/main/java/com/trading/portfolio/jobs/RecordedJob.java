package com.trading.portfolio.jobs;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Marks a scheduled method whose every invocation is recorded in {@code job_runs}
 * (see {@link JobRunRecorder}). The value is the job's stable name, max 40 chars.
 * Ticks a method skips itself (e.g. outside market hours) are still recorded, so the
 * expected count derived from the cron expression and the recorded count line up.
 */
@Target(ElementType.METHOD)
@Retention(RetentionPolicy.RUNTIME)
public @interface RecordedJob {
    String value();
}
