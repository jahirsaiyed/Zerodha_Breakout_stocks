package com.trading.signals;

import com.trading.users.User;
import jakarta.persistence.*;
import lombok.*;

import java.math.BigDecimal;
import java.time.LocalDateTime;

@Entity
@Table(name = "positions")
@Data @NoArgsConstructor @AllArgsConstructor @Builder
public class Position {

    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "user_id", nullable = false)
    private User user;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "signal_id")
    private Signal signal;

    @Column(nullable = false)
    private String symbol;

    @Column(nullable = false)
    private Integer quantity;

    @Column(name = "avg_entry_price")
    private BigDecimal avgEntryPrice;

    @Column(name = "entry_order_id")
    private String entryOrderId;

    @Column(name = "gtt_order_id")
    private String gttOrderId;

    /**
     * Quantity actually placed in the target GTT order at fill time. Persisted rather than
     * recomputed from the user's current booking percentage, since that percentage can change
     * between fill and target-hit — recomputing would desync from what the broker actually holds.
     * Null for positions activated before this field existed (pre-migration in-flight positions).
     */
    @Column(name = "gtt_quantity")
    private Integer gttQuantity;

    @Column(name = "breakeven_sl")
    private BigDecimal breakevenSl;

    @Builder.Default
    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private PositionStatus status = PositionStatus.PENDING_ENTRY;

    @Builder.Default
    @Enumerated(EnumType.STRING)
    @Column(name = "entry_source", nullable = false)
    private EntrySource entrySource = EntrySource.AUTO;

    @Column(name = "opened_at")
    private LocalDateTime openedAt;

    @Column(name = "closed_at")
    private LocalDateTime closedAt;

    @Column(name = "realised_pnl")
    private BigDecimal realisedPnl;

    @Column(name = "exit_price")
    private BigDecimal exitPrice;

    @Column(name = "near_stop_alerted_at")
    private LocalDateTime nearStopAlertedAt;

    /** Set when the holdings reconciler first sees fewer shares held than this position's quantity. */
    @Column(name = "exit_suspected_at")
    private LocalDateTime exitSuspectedAt;

    /** Shares held at {@link #exitSuspectedAt}; the reconciler acts only if the next run sees the same number. */
    @Column(name = "exit_suspected_qty")
    private Integer exitSuspectedQty;

    /** True when the recorded exit price is the LTP fallback, not an actual sell price from Kite. */
    @Builder.Default
    @Column(name = "exit_price_estimated", nullable = false)
    private boolean exitPriceEstimated = false;

    /**
     * Set when a closing-basis stop-loss check finds the stop breached. The position stays ACTIVE
     * until Zerodha confirms the sell; {@code StopLossExitService} keeps retrying while this is set.
     */
    @Column(name = "sl_exit_due_at")
    private LocalDateTime slExitDueAt;

    /** The stop-loss sell order currently working at Zerodha, if any. */
    @Column(name = "sl_exit_order_id")
    private String slExitOrderId;

    @Column(name = "sl_exit_placed_at")
    private LocalDateTime slExitPlacedAt;

    /** Failed stop-loss sell attempts (rejected, unfilled, or not placed). */
    @Builder.Default
    @Column(name = "sl_exit_attempts", nullable = false)
    private int slExitAttempts = 0;

    /** True once the user has been told the stop-loss exit is stuck, so the alert goes out once. */
    @Builder.Default
    @Column(name = "sl_exit_alerted", nullable = false)
    private boolean slExitAlerted = false;
}
