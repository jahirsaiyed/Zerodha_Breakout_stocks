package com.trading.portfolio;

import com.trading.broker.*;
import com.trading.portfolio.dto.OrderPreviewResponse;
import com.trading.signals.*;
import com.trading.signals.StopLossBasis;
import com.trading.signals.dto.CreateSignalRequest;
import com.trading.signals.dto.SignalResponse;
import com.trading.users.PositionSizingMethod;
import com.trading.users.User;
import com.trading.users.UserConfig;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.Spy;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.context.ApplicationEventPublisher;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class PortfolioEngineTest {

    @Mock private PortfolioDbService db;
    @Mock private BrokerAdapterFactory brokerAdapterFactory;
    @Mock private SignalScoringService scoringService;
    @Mock private PositionSizingService sizingService;
    @Mock private ApplicationEventPublisher events;
    @Mock private BrokerAdapter broker;
    @Mock private SignalService signalService;
    @Mock private LivePriceService livePriceService;
    @Spy  private UserTradeLock tradeLock = new UserTradeLock();
    @Spy  private com.trading.autopilot.EntryGrace entryGrace = new com.trading.autopilot.EntryGrace(3, java.time.Clock.systemDefaultZone());

    @Mock private com.trading.portfolio.ignored.IgnoredHoldingService ignoredHoldings;
    @InjectMocks
    private PortfolioEngine engine;

    private UserConfig userConfig;
    private User user;

    @BeforeEach
    void setUp() {
        user = User.builder().id(1L).email("test@example.com").name("Test").passwordHash("x").build();
        userConfig = UserConfig.builder()
                .user(user)
                .maxPositions(5)
                .positionSizingMethod(PositionSizingMethod.FIXED)
                .positionSizingValue(BigDecimal.valueOf(10_000))
                .orderExpiryDays(5)
                .build();
    }

    // ── runCoreLoop ──────────────────────────────────────────────────────────

    @Test
    @DisplayName("runCoreLoop skips user with no free slots")
    void runCoreLoop_noFreeSlots_skipsUser() {
        when(db.getConnectedUsers()).thenReturn(List.of(userConfig));
        when(brokerAdapterFactory.forUser(userConfig)).thenReturn(broker);
        when(db.countActivePositions(1L)).thenReturn(5L); // fully occupied

        engine.runCoreLoop();

        verify(db, never()).getCandidateSignals(anyLong(), any(), anyBoolean());
    }

    @Test
    @DisplayName("runCoreLoop places orders for candidates up to free slots")
    void runCoreLoop_withSlots_placesOrders() {
        Signal signal = buildSignal(1L, "RELIANCE", 2400, 2300, 2600);
        ScoredSignal scored = new ScoredSignal(signal, BigDecimal.valueOf(0.8));

        when(db.getConnectedUsers()).thenReturn(List.of(userConfig));
        when(brokerAdapterFactory.forUser(userConfig)).thenReturn(broker);
        when(db.countActivePositions(1L)).thenReturn(4L); // 1 slot free
        when(db.getOccupiedSymbols(1L)).thenReturn(Set.of());
        when(broker.getHoldings()).thenReturn(List.of());
        when(db.getCandidateSignals(anyLong(), any(), anyBoolean())).thenReturn(List.of(signal));
        when(broker.getQuotes(any())).thenReturn(Map.of("RELIANCE", BigDecimal.valueOf(2450)));
        when(scoringService.rank(any(), any())).thenReturn(List.of(scored));
        when(broker.getAvailableMargin()).thenReturn(BigDecimal.valueOf(100_000));
        when(db.hasActivePosition(1L, 1L)).thenReturn(false);
        when(sizingService.calculate(any(), any(), any(), any())).thenReturn(4);
        when(db.createPendingPosition(any(), any(), anyInt())).thenReturn(10L);
        when(broker.placeLimitOrder(anyString(), anyInt(), any(), anyString())).thenReturn("ORD123");

        engine.runCoreLoop();

        verify(broker).placeLimitOrder(eq("RELIANCE"), eq(4), any(BigDecimal.class), eq("pos_10"));
        verify(db).recordEntryOrder(10L, userConfig, signal, "ORD123", 4);
        verify(events).publishEvent(any(com.trading.portfolio.events.OrderPlacedEvent.class));
    }

    @Test
    @DisplayName("runCoreLoop handles BrokerTokenException gracefully")
    void runCoreLoop_tokenExpired_logsAndContinues() {
        when(db.getConnectedUsers()).thenReturn(List.of(userConfig));
        when(brokerAdapterFactory.forUser(userConfig)).thenThrow(new BrokerTokenException("expired"));

        // Should not throw
        engine.runCoreLoop();

        verify(db, never()).countActivePositions(anyLong());
    }

    @Test
    @DisplayName("runCoreLoop skips a signal the user already traded and closed (pre-flight guard)")
    void runCoreLoop_signalAlreadyClosed_skipsOrder() {
        Signal signal = buildSignal(1L, "RELIANCE", 2400, 2300, 2600);
        ScoredSignal scored = new ScoredSignal(signal, BigDecimal.valueOf(0.8));

        when(db.getConnectedUsers()).thenReturn(List.of(userConfig));
        when(brokerAdapterFactory.forUser(userConfig)).thenReturn(broker);
        when(db.countActivePositions(1L)).thenReturn(4L);
        when(db.getOccupiedSymbols(1L)).thenReturn(Set.of());
        when(broker.getHoldings()).thenReturn(List.of());
        when(db.getCandidateSignals(anyLong(), any(), anyBoolean())).thenReturn(List.of(signal));
        when(broker.getQuotes(any())).thenReturn(Map.of("RELIANCE", BigDecimal.valueOf(2450)));
        when(scoringService.rank(any(), any())).thenReturn(List.of(scored));
        when(broker.getAvailableMargin()).thenReturn(BigDecimal.valueOf(100_000));
        when(db.hasClosedPosition(1L, 1L)).thenReturn(true);

        engine.runCoreLoop();

        verify(db, never()).createPendingPosition(any(), any(), anyInt());
        verify(broker, never()).placeLimitOrder(anyString(), anyInt(), any(), anyString());
    }

    // ── checkOrderFills ──────────────────────────────────────────────────────

    @Test
    @DisplayName("checkOrderFills activates position on full fill")
    void checkOrderFills_fullFill_activatesPosition() {
        Signal signal = buildSignal(1L, "RELIANCE", 2400, 2300, 2600);
        Position pos = buildPosition(10L, user, "RELIANCE", "ORD123");
        pos.setSignal(signal);
        BrokerOrderDetail detail = new BrokerOrderDetail(BrokerOrderStatus.COMPLETE, 4, BigDecimal.valueOf(2410));

        when(db.getPendingEntryPositions()).thenReturn(List.of(pos));
        when(db.getUserConfigByUserId(1L)).thenReturn(Optional.of(userConfig));
        when(brokerAdapterFactory.forUser(userConfig)).thenReturn(broker);
        when(broker.getOrderDetail("ORD123")).thenReturn(detail);
        when(broker.placeGttTargetOrder(anyString(), anyInt(), any(), anyString())).thenReturn("GTT456");

        engine.checkOrderFills();

        verify(broker).placeGttTargetOrder(eq("RELIANCE"), eq(2), any(BigDecimal.class), eq("pos_10")); // GTT for half qty
        verify(broker, never()).placeGttOcoOrder(anyString(), anyInt(), any(), any(), anyString());
        verify(db).activatePosition(10L, 4, BigDecimal.valueOf(2410), "GTT456", 2);
        verify(events).publishEvent(any(com.trading.portfolio.events.OrderFilledEvent.class));
    }

    @Test
    @DisplayName("checkOrderFills books the configured percentage, not a hardcoded half")
    void checkOrderFills_customBookingPercent_booksConfiguredShare() {
        userConfig.setPartialProfitBookingPercent(BigDecimal.valueOf(30));
        Signal signal = buildSignal(1L, "RELIANCE", 2400, 2300, 2600);
        Position pos = buildPosition(10L, user, "RELIANCE", "ORD123");
        pos.setSignal(signal);
        BrokerOrderDetail detail = new BrokerOrderDetail(BrokerOrderStatus.COMPLETE, 10, BigDecimal.valueOf(2410));

        when(db.getPendingEntryPositions()).thenReturn(List.of(pos));
        when(db.getUserConfigByUserId(1L)).thenReturn(Optional.of(userConfig));
        when(brokerAdapterFactory.forUser(userConfig)).thenReturn(broker);
        when(broker.getOrderDetail("ORD123")).thenReturn(detail);
        when(broker.placeGttTargetOrder(anyString(), anyInt(), any(), anyString())).thenReturn("GTT456");

        engine.checkOrderFills();

        // 30% of 10 = 3
        verify(broker).placeGttTargetOrder(eq("RELIANCE"), eq(3), any(BigDecimal.class), eq("pos_10"));
        verify(db).activatePosition(10L, 10, BigDecimal.valueOf(2410), "GTT456", 3);
    }

    @Test
    @DisplayName("checkOrderFills books the full quantity when partial profit booking is disabled")
    void checkOrderFills_partialProfitBookingDisabled_booksFullQuantity() {
        userConfig.setPartialProfitBookingEnabled(false);
        Signal signal = buildSignal(1L, "RELIANCE", 2400, 2300, 2600);
        Position pos = buildPosition(10L, user, "RELIANCE", "ORD123");
        pos.setSignal(signal);
        BrokerOrderDetail detail = new BrokerOrderDetail(BrokerOrderStatus.COMPLETE, 4, BigDecimal.valueOf(2410));

        when(db.getPendingEntryPositions()).thenReturn(List.of(pos));
        when(db.getUserConfigByUserId(1L)).thenReturn(Optional.of(userConfig));
        when(brokerAdapterFactory.forUser(userConfig)).thenReturn(broker);
        when(broker.getOrderDetail("ORD123")).thenReturn(detail);
        when(broker.placeGttTargetOrder(anyString(), anyInt(), any(), anyString())).thenReturn("GTT456");

        engine.checkOrderFills();

        verify(broker).placeGttTargetOrder(eq("RELIANCE"), eq(4), any(BigDecimal.class), eq("pos_10"));
        verify(db).activatePosition(10L, 4, BigDecimal.valueOf(2410), "GTT456", 4);
    }

    @Test
    @DisplayName("checkOrderFills cancels position on rejected order")
    void checkOrderFills_rejectedOrder_cancelsPosition() {
        Position pos = buildPosition(10L, user, "RELIANCE", "ORD123");
        BrokerOrderDetail detail = new BrokerOrderDetail(BrokerOrderStatus.REJECTED, 0, null);

        when(db.getPendingEntryPositions()).thenReturn(List.of(pos));
        when(db.getUserConfigByUserId(1L)).thenReturn(Optional.of(userConfig));
        when(brokerAdapterFactory.forUser(userConfig)).thenReturn(broker);
        when(broker.getOrderDetail("ORD123")).thenReturn(detail);

        engine.checkOrderFills();

        verify(db).markPositionCancelled(eq(10L), any());
        verify(events).publishEvent(any(com.trading.portfolio.events.OrderCancelledEvent.class));
    }

    @Test
    @DisplayName("checkOrderFills cancels position when Zerodha auto-cancelled order at EOD")
    void checkOrderFills_cancelledOrder_cancelsPosition() {
        Position pos = buildPosition(10L, user, "RELIANCE", "ORD123");
        BrokerOrderDetail detail = new BrokerOrderDetail(BrokerOrderStatus.CANCELLED, 0, null);

        when(db.getPendingEntryPositions()).thenReturn(List.of(pos));
        when(db.getUserConfigByUserId(1L)).thenReturn(Optional.of(userConfig));
        when(brokerAdapterFactory.forUser(userConfig)).thenReturn(broker);
        when(broker.getOrderDetail("ORD123")).thenReturn(detail);

        engine.checkOrderFills();

        verify(db).markPositionCancelled(eq(10L), any());
        verify(events).publishEvent(any(com.trading.portfolio.events.OrderCancelledEvent.class));
    }

    @Test
    @DisplayName("checkOrderFills returns early when no pending positions")
    void checkOrderFills_noPendingPositions_returnsEarly() {
        when(db.getPendingEntryPositions()).thenReturn(List.of());

        engine.checkOrderFills();

        verify(db, never()).getUserConfigByUserId(anyLong());
    }

    // ── entry order aged out of Zerodha's day-scoped order book ──────────────

    private Position agedOutPending(int qty) {
        Signal signal = buildSignal(1L, "TATATECH", 700, 661, 1136);
        Position pos = buildPosition(10L, user, "TATATECH", "ORD123");
        pos.setSignal(signal);
        pos.setQuantity(qty);
        when(db.getPendingEntryPositions()).thenReturn(List.of(pos));
        when(db.getUserConfigByUserId(1L)).thenReturn(Optional.of(userConfig));
        when(brokerAdapterFactory.forUser(userConfig)).thenReturn(broker);
        when(broker.getOrderDetail("ORD123"))
                .thenThrow(new BrokerOrderException("Zerodha [GeneralException]: Couldn't find that `order_id`."));
        return pos;
    }

    private void entryPlacedOn(LocalDateTime placedAt) {
        Order entry = new Order();
        entry.setPlacedAt(placedAt);
        when(db.getEntryOrder(10L)).thenReturn(Optional.of(entry));
    }

    private void verifyLeftForUser() {
        verify(db, never()).activatePosition(anyLong(), anyInt(), any(), any(), any());
        verify(db, never()).markPositionCancelled(anyLong(), any());
        verify(broker, never()).placeGttTargetOrder(anyString(), anyInt(), any(), anyString());
        verify(events).publishEvent(any(com.trading.portfolio.events.OrderLookupFailedEvent.class));
    }

    @Test
    @DisplayName("aged-out entry: holdings exactly match the order → confirmed at the holding's average price")
    void agedOut_holdingsMatch_confirmsFill() {
        agedOutPending(62);
        entryPlacedOn(LocalDateTime.now().minusDays(1));
        when(db.getPositionsByStatus(1L, PositionStatus.ACTIVE)).thenReturn(List.of());
        when(broker.getHoldings()).thenReturn(List.of(
                new Holding("TATATECH", 62, new BigDecimal("701.35"), new BigDecimal("715.00"))));
        when(broker.placeGttTargetOrder(anyString(), anyInt(), any(), anyString())).thenReturn("GTT1");

        engine.checkOrderFills();

        verify(db).activatePosition(10L, 62, new BigDecimal("701.35"), "GTT1", 31);
        verify(events).publishEvent(any(com.trading.portfolio.events.OrderFilledEvent.class));
        verify(events, never()).publishEvent(any(com.trading.portfolio.events.OrderLookupFailedEvent.class));
    }

    @Test
    @DisplayName("aged-out entry: no shares held → the DAY order expired unfilled, position cancelled")
    void agedOut_noHolding_cancelsAsExpired() {
        agedOutPending(62);
        entryPlacedOn(LocalDateTime.now().minusDays(2));
        when(db.getPositionsByStatus(1L, PositionStatus.ACTIVE)).thenReturn(List.of());
        when(broker.getHoldings()).thenReturn(List.of(
                new Holding("INFY", 10, new BigDecimal("1500"), new BigDecimal("1510"))));

        engine.checkOrderFills();

        verify(db).markPositionCancelled(eq(10L), contains("expired unfilled"));
        verify(events).publishEvent(any(com.trading.portfolio.events.OrderExpiredEvent.class));
        verify(db, never()).activatePosition(anyLong(), anyInt(), any(), any(), any());
        verify(broker, never()).cancelOrder(anyString());
    }

    @Test
    @DisplayName("aged-out entry: fewer shares than ordered (partial fill or manual) → left for the user")
    void agedOut_partialHolding_leftForUser() {
        agedOutPending(62);
        entryPlacedOn(LocalDateTime.now().minusDays(1));
        when(db.getPositionsByStatus(1L, PositionStatus.ACTIVE)).thenReturn(List.of());
        when(broker.getHoldings()).thenReturn(List.of(
                new Holding("TATATECH", 20, new BigDecimal("701.35"), new BigDecimal("715.00"))));

        engine.checkOrderFills();

        verifyLeftForUser();
    }

    @Test
    @DisplayName("aged-out entry: more shares than ordered (extra bought in Kite) → left for the user")
    void agedOut_extraHolding_leftForUser() {
        agedOutPending(62);
        entryPlacedOn(LocalDateTime.now().minusDays(1));
        when(db.getPositionsByStatus(1L, PositionStatus.ACTIVE)).thenReturn(List.of());
        when(broker.getHoldings()).thenReturn(List.of(
                new Holding("TATATECH", 80, new BigDecimal("701.35"), new BigDecimal("715.00"))));

        engine.checkOrderFills();

        verifyLeftForUser();
    }

    @Test
    @DisplayName("aged-out entry: another open position in the same stock → left for the user")
    void agedOut_otherPositionInSymbol_leftForUser() {
        agedOutPending(62);
        entryPlacedOn(LocalDateTime.now().minusDays(1));
        Position other = buildPosition(11L, user, "TATATECH", "ORD999");
        other.setStatus(PositionStatus.ACTIVE);
        when(db.getPositionsByStatus(1L, PositionStatus.ACTIVE)).thenReturn(List.of(other));

        engine.checkOrderFills();

        verifyLeftForUser();
        verify(broker, never()).getHoldings();
    }

    @Test
    @DisplayName("entry placed today but not found → never inferred from holdings (the order may still be live)")
    void notFound_placedToday_leftForUser() {
        agedOutPending(62);
        entryPlacedOn(LocalDateTime.now());

        engine.checkOrderFills();

        verifyLeftForUser();
        verify(broker, never()).getHoldings();
    }

    @Test
    @DisplayName("entry with no recorded entry order → never inferred from holdings")
    void notFound_noEntryOrder_leftForUser() {
        agedOutPending(62);
        when(db.getEntryOrder(10L)).thenReturn(Optional.empty());

        engine.checkOrderFills();

        verifyLeftForUser();
    }

    @Test
    @DisplayName("aged-out entry: holdings can't be fetched → nothing changes, retried on the next check")
    void agedOut_holdingsUnavailable_retriesLater() {
        agedOutPending(62);
        entryPlacedOn(LocalDateTime.now().minusDays(1));
        when(db.getPositionsByStatus(1L, PositionStatus.ACTIVE)).thenReturn(List.of());
        when(broker.getHoldings()).thenThrow(new BrokerNetworkException("timeout"));

        engine.checkOrderFills();

        verify(db, never()).activatePosition(anyLong(), anyInt(), any(), any(), any());
        verify(db, never()).markPositionCancelled(anyLong(), any());
        verify(events, never()).publishEvent(any());
    }

    // ── reconcileGttExits ────────────────────────────────────────────────────

    @Test
    @DisplayName("reconcileGttExits partial exit: qty=4 triggered → sells 2, keeps 2 ACTIVE at breakeven SL")
    void reconcileGttExits_targetHit_qty4_partialExit() {
        Signal signal = buildSignal(1L, "RELIANCE", 2400, 2300, 2600);
        Position pos = buildActivePosition(10L, user, "RELIANCE", signal, "GTT456", BigDecimal.valueOf(2410));
        GttStatusResult triggered = new GttStatusResult(true, BigDecimal.valueOf(2605));

        when(db.getActivePositions()).thenReturn(List.of(pos));
        when(db.getUserConfigByUserId(1L)).thenReturn(Optional.of(userConfig));
        when(brokerAdapterFactory.forUser(userConfig)).thenReturn(broker);
        when(broker.getGttStatus("GTT456")).thenReturn(triggered);

        engine.reconcileGttExits();

        // gttQuantity not set on this position (legacy row) → falls back to floor(qty/2) = 2
        verify(db).partialExitPosition(eq(10L), eq(2), any(BigDecimal.class));
        verify(db, never()).closePosition(any(), any(), any(), any());
        verify(events).publishEvent(any(com.trading.portfolio.events.TargetPartialExitEvent.class));
    }

    @Test
    @DisplayName("reconcileGttExits uses the persisted gttQuantity, not a recomputed half")
    void reconcileGttExits_usesPersistedGttQuantity_notRecomputedHalf() {
        Signal signal = buildSignal(1L, "RELIANCE", 2400, 2300, 2600);
        Position pos = buildActivePosition(10L, user, "RELIANCE", signal, "GTT456", BigDecimal.valueOf(2410));
        pos.setQuantity(10);
        pos.setGttQuantity(3); // e.g. booked at 30% when filled, even though config may have since changed
        GttStatusResult triggered = new GttStatusResult(true, BigDecimal.valueOf(2605));

        when(db.getActivePositions()).thenReturn(List.of(pos));
        when(db.getUserConfigByUserId(1L)).thenReturn(Optional.of(userConfig));
        when(brokerAdapterFactory.forUser(userConfig)).thenReturn(broker);
        when(broker.getGttStatus("GTT456")).thenReturn(triggered);

        engine.reconcileGttExits();

        // soldQty = persisted gttQuantity = 3 (NOT 10/2 = 5), remainingQty = 7
        verify(db).partialExitPosition(eq(10L), eq(7), any(BigDecimal.class));
    }

    @Test
    @DisplayName("reconcileGttExits full close: qty=1 triggered → closes as CLOSED_TARGET")
    void reconcileGttExits_targetHit_qty1_closesFully() {
        Signal signal = buildSignal(1L, "RELIANCE", 2400, 2300, 2600);
        // Build position with qty=1
        Position pos = new Position();
        pos.setId(11L);
        pos.setUser(user);
        pos.setSymbol("RELIANCE");
        pos.setSignal(signal);
        pos.setQuantity(1);
        pos.setAvgEntryPrice(BigDecimal.valueOf(2410));
        pos.setGttOrderId("GTT789");
        pos.setStatus(PositionStatus.ACTIVE);
        pos.setOpenedAt(java.time.LocalDateTime.now());
        GttStatusResult triggered = new GttStatusResult(true, BigDecimal.valueOf(2605));

        when(db.getActivePositions()).thenReturn(List.of(pos));
        when(db.getUserConfigByUserId(1L)).thenReturn(Optional.of(userConfig));
        when(brokerAdapterFactory.forUser(userConfig)).thenReturn(broker);
        when(broker.getGttStatus("GTT789")).thenReturn(triggered);

        engine.reconcileGttExits();

        // soldQty = max(1, 1/2) = 1, remainingQty = 0 → full close
        verify(db).closePosition(eq(11L), eq(PositionStatus.CLOSED_TARGET), any(), any());
        verify(db, never()).partialExitPosition(any(), anyInt(), any());
        verify(events).publishEvent(any(com.trading.portfolio.events.PositionClosedEvent.class));
    }

    @Test
    @DisplayName("reconcileGttExits skips positions without gttOrderId")
    void reconcileGttExits_noGttId_skipped() {
        Position pos = buildPosition(10L, user, "RELIANCE", "ORD123");
        pos.setGttOrderId(null); // no GTT
        pos.setStatus(PositionStatus.ACTIVE);

        when(db.getActivePositions()).thenReturn(List.of(pos));

        engine.reconcileGttExits();

        verify(broker, never()).getGttStatus(anyString());
    }

    // ── manualExit ───────────────────────────────────────────────────────────

    @Test
    @DisplayName("manualExit cancels GTT, places market sell, closes position")
    void manualExit_activePosition_closesManually() {
        Signal signal = buildSignal(1L, "RELIANCE", 2400, 2300, 2600);
        Position pos = buildActivePosition(10L, user, "RELIANCE", signal, "GTT456", BigDecimal.valueOf(2410));

        when(db.getActivePositions()).thenReturn(List.of(pos));
        when(db.getUserConfigByUserId(1L)).thenReturn(Optional.of(userConfig));
        when(brokerAdapterFactory.forUser(userConfig)).thenReturn(broker);
        when(broker.getQuotes(any())).thenReturn(Map.of("RELIANCE", BigDecimal.valueOf(2410)));
        when(broker.placeMarketSellOrder(eq("RELIANCE"), anyInt(), any(BigDecimal.class), anyString()))
                .thenReturn("sellOrder789");

        engine.manualExit(10L);

        verify(broker).cancelGttOrder("GTT456");
        verify(broker).placeMarketSellOrder(eq("RELIANCE"), anyInt(), any(BigDecimal.class), anyString());
        verify(db).recordManualExitOrder(10L, "sellOrder789");
        verify(db).closePosition(10L, PositionStatus.CLOSED_MANUAL, null, null);
        verify(events).publishEvent(any(com.trading.portfolio.events.PositionClosedEvent.class));
    }

    @Test
    @DisplayName("manualExit propagates exception and leaves DB position ACTIVE when sell order fails")
    void manualExit_sellOrderFails_propagatesExceptionPositionStaysActive() {
        Signal signal = buildSignal(1L, "RELIANCE", 2400, 2300, 2600);
        Position pos = buildActivePosition(10L, user, "RELIANCE", signal, "GTT456", BigDecimal.valueOf(2410));

        when(db.getActivePositions()).thenReturn(List.of(pos));
        when(db.getUserConfigByUserId(1L)).thenReturn(Optional.of(userConfig));
        when(brokerAdapterFactory.forUser(userConfig)).thenReturn(broker);
        when(broker.getQuotes(any())).thenReturn(Map.of("RELIANCE", BigDecimal.valueOf(2410)));
        when(broker.placeMarketSellOrder(eq("RELIANCE"), anyInt(), any(BigDecimal.class), anyString()))
                .thenThrow(new BrokerOrderException("Insufficient holdings"));

        // Broker failure must propagate — DB position must NOT be closed
        assertThatThrownBy(() -> engine.manualExit(10L))
                .isInstanceOf(BrokerOrderException.class)
                .hasMessageContaining("Insufficient holdings");

        verify(db, never()).closePosition(any(), any(), any(), any());
        verify(db, never()).recordManualExitOrder(any(), any());
        verify(events, never()).publishEvent(any(com.trading.portfolio.events.PositionClosedEvent.class));
    }

    @Test
    @DisplayName("manualExit throws when no live price is available for a protected exit order")
    void manualExit_noLtpAvailable_throws() {
        Signal signal = buildSignal(1L, "RELIANCE", 2400, 2300, 2600);
        Position pos = buildActivePosition(10L, user, "RELIANCE", signal, "GTT456", BigDecimal.valueOf(2410));

        when(db.getActivePositions()).thenReturn(List.of(pos));
        when(db.getUserConfigByUserId(1L)).thenReturn(Optional.of(userConfig));
        when(brokerAdapterFactory.forUser(userConfig)).thenReturn(broker);
        when(broker.getQuotes(any())).thenReturn(Map.of());
        when(livePriceService.getLivePrices(eq(userConfig), eq(Set.of("RELIANCE")))).thenReturn(Map.of());

        assertThatThrownBy(() -> engine.manualExit(10L))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("RELIANCE");

        verify(broker, never()).placeMarketSellOrder(anyString(), anyInt(), any(BigDecimal.class), anyString());
        verify(db, never()).closePosition(any(), any(), any(), any());
    }

    @Test
    @DisplayName("manualExit throws when position not found")
    void manualExit_positionNotFound_throws() {
        when(db.getActivePositions()).thenReturn(List.of());

        assertThatThrownBy(() -> engine.manualExit(99L))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("99");
    }

    // ── recordManualExit ─────────────────────────────────────────────────────

    @Test
    @DisplayName("recordManualExit cancels GTT, records the sale, closes position with computed pnl — no broker sell call")
    void recordManualExit_activePosition_closesWithoutBrokerCall() {
        Signal signal = buildSignal(1L, "RELIANCE", 2400, 2300, 2600);
        Position pos = buildActivePosition(10L, user, "RELIANCE", signal, "GTT456", BigDecimal.valueOf(2400));
        pos.setQuantity(4);

        when(db.getPositionById(10L)).thenReturn(Optional.of(pos));
        when(db.getUserConfigByUserId(1L)).thenReturn(Optional.of(userConfig));
        when(brokerAdapterFactory.forUser(userConfig)).thenReturn(broker);

        engine.recordManualExit(10L, BigDecimal.valueOf(2450));

        verify(broker).cancelGttOrder("GTT456");
        verify(broker, never()).placeMarketSellOrder(anyString(), anyInt(), any(BigDecimal.class), anyString());
        verify(db).recordRemoveOrder(10L, userConfig, null, 4, BigDecimal.valueOf(2450), OrderKind.MANUAL);
        verify(db).closePosition(10L, PositionStatus.CLOSED_MANUAL, BigDecimal.valueOf(200), BigDecimal.valueOf(2450));
        verify(events).publishEvent(any(com.trading.portfolio.events.PositionClosedEvent.class));
    }

    @Test
    @DisplayName("recordManualExit tolerates a GTT cancel failure (already gone/triggered)")
    void recordManualExit_gttCancelFails_stillCloses() {
        Signal signal = buildSignal(1L, "RELIANCE", 2400, 2300, 2600);
        Position pos = buildActivePosition(10L, user, "RELIANCE", signal, "GTT456", BigDecimal.valueOf(2400));

        when(db.getPositionById(10L)).thenReturn(Optional.of(pos));
        when(db.getUserConfigByUserId(1L)).thenReturn(Optional.of(userConfig));
        when(brokerAdapterFactory.forUser(userConfig)).thenReturn(broker);
        doThrow(new RuntimeException("already triggered")).when(broker).cancelGttOrder("GTT456");

        engine.recordManualExit(10L, BigDecimal.valueOf(2450));

        verify(db).closePosition(eq(10L), eq(PositionStatus.CLOSED_MANUAL), any(BigDecimal.class), any());
    }

    @Test
    @DisplayName("recordManualExit throws when position is not ACTIVE")
    void recordManualExit_positionNotActive_throws() {
        when(db.getPositionById(10L)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> engine.recordManualExit(10L, BigDecimal.valueOf(2450)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("10");

        verify(db, never()).closePosition(any(), any(), any(), any());
    }

    // ── addQuantity / removeQuantity ────────────────────────────────────────

    @Test
    @DisplayName("addQuantity places a live market buy, confirms the actual fill, weighted-averages the entry price, and recalculates the target GTT")
    void addQuantity_liveOrder_weightedAveragesAndRecalculatesGtt() {
        Signal signal = buildSignal(1L, "RELIANCE", 2400, 2300, 2600); // target=2600
        Position pos = buildActivePosition(10L, user, "RELIANCE", signal, "GTT1", BigDecimal.valueOf(100));
        pos.setQuantity(4);
        pos.setGttQuantity(2);

        when(db.getPositionById(10L)).thenReturn(Optional.of(pos));
        when(db.getUserConfigByUserId(1L)).thenReturn(Optional.of(userConfig));
        when(brokerAdapterFactory.forUser(userConfig)).thenReturn(broker);
        when(broker.placeMarketBuyOrder("RELIANCE", 2, "pos_10_add")).thenReturn("ORDBUY1");
        when(broker.getOrderDetail("ORDBUY1"))
                .thenReturn(new BrokerOrderDetail(BrokerOrderStatus.COMPLETE, 2, BigDecimal.valueOf(120)));
        when(broker.placeGttTargetOrder(eq("RELIANCE"), eq(3), any(BigDecimal.class), eq("pos_10"))).thenReturn("GTT2");

        engine.addQuantity(10L, 2);

        verify(broker).placeMarketBuyOrder("RELIANCE", 2, "pos_10_add");
        verify(db).recordAddOrder(10L, userConfig, "ORDBUY1", 2, BigDecimal.valueOf(120), OrderKind.MARKET);
        verify(broker).cancelGttOrder("GTT1");
        // newQty = 4+2=6, bookQty = 50% of 6 = 3; newAvgPrice = (4*100 + 2*120)/6 = 106.6667
        verify(broker).placeGttTargetOrder(eq("RELIANCE"), eq(3), any(BigDecimal.class), eq("pos_10"));
        verify(db).adjustPositionQuantity(eq(10L), eq(4), eq(6), eq(BigDecimal.valueOf(106.6667)), eq("GTT2"), eq(3));
    }

    @Test
    @DisplayName("addQuantity throws and places no order when trading is paused")
    void addQuantity_tradingPaused_throwsAndPlacesNoOrder() {
        userConfig.setTradingPaused(true);
        Signal signal = buildSignal(1L, "RELIANCE", 2400, 2300, 2600);
        Position pos = buildActivePosition(10L, user, "RELIANCE", signal, "GTT1", BigDecimal.valueOf(100));

        when(db.getPositionById(10L)).thenReturn(Optional.of(pos));
        when(db.getUserConfigByUserId(1L)).thenReturn(Optional.of(userConfig));

        assertThatThrownBy(() -> engine.addQuantity(10L, 2))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("paused");

        verify(broker, never()).placeMarketBuyOrder(anyString(), anyInt(), anyString());
    }

    @Test
    @DisplayName("addQuantity throws and makes no DB changes when the broker rejects the order")
    void addQuantity_orderRejected_throwsAndMakesNoChanges() {
        Signal signal = buildSignal(1L, "RELIANCE", 2400, 2300, 2600);
        Position pos = buildActivePosition(10L, user, "RELIANCE", signal, "GTT1", BigDecimal.valueOf(100));

        when(db.getPositionById(10L)).thenReturn(Optional.of(pos));
        when(db.getUserConfigByUserId(1L)).thenReturn(Optional.of(userConfig));
        when(brokerAdapterFactory.forUser(userConfig)).thenReturn(broker);
        when(broker.placeMarketBuyOrder("RELIANCE", 2, "pos_10_add")).thenReturn("ORDBUY1");
        when(broker.getOrderDetail("ORDBUY1"))
                .thenReturn(new BrokerOrderDetail(BrokerOrderStatus.REJECTED, 0, BigDecimal.ZERO));

        assertThatThrownBy(() -> engine.addQuantity(10L, 2))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("not filled");

        verify(db, never()).recordAddOrder(any(), any(), any(), anyInt(), any(), any());
        verify(db, never()).adjustPositionQuantity(any(), anyInt(), anyInt(), any(), any(), any());
    }

    @Test
    @DisplayName("addQuantity throws after polling when the order never confirms as filled")
    void addQuantity_orderNeverConfirmsFilled_throwsAfterPolling() {
        Signal signal = buildSignal(1L, "RELIANCE", 2400, 2300, 2600);
        Position pos = buildActivePosition(10L, user, "RELIANCE", signal, "GTT1", BigDecimal.valueOf(100));

        when(db.getPositionById(10L)).thenReturn(Optional.of(pos));
        when(db.getUserConfigByUserId(1L)).thenReturn(Optional.of(userConfig));
        when(brokerAdapterFactory.forUser(userConfig)).thenReturn(broker);
        when(broker.placeMarketBuyOrder("RELIANCE", 2, "pos_10_add")).thenReturn("ORDBUY1");
        when(broker.getOrderDetail("ORDBUY1"))
                .thenReturn(new BrokerOrderDetail(BrokerOrderStatus.PENDING, 0, BigDecimal.ZERO));

        assertThatThrownBy(() -> engine.addQuantity(10L, 2))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("has not confirmed");

        verify(broker, times(3)).getOrderDetail("ORDBUY1"); // exhausts the poll budget
        verify(db, never()).adjustPositionQuantity(any(), anyInt(), anyInt(), any(), any(), any());
    }

    @Test
    @DisplayName("recordAddQuantity records a manual fill without placing a broker order, still recalculates GTT")
    void recordAddQuantity_manual_noBrokerBuyCall_stillRecalculatesGtt() {
        Signal signal = buildSignal(1L, "RELIANCE", 2400, 2300, 2600);
        Position pos = buildActivePosition(10L, user, "RELIANCE", signal, "GTT1", BigDecimal.valueOf(100));
        pos.setQuantity(4);
        pos.setGttQuantity(2);

        when(db.getPositionById(10L)).thenReturn(Optional.of(pos));
        when(db.getUserConfigByUserId(1L)).thenReturn(Optional.of(userConfig));
        when(brokerAdapterFactory.forUser(userConfig)).thenReturn(broker);
        when(broker.placeGttTargetOrder(eq("RELIANCE"), eq(3), any(BigDecimal.class), eq("pos_10"))).thenReturn("GTT2");

        engine.recordAddQuantity(10L, 2, BigDecimal.valueOf(120));

        verify(broker, never()).placeMarketBuyOrder(anyString(), anyInt(), anyString());
        verify(broker, never()).getOrderDetail(anyString());
        verify(db).recordAddOrder(10L, userConfig, null, 2, BigDecimal.valueOf(120), OrderKind.MANUAL);
        verify(db).adjustPositionQuantity(eq(10L), eq(4), eq(6), eq(BigDecimal.valueOf(106.6667)), eq("GTT2"), eq(3));
    }

    @Test
    @DisplayName("removeQuantity places a live market sell, confirms the actual fill, keeps avgEntryPrice, and recalculates the target GTT")
    void removeQuantity_liveOrder_keepsAvgPriceAndRecalculatesGtt() {
        Signal signal = buildSignal(1L, "RELIANCE", 2400, 2300, 2600);
        Position pos = buildActivePosition(10L, user, "RELIANCE", signal, "GTT1", BigDecimal.valueOf(100));
        pos.setQuantity(4);
        pos.setGttQuantity(2);

        when(db.getPositionById(10L)).thenReturn(Optional.of(pos));
        when(db.getUserConfigByUserId(1L)).thenReturn(Optional.of(userConfig));
        when(brokerAdapterFactory.forUser(userConfig)).thenReturn(broker);
        when(broker.placeMarketSellOrder("RELIANCE", 1, "pos_10_remove")).thenReturn("ORDSELL1");
        when(broker.getOrderDetail("ORDSELL1"))
                .thenReturn(new BrokerOrderDetail(BrokerOrderStatus.COMPLETE, 1, BigDecimal.valueOf(2605)));
        when(broker.placeGttTargetOrder(eq("RELIANCE"), eq(2), any(BigDecimal.class), eq("pos_10"))).thenReturn("GTT2");

        engine.removeQuantity(10L, 1);

        verify(broker).placeMarketSellOrder("RELIANCE", 1, "pos_10_remove");
        verify(db).recordRemoveOrder(10L, userConfig, "ORDSELL1", 1, BigDecimal.valueOf(2605), OrderKind.MARKET);
        verify(broker).cancelGttOrder("GTT1");
        // newQty = 4-1=3, bookQty = round(50% of 3) = 2 (HALF_UP)
        verify(db).adjustPositionQuantity(10L, 4, 3, BigDecimal.valueOf(100), "GTT2", 2);
    }

    @Test
    @DisplayName("removeQuantity rejects removing the entire remaining quantity")
    void removeQuantity_entireQuantity_rejected() {
        Signal signal = buildSignal(1L, "RELIANCE", 2400, 2300, 2600);
        Position pos = buildActivePosition(10L, user, "RELIANCE", signal, "GTT1", BigDecimal.valueOf(100));
        pos.setQuantity(4);

        when(db.getPositionById(10L)).thenReturn(Optional.of(pos));

        assertThatThrownBy(() -> engine.removeQuantity(10L, 4))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Close");

        verify(broker, never()).placeMarketSellOrder(anyString(), anyInt(), anyString());
    }

    @Test
    @DisplayName("removeQuantity throws and makes no DB changes when the broker rejects the order")
    void removeQuantity_orderRejected_throwsAndMakesNoChanges() {
        Signal signal = buildSignal(1L, "RELIANCE", 2400, 2300, 2600);
        Position pos = buildActivePosition(10L, user, "RELIANCE", signal, "GTT1", BigDecimal.valueOf(100));
        pos.setQuantity(4);

        when(db.getPositionById(10L)).thenReturn(Optional.of(pos));
        when(db.getUserConfigByUserId(1L)).thenReturn(Optional.of(userConfig));
        when(brokerAdapterFactory.forUser(userConfig)).thenReturn(broker);
        when(broker.placeMarketSellOrder("RELIANCE", 1, "pos_10_remove")).thenReturn("ORDSELL1");
        when(broker.getOrderDetail("ORDSELL1"))
                .thenReturn(new BrokerOrderDetail(BrokerOrderStatus.REJECTED, 0, BigDecimal.ZERO));

        assertThatThrownBy(() -> engine.removeQuantity(10L, 1))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("not filled");

        verify(db, never()).recordRemoveOrder(any(), any(), any(), anyInt(), any(), any());
        verify(db, never()).adjustPositionQuantity(any(), anyInt(), anyInt(), any(), any(), any());
    }

    @Test
    @DisplayName("removeQuantity leaves the position without a GTT when there wasn't one to begin with")
    void removeQuantity_noExistingGtt_leavesGttNull() {
        Signal signal = buildSignal(1L, "RELIANCE", 2400, 2300, 2600);
        Position pos = buildActivePosition(10L, user, "RELIANCE", signal, null, BigDecimal.valueOf(100));
        pos.setQuantity(4);

        when(db.getPositionById(10L)).thenReturn(Optional.of(pos));
        when(db.getUserConfigByUserId(1L)).thenReturn(Optional.of(userConfig));
        when(brokerAdapterFactory.forUser(userConfig)).thenReturn(broker);
        when(broker.placeMarketSellOrder("RELIANCE", 1, "pos_10_remove")).thenReturn("ORDSELL1");
        when(broker.getOrderDetail("ORDSELL1"))
                .thenReturn(new BrokerOrderDetail(BrokerOrderStatus.COMPLETE, 1, BigDecimal.valueOf(2605)));

        engine.removeQuantity(10L, 1);

        verify(broker, never()).cancelGttOrder(anyString());
        verify(broker, never()).placeGttTargetOrder(anyString(), anyInt(), any(), anyString());
        verify(db).adjustPositionQuantity(10L, 4, 3, BigDecimal.valueOf(100), null, null);
    }

    @Test
    @DisplayName("removeQuantity leaves the position without a GTT when re-placement fails")
    void removeQuantity_gttReplacementFails_leavesPositionWithoutGtt() {
        Signal signal = buildSignal(1L, "RELIANCE", 2400, 2300, 2600);
        Position pos = buildActivePosition(10L, user, "RELIANCE", signal, "GTT1", BigDecimal.valueOf(100));
        pos.setQuantity(4);
        pos.setGttQuantity(2);

        when(db.getPositionById(10L)).thenReturn(Optional.of(pos));
        when(db.getUserConfigByUserId(1L)).thenReturn(Optional.of(userConfig));
        when(brokerAdapterFactory.forUser(userConfig)).thenReturn(broker);
        when(broker.placeMarketSellOrder("RELIANCE", 1, "pos_10_remove")).thenReturn("ORDSELL1");
        when(broker.getOrderDetail("ORDSELL1"))
                .thenReturn(new BrokerOrderDetail(BrokerOrderStatus.COMPLETE, 1, BigDecimal.valueOf(2605)));
        when(broker.placeGttTargetOrder(anyString(), anyInt(), any(), anyString()))
                .thenThrow(new BrokerTokenException("Insufficient permission for that call."));

        engine.removeQuantity(10L, 1);

        verify(db).adjustPositionQuantity(10L, 4, 3, BigDecimal.valueOf(100), null, null);
    }

    @Test
    @DisplayName("removeQuantity does not place a replacement GTT when cancelling the old one fails, to avoid a duplicate trigger")
    void removeQuantity_gttCancelFails_doesNotPlaceReplacementGtt() {
        Signal signal = buildSignal(1L, "RELIANCE", 2400, 2300, 2600);
        Position pos = buildActivePosition(10L, user, "RELIANCE", signal, "GTT1", BigDecimal.valueOf(100));
        pos.setQuantity(4);
        pos.setGttQuantity(2);

        when(db.getPositionById(10L)).thenReturn(Optional.of(pos));
        when(db.getUserConfigByUserId(1L)).thenReturn(Optional.of(userConfig));
        when(brokerAdapterFactory.forUser(userConfig)).thenReturn(broker);
        when(broker.placeMarketSellOrder("RELIANCE", 1, "pos_10_remove")).thenReturn("ORDSELL1");
        when(broker.getOrderDetail("ORDSELL1"))
                .thenReturn(new BrokerOrderDetail(BrokerOrderStatus.COMPLETE, 1, BigDecimal.valueOf(2605)));
        doThrow(new RuntimeException("network blip")).when(broker).cancelGttOrder("GTT1");

        engine.removeQuantity(10L, 1);

        // Cancellation failed — the old GTT (sized for the OLD qty=4) may still be live on Zerodha,
        // so no replacement is placed: two live GTTs on the same symbol/target could both trigger.
        verify(broker, never()).placeGttTargetOrder(anyString(), anyInt(), any(), anyString());
        verify(db).adjustPositionQuantity(10L, 4, 3, BigDecimal.valueOf(100), "GTT1", 2);
    }

    @Test
    @DisplayName("recordRemoveQuantity records a manual sale without placing a broker order")
    void recordRemoveQuantity_manual_noBrokerSellCall() {
        Signal signal = buildSignal(1L, "RELIANCE", 2400, 2300, 2600);
        Position pos = buildActivePosition(10L, user, "RELIANCE", signal, null, BigDecimal.valueOf(100));
        pos.setQuantity(4);

        when(db.getPositionById(10L)).thenReturn(Optional.of(pos));
        when(db.getUserConfigByUserId(1L)).thenReturn(Optional.of(userConfig));
        when(brokerAdapterFactory.forUser(userConfig)).thenReturn(broker);

        engine.recordRemoveQuantity(10L, 1, BigDecimal.valueOf(2610));

        verify(broker, never()).placeMarketSellOrder(anyString(), anyInt(), anyString());
        verify(broker, never()).getOrderDetail(anyString());
        verify(db).recordRemoveOrder(10L, userConfig, null, 1, BigDecimal.valueOf(2610), OrderKind.MANUAL);
        verify(db).adjustPositionQuantity(10L, 4, 3, BigDecimal.valueOf(100), null, null);
    }

    @Test
    @DisplayName("addQuantity throws when position is not ACTIVE")
    void addQuantity_positionNotActive_throws() {
        when(db.getPositionById(10L)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> engine.addQuantity(10L, 2))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("10");
    }

    // ── confirmManualFill ────────────────────────────────────────────────────

    @Test
    @DisplayName("confirmManualFill activates position with admin-supplied qty/price, places GTT")
    void confirmManualFill_activatesPositionWithSuppliedFillData() {
        Signal signal = buildSignal(1L, "RELIANCE", 2400, 2300, 2600);
        Position pos = buildPosition(10L, user, "RELIANCE", "ORD123");
        pos.setSignal(signal);

        when(db.getPendingEntryPositions()).thenReturn(List.of(pos));
        when(db.getUserConfigByUserId(1L)).thenReturn(Optional.of(userConfig));
        when(brokerAdapterFactory.forUser(userConfig)).thenReturn(broker);
        when(broker.placeGttTargetOrder(anyString(), anyInt(), any(), anyString())).thenReturn("GTT456");

        engine.confirmManualFill(10L, 4, BigDecimal.valueOf(410.50));

        verify(broker, never()).getOrderDetail(anyString()); // never asks Zerodha — caller already verified
        verify(db).activatePosition(10L, 4, BigDecimal.valueOf(410.50), "GTT456", 2);
        verify(events).publishEvent(any(com.trading.portfolio.events.OrderFilledEvent.class));
    }

    @Test
    @DisplayName("confirmManualFill still activates position when GTT placement fails with a token/permission error")
    void confirmManualFill_gttPlacementFailsWithBrokerTokenException_stillActivatesPosition() {
        Signal signal = buildSignal(1L, "RELIANCE", 2400, 2300, 2600);
        Position pos = buildPosition(10L, user, "RELIANCE", "ORD123");
        pos.setSignal(signal);

        when(db.getPendingEntryPositions()).thenReturn(List.of(pos));
        when(db.getUserConfigByUserId(1L)).thenReturn(Optional.of(userConfig));
        when(brokerAdapterFactory.forUser(userConfig)).thenReturn(broker);
        when(broker.placeGttTargetOrder(anyString(), anyInt(), any(), anyString()))
                .thenThrow(new BrokerTokenException("Insufficient permission for that call."));

        engine.confirmManualFill(10L, 4, BigDecimal.valueOf(410.50));

        verify(db).activatePosition(10L, 4, BigDecimal.valueOf(410.50), null, 2);
        verify(events).publishEvent(any(com.trading.portfolio.events.OrderFilledEvent.class));
    }

    @Test
    @DisplayName("confirmManualFill throws when position is not PENDING_ENTRY")
    void confirmManualFill_positionNotPending_throws() {
        when(db.getPendingEntryPositions()).thenReturn(List.of());

        assertThatThrownBy(() -> engine.confirmManualFill(99L, 4, BigDecimal.valueOf(410.50)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("99");
    }

    // ── checkClosingBasisStopLoss ─────────────────────────────────────────────

    @Test
    @DisplayName("checkClosingBasisStopLoss triggers market sell when LTP is below stop-loss")
    void checkClosingBasisStopLoss_ltpBelowSl_placesMarketSell() {
        Signal signal = buildSignal(1L, "RELIANCE", 2400, 2300, 2600);
        Position pos = buildActivePosition(10L, user, "RELIANCE", signal, "GTT456", BigDecimal.valueOf(2410));

        when(db.getActivePositionsByBasis(StopLossBasis.DAILY)).thenReturn(List.of(pos));
        when(db.getUserConfigByUserId(1L)).thenReturn(Optional.of(userConfig));
        when(brokerAdapterFactory.forUser(userConfig)).thenReturn(broker);
        when(broker.getQuotes(any())).thenReturn(Map.of("RELIANCE", BigDecimal.valueOf(2250))); // below SL 2300
        when(broker.placeMarketSellOrder(eq("RELIANCE"), anyInt(), any(BigDecimal.class), anyString())).thenReturn("SELL999");

        engine.checkClosingBasisStopLoss(StopLossBasis.DAILY);

        verify(broker).cancelGttOrder("GTT456");
        verify(broker).placeMarketSellOrder(eq("RELIANCE"), eq(4), eq(BigDecimal.valueOf(2250)), anyString());
        verify(db).recordManualExitOrder(10L, "SELL999");
        verify(db).closePosition(eq(10L), eq(PositionStatus.CLOSED_SL), any(), any());
        verify(events).publishEvent(any(com.trading.portfolio.events.PositionClosedEvent.class));
    }

    @Test
    @DisplayName("checkClosingBasisStopLoss does not sell when LTP is above stop-loss")
    void checkClosingBasisStopLoss_ltpAboveSl_doesNothing() {
        Signal signal = buildSignal(1L, "RELIANCE", 2400, 2300, 2600);
        Position pos = buildActivePosition(10L, user, "RELIANCE", signal, "GTT456", BigDecimal.valueOf(2410));

        when(db.getActivePositionsByBasis(StopLossBasis.DAILY)).thenReturn(List.of(pos));
        when(db.getUserConfigByUserId(1L)).thenReturn(Optional.of(userConfig));
        when(brokerAdapterFactory.forUser(userConfig)).thenReturn(broker);
        when(broker.getQuotes(any())).thenReturn(Map.of("RELIANCE", BigDecimal.valueOf(2350))); // above SL 2300

        engine.checkClosingBasisStopLoss(StopLossBasis.DAILY);

        verify(broker, never()).placeMarketSellOrder(anyString(), anyInt(), any(BigDecimal.class), anyString());
        verify(db, never()).closePosition(any(), any(), any(), any());
    }

    @Test
    @DisplayName("checkClosingBasisStopLoss skips user when token expired")
    void checkClosingBasisStopLoss_tokenExpired_skipsUser() {
        Signal signal = buildSignal(1L, "RELIANCE", 2400, 2300, 2600);
        Position pos = buildActivePosition(10L, user, "RELIANCE", signal, "GTT456", BigDecimal.valueOf(2410));

        when(db.getActivePositionsByBasis(StopLossBasis.HOURLY)).thenReturn(List.of(pos));
        when(db.getUserConfigByUserId(1L)).thenReturn(Optional.of(userConfig));
        when(brokerAdapterFactory.forUser(userConfig)).thenThrow(new BrokerTokenException("expired"));

        engine.checkClosingBasisStopLoss(StopLossBasis.HOURLY);

        verify(db, never()).closePosition(any(), any(), any(), any());
    }

    @Test
    @DisplayName("checkClosingBasisStopLoss returns early when no active positions")
    void checkClosingBasisStopLoss_noPositions_returnsEarly() {
        when(db.getActivePositionsByBasis(StopLossBasis.WEEKLY)).thenReturn(List.of());

        engine.checkClosingBasisStopLoss(StopLossBasis.WEEKLY);

        verify(db, never()).getUserConfigByUserId(anyLong());
    }

    @Test
    @DisplayName("checkClosingBasisStopLoss uses breakeven SL when set, ignoring signal SL")
    void checkClosingBasisStopLoss_breakevenSlSet_usesBreakevenNotSignalSl() {
        // Signal SL = 2300, breakeven SL = 2410 (avg entry). LTP = 2380: above signal SL but below breakeven.
        Signal signal = buildSignal(1L, "RELIANCE", 2400, 2300, 2600);
        Position pos = buildActivePosition(10L, user, "RELIANCE", signal, null, BigDecimal.valueOf(2410));
        pos.setBreakevenSl(BigDecimal.valueOf(2410)); // breakeven SL set after partial exit

        when(db.getActivePositionsByBasis(StopLossBasis.DAILY)).thenReturn(List.of(pos));
        when(db.getUserConfigByUserId(1L)).thenReturn(Optional.of(userConfig));
        when(brokerAdapterFactory.forUser(userConfig)).thenReturn(broker);
        when(broker.getQuotes(any())).thenReturn(Map.of("RELIANCE", BigDecimal.valueOf(2380))); // 2380 < breakeven 2410
        when(broker.placeMarketSellOrder(eq("RELIANCE"), anyInt(), any(BigDecimal.class), anyString())).thenReturn("SELL_BREAKEVEN");

        engine.checkClosingBasisStopLoss(StopLossBasis.DAILY);

        // Should sell because LTP < breakevenSl, even though LTP > signal.stopLoss
        verify(broker).placeMarketSellOrder(eq("RELIANCE"), eq(4), eq(BigDecimal.valueOf(2380)), anyString());
        verify(db).closePosition(eq(10L), eq(PositionStatus.CLOSED_SL), any(), any());
    }

    @Test
    @DisplayName("checkClosingBasisStopLoss falls back to LivePriceService when quotes fetch is permission-denied")
    void checkClosingBasisStopLoss_quotesPermissionDenied_fallsBackToLivePrices() {
        Signal signal = buildSignal(1L, "RELIANCE", 2400, 2300, 2600);
        Position pos = buildActivePosition(10L, user, "RELIANCE", signal, "GTT456", BigDecimal.valueOf(2410));

        when(db.getActivePositionsByBasis(StopLossBasis.DAILY)).thenReturn(List.of(pos));
        when(db.getUserConfigByUserId(1L)).thenReturn(Optional.of(userConfig));
        when(brokerAdapterFactory.forUser(userConfig)).thenReturn(broker);
        when(broker.getQuotes(any())).thenThrow(new BrokerTokenException("Insufficient permission for that call."));
        when(livePriceService.getLivePrices(eq(userConfig), eq(Set.of("RELIANCE"))))
                .thenReturn(Map.of("RELIANCE", BigDecimal.valueOf(2250))); // below SL 2300
        when(broker.placeMarketSellOrder(eq("RELIANCE"), anyInt(), any(BigDecimal.class), anyString())).thenReturn("SELL999");

        engine.checkClosingBasisStopLoss(StopLossBasis.DAILY);

        verify(broker).placeMarketSellOrder(eq("RELIANCE"), eq(4), eq(BigDecimal.valueOf(2250)), anyString());
        verify(db).closePosition(eq(10L), eq(PositionStatus.CLOSED_SL), any(), any());
    }

    @Test
    @DisplayName("checkClosingBasisStopLoss skips SL check only when both quotes and LivePriceService have no price")
    void checkClosingBasisStopLoss_noPriceFromEitherSource_skipsSlCheckOnly() {
        Signal signal = buildSignal(1L, "RELIANCE", 2400, 2300, 2600);
        Position pos = buildActivePosition(10L, user, "RELIANCE", signal, "GTT456", BigDecimal.valueOf(2410));

        when(db.getActivePositionsByBasis(StopLossBasis.DAILY)).thenReturn(List.of(pos));
        when(db.getUserConfigByUserId(1L)).thenReturn(Optional.of(userConfig));
        when(brokerAdapterFactory.forUser(userConfig)).thenReturn(broker);
        when(broker.getQuotes(any())).thenThrow(new BrokerTokenException("Insufficient permission for that call."));
        when(livePriceService.getLivePrices(eq(userConfig), eq(Set.of("RELIANCE")))).thenReturn(Map.of());

        engine.checkClosingBasisStopLoss(StopLossBasis.DAILY);

        verify(broker, never()).placeMarketSellOrder(anyString(), anyInt(), any(BigDecimal.class), anyString());
        verify(db, never()).closePosition(any(), any(), any(), any());
    }

    // ── previewOrderForSignal ─────────────────────────────────────────────────

    @Test
    @DisplayName("previewOrder throws when signal not found")
    void previewOrder_signalNotFound_throws() {
        when(db.getSignalById(99L)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> engine.previewOrderForSignal(userConfig, 99L))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("99");
    }

    @Test
    @DisplayName("previewOrder blocks when signal is not ACTIVE")
    void previewOrder_signalNotActive_blocksWithReason() {
        Signal signal = buildSignal(1L, "RELIANCE", 2400, 2300, 2600);
        signal.setStatus(SignalStatus.CANCELLED);
        when(db.getSignalById(1L)).thenReturn(Optional.of(signal));

        OrderPreviewResponse preview = engine.previewOrderForSignal(userConfig, 1L);

        assertThat(preview.canPlace()).isFalse();
        assertThat(preview.reason()).containsIgnoringCase("active");
    }

    @Test
    @DisplayName("previewOrder blocks when trading is paused")
    void previewOrder_tradingPaused_blocksWithReason() {
        Signal signal = buildSignal(1L, "RELIANCE", 2400, 2300, 2600);
        when(db.getSignalById(1L)).thenReturn(Optional.of(signal));
        UserConfig paused = UserConfig.builder()
                .user(user).maxPositions(5)
                .positionSizingMethod(PositionSizingMethod.FIXED)
                .positionSizingValue(BigDecimal.valueOf(10_000))
                .orderExpiryDays(5)
                .tradingPaused(true)
                .build();

        OrderPreviewResponse preview = engine.previewOrderForSignal(paused, 1L);

        assertThat(preview.canPlace()).isFalse();
        assertThat(preview.reason()).containsIgnoringCase("paused");
    }

    @Test
    @DisplayName("previewOrder blocks when user already has a position for this signal")
    void previewOrder_duplicatePosition_blocksWithReason() {
        Signal signal = buildSignal(1L, "RELIANCE", 2400, 2300, 2600);
        when(db.getSignalById(1L)).thenReturn(Optional.of(signal));
        when(db.hasActivePosition(1L, 1L)).thenReturn(true);

        OrderPreviewResponse preview = engine.previewOrderForSignal(userConfig, 1L);

        assertThat(preview.canPlace()).isFalse();
        assertThat(preview.reason()).containsIgnoringCase("already");
    }

    @Test
    @DisplayName("previewOrder blocks when symbol is already held")
    void previewOrder_symbolAlreadyHeld_blocksWithReason() {
        Signal signal = buildSignal(1L, "RELIANCE", 2400, 2300, 2600);
        when(db.getSignalById(1L)).thenReturn(Optional.of(signal));
        when(db.hasActivePosition(1L, 1L)).thenReturn(false);
        when(db.getOccupiedSymbols(1L)).thenReturn(Set.of("RELIANCE"));

        OrderPreviewResponse preview = engine.previewOrderForSignal(userConfig, 1L);

        assertThat(preview.canPlace()).isFalse();
        assertThat(preview.reason()).containsIgnoringCase("RELIANCE");
    }

    @Test
    @DisplayName("previewOrder blocks when no free position slots remain")
    void previewOrder_noFreeSlots_blocksWithReason() {
        Signal signal = buildSignal(1L, "RELIANCE", 2400, 2300, 2600);
        when(db.getSignalById(1L)).thenReturn(Optional.of(signal));
        when(db.hasActivePosition(1L, 1L)).thenReturn(false);
        when(db.getOccupiedSymbols(1L)).thenReturn(Set.of());
        when(db.countActivePositions(1L)).thenReturn(5L); // maxPositions = 5

        OrderPreviewResponse preview = engine.previewOrderForSignal(userConfig, 1L);

        assertThat(preview.canPlace()).isFalse();
        assertThat(preview.reason()).containsIgnoringCase("slot");
    }

    @Test
    @DisplayName("previewOrder blocks when Zerodha account not connected")
    void previewOrder_zerodhaNotConnected_blocksWithReason() {
        Signal signal = buildSignal(1L, "RELIANCE", 2400, 2300, 2600);
        when(db.getSignalById(1L)).thenReturn(Optional.of(signal));
        when(db.hasActivePosition(1L, 1L)).thenReturn(false);
        when(db.getOccupiedSymbols(1L)).thenReturn(Set.of());
        when(db.countActivePositions(1L)).thenReturn(0L);
        // zerodhaConnected defaults to false in userConfig

        OrderPreviewResponse preview = engine.previewOrderForSignal(userConfig, 1L);

        assertThat(preview.canPlace()).isFalse();
        assertThat(preview.reason()).containsIgnoringCase("connected");
    }

    @Test
    @DisplayName("previewOrder blocks when Zerodha session token is expired")
    void previewOrder_tokenExpired_blocksWithReason() {
        Signal signal = buildSignal(1L, "RELIANCE", 2400, 2300, 2600);
        UserConfig connected = connectedConfig();
        when(db.getSignalById(1L)).thenReturn(Optional.of(signal));
        when(db.hasActivePosition(1L, 1L)).thenReturn(false);
        when(db.getOccupiedSymbols(1L)).thenReturn(Set.of());
        when(db.countActivePositions(1L)).thenReturn(0L);
        when(brokerAdapterFactory.forUser(connected)).thenReturn(broker);
        when(broker.getAvailableMargin()).thenThrow(new BrokerTokenException("expired"));

        OrderPreviewResponse preview = engine.previewOrderForSignal(connected, 1L);

        assertThat(preview.canPlace()).isFalse();
        assertThat(preview.reason()).containsIgnoringCase("expired");
    }

    @Test
    @DisplayName("previewOrder blocks when margin fetch fails due to network error")
    void previewOrder_marginFetchNetworkError_blocksWithReason() {
        Signal signal = buildSignal(1L, "RELIANCE", 2400, 2300, 2600);
        UserConfig connected = connectedConfig();
        when(db.getSignalById(1L)).thenReturn(Optional.of(signal));
        when(db.hasActivePosition(1L, 1L)).thenReturn(false);
        when(db.getOccupiedSymbols(1L)).thenReturn(Set.of());
        when(db.countActivePositions(1L)).thenReturn(0L);
        when(brokerAdapterFactory.forUser(connected)).thenReturn(broker);
        when(broker.getAvailableMargin()).thenThrow(new BrokerNetworkException("timeout"));

        OrderPreviewResponse preview = engine.previewOrderForSignal(connected, 1L);

        assertThat(preview.canPlace()).isFalse();
        assertThat(preview.reason()).containsIgnoringCase("margin");
    }

    @Test
    @DisplayName("previewOrder blocks when margin is insufficient for even 1 share")
    void previewOrder_insufficientMargin_blocksWithReason() {
        Signal signal = buildSignal(1L, "RELIANCE", 2400, 2300, 2600);
        UserConfig connected = connectedConfig();
        when(db.getSignalById(1L)).thenReturn(Optional.of(signal));
        when(db.hasActivePosition(1L, 1L)).thenReturn(false);
        when(db.getOccupiedSymbols(1L)).thenReturn(Set.of());
        when(db.countActivePositions(1L)).thenReturn(0L);
        when(brokerAdapterFactory.forUser(connected)).thenReturn(broker);
        when(broker.getAvailableMargin()).thenReturn(BigDecimal.valueOf(100));
        when(broker.getQuotes(any())).thenReturn(Map.of("RELIANCE", BigDecimal.valueOf(2390)));
        when(sizingService.calculate(any(), any(), any(), any())).thenReturn(0);

        OrderPreviewResponse preview = engine.previewOrderForSignal(connected, 1L);

        assertThat(preview.canPlace()).isFalse();
        assertThat(preview.reason()).containsIgnoringCase("margin");
    }

    @Test
    @DisplayName("previewOrder sets warning when LTP is above entry price but keeps canPlace=true")
    void previewOrder_ltpAboveEntry_canPlaceTrueWithWarning() {
        // entry=168, sl=160, ltp=174 — the real-world bug-report scenario
        Signal signal = buildSignal(1L, "EXAMPLE", 168, 160, 185);
        UserConfig connected = connectedConfig();
        when(db.getSignalById(1L)).thenReturn(Optional.of(signal));
        when(db.hasActivePosition(1L, 1L)).thenReturn(false);
        when(db.getOccupiedSymbols(1L)).thenReturn(Set.of());
        when(db.countActivePositions(1L)).thenReturn(0L);
        when(brokerAdapterFactory.forUser(connected)).thenReturn(broker);
        when(broker.getAvailableMargin()).thenReturn(BigDecimal.valueOf(100_000));
        when(broker.getQuotes(any())).thenReturn(Map.of("EXAMPLE", BigDecimal.valueOf(174)));
        when(sizingService.calculate(any(), any(), any(), any())).thenReturn(5);

        OrderPreviewResponse preview = engine.previewOrderForSignal(connected, 1L);

        assertThat(preview.canPlace()).isTrue();
        assertThat(preview.reason()).isNull();
        assertThat(preview.warning()).isNotNull();
        assertThat(preview.warning()).contains("174");
        assertThat(preview.warning()).contains("168");
    }

    @Test
    @DisplayName("previewOrder sets no warning when LTP equals entry price (boundary)")
    void previewOrder_ltpExactlyAtEntry_canPlaceTrueNoWarning() {
        Signal signal = buildSignal(1L, "RELIANCE", 2400, 2300, 2600);
        UserConfig connected = connectedConfig();
        when(db.getSignalById(1L)).thenReturn(Optional.of(signal));
        when(db.hasActivePosition(1L, 1L)).thenReturn(false);
        when(db.getOccupiedSymbols(1L)).thenReturn(Set.of());
        when(db.countActivePositions(1L)).thenReturn(0L);
        when(brokerAdapterFactory.forUser(connected)).thenReturn(broker);
        when(broker.getAvailableMargin()).thenReturn(BigDecimal.valueOf(100_000));
        when(broker.getQuotes(any())).thenReturn(Map.of("RELIANCE", BigDecimal.valueOf(2400)));
        when(sizingService.calculate(any(), any(), any(), any())).thenReturn(4);

        OrderPreviewResponse preview = engine.previewOrderForSignal(connected, 1L);

        assertThat(preview.canPlace()).isTrue();
        assertThat(preview.warning()).isNull();
    }

    @Test
    @DisplayName("previewOrder sets no warning when LTP is below entry price")
    void previewOrder_ltpBelowEntry_canPlaceTrueNoWarning() {
        Signal signal = buildSignal(1L, "RELIANCE", 2400, 2300, 2600);
        UserConfig connected = connectedConfig();
        when(db.getSignalById(1L)).thenReturn(Optional.of(signal));
        when(db.hasActivePosition(1L, 1L)).thenReturn(false);
        when(db.getOccupiedSymbols(1L)).thenReturn(Set.of());
        when(db.countActivePositions(1L)).thenReturn(0L);
        when(brokerAdapterFactory.forUser(connected)).thenReturn(broker);
        when(broker.getAvailableMargin()).thenReturn(BigDecimal.valueOf(100_000));
        when(broker.getQuotes(any())).thenReturn(Map.of("RELIANCE", BigDecimal.valueOf(2350)));
        when(sizingService.calculate(any(), any(), any(), any())).thenReturn(4);

        OrderPreviewResponse preview = engine.previewOrderForSignal(connected, 1L);

        assertThat(preview.canPlace()).isTrue();
        assertThat(preview.warning()).isNull();
    }

    @Test
    @DisplayName("previewOrder skips warning gracefully when LTP fetch fails (network error)")
    void previewOrder_ltpFetchNetworkError_canPlaceTrueNoWarning() {
        Signal signal = buildSignal(1L, "RELIANCE", 2400, 2300, 2600);
        UserConfig connected = connectedConfig();
        when(db.getSignalById(1L)).thenReturn(Optional.of(signal));
        when(db.hasActivePosition(1L, 1L)).thenReturn(false);
        when(db.getOccupiedSymbols(1L)).thenReturn(Set.of());
        when(db.countActivePositions(1L)).thenReturn(0L);
        when(brokerAdapterFactory.forUser(connected)).thenReturn(broker);
        when(broker.getAvailableMargin()).thenReturn(BigDecimal.valueOf(100_000));
        when(broker.getQuotes(any())).thenThrow(new BrokerNetworkException("timeout"));
        when(sizingService.calculate(any(), any(), any(), any())).thenReturn(4);

        OrderPreviewResponse preview = engine.previewOrderForSignal(connected, 1L);

        // Network failure on LTP fetch must not block the preview
        assertThat(preview.canPlace()).isTrue();
        assertThat(preview.warning()).isNull();
    }

    @Test
    @DisplayName("previewOrder skips warning gracefully when LTP fetch is denied by broker (permission error)")
    void previewOrder_ltpFetchPermissionDenied_canPlaceTrueNoWarning() {
        Signal signal = buildSignal(1L, "RELIANCE", 2400, 2300, 2600);
        UserConfig connected = connectedConfig();
        when(db.getSignalById(1L)).thenReturn(Optional.of(signal));
        when(db.hasActivePosition(1L, 1L)).thenReturn(false);
        when(db.getOccupiedSymbols(1L)).thenReturn(Set.of());
        when(db.countActivePositions(1L)).thenReturn(0L);
        when(brokerAdapterFactory.forUser(connected)).thenReturn(broker);
        when(broker.getAvailableMargin()).thenReturn(BigDecimal.valueOf(100_000));
        when(broker.getQuotes(any())).thenThrow(new BrokerTokenException("Insufficient permission for that call."));
        when(sizingService.calculate(any(), any(), any(), any())).thenReturn(4);

        OrderPreviewResponse preview = engine.previewOrderForSignal(connected, 1L);

        // A Zerodha PermissionException on the LTP fetch must not fail the whole preview with a 401
        assertThat(preview.canPlace()).isTrue();
        assertThat(preview.warning()).isNull();
    }

    @Test
    @DisplayName("previewOrder returns correct quantity and estimated cost on happy path")
    void previewOrder_happyPath_returnsCorrectQtyAndCost() {
        Signal signal = buildSignal(1L, "RELIANCE", 2400, 2300, 2600);
        UserConfig connected = connectedConfig();
        when(db.getSignalById(1L)).thenReturn(Optional.of(signal));
        when(db.hasActivePosition(1L, 1L)).thenReturn(false);
        when(db.getOccupiedSymbols(1L)).thenReturn(Set.of());
        when(db.countActivePositions(1L)).thenReturn(2L); // 3 slots free
        when(brokerAdapterFactory.forUser(connected)).thenReturn(broker);
        when(broker.getAvailableMargin()).thenReturn(BigDecimal.valueOf(100_000));
        when(broker.getQuotes(any())).thenReturn(Map.of("RELIANCE", BigDecimal.valueOf(2380)));
        when(sizingService.calculate(any(), any(), any(), any())).thenReturn(4);

        OrderPreviewResponse preview = engine.previewOrderForSignal(connected, 1L);

        assertThat(preview.canPlace()).isTrue();
        assertThat(preview.reason()).isNull();
        assertThat(preview.warning()).isNull();
        assertThat(preview.estimatedQty()).isEqualTo(4);
        // cost = entryPrice × qty = 2400 × 4 = 9600
        assertThat(preview.estimatedCost()).isEqualByComparingTo(BigDecimal.valueOf(9600));
        assertThat(preview.availableSlots()).isEqualTo(3);
    }

    @Test
    @DisplayName("previewOrder blocks when the user already traded and closed this signal")
    void previewOrder_signalAlreadyClosed_blocksWithReason() {
        Signal signal = buildSignal(1L, "RELIANCE", 2400, 2300, 2600);
        when(db.getSignalById(1L)).thenReturn(Optional.of(signal));
        when(db.hasClosedPosition(1L, 1L)).thenReturn(true);

        OrderPreviewResponse preview = engine.previewOrderForSignal(userConfig, 1L);

        assertThat(preview.canPlace()).isFalse();
        assertThat(preview.reason()).containsIgnoringCase("closed");
    }

    // ── cancelPendingPosition ────────────────────────────────────────────────

    private void pendingForCancel(Position pos) {
        when(db.getPositionsByStatus(1L, PositionStatus.PENDING_ENTRY)).thenReturn(List.of(pos));
        when(db.getUserConfigByUserId(1L)).thenReturn(java.util.Optional.of(userConfig));
        when(brokerAdapterFactory.forUser(userConfig)).thenReturn(broker);
    }

    @Test
    @DisplayName("cancelPendingPosition cancels at Zerodha and marks the position cancelled")
    void cancelPending_ok() {
        pendingForCancel(buildPosition(10L, user, "INFY", "ORD1"));

        engine.cancelPendingPosition(1L, 10L);

        verify(broker).cancelOrder("ORD1");
        verify(db).markPositionCancelled(10L);
    }

    @Test
    @DisplayName("cancelPendingPosition: cancel fails and the order has filled → position untouched, error raised")
    void cancelPending_cancelFailsOrderFilled_untouched() {
        pendingForCancel(buildPosition(10L, user, "INFY", "ORD1"));
        doThrow(new com.trading.broker.BrokerOrderException("Order cannot be cancelled")).when(broker).cancelOrder("ORD1");
        when(broker.getOrderDetail("ORD1")).thenReturn(new com.trading.broker.BrokerOrderDetail(
                com.trading.broker.BrokerOrderStatus.COMPLETE, 4, new BigDecimal("1500")));

        org.assertj.core.api.Assertions.assertThatThrownBy(() -> engine.cancelPendingPosition(1L, 10L))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("COMPLETE");
        verify(db, never()).markPositionCancelled(anyLong());
    }

    @Test
    @DisplayName("cancelPendingPosition: cancel fails but Zerodha shows it already cancelled → marked cancelled")
    void cancelPending_cancelFailsAlreadyCancelled_marked() {
        pendingForCancel(buildPosition(10L, user, "INFY", "ORD1"));
        doThrow(new com.trading.broker.BrokerOrderException("already cancelled")).when(broker).cancelOrder("ORD1");
        when(broker.getOrderDetail("ORD1")).thenReturn(new com.trading.broker.BrokerOrderDetail(
                com.trading.broker.BrokerOrderStatus.CANCELLED, 0, BigDecimal.ZERO));

        engine.cancelPendingPosition(1L, 10L);

        verify(db).markPositionCancelled(10L);
    }

    @Test
    @DisplayName("cancelPendingPosition refuses a position that isn't the user's pending entry")
    void cancelPending_notOwned_refused() {
        when(db.getPositionsByStatus(1L, PositionStatus.PENDING_ENTRY)).thenReturn(List.of());

        org.assertj.core.api.Assertions.assertThatThrownBy(() -> engine.cancelPendingPosition(1L, 10L))
                .isInstanceOf(IllegalArgumentException.class);
        verify(broker, never()).cancelOrder(anyString());
    }

    // ── Grace period ──────────────────────────────────────────────────────────

    @Test
    @DisplayName("core loop skips a signal still inside its grace period")
    void coreLoop_signalInGrace_notPlaced() {
        Signal fresh = buildSignal(1L, "RELIANCE", 2400, 2300, 2600);
        fresh.setAddedAt(LocalDateTime.now());
        fresh.setUpdatedAt(LocalDateTime.now());
        when(db.getConnectedUsers()).thenReturn(List.of(userConfig));
        when(brokerAdapterFactory.forUser(userConfig)).thenReturn(broker);
        when(db.countActivePositions(1L)).thenReturn(0L);
        when(db.getOccupiedSymbols(1L)).thenReturn(new java.util.HashSet<>());
        when(db.getCandidateSignals(eq(1L), any(), anyBoolean())).thenReturn(List.of(fresh));

        engine.runCoreLoop();

        verify(broker, never()).placeLimitOrder(anyString(), anyInt(), any(), anyString());
    }

    // ── Concurrency: per-user trade lock ──────────────────────────────────────

    @Test
    @DisplayName("two concurrent Trade requests for the same signal place only one order")
    void placeOrder_concurrentSameSignal_placesOnce() throws Exception {
        Signal signal = buildSignal(1L, "RELIANCE", 2400, 2300, 2600);
        signal.setStatus(SignalStatus.ACTIVE);
        java.util.concurrent.atomic.AtomicBoolean created = new java.util.concurrent.atomic.AtomicBoolean();
        java.util.concurrent.CyclicBarrier bothInside = new java.util.concurrent.CyclicBarrier(2);

        when(db.getSignalById(1L)).thenReturn(Optional.of(signal));
        when(db.hasActivePosition(1L, 1L)).thenAnswer(inv -> created.get());
        when(db.getOccupiedSymbols(1L)).thenReturn(new java.util.HashSet<>());
        when(brokerAdapterFactory.forUser(any())).thenReturn(broker);
        // Without the lock both requests reach this point together and both pass the checks above.
        when(broker.getAvailableMargin()).thenAnswer(inv -> {
            try { bothInside.await(300, java.util.concurrent.TimeUnit.MILLISECONDS); } catch (Exception ignored) { }
            return BigDecimal.valueOf(100_000);
        });
        when(sizingService.calculate(any(), any(), any(), any())).thenReturn(4);
        when(db.createPendingPosition(any(), any(), anyInt())).thenAnswer(inv -> { created.set(true); return 10L; });
        when(broker.placeLimitOrder(anyString(), anyInt(), any(), anyString())).thenReturn("ORD123");

        java.util.concurrent.ExecutorService pool = java.util.concurrent.Executors.newFixedThreadPool(2);
        try {
            var a = pool.submit(() -> { try { engine.placeOrderForSignal(userConfig, 1L); } catch (RuntimeException ignored) { } });
            var b = pool.submit(() -> { try { engine.placeOrderForSignal(userConfig, 1L); } catch (RuntimeException ignored) { } });
            a.get(5, java.util.concurrent.TimeUnit.SECONDS);
            b.get(5, java.util.concurrent.TimeUnit.SECONDS);
        } finally {
            pool.shutdown();
        }

        verify(broker, times(1)).placeLimitOrder(anyString(), anyInt(), any(), anyString());
    }

    // ── placeOrderForSignal ───────────────────────────────────────────────────

    @Test
    @DisplayName("placeOrder throws when trading is paused")
    void placeOrder_tradingPaused_throws() {
        UserConfig paused = UserConfig.builder()
                .user(user).maxPositions(5)
                .positionSizingMethod(PositionSizingMethod.FIXED)
                .positionSizingValue(BigDecimal.valueOf(10_000))
                .orderExpiryDays(5)
                .tradingPaused(true)
                .build();

        assertThatThrownBy(() -> engine.placeOrderForSignal(paused, 1L))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("paused");
    }

    @Test
    @DisplayName("placeOrder throws when signal not found")
    void placeOrder_signalNotFound_throws() {
        when(db.getSignalById(99L)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> engine.placeOrderForSignal(userConfig, 99L))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("99");
    }

    @Test
    @DisplayName("placeOrder throws when signal is not ACTIVE")
    void placeOrder_signalNotActive_throws() {
        Signal signal = buildSignal(1L, "RELIANCE", 2400, 2300, 2600);
        signal.setStatus(SignalStatus.CANCELLED);
        when(db.getSignalById(1L)).thenReturn(Optional.of(signal));

        assertThatThrownBy(() -> engine.placeOrderForSignal(userConfig, 1L))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("not active");
    }

    @Test
    @DisplayName("order preview refuses another user's personal signal as if it didn't exist")
    void preview_otherUsersPersonalSignal_notFound() {
        Signal signal = buildSignal(1L, "RELIANCE", 2400, 2300, 2600);
        signal.setOwnerUserId(99L);
        when(db.getSignalById(1L)).thenReturn(Optional.of(signal));

        assertThatThrownBy(() -> engine.previewOrderForSignal(userConfig, 1L))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Signal not found");
    }

    @Test
    @DisplayName("placeOrder refuses another user's personal signal as if it didn't exist")
    void placeOrder_otherUsersPersonalSignal_notFound() {
        Signal signal = buildSignal(1L, "RELIANCE", 2400, 2300, 2600);
        signal.setOwnerUserId(99L);
        when(db.getSignalById(1L)).thenReturn(Optional.of(signal));

        assertThatThrownBy(() -> engine.placeOrderForSignal(userConfig, 1L))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Signal not found");
        verify(broker, never()).placeLimitOrder(anyString(), anyInt(), any(), anyString());
    }

    @Test
    @DisplayName("placeOrder throws when user already has position for this signal")
    void placeOrder_duplicatePosition_throws() {
        Signal signal = buildSignal(1L, "RELIANCE", 2400, 2300, 2600);
        when(db.getSignalById(1L)).thenReturn(Optional.of(signal));
        when(db.hasActivePosition(1L, 1L)).thenReturn(true);

        assertThatThrownBy(() -> engine.placeOrderForSignal(userConfig, 1L))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("already");
    }

    @Test
    @DisplayName("placeOrder throws when symbol is already held by user")
    void placeOrder_symbolAlreadyHeld_throws() {
        Signal signal = buildSignal(1L, "RELIANCE", 2400, 2300, 2600);
        when(db.getSignalById(1L)).thenReturn(Optional.of(signal));
        when(db.hasActivePosition(1L, 1L)).thenReturn(false);
        when(db.getOccupiedSymbols(1L)).thenReturn(Set.of("RELIANCE"));

        assertThatThrownBy(() -> engine.placeOrderForSignal(userConfig, 1L))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("RELIANCE");
    }

    @Test
    @DisplayName("placeOrder throws when no free position slots remain")
    void placeOrder_noFreeSlots_throws() {
        Signal signal = buildSignal(1L, "RELIANCE", 2400, 2300, 2600);
        when(db.getSignalById(1L)).thenReturn(Optional.of(signal));
        when(db.hasActivePosition(1L, 1L)).thenReturn(false);
        when(db.getOccupiedSymbols(1L)).thenReturn(Set.of());
        when(db.countActivePositions(1L)).thenReturn(5L); // maxPositions=5

        assertThatThrownBy(() -> engine.placeOrderForSignal(userConfig, 1L))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("slot");
    }

    @Test
    @DisplayName("placeOrder throws when margin is insufficient (qty=0)")
    void placeOrder_insufficientMargin_throws() {
        Signal signal = buildSignal(1L, "RELIANCE", 2400, 2300, 2600);
        when(db.getSignalById(1L)).thenReturn(Optional.of(signal));
        when(db.hasActivePosition(1L, 1L)).thenReturn(false);
        when(db.getOccupiedSymbols(1L)).thenReturn(Set.of());
        when(db.countActivePositions(1L)).thenReturn(0L);
        when(brokerAdapterFactory.forUser(userConfig)).thenReturn(broker);
        when(broker.getAvailableMargin()).thenReturn(BigDecimal.valueOf(50));
        when(sizingService.calculate(any(), any(), any(), any())).thenReturn(0);

        assertThatThrownBy(() -> engine.placeOrderForSignal(userConfig, 1L))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    @DisplayName("placeOrder succeeds: creates position, places limit order, records it, fires event")
    void placeOrder_brokerOrderSucceeds_returnsPositionId() {
        Signal signal = buildSignal(1L, "RELIANCE", 2400, 2300, 2600);
        when(db.getSignalById(1L)).thenReturn(Optional.of(signal));
        when(db.hasActivePosition(1L, 1L)).thenReturn(false);
        when(db.getOccupiedSymbols(1L)).thenReturn(Set.of());
        when(db.countActivePositions(1L)).thenReturn(0L);
        when(brokerAdapterFactory.forUser(userConfig)).thenReturn(broker);
        when(broker.getAvailableMargin()).thenReturn(BigDecimal.valueOf(100_000));
        when(sizingService.calculate(any(), any(), any(), any())).thenReturn(4);
        when(db.createPendingPosition(any(), any(), anyInt())).thenReturn(20L);
        when(broker.placeLimitOrder(anyString(), anyInt(), any(), anyString())).thenReturn("ORD999");

        Long positionId = engine.placeOrderForSignal(userConfig, 1L);

        assertThat(positionId).isEqualTo(20L);
        verify(broker).placeLimitOrder(eq("RELIANCE"), eq(4), any(BigDecimal.class), eq("pos_20"));
        verify(db).recordEntryOrder(20L, userConfig, signal, "ORD999", 4);
        verify(events).publishEvent(any(com.trading.portfolio.events.OrderPlacedEvent.class));
    }

    @Test
    @DisplayName("placeOrder rolls back pending position when broker limit order fails")
    void placeOrder_brokerOrderFails_rollsBackPosition() {
        Signal signal = buildSignal(1L, "RELIANCE", 2400, 2300, 2600);
        when(db.getSignalById(1L)).thenReturn(Optional.of(signal));
        when(db.hasActivePosition(1L, 1L)).thenReturn(false);
        when(db.getOccupiedSymbols(1L)).thenReturn(Set.of());
        when(db.countActivePositions(1L)).thenReturn(0L);
        when(brokerAdapterFactory.forUser(userConfig)).thenReturn(broker);
        when(broker.getAvailableMargin()).thenReturn(BigDecimal.valueOf(100_000));
        when(sizingService.calculate(any(), any(), any(), any())).thenReturn(4);
        when(db.createPendingPosition(any(), any(), anyInt())).thenReturn(20L);
        when(broker.placeLimitOrder(anyString(), anyInt(), any(), anyString()))
                .thenThrow(new BrokerOrderException("Rejected by exchange"));

        assertThatThrownBy(() -> engine.placeOrderForSignal(userConfig, 1L))
                .isInstanceOf(BrokerOrderException.class);

        verify(db).cancelPosition(20L);
        verify(db, never()).recordEntryOrder(any(), any(), any(), any(), anyInt());
        verify(events, never()).publishEvent(any(com.trading.portfolio.events.OrderPlacedEvent.class));
    }

    @Test
    @DisplayName("placeOrder proceeds and places order even when LTP is above entry (user override)")
    void placeOrder_ltpAboveEntry_orderStillPlaced() {
        // No LTP guard in placeOrderForSignal — user chose to override the warning
        Signal signal = buildSignal(1L, "EXAMPLE", 168, 160, 185);
        when(db.getSignalById(1L)).thenReturn(Optional.of(signal));
        when(db.hasActivePosition(1L, 1L)).thenReturn(false);
        when(db.getOccupiedSymbols(1L)).thenReturn(Set.of());
        when(db.countActivePositions(1L)).thenReturn(0L);
        when(brokerAdapterFactory.forUser(userConfig)).thenReturn(broker);
        when(broker.getAvailableMargin()).thenReturn(BigDecimal.valueOf(100_000));
        when(sizingService.calculate(any(), any(), any(), any())).thenReturn(5);
        when(db.createPendingPosition(any(), any(), anyInt())).thenReturn(21L);
        when(broker.placeLimitOrder(anyString(), anyInt(), any(), anyString())).thenReturn("ORD_OVERRIDE");

        Long positionId = engine.placeOrderForSignal(userConfig, 1L);

        // Must proceed — limit order at entry price (168), not at current LTP (174)
        assertThat(positionId).isEqualTo(21L);
        verify(broker).placeLimitOrder(eq("EXAMPLE"), eq(5), any(BigDecimal.class), eq("pos_21"));
        verify(events).publishEvent(any(com.trading.portfolio.events.OrderPlacedEvent.class));
    }

    // ── recordManualOrder ────────────────────────────────────────────────────

    @Test
    @DisplayName("recordManualOrder throws when trading is paused")
    void recordManualOrder_tradingPaused_throws() {
        UserConfig paused = UserConfig.builder()
                .user(user).maxPositions(5)
                .positionSizingMethod(PositionSizingMethod.FIXED)
                .positionSizingValue(BigDecimal.valueOf(10_000))
                .orderExpiryDays(5)
                .tradingPaused(true)
                .build();

        assertThatThrownBy(() -> engine.recordManualOrder(paused, 1L, 4, BigDecimal.valueOf(2410)))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("paused");
    }

    @Test
    @DisplayName("recordManualOrder throws when user already has a position for this signal")
    void recordManualOrder_duplicatePosition_throws() {
        Signal signal = buildSignal(1L, "RELIANCE", 2400, 2300, 2600);
        when(db.getSignalById(1L)).thenReturn(Optional.of(signal));
        when(db.hasActivePosition(1L, 1L)).thenReturn(true);

        assertThatThrownBy(() -> engine.recordManualOrder(userConfig, 1L, 4, BigDecimal.valueOf(2410)))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("already");
    }

    @Test
    @DisplayName("recordManualOrder throws when no free position slots remain")
    void recordManualOrder_noFreeSlots_throws() {
        Signal signal = buildSignal(1L, "RELIANCE", 2400, 2300, 2600);
        when(db.getSignalById(1L)).thenReturn(Optional.of(signal));
        when(db.hasActivePosition(1L, 1L)).thenReturn(false);
        when(db.getOccupiedSymbols(1L)).thenReturn(Set.of());
        when(db.countActivePositions(1L)).thenReturn(5L); // maxPositions=5

        assertThatThrownBy(() -> engine.recordManualOrder(userConfig, 1L, 4, BigDecimal.valueOf(2410)))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("slot");
    }

    @Test
    @DisplayName("recordManualOrder creates a MANUAL-source position, records the entry order, activates it and places GTT")
    void recordManualOrder_happyPath_createsAndActivatesManualPosition() {
        Signal signal = buildSignal(1L, "RELIANCE", 2400, 2300, 2600);
        Position pos = buildPosition(20L, user, "RELIANCE", null);
        pos.setSignal(signal);

        when(db.getSignalById(1L)).thenReturn(Optional.of(signal));
        when(db.hasActivePosition(1L, 1L)).thenReturn(false);
        when(db.getOccupiedSymbols(1L)).thenReturn(Set.of());
        when(db.countActivePositions(1L)).thenReturn(0L);
        when(brokerAdapterFactory.forUser(userConfig)).thenReturn(broker);
        when(db.createPendingPosition(userConfig, signal, 4, EntrySource.MANUAL)).thenReturn(20L);
        when(db.getPositionById(20L)).thenReturn(Optional.of(pos));
        when(broker.placeGttTargetOrder(anyString(), anyInt(), any(), anyString())).thenReturn("GTT789");

        Long positionId = engine.recordManualOrder(userConfig, 1L, 4, BigDecimal.valueOf(2410));

        assertThat(positionId).isEqualTo(20L);
        verify(db).createPendingPosition(userConfig, signal, 4, EntrySource.MANUAL);
        verify(db).recordManualEntryOrder(20L, userConfig, signal, 4, BigDecimal.valueOf(2410));
        verify(broker).placeGttTargetOrder(eq("RELIANCE"), eq(2), any(BigDecimal.class), eq("pos_20"));
        verify(db).activatePosition(20L, 4, BigDecimal.valueOf(2410), "GTT789", 2);
        verify(events).publishEvent(any(com.trading.portfolio.events.OrderFilledEvent.class));
        // No broker order is ever placed for a manually-recorded entry
        verify(broker, never()).placeLimitOrder(anyString(), anyInt(), any(), anyString());
    }

    @Test
    @DisplayName("placeOrder throws when the user already traded and closed this signal")
    void placeOrder_signalAlreadyClosed_throws() {
        Signal signal = buildSignal(1L, "RELIANCE", 2400, 2300, 2600);
        when(db.getSignalById(1L)).thenReturn(Optional.of(signal));
        when(db.hasClosedPosition(1L, 1L)).thenReturn(true);

        assertThatThrownBy(() -> engine.placeOrderForSignal(userConfig, 1L))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("closed");
        verify(brokerAdapterFactory, never()).forUser(any());
    }

    @Test
    @DisplayName("recordManualOrder throws when the user already traded and closed this signal")
    void recordManualOrder_signalAlreadyClosed_throws() {
        Signal signal = buildSignal(1L, "RELIANCE", 2400, 2300, 2600);
        when(db.getSignalById(1L)).thenReturn(Optional.of(signal));
        when(db.hasClosedPosition(1L, 1L)).thenReturn(true);

        assertThatThrownBy(() -> engine.recordManualOrder(userConfig, 1L, 4, BigDecimal.valueOf(2410)))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("closed");
        verify(db, never()).createPendingPosition(any(), any(), anyInt(), any());
    }

    // ── recordManualOrderForNewSignal ────────────────────────────────────────

    @Test
    @DisplayName("recordManualOrderForNewSignal creates a MANUAL signal then records the fill against it")
    void recordManualOrderForNewSignal_happyPath_createsSignalThenRecords() {
        Signal signal = buildSignal(2L, "TCS", 3800, 3700, 4100);
        Position pos = buildPosition(21L, user, "TCS", null);
        pos.setSignal(signal);

        CreateSignalRequest req = new CreateSignalRequest(
                "TCS", BigDecimal.valueOf(3800), BigDecimal.valueOf(3700), BigDecimal.valueOf(4100),
                StopLossBasis.DAILY, "manual trade");
        SignalResponse created = SignalResponse.from(signal);

        when(signalService.createPersonal(req, 1L)).thenReturn(created);
        when(db.getSignalById(2L)).thenReturn(Optional.of(signal));
        when(db.hasActivePosition(1L, 2L)).thenReturn(false);
        when(db.getOccupiedSymbols(1L)).thenReturn(Set.of());
        when(db.countActivePositions(1L)).thenReturn(0L);
        when(brokerAdapterFactory.forUser(userConfig)).thenReturn(broker);
        when(db.createPendingPosition(userConfig, signal, 2, EntrySource.MANUAL)).thenReturn(21L);
        when(db.getPositionById(21L)).thenReturn(Optional.of(pos));
        when(broker.placeGttTargetOrder(anyString(), anyInt(), any(), anyString())).thenReturn("GTT999");

        Long positionId = engine.recordManualOrderForNewSignal(userConfig, req, 2, BigDecimal.valueOf(3800));

        assertThat(positionId).isEqualTo(21L);
        verify(signalService).createPersonal(req, 1L);
        verify(signalService, never()).cancel(anyLong());
        verify(db).activatePosition(21L, 2, BigDecimal.valueOf(3800), "GTT999", 1);
    }

    @Test
    @DisplayName("recordManualOrderForNewSignal cancels the just-created signal when recording fails")
    void recordManualOrderForNewSignal_recordingFails_cancelsCreatedSignal() {
        Signal signal = buildSignal(2L, "TCS", 3800, 3700, 4100);
        CreateSignalRequest req = new CreateSignalRequest(
                "TCS", BigDecimal.valueOf(3800), BigDecimal.valueOf(3700), BigDecimal.valueOf(4100),
                StopLossBasis.DAILY, null);
        SignalResponse created = SignalResponse.from(signal);

        when(signalService.createPersonal(req, 1L)).thenReturn(created);
        when(db.getSignalById(2L)).thenReturn(Optional.of(signal));
        when(db.hasActivePosition(1L, 2L)).thenReturn(true); // forces recordManualOrder to throw

        assertThatThrownBy(() -> engine.recordManualOrderForNewSignal(userConfig, req, 2, BigDecimal.valueOf(3800)))
                .isInstanceOf(IllegalStateException.class);

        verify(signalService).cancel(2L);
    }

    // ── helpers ──────────────────────────────────────────────────────────────

    /** UserConfig with Zerodha connected, needed for broker-reaching test paths. */
    private UserConfig connectedConfig() {
        return UserConfig.builder()
                .user(user)
                .maxPositions(5)
                .positionSizingMethod(PositionSizingMethod.FIXED)
                .positionSizingValue(BigDecimal.valueOf(10_000))
                .orderExpiryDays(5)
                .zerodhaConnected(true)
                .build();
    }

    // ── helpers ──────────────────────────────────────────────────────────────

    private Signal buildSignal(long id, String symbol, double entry, double sl, double target) {
        Signal s = new Signal();
        s.setId(id);
        s.setSymbol(symbol);
        s.setEntryPrice(BigDecimal.valueOf(entry));
        s.setStopLoss(BigDecimal.valueOf(sl));
        s.setTarget(BigDecimal.valueOf(target));
        BigDecimal risk   = BigDecimal.valueOf(entry - sl);
        BigDecimal reward = BigDecimal.valueOf(target - entry);
        s.setRiskRewardRatio(reward.divide(risk, 4, java.math.RoundingMode.HALF_UP));
        return s;
    }

    private Position buildPosition(long id, User owner, String symbol, String orderId) {
        Position p = new Position();
        p.setId(id);
        p.setUser(owner);
        p.setSymbol(symbol);
        p.setQuantity(4);
        p.setEntryOrderId(orderId);
        p.setStatus(PositionStatus.PENDING_ENTRY);
        return p;
    }

    private Position buildActivePosition(long id, User owner, String symbol, Signal signal,
                                         String gttId, BigDecimal avgEntry) {
        Position p = new Position();
        p.setId(id);
        p.setUser(owner);
        p.setSymbol(symbol);
        p.setSignal(signal);
        p.setQuantity(4);
        p.setAvgEntryPrice(avgEntry);
        p.setGttOrderId(gttId);
        p.setStatus(PositionStatus.ACTIVE);
        p.setOpenedAt(LocalDateTime.now());
        return p;
    }

    @Test
    @DisplayName("runCoreLoopForUserId: a disconnected or unknown user is skipped without a broker call")
    void runCoreLoopForUserId_notConnected_skips() {
        userConfig.setZerodhaConnected(false);
        when(db.getUserConfigByUserId(1L)).thenReturn(Optional.of(userConfig));
        when(db.getUserConfigByUserId(2L)).thenReturn(Optional.empty());

        engine.runCoreLoopForUserId(1L);
        engine.runCoreLoopForUserId(2L);

        verifyNoInteractions(brokerAdapterFactory);
    }

    @Test
    @DisplayName("runCoreLoopForUserId: skipped while the user's trade lock is held")
    void runCoreLoopForUserId_lockBusy_skips() {
        doReturn(false).when(tradeLock).tryRun(eq(1L), any(), any());

        engine.runCoreLoopForUserId(1L);

        verify(db, never()).getUserConfigByUserId(anyLong()); // config is read inside the lock
        verifyNoInteractions(brokerAdapterFactory);
    }

    @Test
    @DisplayName("runCoreLoopForUserId: a connected user gets the normal run under the lock")
    void runCoreLoopForUserId_connected_runs() {
        userConfig.setZerodhaConnected(true);
        userConfig.setTradingPaused(true); // the run itself then returns early — enough to prove it ran
        when(db.getUserConfigByUserId(1L)).thenReturn(Optional.of(userConfig));

        engine.runCoreLoopForUserId(1L);

        verify(tradeLock).tryRun(eq(1L), any(), any());
    }

    @Test
    @DisplayName("detectUnmanagedPositions alerts on untracked holdings except the user's ignored ones")
    void detectUnmanaged_skipsIgnored() {
        userConfig.setZerodhaConnected(true);
        when(db.getConnectedUsers()).thenReturn(List.of(userConfig));
        when(brokerAdapterFactory.forUser(userConfig)).thenReturn(broker);
        when(db.getOccupiedSymbols(1L)).thenReturn(new java.util.HashSet<>(Set.of("TCS")));
        when(ignoredHoldings.symbols(1L)).thenReturn(Set.of("ITC"));
        when(broker.getHoldings()).thenReturn(List.of(
                new com.trading.broker.Holding("TCS", 5, BigDecimal.TEN, BigDecimal.TEN),
                new com.trading.broker.Holding("ITC", 100, BigDecimal.TEN, BigDecimal.TEN),
                new com.trading.broker.Holding("HDFC", 10, BigDecimal.TEN, BigDecimal.TEN)));

        engine.detectUnmanagedPositions();

        ArgumentCaptor<Object> published = ArgumentCaptor.forClass(Object.class);
        verify(events).publishEvent(published.capture());
        assertThat(published.getAllValues()).singleElement()
                .isInstanceOf(com.trading.portfolio.events.UnmanagedPositionEvent.class)
                .extracting("symbol").isEqualTo("HDFC");
    }
}
