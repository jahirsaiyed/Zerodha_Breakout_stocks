package com.trading.portfolio;

import com.trading.broker.BrokerAdapter;
import com.trading.broker.BrokerAdapterFactory;
import com.trading.broker.BrokerNetworkException;
import com.trading.broker.Holding;
import com.trading.broker.SellFill;
import com.trading.common.MarketHours;
import com.trading.notifications.NotificationService;
import com.trading.portfolio.HoldingsReconciler.Mode;
import com.trading.portfolio.PortfolioEngine.GttCheck;
import com.trading.signals.Position;
import com.trading.signals.PositionStatus;
import com.trading.users.User;
import com.trading.users.UserConfig;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class HoldingsReconcilerTest {

    private static final ZoneId IST = ZoneId.of("Asia/Kolkata");
    private static final LocalDateTime NOW = LocalDateTime.of(2026, 12, 16, 11, 10);

    @Mock PortfolioDbService db;
    @Mock BrokerAdapterFactory brokerAdapterFactory;
    @Mock BrokerAdapter broker;
    @Mock PortfolioEngine engine;
    @Mock NotificationService notifications;
    @Mock MarketHours marketHours;

    private final UserTradeLock tradeLock = new UserTradeLock();
    private UserConfig config;

    @BeforeEach
    void setUp() {
        User user = User.builder().id(1L).email("u@test.com").name("U").passwordHash("x").build();
        config = UserConfig.builder().user(user).build();
        when(db.getConnectedUsers()).thenReturn(List.of(config));
        when(brokerAdapterFactory.forUser(config)).thenReturn(broker);
        when(broker.getCncDayNetQuantities()).thenReturn(Map.of());
        when(broker.getTodaysExternalSells(anyString())).thenReturn(Optional.empty());
    }

    private HoldingsReconciler reconciler(Mode mode) {
        Clock clock = Clock.fixed(NOW.atZone(IST).toInstant(), IST);
        return new HoldingsReconciler(db, brokerAdapterFactory, engine, tradeLock, notifications,
                marketHours, clock, mode);
    }

    private Position position(long id, String symbol, int qty, String avg) {
        Position p = new Position();
        p.setId(id);
        p.setSymbol(symbol);
        p.setQuantity(qty);
        p.setAvgEntryPrice(new BigDecimal(avg));
        p.setStatus(PositionStatus.ACTIVE);
        p.setUser(config.getUser());
        return p;
    }

    private void active(Position... positions) {
        when(db.getPositionsByStatus(1L, PositionStatus.ACTIVE)).thenReturn(List.of(positions));
        for (Position p : positions) {
            when(db.getPositionById(p.getId())).thenReturn(Optional.of(p));
        }
    }

    private void sells(String symbol, String avg, int qty) {
        when(broker.getTodaysExternalSells(symbol)).thenReturn(Optional.of(new SellFill(new BigDecimal(avg), qty)));
    }

    private void holdings(Holding... holdings) {
        when(broker.getHoldings()).thenReturn(List.of(holdings));
    }

    private static Holding holding(String symbol, int qty, String ltp) {
        return new Holding(symbol, qty, BigDecimal.ONE, new BigDecimal(ltp));
    }

    private static Position suspected(Position p, int heldQty) {
        p.setExitSuspectedAt(NOW.minusMinutes(30));
        p.setExitSuspectedQty(heldQty);
        return p;
    }

    // ── matching ──────────────────────────────────────────────────────────────

    @Test
    @DisplayName("fully held position: no action, no suspicion")
    void held_noAction() {
        active(position(10, "INFY", 12, "1500"));
        holdings(holding("INFY", 12, "1600"), holding("TCS", 5, "3000"));

        reconciler(Mode.APPLY).reconcileAll(false);

        verify(db, never()).markExitSuspected(anyLong(), anyInt(), any());
        verify(engine, never()).recordManualExit(anyLong(), any());
    }

    @Test
    @DisplayName("a position whose stop-loss sell is working is left to the exit service")
    void stopLossSellWorking_skipped() {
        Position pos = suspected(position(10, "INFY", 12, "1500"), 0);
        pos.setSlExitOrderId("SL1");
        active(pos);
        holdings(holding("TCS", 5, "3000"));

        reconciler(Mode.APPLY).reconcileAll(false);

        verify(db, never()).markExitSuspected(anyLong(), anyInt(), any());
        verify(engine, never()).recordManualExit(anyLong(), any());
    }

    @Test
    @DisplayName("a previously suspected position that is held again has its suspicion cleared")
    void heldAgain_clearsSuspicion() {
        active(suspected(position(10, "INFY", 12, "1500"), 0));
        holdings(holding("INFY", 12, "1600"));

        reconciler(Mode.APPLY).reconcileAll(false);

        verify(db).clearExitSuspected(10L);
        verify(engine, never()).recordManualExit(anyLong(), any());
    }

    @Test
    @DisplayName("shares bought today (day CNC +qty, holdings 0) count as held")
    void boughtToday_countsAsHeld() {
        active(position(10, "INFY", 12, "1500"));
        holdings(holding("TCS", 5, "3000"));
        when(broker.getCncDayNetQuantities()).thenReturn(Map.of("INFY", 12));

        reconciler(Mode.APPLY).reconcileAll(false);

        verify(db, never()).markExitSuspected(anyLong(), anyInt(), any());
    }

    // ── two-check rule ────────────────────────────────────────────────────────

    @Test
    @DisplayName("first run that sees a sale only marks the position suspected")
    void firstShortfall_marksSuspectedOnly() {
        active(position(10, "INFY", 12, "1500"));
        holdings(holding("INFY", 12, "1600"));
        when(broker.getCncDayNetQuantities()).thenReturn(Map.of("INFY", -12));

        reconciler(Mode.APPLY).reconcileAll(false);

        verify(db).markExitSuspected(10L, 0, NOW);
        verify(engine, never()).recordManualExit(anyLong(), any());
        verifyNoInteractions(notifications);
    }

    @Test
    @DisplayName("second run with the same held qty closes the position at today's sell price")
    void secondShortfall_closesAtSellPrice() {
        active(suspected(position(10, "INFY", 12, "1500"), 0));
        holdings(holding("INFY", 12, "1600"));
        when(broker.getCncDayNetQuantities()).thenReturn(Map.of("INFY", -12));
        sells("INFY", "1612.40", 12);

        reconciler(Mode.APPLY).reconcileAll(false);

        verify(engine).recordManualExit(10L, new BigDecimal("1612.40"));
        verify(db, never()).markExitPriceEstimated(anyLong());
        verify(db).clearExitSuspected(10L);
        ArgumentCaptor<String> msg = ArgumentCaptor.forClass(String.class);
        verify(notifications).notifyUser(eq(1L), msg.capture());
        assertThat(msg.getValue()).contains("INFY", "sold in Kite", "1,612.40", "+1,348.80");
    }

    @Test
    @DisplayName("second run with a different held qty re-marks instead of acting")
    void secondShortfall_differentQty_remarks() {
        active(suspected(position(10, "INFY", 12, "1500"), 7));
        holdings(holding("INFY", 12, "1600"));
        when(broker.getCncDayNetQuantities()).thenReturn(Map.of("INFY", -12));

        reconciler(Mode.APPLY).reconcileAll(false);

        verify(db).markExitSuspected(10L, 0, NOW);
        verify(engine, never()).recordManualExit(anyLong(), any());
        verify(engine, never()).recordRemoveQuantity(anyLong(), anyInt(), any());
    }

    @Test
    @DisplayName("confirmed partial sale reduces the position to the held quantity")
    void partialSale_reduces() {
        active(suspected(position(10, "INFY", 12, "1500"), 7));
        holdings(holding("INFY", 12, "1600"));
        when(broker.getCncDayNetQuantities()).thenReturn(Map.of("INFY", -5));
        sells("INFY", "1610", 5);

        reconciler(Mode.APPLY).reconcileAll(false);

        verify(engine).recordRemoveQuantity(10L, 5, new BigDecimal("1610"));
        verify(engine, never()).recordManualExit(anyLong(), any());
        ArgumentCaptor<String> msg = ArgumentCaptor.forClass(String.class);
        verify(notifications).notifyUser(eq(1L), msg.capture());
        assertThat(msg.getValue()).contains("5 of 12 INFY", "now 7");
    }

    // ── exit price fallbacks ──────────────────────────────────────────────────

    @Test
    @DisplayName("held but no external sell today: closes at the LTP and flags the price as estimated")
    void noExternalSell_usesLtpAndFlags() {
        active(suspected(position(10, "INFY", 12, "1500"), 0));
        holdings(holding("INFY", 12, "1590"));
        when(broker.getCncDayNetQuantities()).thenReturn(Map.of("INFY", -12));

        reconciler(Mode.APPLY).reconcileAll(false);

        verify(engine).recordManualExit(10L, new BigDecimal("1590"));
        verify(db).markExitPriceEstimated(10L);
        ArgumentCaptor<String> msg = ArgumentCaptor.forClass(String.class);
        verify(notifications).notifyUser(eq(1L), msg.capture());
        assertThat(msg.getValue()).contains("estimated");
    }

    @Test
    @DisplayName("today's sells don't match the sold quantity (blended): LTP used, price flagged estimated")
    void sellQuantityMismatch_usesLtp() {
        active(suspected(position(10, "INFY", 12, "1500"), 0));
        holdings(holding("INFY", 12, "1590"));
        when(broker.getCncDayNetQuantities()).thenReturn(Map.of("INFY", -12));
        sells("INFY", "1700", 18);

        reconciler(Mode.APPLY).reconcileAll(false);

        verify(engine).recordManualExit(10L, new BigDecimal("1590"));
        verify(db).markExitPriceEstimated(10L);
    }

    @Test
    @DisplayName("no price at all: position untouched, user asked to record it (once)")
    void noPrice_noChange_notifiesOnce() {
        active(suspected(position(10, "INFY", 12, "1500"), 0));
        holdings(holding("INFY", 12, "0"));
        when(broker.getCncDayNetQuantities()).thenReturn(Map.of("INFY", -12));
        when(broker.getQuotes(anyList())).thenThrow(new BrokerNetworkException("no quote"));

        HoldingsReconciler r = reconciler(Mode.APPLY);
        r.reconcileAll(false);
        r.reconcileAll(false);

        verify(engine, never()).recordManualExit(anyLong(), any());
        verify(notifications, times(1)).notifyUser(eq(1L), contains("no price"));
    }

    // ── evidence & concurrency (review findings) ──────────────────────────────

    @Test
    @DisplayName("symbol absent from Kite's data and no sell today: never closed, user told once")
    void absentSymbol_noSell_neverCloses() {
        active(suspected(position(10, "INFY", 12, "1500"), 0));
        holdings(holding("TCS", 5, "3000"));

        HoldingsReconciler r = reconciler(Mode.APPLY);
        r.reconcileAll(false);
        r.reconcileAll(false);

        verify(engine, never()).recordManualExit(anyLong(), any());
        verify(notifications, times(1)).notifyUser(eq(1L), contains("isn't in your Kite holdings"));
    }

    @Test
    @DisplayName("symbol absent but Kite shows today's sell of exactly that quantity: closed at that price")
    void absentSymbol_withSell_closes() {
        active(suspected(position(10, "INFY", 12, "1500"), 0));
        holdings(holding("TCS", 5, "3000"));
        sells("INFY", "1620", 12);

        reconciler(Mode.APPLY).reconcileAll(false);

        verify(engine).recordManualExit(10L, new BigDecimal("1620"));
        verify(db, never()).markExitPriceEstimated(anyLong());
    }

    @Test
    @DisplayName("position quantity changed during the run (user recorded it): no action")
    void positionChangedDuringRun_noAction() {
        Position listed = suspected(position(10, "INFY", 10, "1500"), 7);
        active(listed);
        Position fresh = position(10, "INFY", 7, "1500");
        when(db.getPositionById(10L)).thenReturn(Optional.of(fresh));
        holdings(holding("INFY", 10, "1600"));
        when(broker.getCncDayNetQuantities()).thenReturn(Map.of("INFY", -3));
        sells("INFY", "1610", 3);

        reconciler(Mode.APPLY).reconcileAll(false);

        verify(engine, never()).recordRemoveQuantity(anyLong(), anyInt(), any());
    }

    @Test
    @DisplayName("an error on one position doesn't stop the others")
    void errorOnOnePosition_othersStillProcessed() {
        active(suspected(position(10, "INFY", 12, "1500"), 0), suspected(position(11, "TCS", 5, "3000"), 0));
        holdings(holding("INFY", 12, "1600"), holding("TCS", 5, "3100"));
        when(broker.getCncDayNetQuantities()).thenReturn(Map.of("INFY", -12, "TCS", -5));
        sells("INFY", "1600", 12);
        sells("TCS", "3100", 5);
        when(engine.recordManualExit(eq(10L), any())).thenThrow(new IllegalStateException("modified concurrently"));

        reconciler(Mode.APPLY).reconcileAll(false);

        verify(engine).recordManualExit(11L, new BigDecimal("3100"));
    }

    @Test
    @DisplayName("GTT check throwing a broker error: position treated as unknown and skipped")
    void gttCheckThrows_skipped() {
        Position p = suspected(position(10, "INFY", 12, "1500"), 0);
        p.setGttOrderId("G1");
        active(p);
        when(engine.reconcileGtt(p, broker)).thenThrow(new com.trading.broker.BrokerOrderException("GTT not found"));
        holdings(holding("TCS", 5, "3000"));
        sells("INFY", "1600", 12);

        reconciler(Mode.APPLY).reconcileAll(false);

        verify(engine, never()).recordManualExit(anyLong(), any());
    }

    // ── REPORT mode ───────────────────────────────────────────────────────────

    @Test
    @DisplayName("REPORT mode: confirmed sale is reported once and nothing is changed")
    void reportMode_reportsOnceNoChange() {
        active(suspected(position(10, "INFY", 12, "1500"), 0));
        holdings(holding("INFY", 12, "1600"));
        when(broker.getCncDayNetQuantities()).thenReturn(Map.of("INFY", -12));
        sells("INFY", "1612.40", 12);

        HoldingsReconciler r = reconciler(Mode.REPORT);
        r.reconcileAll(false);
        r.reconcileAll(false);

        verify(engine, never()).recordManualExit(anyLong(), any());
        verify(engine, never()).recordRemoveQuantity(anyLong(), anyInt(), any());
        verify(db, never()).markExitPriceEstimated(anyLong());
        verify(notifications, times(1)).notifyUser(eq(1L), contains("Would record"));
    }

    // ── safety guards ─────────────────────────────────────────────────────────

    @Test
    @DisplayName("GTT target triggered in this run: position skipped (no double count)")
    void gttTriggered_skipped() {
        Position p = suspected(position(10, "INFY", 12, "1500"), 6);
        p.setGttOrderId("G1");
        active(p);
        when(engine.reconcileGtt(p, broker)).thenReturn(GttCheck.TRIGGERED);
        holdings(holding("INFY", 12, "1600"));
        when(broker.getCncDayNetQuantities()).thenReturn(Map.of("INFY", -6));

        reconciler(Mode.APPLY).reconcileAll(false);

        verify(engine).reconcileGtt(p, broker);
        verify(engine, never()).recordRemoveQuantity(anyLong(), anyInt(), any());
        verify(db, never()).markExitSuspected(anyLong(), anyInt(), any());
    }

    @Test
    @DisplayName("GTT status unknown: position skipped")
    void gttUnknown_skipped() {
        Position p = suspected(position(10, "INFY", 12, "1500"), 0);
        p.setGttOrderId("G1");
        active(p);
        when(engine.reconcileGtt(p, broker)).thenReturn(GttCheck.UNKNOWN);
        holdings(holding("TCS", 5, "3000"));

        reconciler(Mode.APPLY).reconcileAll(false);

        verify(engine, never()).recordManualExit(anyLong(), any());
    }

    @Test
    @DisplayName("GTT not triggered: reconcile runs first, then holdings are compared")
    void gttNotTriggered_thenCompared() {
        Position p = suspected(position(10, "INFY", 12, "1500"), 0);
        p.setGttOrderId("G1");
        active(p);
        when(engine.reconcileGtt(p, broker)).thenReturn(GttCheck.NOT_TRIGGERED);
        holdings(holding("TCS", 5, "3000"));
        sells("INFY", "1600", 12);

        reconciler(Mode.APPLY).reconcileAll(false);

        var inOrder = inOrder(engine);
        inOrder.verify(engine).reconcileGtt(p, broker);
        inOrder.verify(engine).recordManualExit(10L, new BigDecimal("1600"));
    }

    @Test
    @DisplayName("holdings and day positions both empty: user skipped (possible API glitch)")
    void emptyResponse_skipped() {
        active(suspected(position(10, "INFY", 12, "1500"), 0));
        holdings();

        reconciler(Mode.APPLY).reconcileAll(false);

        verify(engine, never()).recordManualExit(anyLong(), any());
        verify(db, never()).markExitSuspected(anyLong(), anyInt(), any());
    }

    @Test
    @DisplayName("holdings fetch fails: user skipped")
    void holdingsFailure_skipped() {
        active(suspected(position(10, "INFY", 12, "1500"), 0));
        when(broker.getHoldings()).thenThrow(new BrokerNetworkException("timeout"));

        reconciler(Mode.APPLY).reconcileAll(false);

        verify(engine, never()).recordManualExit(anyLong(), any());
    }

    @Test
    @DisplayName("two active positions on the same symbol: both skipped (ambiguous)")
    void duplicateSymbol_skipped() {
        active(suspected(position(10, "INFY", 6, "1500"), 0), suspected(position(11, "INFY", 6, "1500"), 0));
        holdings(holding("TCS", 5, "3000"));

        reconciler(Mode.APPLY).reconcileAll(false);

        verify(engine, never()).recordManualExit(anyLong(), any());
    }

    @Test
    @DisplayName("user with no active positions: broker is not called")
    void noActivePositions_noBrokerCalls() {
        active();

        reconciler(Mode.APPLY).reconcileAll(false);

        verifyNoInteractions(broker);
    }

    @Test
    @DisplayName("mode parsing: case-insensitive, unknown or blank values fall back to REPORT")
    void parseMode_fallsBackToReport() {
        assertThat(HoldingsReconciler.parseMode(" apply ")).isEqualTo(Mode.APPLY);
        assertThat(HoldingsReconciler.parseMode("report")).isEqualTo(Mode.REPORT);
        assertThat(HoldingsReconciler.parseMode("ON")).isEqualTo(Mode.REPORT);
        assertThat(HoldingsReconciler.parseMode("")).isEqualTo(Mode.REPORT);
        assertThat(HoldingsReconciler.parseMode(null)).isEqualTo(Mode.REPORT);
    }

    // ── schedule & daily line ─────────────────────────────────────────────────

    @Nested
    class Scheduling {
        @Test
        @DisplayName("market-hours run does nothing when the market is closed")
        void marketRun_closed_skips() {
            when(marketHours.isOpenNow()).thenReturn(false);
            reconciler(Mode.APPLY).reconcileDuringMarket();
            verify(db, never()).getConnectedUsers();
        }

        @Test
        @DisplayName("after-close run sends the daily holdings-check line")
        void afterClose_sendsDailyLine() {
            active(position(10, "INFY", 12, "1500"), position(11, "TCS", 5, "3000"));
            holdings(holding("INFY", 12, "1600"));

            reconciler(Mode.REPORT).reconcileAfterClose();

            ArgumentCaptor<String> msg = ArgumentCaptor.forClass(String.class);
            verify(notifications).notifyUser(eq(1L), msg.capture());
            assertThat(msg.getValue()).contains("Holdings check", "report-only", "1 of 2");
        }
    }
}
