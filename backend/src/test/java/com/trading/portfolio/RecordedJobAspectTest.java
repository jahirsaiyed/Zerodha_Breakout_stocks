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
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.EnableTransactionManagement;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.AbstractPlatformTransactionManager;
import org.springframework.transaction.support.DefaultTransactionStatus;
import org.springframework.transaction.support.TransactionSynchronizationManager;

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

        volatile boolean txActiveInBody;

        @RecordedJob("tx-job")
        @Transactional(readOnly = true)
        public void transactional() { txActiveInBody = TransactionSynchronizationManager.isActualTransactionActive(); }

        public boolean txActiveInBody() { return txActiveInBody; }
    }

    @Configuration
    @EnableAspectJAutoProxy(proxyTargetClass = true)
    @EnableTransactionManagement(proxyTargetClass = true)
    static class Config {
        /** Minimal transaction manager: no resources, just real transaction synchronization. */
        @Bean PlatformTransactionManager transactionManager() {
            return new AbstractPlatformTransactionManager() {
                @Override protected Object doGetTransaction() { return new Object(); }
                @Override protected void doBegin(Object tx, TransactionDefinition def) { }
                @Override protected void doCommit(DefaultTransactionStatus status) { }
                @Override protected void doRollback(DefaultTransactionStatus status) { }
            };
        }

        @Bean JobRunRecorder recorder() {
            JobRunRecorder recorder = mock(JobRunRecorder.class);
            doAnswer(inv -> {
                TX_ACTIVE_IN_RECORDER.set(TransactionSynchronizationManager.isActualTransactionActive());
                inv.<Runnable>getArgument(1).run();
                return null;
            })
                    .when(recorder).record(any(), any());
            return recorder;
        }
        @Bean RecordedJobAspect aspect(JobRunRecorder recorder) { return new RecordedJobAspect(recorder); }
        @Bean SampleJob sampleJob() { return new SampleJob(); }
    }

    static final java.util.concurrent.atomic.AtomicBoolean TX_ACTIVE_IN_RECORDER = new java.util.concurrent.atomic.AtomicBoolean();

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

    @Test
    @DisplayName("recording wraps outside the job's @Transactional (row saved in its own transaction)")
    void recordedJob_wrapsOutsideTransaction() {
        TX_ACTIVE_IN_RECORDER.set(true);
        job.transactional();
        assertThat(TX_ACTIVE_IN_RECORDER.get()).as("transaction active when recorder starts").isFalse();
        assertThat(job.txActiveInBody()).as("transaction active inside the job").isTrue();
    }
}
