package com.trading.portfolio.jobs;

import jakarta.persistence.*;
import lombok.*;

import java.time.LocalDateTime;

/** One execution of a scheduled job. Used to show whether autopilot actually ran (server asleep, failures). */
@Entity @Table(name = "job_runs")
@Data @NoArgsConstructor @AllArgsConstructor @Builder
public class JobRun {

    public enum Outcome { OK, ERROR }

    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, length = 40)
    private String job;

    /** IST wall-clock time the job started. */
    @Column(name = "ran_at", nullable = false)
    private LocalDateTime ranAt;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private Outcome outcome;
}
