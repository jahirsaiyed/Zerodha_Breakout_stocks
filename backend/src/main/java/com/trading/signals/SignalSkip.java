package com.trading.signals;

import jakarta.persistence.*;
import lombok.*;
import org.hibernate.annotations.CreationTimestamp;

import java.io.Serializable;
import java.time.LocalDateTime;

/** A user's choice not to auto-trade one signal. Signals are shared, so skips are per user. */
@Entity @Table(name = "signal_skips")
@IdClass(SignalSkip.Key.class)
@Data @NoArgsConstructor @AllArgsConstructor @Builder
public class SignalSkip {

    @Id @Column(name = "user_id")
    private Long userId;

    @Id @Column(name = "signal_id")
    private Long signalId;

    @CreationTimestamp
    @Column(name = "created_at", nullable = false, updatable = false)
    private LocalDateTime createdAt;

    @Data @NoArgsConstructor @AllArgsConstructor
    public static class Key implements Serializable {
        private Long userId;
        private Long signalId;
    }
}
