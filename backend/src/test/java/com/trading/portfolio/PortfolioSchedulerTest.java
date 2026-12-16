package com.trading.portfolio;

import com.trading.common.MarketHours;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.scheduling.support.CronExpression;

import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class PortfolioSchedulerTest {

    @Mock PortfolioEngine engine;
    @Mock MarketHours marketHours;
    @Mock StopLossExitService slExits;
    @Mock TargetGttRepair targetRepair;
    @InjectMocks PortfolioScheduler scheduler;

    @Test
    @DisplayName("hourly SL check fires one minute after each NSE hourly candle closes (10:16–15:16)")
    void hourlyStopLossCron_alignedWithCandles() throws Exception {
        assertThat(firesBetween("checkHourlyStopLoss", "09:00", "15:59")).containsExactly(
                LocalTime.of(10, 16), LocalTime.of(11, 16), LocalTime.of(12, 16),
                LocalTime.of(13, 16), LocalTime.of(14, 16), LocalTime.of(15, 16));
    }

    @Test
    @DisplayName("daily SL check fires at 15:25 (market still open), close check at 15:32")
    void dailyStopLossCrons() throws Exception {
        assertThat(firesBetween("checkDailyStopLoss", "09:00", "23:59")).containsExactly(LocalTime.of(15, 25));
        assertThat(firesBetween("checkClosingStopLoss", "09:00", "23:59")).containsExactly(LocalTime.of(15, 32));
        // Fires every weekday; the method itself runs only on the week's last trading day.
        assertThat(firesBetween("checkWeeklyStopLoss", "09:00", "23:59")).containsExactly(LocalTime.of(15, 25));
    }

    @Test
    @DisplayName("close check covers weekly positions only on Fridays")
    void closingStopLoss_weeklyOnFriday() {
        when(marketHours.now()).thenReturn(java.time.ZonedDateTime.of(2026, 12, 18, 15, 32, 0, 0, MarketHours.IST));
        when(marketHours.isTradingDayNow()).thenReturn(true);
        scheduler.checkClosingStopLoss();
        verify(slExits).checkBasis(com.trading.signals.StopLossBasis.DAILY);
        verify(slExits).checkBasis(com.trading.signals.StopLossBasis.WEEKLY);
    }

    @Test
    @DisplayName("close check on a Wednesday checks daily positions only")
    void closingStopLoss_dailyOnly() {
        when(marketHours.now()).thenReturn(java.time.ZonedDateTime.of(2026, 12, 16, 15, 32, 0, 0, MarketHours.IST));
        when(marketHours.isTradingDayNow()).thenReturn(true);
        scheduler.checkClosingStopLoss();
        verify(slExits).checkBasis(com.trading.signals.StopLossBasis.DAILY);
        verify(slExits, never()).checkBasis(com.trading.signals.StopLossBasis.WEEKLY);
    }

    @Test
    @DisplayName("stop-loss checks are skipped on an NSE holiday")
    void stopLossChecks_skipOnHoliday() {
        when(marketHours.isTradingDayNow()).thenReturn(false);
        when(marketHours.now()).thenReturn(java.time.ZonedDateTime.of(2026, 12, 25, 15, 25, 0, 0, MarketHours.IST));

        scheduler.checkHourlyStopLoss();
        scheduler.checkDailyStopLoss();
        scheduler.checkWeeklyStopLoss();
        scheduler.checkClosingStopLoss();

        verifyNoInteractions(slExits);
    }

    @Test
    @DisplayName("weekly check runs on Thursday when Friday is a holiday, and not on an ordinary Thursday")
    void weeklyStopLoss_lastTradingDayOfWeek() {
        when(marketHours.now()).thenReturn(java.time.ZonedDateTime.of(2026, 12, 17, 15, 25, 0, 0, MarketHours.IST));
        scheduler.checkWeeklyStopLoss();
        verifyNoInteractions(slExits);

        when(marketHours.now()).thenReturn(java.time.ZonedDateTime.of(2026, 12, 24, 15, 25, 0, 0, MarketHours.IST));
        scheduler.checkWeeklyStopLoss();
        verify(slExits).checkBasis(com.trading.signals.StopLossBasis.WEEKLY);
    }
    @Test
    @DisplayName("stop-loss exits are driven only while the market is open")
    void processStopLossExits_gatedOnMarketHours() {
        when(marketHours.isOpenNow()).thenReturn(false);
        scheduler.processStopLossExits();
        verifyNoInteractions(slExits);

        when(marketHours.isOpenNow()).thenReturn(true);
        scheduler.processStopLossExits();
        verify(slExits).processDueExits();
    }

    @Test
    @DisplayName("GTT reconcile then re-places missing target GTTs")
    void reconcileGttExits_repairsTargets() {
        scheduler.reconcileGttExits();
        var order = inOrder(engine, targetRepair);
        order.verify(engine).reconcileGttExits();
        order.verify(targetRepair).repairMissingTargets();
    }

    @Test
    @DisplayName("core loop runs the engine during market hours")
    void runCoreLoop_marketOpen_runsEngine() {
        when(marketHours.isOpenNow()).thenReturn(true);
        scheduler.runCoreLoop();
        verify(engine).runCoreLoop();
    }

    @Test
    @DisplayName("core loop skips the 09:00 tick (market not open yet)")
    void runCoreLoop_marketClosed_skips() {
        when(marketHours.isOpenNow()).thenReturn(false);
        scheduler.runCoreLoop();
        verifyNoInteractions(engine);
    }

    @Test
    @DisplayName("fill check skips outside market hours")
    void checkOrderFills_marketClosed_skips() {
        when(marketHours.isOpenNow()).thenReturn(false);
        scheduler.checkOrderFills();
        verifyNoInteractions(engine);
    }

    @Test
    @DisplayName("core loop cron fires every 15 min with no gap at the top of the hour")
    void coreLoopCron_coversEveryQuarterHour() throws Exception {
        List<LocalTime> fires = firesBetween("runCoreLoop", "09:00", "10:59");
        assertThat(fires).containsExactly(
                LocalTime.of(9, 15), LocalTime.of(9, 30), LocalTime.of(9, 45),
                LocalTime.of(10, 0), LocalTime.of(10, 15), LocalTime.of(10, 30), LocalTime.of(10, 45));
    }

    @Test
    @DisplayName("fill check cron fires every 5 min including :00–:10")
    void fillCheckCron_noTopOfHourGap() throws Exception {
        List<LocalTime> fires = firesBetween("checkOrderFills", "09:50", "10:15");
        assertThat(fires).containsExactly(
                LocalTime.of(9, 55), LocalTime.of(10, 0), LocalTime.of(10, 5),
                LocalTime.of(10, 10), LocalTime.of(10, 15));
    }

    /** Fire times strictly after {@code from} up to and including {@code to}, on a Wednesday. */
    private List<LocalTime> firesBetween(String method, String from, String to) throws Exception {
        String cron = PortfolioScheduler.class.getMethod(method).getAnnotation(Scheduled.class).cron();
        CronExpression expr = CronExpression.parse(cron);
        LocalDateTime t = LocalDateTime.parse("2026-12-16T" + from);
        LocalDateTime end = LocalDateTime.parse("2026-12-16T" + to);
        List<LocalTime> out = new ArrayList<>();
        while ((t = expr.next(t)) != null && !t.isAfter(end)) {
            out.add(t.toLocalTime());
        }
        return out;
    }
}
