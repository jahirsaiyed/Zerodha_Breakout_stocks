package com.trading.autopilot;

import com.trading.notifications.NotificationService;
import com.trading.portfolio.PortfolioDbService;
import com.trading.signals.Signal;
import com.trading.signals.SignalSource;
import com.trading.signals.SignalStatus;
import com.trading.users.User;
import com.trading.users.UserConfig;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import java.math.BigDecimal;
import java.util.HashSet;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class PreOpenQueueNotifierTest {

    @Mock PortfolioDbService db;
    @Mock NotificationService notifications;
    @InjectMocks PreOpenQueueNotifier notifier;

    private UserConfig user;

    @BeforeEach
    void setUp() {
        user = new UserConfig();
        user.setUser(User.builder().id(1L).build());
        user.setMaxPositions(5);
        when(db.getConnectedUsers()).thenReturn(List.of(user));
        when(db.getOccupiedSymbols(1L)).thenReturn(new HashSet<>());
        when(db.countActivePositions(1L)).thenReturn(3L);
    }

    private static Signal signal(long id, String symbol) {
        return Signal.builder().id(id).symbol(symbol).status(SignalStatus.ACTIVE).source(SignalSource.INSTAGRAM)
                .entryPrice(new BigDecimal("100")).stopLoss(new BigDecimal("95")).target(new BigDecimal("120")).build();
    }

    @Test
    @DisplayName("lists today's candidates with free slots")
    void sendsQueue() {
        when(db.getCandidateSignals(eq(1L), any(), anyBoolean())).thenReturn(List.of(signal(7, "INFY")));

        notifier.sendPreOpenQueue();

        ArgumentCaptor<String> msg = ArgumentCaptor.forClass(String.class);
        verify(notifications).notifyUser(eq(1L), msg.capture());
        assertThat(msg.getValue()).contains("09:15").contains("#7 INFY").contains("(Instagram)").contains("2 of 5 slots free");
    }

    @Test
    @DisplayName("slots full: says no new entries will be placed")
    void slotsFull() {
        when(db.countActivePositions(1L)).thenReturn(5L);
        when(db.getCandidateSignals(eq(1L), any(), anyBoolean())).thenReturn(List.of(signal(7, "INFY")));

        notifier.sendPreOpenQueue();

        verify(notifications).notifyUser(eq(1L), contains("All 5 slots are in use"));
    }

    @Test
    @DisplayName("no candidates or trading paused: no message")
    void nothingToSay() {
        when(db.getCandidateSignals(eq(1L), any(), anyBoolean())).thenReturn(List.of());
        notifier.sendPreOpenQueue();

        user.setTradingPaused(true);
        when(db.getCandidateSignals(eq(1L), any(), anyBoolean())).thenReturn(List.of(signal(7, "INFY")));
        notifier.sendPreOpenQueue();

        verify(notifications, never()).notifyUser(anyLong(), anyString());
    }

    @Test
    @DisplayName("one user's failure doesn't stop the others")
    void isolatesUsers() {
        UserConfig other = new UserConfig();
        other.setUser(User.builder().id(2L).build());
        other.setMaxPositions(5);
        when(db.getConnectedUsers()).thenReturn(List.of(user, other));
        when(db.getOccupiedSymbols(1L)).thenThrow(new IllegalStateException("db down"));
        when(db.getOccupiedSymbols(2L)).thenReturn(new HashSet<>());
        when(db.getCandidateSignals(eq(2L), any(), anyBoolean())).thenReturn(List.of(signal(7, "INFY")));

        notifier.sendPreOpenQueue();

        verify(notifications).notifyUser(eq(2L), anyString());
    }
}
