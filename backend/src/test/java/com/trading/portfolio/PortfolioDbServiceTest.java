package com.trading.portfolio;

import com.trading.signals.*;
import com.trading.users.UserConfigRepository;
import com.trading.users.UserRepository;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.never;

@ExtendWith(MockitoExtension.class)
class PortfolioDbServiceTest {

    @Mock private UserConfigRepository userConfigRepository;
    @Mock private UserRepository userRepository;
    @Mock private SignalRepository signalRepository;
    @Mock private PositionRepository positionRepository;
    @Mock private OrderRepository orderRepository;
    @Mock private com.trading.signals.SignalSkipRepository signalSkipRepository;

    @InjectMocks
    private PortfolioDbService db;

    // ── adjustPositionQuantity ───────────────────────────────────────────────

    @Test
    @DisplayName("adjustPositionQuantity applies the update when the expected quantity still matches")
    void adjustPositionQuantity_expectedMatches_updates() {
        when(positionRepository.updateQuantityIfUnchanged(10L, 4, 6, BigDecimal.valueOf(106.6667), "GTT2", 3))
                .thenReturn(1);

        db.adjustPositionQuantity(10L, 4, 6, BigDecimal.valueOf(106.6667), "GTT2", 3);

        verify(positionRepository).updateQuantityIfUnchanged(10L, 4, 6, BigDecimal.valueOf(106.6667), "GTT2", 3);
    }

    @Test
    @DisplayName("adjustPositionQuantity throws when the position was modified concurrently (no row matched)")
    void adjustPositionQuantity_concurrentModification_throws() {
        when(positionRepository.updateQuantityIfUnchanged(10L, 4, 6, BigDecimal.valueOf(106.6667), "GTT2", 3))
                .thenReturn(0);

        assertThatThrownBy(() -> db.adjustPositionQuantity(10L, 4, 6, BigDecimal.valueOf(106.6667), "GTT2", 3))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("modified concurrently");
    }

    @Test
    @DisplayName("adjustPositionQuantity normalizes gttQuantity to null when gttId is null")
    void adjustPositionQuantity_nullGttId_normalizesGttQuantityToNull() {
        when(positionRepository.updateQuantityIfUnchanged(10L, 4, 3, BigDecimal.valueOf(100), null, null))
                .thenReturn(1);

        // gttQuantity=99 passed in despite gttId=null — should be normalized to null before the write.
        db.adjustPositionQuantity(10L, 4, 3, BigDecimal.valueOf(100), null, 99);

        verify(positionRepository).updateQuantityIfUnchanged(10L, 4, 3, BigDecimal.valueOf(100), null, null);
    }

    // ── stop-loss exits ──────────────────────────────────────────────────────

    private Position slPosition() {
        Position p = Position.builder().id(10L).symbol("INFY").quantity(4)
                .avgEntryPrice(BigDecimal.valueOf(100)).status(PositionStatus.ACTIVE).build();
        when(positionRepository.findById(10L)).thenReturn(Optional.of(p));
        return p;
    }

    @Test
    @DisplayName("markSlExitDue keeps the first breach time")
    void markSlExitDue_keepsFirstBreach() {
        Position p = slPosition();
        java.time.LocalDateTime first = java.time.LocalDateTime.of(2026, 12, 16, 15, 25);
        p.setSlExitDueAt(first);

        db.markSlExitDue(10L, first.plusHours(18));

        assertThat(p.getSlExitDueAt()).isEqualTo(first);
        verify(positionRepository, never()).save(any());
    }

    @Test
    @DisplayName("an order ending part-filled reduces the quantity and carries its P&L, in one write")
    void recordSlExitPartialFill_carriesPnl() {
        Position p = slPosition();

        db.endSlExitOrder(10L, OrderStatus.CANCELLED, null, 3, BigDecimal.valueOf(90));

        assertThat(p.getQuantity()).isEqualTo(1);
        assertThat(p.getRealisedPnl()).isEqualByComparingTo("-30");
    }

    @Test
    @DisplayName("completeSlExit closes as CLOSED_SL and marks the sell order filled")
    void completeSlExit_closesAndFillsOrder() {
        Position p = slPosition();
        p.setSlExitOrderId("SL1");
        Order order = Order.builder().zerodhaOrderId("SL1").status(OrderStatus.PENDING).build();
        when(orderRepository.findFirstByZerodhaOrderId("SL1")).thenReturn(Optional.of(order));

        db.completeSlExit(10L, BigDecimal.valueOf(91), BigDecimal.valueOf(-36), false);

        assertThat(p.getStatus()).isEqualTo(PositionStatus.CLOSED_SL);
        assertThat(p.getExitPrice()).isEqualByComparingTo("91");
        assertThat(p.getSlExitOrderId()).isNull();
        assertThat(order.getStatus()).isEqualTo(OrderStatus.FILLED);
    }

    @Test
    @DisplayName("endSlExitOrder frees the position for a new sell and records why the old one ended")
    void endSlExitOrder_clearsAndRecords() {
        Position p = slPosition();
        p.setSlExitOrderId("SL1");
        Order order = Order.builder().zerodhaOrderId("SL1").status(OrderStatus.PENDING).build();
        when(orderRepository.findFirstByZerodhaOrderId("SL1")).thenReturn(Optional.of(order));

        db.endSlExitOrder(10L, OrderStatus.REJECTED, "RMS: blocked", 0, null);

        assertThat(p.getSlExitOrderId()).isNull();
        assertThat(order.getStatus()).isEqualTo(OrderStatus.REJECTED);
        assertThat(order.getStatusMessage()).isEqualTo("RMS: blocked");
    }

    // ── getCandidateSignals ──────────────────────────────────────────────────

    private List<Signal> sheetAndInstagramSignals() {
        return List.of(
                Signal.builder().id(1L).symbol("TCS").source(SignalSource.GOOGLE_SHEET).build(),
                Signal.builder().id(2L).symbol("INFY").source(SignalSource.INSTAGRAM).build());
    }

    @Test
    @DisplayName("getCandidateSignals never includes personal signals (not even the owner's)")
    void getCandidateSignals_excludesPersonal() {
        Signal personal = Signal.builder().id(3L).symbol("WIPRO").source(SignalSource.MANUAL).ownerUserId(1L).build();
        when(signalRepository.findByStatus(SignalStatus.ACTIVE)).thenReturn(List.of(sheetAndInstagramSignals().get(0), personal));
        when(positionRepository.existsByUserIdAndSignalIdAndStatusIn(anyLong(), anyLong(), any())).thenReturn(false);

        assertThat(db.getCandidateSignals(1L, Set.of(), true)).extracting(Signal::getSymbol).containsExactly("TCS");
    }

    @Test
    @DisplayName("getCandidateSignals leaves out signals the user skipped")
    void getCandidateSignals_excludesSkipped() {
        when(signalRepository.findByStatus(SignalStatus.ACTIVE)).thenReturn(sheetAndInstagramSignals());
        when(positionRepository.existsByUserIdAndSignalIdAndStatusIn(anyLong(), anyLong(), any())).thenReturn(false);
        when(signalSkipRepository.findSignalIdsByUserId(1L)).thenReturn(Set.of(1L));

        assertThat(db.getCandidateSignals(1L, Set.of(), true)).extracting(Signal::getSymbol).containsExactly("INFY");
    }

    @Test
    @DisplayName("getCandidateSignals leaves out Instagram signals unless the user auto-trades them")
    void getCandidateSignals_excludesInstagramByDefault() {
        when(signalRepository.findByStatus(SignalStatus.ACTIVE)).thenReturn(sheetAndInstagramSignals());
        when(positionRepository.existsByUserIdAndSignalIdAndStatusIn(anyLong(), anyLong(), any())).thenReturn(false);

        assertThat(db.getCandidateSignals(1L, Set.of(), false)).extracting(Signal::getSymbol).containsExactly("TCS");
        assertThat(db.getCandidateSignals(1L, Set.of(), true)).extracting(Signal::getSymbol).containsExactly("TCS", "INFY");
    }

    @Test
    @DisplayName("getCandidateSignals leaves out signals the user has already traded and closed")
    void getCandidateSignals_excludesSignalsWithOpenOrClosedPositions() {
        when(signalRepository.findByStatus(SignalStatus.ACTIVE)).thenReturn(sheetAndInstagramSignals());
        // Signal 1 (TCS) has a CLOSED_SL position for this user; signal 2 (INFY) has none.
        when(positionRepository.existsByUserIdAndSignalIdAndStatusIn(eq(1L), anyLong(), any()))
                .thenAnswer(inv -> {
                    Long signalId = inv.getArgument(1);
                    List<PositionStatus> statuses = inv.getArgument(2);
                    return signalId == 1L && statuses.contains(PositionStatus.CLOSED_SL);
                });

        assertThat(db.getCandidateSignals(1L, Set.of(), true)).extracting(Signal::getSymbol).containsExactly("INFY");
    }

    @Test
    @DisplayName("getCandidateSignals keeps a signal whose only position was CANCELLED (entry never filled)")
    void getCandidateSignals_cancelledOnly_stillCandidate() {
        when(signalRepository.findByStatus(SignalStatus.ACTIVE)).thenReturn(sheetAndInstagramSignals());
        // Every signal has a CANCELLED position: true only if the query asks about CANCELLED.
        when(positionRepository.existsByUserIdAndSignalIdAndStatusIn(eq(1L), anyLong(), any()))
                .thenAnswer(inv -> inv.<List<PositionStatus>>getArgument(2).contains(PositionStatus.CANCELLED));

        assertThat(db.getCandidateSignals(1L, Set.of(), true)).extracting(Signal::getSymbol)
                .containsExactly("TCS", "INFY");
    }

    @Test
    @DisplayName("hasClosedPosition checks only the closed statuses, not CANCELLED")
    void hasClosedPosition_queriesClosedStatusesOnly() {
        when(positionRepository.existsByUserIdAndSignalIdAndStatusIn(1L, 7L,
                List.of(PositionStatus.CLOSED_TARGET, PositionStatus.CLOSED_SL, PositionStatus.CLOSED_MANUAL)))
                .thenReturn(true);

        assertThat(db.hasClosedPosition(1L, 7L)).isTrue();
    }

    // ── markPositionCancelled ────────────────────────────────────────────────

    @Test
    @DisplayName("markPositionCancelled keeps the broker's rejection reason on the entry order")
    void markPositionCancelled_withReason_storesStatusMessage() {
        Position pos = Position.builder().id(10L).status(PositionStatus.PENDING_ENTRY).build();
        Order entry = Order.builder().id(3L).status(OrderStatus.PENDING).build();
        when(positionRepository.findById(10L)).thenReturn(Optional.of(pos));
        when(orderRepository.findFirstByPositionIdAndType(10L, OrderType.ENTRY)).thenReturn(Optional.of(entry));

        db.markPositionCancelled(10L, "Insufficient funds");

        assertThat(pos.getStatus()).isEqualTo(PositionStatus.CANCELLED);
        assertThat(entry.getStatus()).isEqualTo(OrderStatus.CANCELLED);
        assertThat(entry.getStatusMessage()).isEqualTo("Insufficient funds");
    }

    private Position estimatedExit(long ownerId) {
        return Position.builder().id(9L).symbol("INFY").quantity(10)
                .avgEntryPrice(new BigDecimal("100")).exitPrice(new BigDecimal("110"))
                .realisedPnl(new BigDecimal("100.00")).status(PositionStatus.CLOSED_MANUAL)
                .exitPriceEstimated(true)
                .user(com.trading.users.User.builder().id(ownerId).build()).build();
    }

    @Test
    @DisplayName("correctEstimatedExitPrice recomputes P&L, fixes the exit order and clears the flag")
    void correctEstimatedExitPrice_ok() {
        Position pos = estimatedExit(1L);
        when(positionRepository.findById(9L)).thenReturn(Optional.of(pos));
        com.trading.signals.Order entry = com.trading.signals.Order.builder().id(1L)
                .type(com.trading.signals.OrderType.ENTRY).price(new BigDecimal("100")).build();
        com.trading.signals.Order exit = com.trading.signals.Order.builder().id(2L)
                .type(com.trading.signals.OrderType.EXIT_MANUAL).orderKind(com.trading.signals.OrderKind.MANUAL)
                .price(new BigDecimal("110")).build();
        when(orderRepository.findByPositionId(9L)).thenReturn(List.of(entry, exit));

        Position result = db.correctEstimatedExitPrice(1L, 9L, new BigDecimal("95.50"));

        assertThat(result.getExitPrice()).isEqualByComparingTo("95.50");
        assertThat(result.getRealisedPnl()).isEqualByComparingTo("-45.00");
        assertThat(result.isExitPriceEstimated()).isFalse();
        assertThat(exit.getPrice()).isEqualByComparingTo("95.50");
        assertThat(entry.getPrice()).isEqualByComparingTo("100");
        verify(orderRepository).save(exit);
    }

    @Test
    @DisplayName("correctEstimatedExitPrice refuses another user's position and an exit that wasn't estimated")
    void correctEstimatedExitPrice_refusals() {
        when(positionRepository.findById(9L)).thenReturn(Optional.of(estimatedExit(2L)));
        assertThatThrownBy(() -> db.correctEstimatedExitPrice(1L, 9L, BigDecimal.ONE))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("not found");

        Position real = estimatedExit(1L);
        real.setExitPriceEstimated(false);
        when(positionRepository.findById(9L)).thenReturn(Optional.of(real));
        assertThatThrownBy(() -> db.correctEstimatedExitPrice(1L, 9L, BigDecimal.ONE))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("estimated");
        verify(positionRepository, never()).save(any());
    }
}
