package com.trading.portfolio.jobs;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;

public interface JobRunRepository extends JpaRepository<JobRun, Long> {

    long countByJobAndOutcomeAndRanAtBetween(String job, JobRun.Outcome outcome,
                                             LocalDateTime from, LocalDateTime to);

    long countByJobAndRanAtBetween(String job, LocalDateTime from, LocalDateTime to);

    boolean existsByJobAndOutcomeAndRanAtAfter(String job, JobRun.Outcome outcome, LocalDateTime after);

    @Modifying
    @Transactional
    void deleteByRanAtBefore(LocalDateTime cutoff);
}
