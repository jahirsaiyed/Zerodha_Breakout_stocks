package com.trading.portfolio;

import com.trading.portfolio.jobs.JobRunRecorder;
import com.trading.portfolio.jobs.RecordedJob;
import com.trading.portfolio.jobs.RecordedJobAspect;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.EnableAspectJAutoProxy;
import org.springframework.test.context.junit.jupiter.SpringJUnitConfig;

import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

@SpringJUnitConfig(RecordedJobAspectTest.Config.class)
class RecordedJobAspectTest {

    static class SampleJob {
        final AtomicInteger runs = new AtomicInteger();

        @RecordedJob("sample-job")
        public void run() { runs.incrementAndGet(); }

        public void notRecorded() { runs.incrementAndGet(); }

        public int runCount() { return runs.get(); }
    }

    @Configuration
    @EnableAspectJAutoProxy(proxyTargetClass = true)
    static class Config {
        @Bean JobRunRecorder recorder() {
            JobRunRecorder recorder = mock(JobRunRecorder.class);
            doAnswer(inv -> { inv.<Runnable>getArgument(1).run(); return null; })
                    .when(recorder).record(any(), any());
            return recorder;
        }
        @Bean RecordedJobAspect aspect(JobRunRecorder recorder) { return new RecordedJobAspect(recorder); }
        @Bean SampleJob sampleJob() { return new SampleJob(); }
    }

    @Autowired SampleJob job;
    @Autowired JobRunRecorder recorder;

    @Test
    @DisplayName("annotated method runs through the recorder under its job name")
    void annotatedMethod_isRecorded() {
        clearInvocations(recorder);
        job.run();
        verify(recorder).record(eq("sample-job"), any());
        assertThat(job.runCount()).isEqualTo(1);
    }

    @Test
    @DisplayName("unannotated method is not recorded")
    void unannotatedMethod_isNotRecorded() {
        clearInvocations(recorder);
        job.notRecorded();
        verifyNoInteractions(recorder);
    }
}
