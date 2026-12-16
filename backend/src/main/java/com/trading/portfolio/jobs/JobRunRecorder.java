package com.trading.portfolio.jobs;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.LocalDateTime;
import java.time.ZoneId;

/**
 * Wraps a scheduled job so each execution leaves a {@link JobRun} row. On the Render free plan
 * the server can sleep through scheduled ticks; comparing recorded runs with the cron schedule
 * is how the daily summary spots that. Recording never changes the job's own behaviour:
 * failures still propagate, and a failure to save the row is only logged.
 */
@Slf4j
@Component
public class JobRunRecorder {

    private static final ZoneId IST = ZoneId.of("Asia/Kolkata");
    private static final int RETENTION_DAYS = 30;

    private final JobRunRepository repository;
    private final Clock clock;

    @Autowired
    public JobRunRecorder(JobRunRepository repository) {
        this(repository, Clock.system(IST));
    }

    public JobRunRecorder(JobRunRepository repository, Clock clock) {
        this.repository = repository;
        this.clock = clock;
    }

    public void record(String job, Runnable body) {
        LocalDateTime startedAt = LocalDateTime.now(clock.withZone(IST));
        try {
            body.run();
            save(job, startedAt, JobRun.Outcome.OK);
        } catch (RuntimeException e) {
            save(job, startedAt, JobRun.Outcome.ERROR);
            throw e;
        }
    }

    /** Daily at 03:00 IST — keep 30 days of history. */
    @Scheduled(cron = "0 0 3 * * *", zone = "Asia/Kolkata")
    public void purgeOld() {
        repository.deleteByRanAtBefore(LocalDateTime.now(clock.withZone(IST)).minusDays(RETENTION_DAYS));
    }

    private void save(String job, LocalDateTime ranAt, JobRun.Outcome outcome) {
        try {
            repository.save(JobRun.builder().job(job).ranAt(ranAt).outcome(outcome).build());
        } catch (RuntimeException e) {
            log.warn("[JOBS] could not record run of {}: {}", job, e.getMessage());
        }
    }
}
