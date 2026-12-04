package com.trading.portfolio;

import com.trading.notifications.NotificationService;
import com.trading.signals.Position;
import com.trading.signals.PositionRepository;
import com.trading.signals.PositionStatus;
import com.trading.signals.Signal;
import com.trading.users.User;
import com.trading.users.UserConfig;
import com.trading.users.UserConfigRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class NearStopAlertSchedulerTest {

    @Mock UserConfigRepository userConfigRepository;
    @Mock PositionRepository positionRepository;
    @Mock NotificationService notificationService;
    @Mock LivePriceService livePriceService;

    @InjectMocks NearStopAlertScheduler scheduler;

    private UserConfig config;

    @BeforeEach
    void setUp() {
        User user = User.builder().id(1L).email("u@test.com").name("U").passwordHash("x").build();
        config = UserConfig.builder().user(user).build();
        config.setZerodhaConnected(true);
        config.setTelegramBotToken("bot:token");
        config.setTelegramChatId("42");
    }

    private Position position(BigDecimal stop) {
        Signal signal = Signal.builder().id(5L).symbol("TCS").stopLoss(stop).build();
        return Position.builder().id(10L).symbol("TCS").quantity(4)
                .avgEntryPrice(BigDecimal.valueOf(110)).status(PositionStatus.ACTIVE).signal(signal).build();
    }

    @Test
    void isNearStop_trueOnlyWithinTwoPercentAboveTheStop() {
        assertThat(NearStopAlertScheduler.isNearStop(BigDecimal.valueOf(101), BigDecimal.valueOf(100))).isTrue();
        assertThat(NearStopAlertScheduler.isNearStop(BigDecimal.valueOf(105), BigDecimal.valueOf(100))).isFalse();
        assertThat(NearStopAlertScheduler.isNearStop(BigDecimal.valueOf(99), BigDecimal.valueOf(100))).isFalse();
        assertThat(NearStopAlertScheduler.isNearStop(null, BigDecimal.valueOf(100))).isFalse();
    }

    @Test
    void checkNearStops_alertsOnceAndStampsThePosition() {
        Position pos = position(BigDecimal.valueOf(100));
        when(userConfigRepository.findAll()).thenReturn(List.of(config));
        when(positionRepository.findByUserIdAndStatus(1L, PositionStatus.ACTIVE)).thenReturn(List.of(pos));
        when(livePriceService.getLivePrices(eq(config), any())).thenReturn(Map.of("TCS", BigDecimal.valueOf(101)));

        scheduler.checkNearStops();

        verify(notificationService).notifyUser(eq(1L), contains("Near stop: TCS"));
        assertThat(pos.getNearStopAlertedAt()).isNotNull();
        verify(positionRepository).save(pos);
    }

    @Test
    void checkNearStops_skipsPositionsAlreadyAlertedToday() {
        Position pos = position(BigDecimal.valueOf(100));
        pos.setNearStopAlertedAt(LocalDateTime.now());
        when(userConfigRepository.findAll()).thenReturn(List.of(config));
        when(positionRepository.findByUserIdAndStatus(1L, PositionStatus.ACTIVE)).thenReturn(List.of(pos));

        scheduler.checkNearStops();

        verifyNoInteractions(livePriceService, notificationService);
    }

    @Test
    void checkNearStops_skipsUsersWhoTurnedAlertsOff() {
        config.setNearStopAlertsEnabled(false);
        when(userConfigRepository.findAll()).thenReturn(List.of(config));

        scheduler.checkNearStops();

        verifyNoInteractions(positionRepository, notificationService);
    }

    @Test
    void checkNearStops_usesTheBreakevenStopOnceSet() {
        Position pos = position(BigDecimal.valueOf(100));
        pos.setBreakevenSl(BigDecimal.valueOf(110));
        when(userConfigRepository.findAll()).thenReturn(List.of(config));
        when(positionRepository.findByUserIdAndStatus(1L, PositionStatus.ACTIVE)).thenReturn(List.of(pos));
        when(livePriceService.getLivePrices(eq(config), any())).thenReturn(Map.of("TCS", BigDecimal.valueOf(111)));

        scheduler.checkNearStops();

        verify(notificationService).notifyUser(eq(1L), contains("stop 110.00"));
    }
}
