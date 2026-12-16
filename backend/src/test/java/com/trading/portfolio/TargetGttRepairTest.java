package com.trading.portfolio;

import com.trading.broker.BrokerAdapter;
import com.trading.broker.BrokerAdapterFactory;
import com.trading.broker.BrokerOrderException;
import com.trading.broker.BrokerTokenException;
import com.trading.portfolio.events.ExitAlertEvent;
import com.trading.signals.Position;
import com.trading.signals.PositionStatus;
import com.trading.signals.Signal;
import com.trading.users.User;
import com.trading.users.UserConfig;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.context.ApplicationEventPublisher;

import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;

import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class TargetGttRepairTest {

    @Mock PortfolioDbService db;
    @Mock BrokerAdapterFactory brokerAdapterFactory;
    @Mock BrokerAdapter broker;
    @Mock ApplicationEventPublisher events;

    private TargetGttRepair repair;
    private UserConfig config;
    private User user;

    @BeforeEach
    void setUp() {
        repair = new TargetGttRepair(db, brokerAdapterFactory, new UserTradeLock(), events);
        user = User.builder().id(1L).email("test@example.com").name("Test").passwordHash("x").build();
        config = UserConfig.builder().user(user).partialProfitBookingEnabled(false).build();
        when(db.getUserConfigByUserId(1L)).thenReturn(Optional.of(config));
        when(brokerAdapterFactory.forUser(config)).thenReturn(broker);
        when(broker.getHoldings()).thenReturn(List.of(new com.trading.broker.Holding("RELIANCE", 4, BigDecimal.ONE, BigDecimal.ONE)));
    }

    @Test
    @DisplayName("a position missing its target GTT gets one placed and recorded")
    void missingTarget_placed() {
        Position pos = missing(10L);
        when(db.getActivePositionsMissingTarget()).thenReturn(List.of(pos));
        when(db.getPositionById(10L)).thenReturn(Optional.of(pos));
        when(broker.placeGttTargetOrder("RELIANCE", 4, BigDecimal.valueOf(2600), "pos_10")).thenReturn("GTT9");

        repair.repairMissingTargets();

        verify(db).setTargetGtt(10L, "GTT9", 4);
        verify(events).publishEvent(any(ExitAlertEvent.class));
    }

    @Test
    @DisplayName("shares sold in Kite but not yet reconciled: no target is placed")
    void fewerSharesHeld_noTarget() {
        Position pos = missing(10L);
        when(db.getActivePositionsMissingTarget()).thenReturn(List.of(pos));
        when(db.getPositionById(10L)).thenReturn(Optional.of(pos));
        when(broker.getHoldings()).thenReturn(List.of(new com.trading.broker.Holding("RELIANCE", 2, BigDecimal.ONE, BigDecimal.ONE)));

        repair.repairMissingTargets();

        verify(broker, never()).placeGttTargetOrder(anyString(), anyInt(), any(), anyString());
    }

    @Test
    @DisplayName("nothing missing: no broker call")
    void nothingMissing() {
        when(db.getActivePositionsMissingTarget()).thenReturn(List.of());

        repair.repairMissingTargets();

        verifyNoInteractions(broker);
    }

    @Test
    @DisplayName("position changed meanwhile (now has a GTT, or a stop-loss exit started): left alone")
    void changedMeanwhile_skipped() {
        Position pos = missing(10L);
        Position now = missing(10L);
        now.setSlExitDueAt(java.time.LocalDateTime.now());
        when(db.getActivePositionsMissingTarget()).thenReturn(List.of(pos));
        when(db.getPositionById(10L)).thenReturn(Optional.of(now));

        repair.repairMissingTargets();

        verify(broker, never()).placeGttTargetOrder(anyString(), anyInt(), any(), anyString());
    }

    @Test
    @DisplayName("Zerodha keeps refusing the GTT: the user is alerted once, not on every run")
    void refused_alertsOnce() {
        Position pos = missing(10L);
        when(db.getActivePositionsMissingTarget()).thenReturn(List.of(pos));
        when(db.getPositionById(10L)).thenReturn(Optional.of(pos));
        when(broker.placeGttTargetOrder(anyString(), anyInt(), any(), anyString()))
                .thenThrow(new BrokerOrderException("Trigger too close to LTP"));

        repair.repairMissingTargets();
        repair.repairMissingTargets();

        verify(events, times(1)).publishEvent(any(ExitAlertEvent.class));
        verify(db, never()).setTargetGtt(any(), any(), any());
    }

    @Test
    @DisplayName("expired session: skipped quietly, retried on the next reconcile")
    void tokenExpired_skipped() {
        when(db.getActivePositionsMissingTarget()).thenReturn(List.of(missing(10L)));
        when(brokerAdapterFactory.forUser(config)).thenThrow(new BrokerTokenException("expired"));

        repair.repairMissingTargets();

        verifyNoInteractions(events);
    }

    private Position missing(long id) {
        Signal signal = new Signal();
        signal.setId(1L);
        signal.setSymbol("RELIANCE");
        signal.setStopLoss(BigDecimal.valueOf(2300));
        signal.setTarget(BigDecimal.valueOf(2600));
        Position p = new Position();
        p.setId(id);
        p.setUser(user);
        p.setSignal(signal);
        p.setSymbol("RELIANCE");
        p.setQuantity(4);
        p.setAvgEntryPrice(BigDecimal.valueOf(2410));
        p.setStatus(PositionStatus.ACTIVE);
        return p;
    }
}
