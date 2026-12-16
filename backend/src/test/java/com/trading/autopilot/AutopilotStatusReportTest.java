package com.trading.autopilot;

import com.trading.portfolio.HoldingsReconciler;
import com.trading.portfolio.PortfolioScheduler;
import com.trading.portfolio.jobs.JobRun;
import com.trading.portfolio.jobs.JobRunRepository;
import com.trading.signals.EntrySource;
import com.trading.signals.PositionRepository;
import com.trading.users.User;
import com.trading.users.UserConfig;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import java.time.Clock;
import java.time.ZonedDateTime;
import java.util.List;

import static com.trading.common.MarketHours.IST;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class AutopilotStatusReportTest {

    /** Wednesday 15:45 IST, when the summary runs. */
    private static final ZonedDateTime SUMMARY_TIME = ZonedDateTime.of(2026, 12, 16, 15, 45, 0, 0, IST);

    @Mock JobRunRepository jobRuns;
    @Mock PositionRepository positions;

    private AutopilotStatusReport report() {
        return new AutopilotStatusReport(jobRuns, positions, Clock.fixed(SUMMARY_TIME.toInstant(), IST), java.time.ZoneOffset.UTC);
    }

    private static UserConfig config(boolean connected) {
        return UserConfig.builder().user(User.builder().id(1L).build()).zerodhaConnected(connected).build();
    }

    @Test
    @DisplayName("expected ticks by 15:44 follow each job's cron")
    void expectedTicks_matchCrons() {
        ZonedDateTime start = SUMMARY_TIME.toLocalDate().atStartOfDay(IST);
        ZonedDateTime cutoff = SUMMARY_TIME.minusMinutes(1);
        // trade loop: :00/:15/:30/:45 from 09:00 → 09:00..15:30 = 6 hours × 4 + 3 = 27
        assertThat(AutopilotStatusReport.expectedTicks(PortfolioScheduler.CORE_LOOP_CRON, start, cutoff)).isEqualTo(27);
        // fill check every 5 min from 09:00 → 09:00..15:40 = 6 × 12 + 9 = 81
        assertThat(AutopilotStatusReport.expectedTicks(PortfolioScheduler.FILL_CHECK_CRON, start, cutoff)).isEqualTo(81);
        // holdings: :10 and :40, 09:10..15:40 = 14
        assertThat(AutopilotStatusReport.expectedTicks(HoldingsReconciler.HOLDINGS_CRON, start, cutoff)).isEqualTo(14);
        // weekend: nothing expected
        ZonedDateTime sat = ZonedDateTime.of(2026, 12, 19, 15, 44, 0, 0, IST);
        assertThat(AutopilotStatusReport.expectedTicks(PortfolioScheduler.CORE_LOOP_CRON,
                sat.toLocalDate().atStartOfDay(IST), sat)).isZero();
    }

    /** One recorded run per cron tick, skipping the given number of ticks at the start of the day. */
    private void runsOnTicks(String job, String cron, int skipFirst) {
        ZonedDateTime start = SUMMARY_TIME.toLocalDate().atStartOfDay(IST);
        List<java.time.LocalDateTime> runs = new java.util.ArrayList<>();
        ZonedDateTime t = org.springframework.scheduling.support.CronExpression.parse(cron).next(start.minusSeconds(1));
        int i = 0;
        while (t != null && t.isBefore(SUMMARY_TIME.minusMinutes(1))) {
            if (i++ >= skipFirst) runs.add(t.toLocalDateTime().plusSeconds(2));
            t = org.springframework.scheduling.support.CronExpression.parse(cron).next(t);
        }
        when(jobRuns.findRunTimes(eq(job), any(), any())).thenReturn(runs);
    }

    @Test
    @DisplayName("a healthy day: connected, order count and run counts, no warnings")
    void healthyDay() {
        runsOnTicks("core-loop", PortfolioScheduler.CORE_LOOP_CRON, 0);
        runsOnTicks("fill-check", PortfolioScheduler.FILL_CHECK_CRON, 1);
        runsOnTicks("holdings-reconcile", HoldingsReconciler.HOLDINGS_CRON, 0);
        when(positions.countByUserIdAndEntrySourceAndOpenedAtAfter(eq(1L), eq(EntrySource.AUTO), any())).thenReturn(2L);
        AutopilotStatusReport report = report();

        String block = report.block(config(true), report.todaysJobHealth());

        assertThat(block)
                .contains("Zerodha: connected ✓")
                .contains("Auto orders placed today: 2")
                .contains("trade loop 27/27 · fill checks 80/81 · holdings checks 14/14")
                .doesNotContain("⚠");
    }

    @Test
    @DisplayName("missed runs and failures are called out; disconnected and paused are shown")
    void sleepyDay() {
        runsOnTicks("core-loop", PortfolioScheduler.CORE_LOOP_CRON, 18);
        runsOnTicks("fill-check", PortfolioScheduler.FILL_CHECK_CRON, 0);
        runsOnTicks("holdings-reconcile", HoldingsReconciler.HOLDINGS_CRON, 0);
        when(jobRuns.countByJobAndOutcomeAndRanAtBetween(eq("fill-check"), eq(JobRun.Outcome.ERROR), any(), any()))
                .thenReturn(3L);
        UserConfig config = config(false);
        config.setTradingPaused(true);
        AutopilotStatusReport report = report();

        String block = report.block(config, report.todaysJobHealth());

        assertThat(block)
                .contains("Zerodha: not connected ✗")
                .contains("Trading: paused")
                .contains("⚠ Trade loop ran 9/27 times — the server may have been asleep")
                .contains("⚠ Fill checks: 3 run(s) failed")
                .doesNotContain("Holdings checks ran");
    }

    @Test
    @DisplayName("job health is counted for today, from midnight IST up to a minute ago")
    void window() {
        AutopilotStatusReport report = report();
        report.todaysJobHealth();

        org.mockito.Mockito.verify(jobRuns).findRunTimes("core-loop",
                SUMMARY_TIME.toLocalDate().atStartOfDay(), SUMMARY_TIME.minusMinutes(1).toLocalDateTime());
    }

    @Test
    @DisplayName("tolerance: one missed run, or about 5% for the 5-minute fill check")
    void tolerance() {
        assertThat(new AutopilotStatusReport.JobHealth("x", 26, 27, 0).missing()).isFalse();
        assertThat(new AutopilotStatusReport.JobHealth("x", 25, 27, 0).missing()).isTrue();
        assertThat(new AutopilotStatusReport.JobHealth("x", 77, 81, 0).missing()).isFalse();
        assertThat(new AutopilotStatusReport.JobHealth("x", 76, 81, 0).missing()).isTrue();
    }

    @Test
    @DisplayName("extra runs in one slot (a startup catch-up) don't cover a missed slot elsewhere")
    void catchUpRunDoesNotMaskMissedTicks() {
        ZonedDateTime nine = ZonedDateTime.of(2026, 12, 16, 9, 0, 0, 0, IST);
        List<ZonedDateTime> ticks = List.of(nine, nine.plusMinutes(15), nine.plusMinutes(30));
        List<java.time.LocalDateTime> runs = List.of(
                nine.toLocalDateTime().plusSeconds(1),
                nine.toLocalDateTime().plusMinutes(7),            // catch-up, same slot as 09:00
                nine.plusMinutes(30).toLocalDateTime().plusSeconds(1));

        assertThat(AutopilotStatusReport.coveredTicks(ticks, runs)).isEqualTo(2);
    }

    @Test
    @DisplayName("stop-loss exits still unsold at the summary are listed with when they'll be retried")
    void openStopLossExitsListed() {
        com.trading.signals.Position pos = new com.trading.signals.Position();
        pos.setSymbol("RELIANCE");
        when(positions.findByUserIdAndStatusAndSlExitDueAtIsNotNull(1L, com.trading.signals.PositionStatus.ACTIVE))
                .thenReturn(List.of(pos));

        String block = report().block(config(true), List.of());

        assertThat(block).contains("⚠ Stop-loss exits not yet sold: RELIANCE").contains("09:15");
    }

    @Test
    @DisplayName("auto orders are counted from IST midnight, expressed in the JVM's zone (UTC)")
    void autoOrdersFromIstMidnight() {
        AutopilotStatusReport report = report();
        report.block(config(true), List.of());

        org.mockito.Mockito.verify(positions).countByUserIdAndEntrySourceAndOpenedAtAfter(1L, EntrySource.AUTO,
                java.time.LocalDateTime.of(2026, 12, 15, 18, 30));
    }
}
