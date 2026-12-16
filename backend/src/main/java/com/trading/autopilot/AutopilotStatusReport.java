package com.trading.autopilot;

import com.trading.common.MarketHours;
import com.trading.portfolio.HoldingsReconciler;
import com.trading.portfolio.PortfolioScheduler;
import com.trading.portfolio.jobs.JobRun;
import com.trading.portfolio.jobs.JobRunRepository;
import com.trading.signals.EntrySource;
import com.trading.signals.PositionRepository;
import com.trading.users.UserConfig;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.scheduling.support.CronExpression;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.List;

/**
 * The "Autopilot" block of the 15:45 summary: did today's jobs actually run? On Render's free plan the
 * server sleeps unless kept awake, and a sleeping server misses ticks silently; comparing recorded runs
 * ({@code job_runs}) with each job's cron makes that visible. Job health is the same for every user, so
 * it is computed once per summary; the per-user part is small.
 */
@Component
public class AutopilotStatusReport {

    /** One or two missed ticks happen on a deploy or restart; more than that is worth a warning. */
    static final int MISSED_RUNS_TOLERATED = 1;
    /** Ticks in the last minute may still be running when the summary is built. */
    private static final Duration IN_FLIGHT = Duration.ofMinutes(1);

    private final JobRunRepository jobRuns;
    private final PositionRepository positions;
    private final Clock clock;

    @Autowired
    public AutopilotStatusReport(JobRunRepository jobRuns, PositionRepository positions) {
        this(jobRuns, positions, Clock.system(MarketHours.IST));
    }

    AutopilotStatusReport(JobRunRepository jobRuns, PositionRepository positions, Clock clock) {
        this.jobRuns = jobRuns;
        this.positions = positions;
        this.clock = clock;
    }

    /** Today's run count of one job against its schedule. */
    public record JobHealth(String label, long ran, long expected, long errors) {
        boolean missing() { return expected - ran > MISSED_RUNS_TOLERATED; }
    }

    /** Health of the jobs autopilot depends on, for today up to now. */
    public List<JobHealth> todaysJobHealth() {
        ZonedDateTime now = ZonedDateTime.now(clock).withZoneSameInstant(MarketHours.IST);
        ZonedDateTime cutoff = now.minus(IN_FLIGHT);
        ZonedDateTime startOfDay = now.toLocalDate().atStartOfDay(MarketHours.IST);
        return List.of(
                health("Trade loop", "core-loop", PortfolioScheduler.CORE_LOOP_CRON, startOfDay, cutoff),
                health("Fill checks", "fill-check", PortfolioScheduler.FILL_CHECK_CRON, startOfDay, cutoff),
                health("Holdings checks", "holdings-reconcile", HoldingsReconciler.HOLDINGS_CRON, startOfDay, cutoff));
    }

    /** The block for one user's summary. */
    public String block(UserConfig config, List<JobHealth> health) {
        LocalDateTime startOfDay = ZonedDateTime.now(clock).withZoneSameInstant(MarketHours.IST)
                .toLocalDate().atStartOfDay();
        long autoOrders = positions.countByUserIdAndEntrySourceAndOpenedAtAfter(
                config.getUser().getId(), EntrySource.AUTO, startOfDay);
        boolean connected = Boolean.TRUE.equals(config.getZerodhaConnected());

        StringBuilder sb = new StringBuilder("Autopilot\n");
        sb.append("Zerodha: ").append(connected ? "connected ✓" : "not connected ✗").append('\n');
        if (Boolean.TRUE.equals(config.getTradingPaused())) sb.append("Trading: paused\n");
        sb.append("Auto orders placed today: ").append(autoOrders).append('\n');
        sb.append("Runs: ");
        List<String> parts = new ArrayList<>();
        for (JobHealth h : health) parts.add(h.label().toLowerCase() + " " + h.ran() + "/" + h.expected());
        sb.append(String.join(" · ", parts));
        for (JobHealth h : health) {
            if (h.missing()) {
                sb.append("\n⚠ ").append(h.label()).append(" ran ").append(h.ran()).append('/').append(h.expected())
                        .append(" times — the server may have been asleep (check the keep-alive).");
            }
            if (h.errors() > 0) {
                sb.append("\n⚠ ").append(h.label()).append(": ").append(h.errors())
                        .append(" run(s) failed — see the server logs.");
            }
        }
        return sb.toString();
    }

    private JobHealth health(String label, String job, String cron, ZonedDateTime from, ZonedDateTime to) {
        LocalDateTime fromLocal = from.toLocalDateTime();
        LocalDateTime toLocal = to.toLocalDateTime();
        return new JobHealth(label,
                jobRuns.countByJobAndRanAtBetween(job, fromLocal, toLocal),
                expectedTicks(cron, from, to),
                jobRuns.countByJobAndOutcomeAndRanAtBetween(job, JobRun.Outcome.ERROR, fromLocal, toLocal));
    }

    /** How many times {@code cron} fires in (from, to]. */
    static long expectedTicks(String cron, ZonedDateTime from, ZonedDateTime to) {
        CronExpression expression = CronExpression.parse(cron);
        long count = 0;
        ZonedDateTime next = expression.next(from.minusSeconds(1));
        while (next != null && !next.isAfter(to)) {
            count++;
            next = expression.next(next);
        }
        return count;
    }
}
