package com.trading.instagram;

import com.trading.signals.Signal;
import jakarta.persistence.*;
import lombok.*;
import org.hibernate.annotations.CreationTimestamp;
import org.hibernate.annotations.UpdateTimestamp;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;

/** A trade setup read from an Instagram chart post, imported from a Breakout Desk export. */
@Entity
@Table(name = "instagram_trades")
@Getter @Setter @NoArgsConstructor @AllArgsConstructor @Builder
public class InstagramTrade {

    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, length = 50)
    private String symbol;

    @Column(length = 10)
    private String timeframe;

    @Column(name = "chart_date", length = 10)
    private String chartDate;

    @Column(length = 10)
    private String direction;

    @Column(name = "entry_level", precision = 18, scale = 2)
    private BigDecimal entryLevel;

    @Column(name = "stop_loss", precision = 18, scale = 2)
    private BigDecimal stopLoss;

    @Column(name = "stop_loss_note", length = 50)
    private String stopLossNote;

    /** Ascending target levels. */
    @Builder.Default
    @Convert(converter = TargetsConverter.class)
    @Column(nullable = false, length = 500)
    private List<BigDecimal> targets = List.of();

    @Column(name = "potential_move_pct", precision = 10, scale = 2)
    private BigDecimal potentialMovePct;

    @Column(columnDefinition = "TEXT")
    private String notes;

    @Column(name = "post_shortcode", nullable = false, length = 64)
    private String postShortcode;

    @Column(name = "post_url")
    private String postUrl;

    @Column(name = "post_date_utc", length = 40)
    private String postDateUtc;

    @Column(name = "image_index", nullable = false)
    private Integer imageIndex;

    @Column(columnDefinition = "TEXT")
    private String caption;

    /** The signal created from this setup, if any. */
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "signal_id")
    private Signal signal;

    @CreationTimestamp
    @Column(name = "imported_at", nullable = false, updatable = false)
    private LocalDateTime importedAt;

    @UpdateTimestamp
    @Column(name = "updated_at", nullable = false)
    private LocalDateTime updatedAt;
}
