package com.trading.portfolio.jobs;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;

public interface JobRunRepository extends JpaRepository<JobRun, Long> {

    long countByJobAndOutcomeAndRanAtBetween(String job, JobRun.Outcome outcome,
                                             LocalDateTime from, LocalDateTime to);

    @org.springframework.data.jpa.repository.Query(
            "select r.ranAt from JobRun r where r.job = :job and r.ranAt between :from and :to")
    java.util.List<LocalDateTime> findRunTimes(@org.springframework.data.repository.query.Param("job") String job,
                                               @org.springframework.data.repository.query.Param("from") LocalDateTime from,
                                               @org.springframework.data.repository.query.Param("to") LocalDateTime to);

    boolean existsByJobAndOutcomeAndRanAtAfter(String job, JobRun.Outcome outcome, LocalDateTime after);

    @Modifying
    @Transactional
    void deleteByRanAtBefore(LocalDateTime cutoff);
}
