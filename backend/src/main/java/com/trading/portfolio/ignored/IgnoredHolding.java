package com.trading.portfolio.ignored;

import jakarta.persistence.*;
import lombok.*;
import org.hibernate.annotations.CreationTimestamp;

import java.io.Serializable;
import java.time.LocalDateTime;

/** A holding the user keeps outside the app; the unmanaged-holdings scan stays quiet about it. */
@Entity @Table(name = "ignored_holdings")
@IdClass(IgnoredHolding.Key.class)
@Data @NoArgsConstructor @AllArgsConstructor @Builder
public class IgnoredHolding {

    @Id @Column(name = "user_id")
    private Long userId;

    @Id @Column(name = "symbol", length = 40)
    private String symbol;

    @CreationTimestamp
    @Column(name = "created_at", nullable = false, updatable = false)
    private LocalDateTime createdAt;

    @Data @NoArgsConstructor @AllArgsConstructor
    public static class Key implements Serializable {
        private Long userId;
        private String symbol;
    }
}
