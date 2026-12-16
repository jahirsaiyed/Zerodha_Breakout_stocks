-- One row per execution of a scheduled job, so the daily summary can tell when
-- autopilot did not run (e.g. the server was asleep). Kept for 30 days.
CREATE TABLE job_runs (
    id      BIGSERIAL PRIMARY KEY,
    job     VARCHAR(40) NOT NULL,
    ran_at  TIMESTAMP   NOT NULL,
    outcome VARCHAR(20) NOT NULL
);
CREATE INDEX idx_job_runs_job_ran_at ON job_runs(job, ran_at);
