package com.trading.portfolio;

import com.trading.broker.*;
import com.trading.common.MarketHours;
import com.trading.portfolio.events.ExitAlertEvent;
import com.trading.portfolio.events.PositionClosedEvent;
import com.trading.portfolio.events.StopLossCheckSkippedEvent;
import com.trading.signals.*;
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
import org.springframework.context.ApplicationEventPublisher;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class StopLossExitServiceTest {

    private static final ZoneId ZONE = ZoneId.of("Asia/Kolkata");
    private static final LocalDateTime NOW = LocalDateTime.of(2026, 12, 16, 11, 0);

    @Mock PortfolioDbService db;
    @Mock BrokerAdapterFactory brokerAdapterFactory;
    @Mock BrokerAdapter broker;
    @Mock LivePriceService livePriceService;
    @Mock ApplicationEventPublisher events;
    @Mock MarketHours marketHours;

    private StopLossExitService service;
    private User user;
    private UserConfig config;

    @BeforeEach
    void setUp() {
        Clock clock = Clock.fixed(NOW.atZone(ZONE).toInstant(), ZONE);
        service = new StopLossExitService(db, brokerAdapterFactory, livePriceService, new UserTradeLock(),
                events, marketHours, clock);
        user = User.builder().id(1L).email("test@example.com").name("Test").passwordHash("x").build();
        config = UserConfig.builder().user(user).build();
        when(db.getUserConfigByUserId(1L)).thenReturn(Optional.of(config));
        when(brokerAdapterFactory.forUser(config)).thenReturn(broker);
        when(livePriceService.getLivePrices(any(), any())).thenReturn(Map.of());
    }

    // ── candle-close check ───────────────────────────────────────────────────

    @Nested
    class CheckBasis {

        @Test
        @DisplayName("LTP below the stop marks the position SL due; nothing is sold or closed while the market is shut")
        void breach_marksDue_marketClosed_noSell() {
            Position pos = active(10L, "GTT456");
            when(db.getActivePositionsByBasis(StopLossBasis.DAILY)).thenReturn(List.of(pos));
            when(broker.getQuotes(any())).thenReturn(Map.of("RELIANCE", bd(2250)));
            when(marketHours.isOpenNow()).thenReturn(false);

            service.checkBasis(StopLossBasis.DAILY);

            verify(db).markSlExitDue(10L, NOW);
            verify(broker, never()).placeMarketSellOrder(anyString(), anyInt(), any(BigDecimal.class), anyString());
            verify(db, never()).completeSlExit(any(), any(), any(), anyBoolean());
            verify(db, never()).getPositionsWithSlExitDue();
        }

        @Test
        @DisplayName("LTP at or above the stop does nothing")
        void noBreach_nothing() {
            when(db.getActivePositionsByBasis(StopLossBasis.DAILY)).thenReturn(List.of(active(10L, "GTT456")));
            when(broker.getQuotes(any())).thenReturn(Map.of("RELIANCE", bd(2300)));

            service.checkBasis(StopLossBasis.DAILY);

            verify(db, never()).markSlExitDue(any(), any());
        }

        @Test
        @DisplayName("breakeven SL, when set, is the stop (not the signal's)")
        void breakevenStopUsed() {
            Position pos = active(10L, null);
            pos.setBreakevenSl(bd(2410));
            when(db.getActivePositionsByBasis(StopLossBasis.DAILY)).thenReturn(List.of(pos));
            when(broker.getQuotes(any())).thenReturn(Map.of("RELIANCE", bd(2380))); // above 2300, below 2410

            service.checkBasis(StopLossBasis.DAILY);

            verify(db).markSlExitDue(10L, NOW);
        }

        @Test
        @DisplayName("a position already being sold is not marked again")
        void alreadyDue_notRemarked() {
            Position pos = active(10L, null);
            pos.setSlExitDueAt(NOW.minusHours(1));
            when(db.getActivePositionsByBasis(StopLossBasis.HOURLY)).thenReturn(List.of(pos));
            when(broker.getQuotes(any())).thenReturn(Map.of("RELIANCE", bd(2200)));

            service.checkBasis(StopLossBasis.HOURLY);

            verify(db, never()).markSlExitDue(any(), any());
        }

        @Test
        @DisplayName("expired Zerodha session: the user is told their stops weren't checked")
        void tokenExpired_alertsUser() {
            when(db.getActivePositionsByBasis(StopLossBasis.DAILY)).thenReturn(List.of(active(10L, null)));
            when(brokerAdapterFactory.forUser(config)).thenThrow(new BrokerTokenException("expired"));

            service.checkBasis(StopLossBasis.DAILY);

            ArgumentCaptor<StopLossCheckSkippedEvent> captor = ArgumentCaptor.forClass(StopLossCheckSkippedEvent.class);
            verify(events).publishEvent(captor.capture());
            assertThat(captor.getValue().userId()).isEqualTo(1L);
            assertThat(captor.getValue().positions()).isEqualTo(1);
            verify(db, never()).markSlExitDue(any(), any());
        }

        @Test
        @DisplayName("no price from either source: the check is skipped and the user alerted")
        void noPrice_alerts() {
            when(db.getActivePositionsByBasis(StopLossBasis.DAILY)).thenReturn(List.of(active(10L, null)));
            when(broker.getQuotes(any())).thenThrow(new BrokerTokenException("Insufficient permission"));

            service.checkBasis(StopLossBasis.DAILY);

            verify(events).publishEvent(any(ExitAlertEvent.class));
            verify(db, never()).markSlExitDue(any(), any());
        }

        @Test
        @DisplayName("quote API refused: falls back to live holdings prices")
        void quotesRefused_fallsBackToHoldingsPrices() {
            when(db.getActivePositionsByBasis(StopLossBasis.DAILY)).thenReturn(List.of(active(10L, null)));
            when(broker.getQuotes(any())).thenThrow(new BrokerTokenException("Insufficient permission"));
            when(livePriceService.getLivePrices(eq(config), eq(Set.of("RELIANCE")))).thenReturn(Map.of("RELIANCE", bd(2250)));

            service.checkBasis(StopLossBasis.DAILY);

            verify(db).markSlExitDue(10L, NOW);
        }

        @Test
        @DisplayName("market open: due exits are processed straight after the check")
        void marketOpen_processesDueExits() {
            when(db.getActivePositionsByBasis(StopLossBasis.HOURLY)).thenReturn(List.of());
            when(marketHours.isOpenNow()).thenReturn(true);

            service.checkBasis(StopLossBasis.HOURLY);

            verify(db).getPositionsWithSlExitDue();
            verify(db, never()).getUserConfigByUserId(anyLong());
        }
    }

    // ── driving due exits ────────────────────────────────────────────────────

    @Nested
    class ProcessDueExits {

        @BeforeEach
        void marketOpen() {
            when(marketHours.isOpenNow()).thenReturn(true);
            when(broker.getQuotes(any())).thenReturn(Map.of("RELIANCE", bd(2250)));
            when(broker.getHoldings()).thenReturn(List.of(new Holding("RELIANCE", 4, bd(2410), bd(2250))));
        }

        @Test
        @DisplayName("market closed: nothing happens (the 09:15 tick picks it up)")
        void marketClosed_nothing() {
            when(marketHours.isOpenNow()).thenReturn(false);

            service.processDueExits();

            verifyNoInteractions(db, broker);
        }

        @Test
        @DisplayName("first step: cancel the target GTT, place a protected sell, keep the position ACTIVE")
        void placesSell_positionStaysOpen() {
            Position pos = due(10L, "GTT456", null);
            stubDue(pos);
            when(broker.placeMarketSellOrder("RELIANCE", 4, bd(2250), "pos_10_sl")).thenReturn("SELL1");

            service.processDueExits();

            verify(broker).cancelGttOrder("GTT456");
            verify(db).setTargetGtt(10L, null, null);
            verify(db).recordSlExitOrder(10L, "SELL1", 4, bd(2250), NOW);
            verify(db, never()).completeSlExit(any(), any(), any(), anyBoolean());
            verify(events, never()).publishEvent(any(PositionClosedEvent.class));
        }

        @Test
        @DisplayName("filled sell: closed as CLOSED_SL at the real fill price")
        void filled_closesAtFillPrice() {
            Position pos = due(10L, null, "SELL1");
            stubDue(pos);
            when(broker.getOrderDetail("SELL1"))
                    .thenReturn(new BrokerOrderDetail(BrokerOrderStatus.COMPLETE, 4, bd(2240)));

            service.processDueExits();

            verify(db).completeSlExit(10L, bd(2240), new BigDecimal("-680.00"), false); // (2240-2410)*4
            verify(events).publishEvent(any(PositionClosedEvent.class));
            verify(broker, never()).placeMarketSellOrder(anyString(), anyInt(), any(BigDecimal.class), anyString());
        }

        @Test
        @DisplayName("a working sell younger than 3 minutes is left alone — no second order")
        void workingFresh_waits() {
            Position pos = due(10L, null, "SELL1");
            pos.setSlExitPlacedAt(NOW.minusMinutes(1));
            stubDue(pos);
            when(broker.getOrderDetail("SELL1")).thenReturn(new BrokerOrderDetail(BrokerOrderStatus.PENDING, 0, null));

            service.processDueExits();

            verify(broker, never()).cancelOrder(any());
            verify(broker, never()).placeMarketSellOrder(anyString(), anyInt(), any(BigDecimal.class), anyString());
        }

        @Test
        @DisplayName("an unfilled sell older than 3 minutes is cancelled and re-placed at a fresh price")
        void workingStale_cancelsAndReprices() {
            Position pos = due(10L, null, "SELL1");
            pos.setSlExitPlacedAt(NOW.minusMinutes(5));
            Position afterCancel = due(10L, null, null);
            when(db.getPositionsWithSlExitDue()).thenReturn(List.of(pos));
            when(db.getPositionById(10L)).thenReturn(Optional.of(pos), Optional.of(afterCancel));
            when(broker.getOrderDetail("SELL1")).thenReturn(
                    new BrokerOrderDetail(BrokerOrderStatus.PENDING, 0, null),
                    new BrokerOrderDetail(BrokerOrderStatus.CANCELLED, 0, null));
            when(broker.placeMarketSellOrder("RELIANCE", 4, bd(2250), "pos_10_sl")).thenReturn("SELL2");

            service.processDueExits();

            verify(broker).cancelOrder("SELL1");
            verify(db).endSlExitOrder(10L, OrderStatus.CANCELLED, null, 0, null);
            verify(db).recordSlExitOrder(10L, "SELL2", 4, bd(2250), NOW);
        }

        @Test
        @DisplayName("a stale sell whose cancel can't be confirmed is never doubled up")
        void staleCancelUnconfirmed_noSecondSell() {
            Position pos = due(10L, null, "SELL1");
            pos.setSlExitPlacedAt(NOW.minusMinutes(5));
            stubDue(pos);
            when(broker.getOrderDetail("SELL1")).thenReturn(new BrokerOrderDetail(BrokerOrderStatus.PENDING, 0, null));
            doThrow(new BrokerNetworkException("timeout")).when(broker).cancelOrder("SELL1");

            service.processDueExits();

            verify(broker, never()).placeMarketSellOrder(anyString(), anyInt(), any(BigDecimal.class), anyString());
        }

        @Test
        @DisplayName("rejected sell: recorded, counted as a failure, and a new sell is placed")
        void rejected_retries() {
            Position pos = due(10L, null, "SELL1");
            Position afterEnd = due(10L, null, null);
            when(db.getPositionsWithSlExitDue()).thenReturn(List.of(pos));
            when(db.getPositionById(10L)).thenReturn(Optional.of(pos), Optional.of(afterEnd));
            when(broker.getOrderDetail("SELL1"))
                    .thenReturn(new BrokerOrderDetail(BrokerOrderStatus.REJECTED, 0, null, "RMS: margin"));
            when(db.addSlExitFailure(10L)).thenReturn(1);
            when(broker.placeMarketSellOrder(anyString(), anyInt(), any(BigDecimal.class), anyString())).thenReturn("SELL2");

            service.processDueExits();

            verify(db).endSlExitOrder(10L, OrderStatus.REJECTED, "RMS: margin", 0, null);
            verify(db).addSlExitFailure(10L);
            verify(db).recordSlExitOrder(10L, "SELL2", 4, bd(2250), NOW);
        }

        @Test
        @DisplayName("partly filled then cancelled: sold shares leave the position, the rest is sold again")
        void partialFill_sellsRemainder() {
            Position pos = due(10L, null, "SELL1");
            Position remainder = due(10L, null, null);
            remainder.setQuantity(1);
            when(db.getPositionsWithSlExitDue()).thenReturn(List.of(pos));
            when(db.getPositionById(10L)).thenReturn(Optional.of(pos), Optional.of(remainder));
            when(broker.getOrderDetail("SELL1"))
                    .thenReturn(new BrokerOrderDetail(BrokerOrderStatus.CANCELLED, 3, bd(2245)));
            when(broker.placeMarketSellOrder(anyString(), anyInt(), any(BigDecimal.class), anyString())).thenReturn("SELL2");

            service.processDueExits();

            verify(db).endSlExitOrder(10L, OrderStatus.CANCELLED, null, 3, bd(2245));
            verify(db, never()).addSlExitFailure(any());
            verify(broker).placeMarketSellOrder("RELIANCE", 1, bd(2250), "pos_10_sl");
        }

        @Test
        @DisplayName("order status unreadable: wait for the next tick, never place a second sell")
        void lookupFails_waits() {
            Position pos = due(10L, null, "SELL1");
            stubDue(pos);
            when(broker.getOrderDetail("SELL1")).thenThrow(new BrokerNetworkException("timeout"));

            service.processDueExits();

            verify(broker, never()).placeMarketSellOrder(anyString(), anyInt(), any(BigDecimal.class), anyString());
        }

        @Test
        @DisplayName("third failed attempt alerts the user, once")
        void repeatedFailure_alertsOnce() {
            Position pos = due(10L, null, null);
            stubDue(pos);
            when(broker.placeMarketSellOrder(anyString(), anyInt(), any(BigDecimal.class), anyString()))
                    .thenThrow(new BrokerOrderException("rejected"));
            when(db.addSlExitFailure(10L)).thenReturn(StopLossExitService.ALERT_AFTER_ATTEMPTS);

            service.processDueExits();

            verify(db).markSlExitAlerted(10L);
            verify(events).publishEvent(any(ExitAlertEvent.class));

            pos.setSlExitAlerted(true);
            reset(events);
            service.processDueExits();
            verify(events, never()).publishEvent(any(ExitAlertEvent.class));
        }

        @Test
        @DisplayName("GTT cancel fails and the GTT is still live: no sell this tick (it could sell the same shares)")
        void gttCancelFails_waits() {
            Position pos = due(10L, "GTT456", null);
            stubDue(pos);
            doThrow(new BrokerNetworkException("timeout")).when(broker).cancelGttOrder("GTT456");
            when(broker.getGttStatus("GTT456")).thenReturn(GttStatusResult.active());
            when(db.addSlExitFailure(10L)).thenReturn(1);

            service.processDueExits();

            verify(db).addSlExitFailure(10L);
            verify(broker, never()).placeMarketSellOrder(anyString(), anyInt(), any(BigDecimal.class), anyString());
        }

        @Test
        @DisplayName("GTT still can't be cancelled after 3 tries: the stop-loss sell goes ahead and the user is alerted")
        void gttCancelKeepsFailing_sellsAnyway() {
            Position pos = due(10L, "GTT456", null);
            stubDue(pos);
            doThrow(new BrokerNetworkException("timeout")).when(broker).cancelGttOrder("GTT456");
            when(broker.getGttStatus("GTT456")).thenReturn(GttStatusResult.active());
            when(db.addSlExitFailure(10L)).thenReturn(StopLossExitService.ALERT_AFTER_ATTEMPTS);
            when(broker.placeMarketSellOrder(anyString(), anyInt(), any(BigDecimal.class), anyString())).thenReturn("SELL1");

            service.processDueExits();

            verify(events).publishEvent(any(ExitAlertEvent.class));
            verify(db).recordSlExitOrder(10L, "SELL1", 4, bd(2250), NOW);
        }

        @Test
        @DisplayName("target GTT already fired: no stop-loss sell — the GTT reconcile books that sale")
        void gttAlreadyTriggered_noSell() {
            Position pos = due(10L, "GTT456", null);
            stubDue(pos);
            doThrow(new BrokerOrderException("already triggered")).when(broker).cancelGttOrder("GTT456");
            when(broker.getGttStatus("GTT456")).thenReturn(new GttStatusResult(true, bd(2600)));

            service.processDueExits();

            verify(db, never()).addSlExitFailure(any());
            verify(broker, never()).placeMarketSellOrder(anyString(), anyInt(), any(BigDecimal.class), anyString());
        }

        @Test
        @DisplayName("a sell placed but never recorded (timeout) is found by tag and followed — no second sell")
        void unrecordedOrder_adopted() {
            Position pos = due(10L, null, null);
            stubDue(pos);
            when(broker.getTodaysLiveOrFilledOrderIds("pos_10_sl")).thenReturn(List.of("SELL1"));

            service.processDueExits();

            verify(db).recordSlExitOrder(10L, "SELL1", 4, null, NOW);
            verify(broker, never()).placeMarketSellOrder(anyString(), anyInt(), any(BigDecimal.class), anyString());
        }

        @Test
        @DisplayName("order book unreadable: nothing is placed this tick")
        void orderBookUnreadable_waits() {
            stubDue(due(10L, null, null));
            when(broker.getTodaysLiveOrFilledOrderIds(anyString())).thenThrow(new BrokerNetworkException("timeout"));

            service.processDueExits();

            verify(broker, never()).placeMarketSellOrder(anyString(), anyInt(), any(BigDecimal.class), anyString());
        }

        @Test
        @DisplayName("never sells more than the account holds for this position")
        void sellCappedAtHeld() {
            stubDue(due(10L, null, null));
            when(broker.getHoldings()).thenReturn(List.of(new Holding("RELIANCE", 3, bd(2410), bd(2250))));
            when(broker.placeMarketSellOrder(anyString(), anyInt(), any(BigDecimal.class), anyString())).thenReturn("SELL1");

            service.processDueExits();

            verify(broker).placeMarketSellOrder("RELIANCE", 3, bd(2250), "pos_10_sl");
        }

        @Test
        @DisplayName("no shares left in the account: nothing is sold and the user is told to record the exit")
        void noSharesHeld_alertsNoSell() {
            stubDue(due(10L, null, null));
            when(broker.getHoldings()).thenReturn(List.of());

            service.processDueExits();

            verify(broker, never()).placeMarketSellOrder(anyString(), anyInt(), any(BigDecimal.class), anyString());
            verify(events).publishEvent(any(ExitAlertEvent.class));
        }

        @Test
        @DisplayName("Zerodha doesn't answer the sell: counted, and the next tick looks for it by tag")
        void sellTimeout_countedNotDoubled() {
            stubDue(due(10L, null, null));
            when(broker.placeMarketSellOrder(anyString(), anyInt(), any(BigDecimal.class), anyString()))
                    .thenThrow(new BrokerNetworkException("timeout"));
            when(db.addSlExitFailure(10L)).thenReturn(1);

            service.processDueExits();

            verify(db).addSlExitFailure(10L);
            verify(db, never()).recordSlExitOrder(any(), any(), anyInt(), any(), any());
        }

        @Test
        @DisplayName("a sell whose state stays unknown for 15 minutes is reported, never doubled")
        void unknownState_alertsAfter15Minutes() {
            Position pos = due(10L, null, "SELL1");
            pos.setSlExitPlacedAt(NOW.minusMinutes(20));
            stubDue(pos);
            when(broker.getOrderDetail("SELL1")).thenReturn(new BrokerOrderDetail(BrokerOrderStatus.UNKNOWN, 0, null));

            service.processDueExits();

            verify(events).publishEvent(any(ExitAlertEvent.class));
            verify(broker, never()).placeMarketSellOrder(anyString(), anyInt(), any(BigDecimal.class), anyString());
        }

        @Test
        @DisplayName("an order cancelled after every share filled closes the position")
        void cancelledButFullyFilled_closes() {
            stubDue(due(10L, null, "SELL1"));
            when(broker.getOrderDetail("SELL1")).thenReturn(new BrokerOrderDetail(BrokerOrderStatus.CANCELLED, 4, bd(2240)));

            service.processDueExits();

            verify(db).completeSlExit(eq(10L), eq(bd(2240)), any(), eq(false));
        }

        @Test
        @DisplayName("no live price: counted as a failed attempt, retried next tick")
        void noPrice_countsFailure() {
            Position pos = due(10L, null, null);
            stubDue(pos);
            when(broker.getQuotes(any())).thenReturn(Map.of());
            when(db.addSlExitFailure(10L)).thenReturn(1);

            service.processDueExits();

            verify(db).addSlExitFailure(10L);
            verify(broker, never()).placeMarketSellOrder(anyString(), anyInt(), any(BigDecimal.class), anyString());
        }

        @Test
        @DisplayName("expired session with an exit due: the user is alerted to reconnect")
        void tokenExpired_alerts() {
            stubDue(due(10L, null, null));
            when(brokerAdapterFactory.forUser(config)).thenThrow(new BrokerTokenException("expired"));

            service.processDueExits();
            service.processDueExits();

            // Once a day, and without using up the one-time "stuck exit" alert.
            verify(events, times(1)).publishEvent(any(ExitAlertEvent.class));
            verify(db, never()).markSlExitAlerted(any());
        }

        @Test
        @DisplayName("a capped sell that covered fewer shares than the position closes it with the P&L marked estimated")
        void cappedSellFilled_closesEstimated() {
            stubDue(due(10L, null, "SELL1"));
            when(broker.getOrderDetail("SELL1")).thenReturn(new BrokerOrderDetail(BrokerOrderStatus.COMPLETE, 3, bd(2240)));

            service.processDueExits();

            verify(db).completeSlExit(eq(10L), eq(bd(2240)), any(), eq(true));
        }

        @Test
        @DisplayName("position closed meanwhile (e.g. manual exit): nothing is sold")
        void closedMeanwhile_skips() {
            Position pos = due(10L, null, null);
            Position closed = due(10L, null, null);
            closed.setStatus(PositionStatus.CLOSED_MANUAL);
            when(db.getPositionsWithSlExitDue()).thenReturn(List.of(pos));
            when(db.getPositionById(10L)).thenReturn(Optional.of(closed));

            service.processDueExits();

            verifyNoInteractions(broker);
        }

        @Test
        @DisplayName("yesterday's sell, nothing left in holdings: closed at the order's limit price, marked estimated")
        void earlierSession_sold_closesEstimated() {
            Position pos = due(10L, null, "SELL1");
            pos.setSlExitPlacedAt(NOW.minusDays(1));
            stubDue(pos);
            when(broker.getHoldings()).thenReturn(List.of());
            when(broker.getCncDayNetQuantities()).thenReturn(Map.of());
            when(db.getOrderPrice("SELL1")).thenReturn(Optional.of(bd(2228)));

            service.processDueExits();

            verify(broker, never()).getOrderDetail(any());
            verify(db).completeSlExit(eq(10L), eq(bd(2228)), any(), eq(true));
        }

        @Test
        @DisplayName("yesterday's sell, shares still held: it expired at the close, so a new sell is placed")
        void earlierSession_stillHeld_sellsAgain() {
            Position pos = due(10L, null, "SELL1");
            pos.setSlExitPlacedAt(NOW.minusDays(1));
            Position afterEnd = due(10L, null, null);
            when(db.getPositionsWithSlExitDue()).thenReturn(List.of(pos));
            when(db.getPositionById(10L)).thenReturn(Optional.of(pos), Optional.of(afterEnd));
            when(broker.getHoldings()).thenReturn(List.of(new Holding("RELIANCE", 4, bd(2410), bd(2250))));
            when(broker.getCncDayNetQuantities()).thenReturn(Map.of());
            when(broker.placeMarketSellOrder(anyString(), anyInt(), any(BigDecimal.class), anyString())).thenReturn("SELL2");

            service.processDueExits();

            verify(db).endSlExitOrder(eq(10L), eq(OrderStatus.CANCELLED), anyString(), eq(0), any());
            verify(db).recordSlExitOrder(10L, "SELL2", 4, bd(2250), NOW);
            verify(db, never()).completeSlExit(any(), any(), any(), anyBoolean());
        }

        private void stubDue(Position pos) {
            when(db.getPositionsWithSlExitDue()).thenReturn(List.of(pos));
            when(db.getPositionById(pos.getId())).thenReturn(Optional.of(pos));
        }
    }

    // ── helpers ──────────────────────────────────────────────────────────────

    private Position active(long id, String gttId) {
        Signal signal = new Signal();
        signal.setId(1L);
        signal.setSymbol("RELIANCE");
        signal.setStopLoss(bd(2300));
        signal.setTarget(bd(2600));
        Position p = new Position();
        p.setId(id);
        p.setUser(user);
        p.setSignal(signal);
        p.setSymbol("RELIANCE");
        p.setQuantity(4);
        p.setAvgEntryPrice(bd(2410));
        p.setGttOrderId(gttId);
        p.setStatus(PositionStatus.ACTIVE);
        return p;
    }

    private Position due(long id, String gttId, String slOrderId) {
        Position p = active(id, gttId);
        p.setSlExitDueAt(NOW.minusMinutes(30));
        p.setSlExitOrderId(slOrderId);
        if (slOrderId != null) p.setSlExitPlacedAt(NOW.minusMinutes(10));
        return p;
    }

    private static BigDecimal bd(double v) {
        return BigDecimal.valueOf(v);
    }
}
