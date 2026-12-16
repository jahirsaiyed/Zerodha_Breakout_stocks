package com.trading.autopilot;

import com.trading.instagram.InstagramAutoAddScheduler;
import com.trading.portfolio.HoldingsReconciler;
import com.trading.portfolio.PortfolioScheduler;
import com.trading.portfolio.jobs.JobRun;
import com.trading.portfolio.jobs.JobRunRepository;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.scheduling.TaskScheduler;

import java.time.Clock;
import java.time.Instant;
import java.time.ZonedDateTime;

import static com.trading.common.MarketHours.IST;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class StartupCatchUpTest {

    @Mock TaskScheduler scheduler;
    @Mock PortfolioScheduler portfolio;
    @Mock HoldingsReconciler holdings;
    @Mock InstagramAutoAddScheduler instagram;
    @Mock JobRunRepository jobRuns;

    /** 2026-12-16 is a Wednesday, 2026-12-18 a Friday, 2026-12-19 a Saturday. */
    private StartupCatchUp at(int day, int hour, int minute, boolean eventTrading) {
        Clock clock = Clock.fixed(ZonedDateTime.of(2026, 12, day, hour, minute, 0, 0, IST).toInstant(), IST);
        return new StartupCatchUp(eventTrading, scheduler, portfolio, holdings, instagram, jobRuns, clock);
    }

    private void ranToday(String job) {
        when(jobRuns.existsByJobAndOutcomeAndRanAtAfter(eq(job), eq(JobRun.Outcome.OK), any())).thenReturn(true);
    }

    @Test
    @DisplayName("on startup the catch-up is scheduled 30 s later, not run on the startup thread")
    void onReady_schedules() {
        at(16, 10, 0, true).onReady();

        verify(scheduler).schedule(any(Runnable.class),
                eq(ZonedDateTime.of(2026, 12, 16, 10, 0, 30, 0, IST).toInstant()));
        verifyNoInteractions(portfolio, holdings, instagram);
    }

    @Test
    @DisplayName("during market hours: fills, GTT, holdings, then a trade run, in that order")
    void marketHours_catchesUp() {
        ranToday("instagram-auto-add");

        at(16, 11, 7, true).catchUp();

        InOrder order = inOrder(portfolio, holdings);
        order.verify(portfolio).checkOrderFills();
        order.verify(portfolio).reconcileGttExits();
        order.verify(holdings).reconcileDuringMarket();
        order.verify(portfolio).runCoreLoop();
        verify(portfolio, never()).checkDailyStopLoss();
        verifyNoInteractions(instagram);
    }

    @Test
    @DisplayName("AUTOPILOT_EVENT_TRADING=false: checks run, the trade run waits for its tick")
    void eventTradingOff_noTradeRun() {
        ranToday("instagram-auto-add");

        at(16, 11, 7, false).catchUp();

        verify(portfolio).checkOrderFills();
        verify(portfolio, never()).runCoreLoop();
    }

    @Test
    @DisplayName("a failing step doesn't stop the rest")
    void failureContained() {
        ranToday("instagram-auto-add");
        doThrow(new RuntimeException("broker down")).when(portfolio).checkOrderFills();

        at(16, 11, 7, true).catchUp();

        verify(holdings).reconcileDuringMarket();
        verify(portfolio).runCoreLoop();
    }

    @Test
    @DisplayName("restart at 15:27 after a missed 15:25: daily SL check runs (weekly too on Friday)")
    void missedPreCloseStopLoss() {
        ranToday("instagram-auto-add");

        at(18, 15, 27, true).catchUp();

        verify(portfolio).checkDailyStopLoss();
        verify(portfolio).checkWeeklyStopLoss();
        verify(portfolio, never()).checkClosingStopLoss();
    }

    @Test
    @DisplayName("restart at 15:40 after a missed 15:32: the close check runs and marks breaches due for 09:15")
    void missedClosingStopLoss() {
        ranToday("instagram-auto-add");

        at(18, 15, 40, true).catchUp();

        verify(portfolio).checkClosingStopLoss();
        verify(portfolio, never()).checkDailyStopLoss();
        verify(portfolio, never()).runCoreLoop();
    }

    @Test
    @DisplayName("the close check is still caught up in the evening (LTP stays at the close)")
    void closingStopLossCaughtUpInEvening() {
        ranToday("instagram-auto-add");

        at(16, 21, 0, true).catchUp();

        verify(portfolio).checkClosingStopLoss();
    }

    @Test
    @DisplayName("SL checks that already ran today are not repeated")
    void stopLossAlreadyRan() {
        ranToday("instagram-auto-add");
        ranToday("sl-close");

        at(16, 15, 40, true).catchUp();

        verify(portfolio, never()).checkClosingStopLoss();
        verify(portfolio, never()).checkDailyStopLoss();
        verify(portfolio, never()).checkWeeklyStopLoss();
    }

    @Test
    @DisplayName("during market hours, stop-loss exits left due before the restart are driven on")
    void marketHours_drivesStopLossExits() {
        ranToday("instagram-auto-add");

        at(16, 11, 7, true).catchUp();

        verify(portfolio).processStopLossExits();
    }

    @Test
    @DisplayName("restart at 11:20 after a missed 11:16 hourly check: it runs")
    void missedHourlyStopLoss() {
        ranToday("instagram-auto-add");

        at(16, 11, 20, true).catchUp();

        verify(portfolio).checkHourlyStopLoss();
    }

    @Test
    @DisplayName("hourly check not caught up once it ran, or 15+ min after the candle close")
    void hourlyStopLossNotCaughtUp() {
        ranToday("instagram-auto-add");

        at(16, 11, 40, true).catchUp();
        verify(portfolio, never()).checkHourlyStopLoss();

        ranToday("sl-hourly");
        at(16, 11, 20, true).catchUp();
        verify(portfolio, never()).checkHourlyStopLoss();
    }

    @Test
    @DisplayName("missedHourlyClose: only 10:16–15:16 closes, within 15 minutes")
    void missedHourlyCloseWindow() {
        org.assertj.core.api.Assertions.assertThat(StartupCatchUp.missedHourlyClose(
                ZonedDateTime.of(2026, 12, 16, 9, 30, 0, 0, IST))).isEmpty();
        org.assertj.core.api.Assertions.assertThat(StartupCatchUp.missedHourlyClose(
                ZonedDateTime.of(2026, 12, 16, 10, 16, 0, 0, IST)))
                .contains(java.time.LocalDateTime.of(2026, 12, 16, 10, 16));
        org.assertj.core.api.Assertions.assertThat(StartupCatchUp.missedHourlyClose(
                ZonedDateTime.of(2026, 12, 16, 15, 29, 0, 0, IST)))
                .contains(java.time.LocalDateTime.of(2026, 12, 16, 15, 16));
        org.assertj.core.api.Assertions.assertThat(StartupCatchUp.missedHourlyClose(
                ZonedDateTime.of(2026, 12, 16, 12, 31, 0, 0, IST))).isEmpty();
    }
    @Test
    @DisplayName("missed 02:30 Instagram auto-add runs after a later startup; weekend and evening: nothing else")
    void missedInstagram() {
        at(19, 8, 0, true).catchUp();

        verify(instagram).addRecentSetups();
        verifyNoInteractions(portfolio, holdings);
    }

    @Test
    @DisplayName("before 02:30 the Instagram job isn't due yet")
    void beforeInstagramTime() {
        at(16, 1, 0, true).catchUp();

        verifyNoInteractions(instagram, portfolio, holdings);
    }
}
