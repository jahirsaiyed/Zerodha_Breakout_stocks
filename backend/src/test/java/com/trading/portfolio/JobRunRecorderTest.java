package com.trading.portfolio;

import com.trading.portfolio.jobs.JobRun;
import com.trading.portfolio.jobs.JobRunRecorder;
import com.trading.portfolio.jobs.JobRunRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class JobRunRecorderTest {

    private static final ZoneId IST = ZoneId.of("Asia/Kolkata");

    @Mock JobRunRepository repository;
    JobRunRecorder recorder;

    @BeforeEach
    void setUp() {
        Clock clock = Clock.fixed(Instant.parse("2026-12-16T05:00:00Z"), IST); // 10:30 IST
        recorder = new JobRunRecorder(repository, clock);
    }

    @Test
    @DisplayName("record runs the job and stores an OK row")
    void record_success_storesOk() {
        Runnable job = mock(Runnable.class);

        recorder.record("core-loop", job);

        verify(job).run();
        ArgumentCaptor<JobRun> captor = ArgumentCaptor.forClass(JobRun.class);
        verify(repository).save(captor.capture());
        assertThat(captor.getValue().getJob()).isEqualTo("core-loop");
        assertThat(captor.getValue().getOutcome()).isEqualTo(JobRun.Outcome.OK);
        assertThat(captor.getValue().getRanAt()).isEqualTo(LocalDateTime.of(2026, 12, 16, 10, 30));
    }

    @Test
    @DisplayName("record stores an ERROR row and rethrows when the job fails")
    void record_failure_storesErrorAndRethrows() {
        Runnable job = () -> { throw new IllegalStateException("boom"); };

        assertThatThrownBy(() -> recorder.record("fill-check", job))
                .isInstanceOf(IllegalStateException.class).hasMessage("boom");

        ArgumentCaptor<JobRun> captor = ArgumentCaptor.forClass(JobRun.class);
        verify(repository).save(captor.capture());
        assertThat(captor.getValue().getOutcome()).isEqualTo(JobRun.Outcome.ERROR);
    }

    @Test
    @DisplayName("a failure to save the row never fails the job itself")
    void record_saveFails_jobStillSucceeds() {
        when(repository.save(any())).thenThrow(new RuntimeException("db down"));
        Runnable job = mock(Runnable.class);

        recorder.record("core-loop", job);

        verify(job).run();
    }

    @Test
    @DisplayName("purgeOld deletes rows older than 30 days")
    void purgeOld_deletesOlderThan30Days() {
        recorder.purgeOld();
        verify(repository).deleteByRanAtBefore(LocalDateTime.of(2026, 11, 16, 10, 30));
    }
}
