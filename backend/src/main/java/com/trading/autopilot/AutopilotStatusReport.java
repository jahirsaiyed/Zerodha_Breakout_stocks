package com.trading.autopilot;

import com.trading.common.MarketHours;
import com.trading.portfolio.HoldingsReconciler;
import com.trading.portfolio.PortfolioScheduler;
import com.trading.portfolio.jobs.JobRun;
import com.trading.portfolio.jobs.JobRunRepository;
import com.trading.signals.EntrySource;
import com.trading.signals.Position;
import com.trading.signals.PositionRepository;
import com.trading.signals.PositionStatus;
import com.trading.users.UserConfig;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.scheduling.support.CronExpression;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Duration;
import java.time.ZoneId;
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

    /**
     * A deploy or a cold start can miss a tick or two (more for the 5-minute fill check); more than about 5%
     * of a day's ticks, and at least two, means the server slept.
     */
    static long missedRunsTolerated(long expected) {
        return Math.max(1, expected / 20);
    }
    /** Ticks in the last minute may still be running when the summary is built. */
    private static final Duration IN_FLIGHT = Duration.ofMinutes(1);

    private final JobRunRepository jobRuns;
    private final PositionRepository positions;
    private final Clock clock;
    private final ZoneId jvmZone;

    @Autowired
    public AutopilotStatusReport(JobRunRepository jobRuns, PositionRepository positions) {
        this(jobRuns, positions, Clock.system(MarketHours.IST), ZoneId.systemDefault());
    }

    AutopilotStatusReport(JobRunRepository jobRuns, PositionRepository positions, Clock clock, ZoneId jvmZone) {
        this.jobRuns = jobRuns;
        this.positions = positions;
        this.clock = clock;
        this.jvmZone = jvmZone;
    }

    /** Today's run count of one job against its schedule. */
    public record JobHealth(String label, long ran, long expected, long errors) {
        boolean missing() { return expected - ran > missedRunsTolerated(expected); }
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
        // openedAt is written in the JVM's zone (UTC on Render): compare against IST midnight in that zone.
        LocalDateTime startOfDay = ZonedDateTime.now(clock).withZoneSameInstant(MarketHours.IST)
                .toLocalDate().atStartOfDay(MarketHours.IST)
                .withZoneSameInstant(jvmZone).toLocalDateTime();
        long autoOrders = positions.countByUserIdAndEntrySourceAndOpenedAtAfter(
                config.getUser().getId(), EntrySource.AUTO, startOfDay);
        boolean connected = Boolean.TRUE.equals(config.getZerodhaConnected());

        StringBuilder sb = new StringBuilder("Autopilot\n");
        sb.append("Zerodha: ").append(connected ? "connected ✓" : "not connected ✗").append('\n');
        if (Boolean.TRUE.equals(config.getTradingPaused())) sb.append("Trading: paused\n");
        sb.append("Auto orders placed today: ").append(autoOrders).append('\n');
        List<String> slDue = positions.findByUserIdAndStatusAndSlExitDueAtIsNotNull(
                config.getUser().getId(), PositionStatus.ACTIVE).stream().map(Position::getSymbol).toList();
        if (!slDue.isEmpty()) {
            sb.append("⚠ Stop-loss exits not yet sold: ").append(String.join(", ", slDue))
                    .append(" — the app retries from 09:15 on the next trading day.\n");
        }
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
        List<LocalDateTime> runs = jobRuns.findRunTimes(job, fromLocal, toLocal);
        List<ZonedDateTime> ticks = ticks(cron, from, to);
        return new JobHealth(label,
                coveredTicks(ticks, runs),
                ticks.size(),
                jobRuns.countByJobAndOutcomeAndRanAtBetween(job, JobRun.Outcome.ERROR, fromLocal, toLocal));
    }

    /** How many times {@code cron} fires in [from, to]. */
    static long expectedTicks(String cron, ZonedDateTime from, ZonedDateTime to) {
        return ticks(cron, from, to).size();
    }

    private static List<ZonedDateTime> ticks(String cron, ZonedDateTime from, ZonedDateTime to) {
        CronExpression expression = CronExpression.parse(cron);
        List<ZonedDateTime> ticks = new ArrayList<>();
        ZonedDateTime next = expression.next(from.minusSeconds(1));
        while (next != null && !next.isAfter(to)) {
            ticks.add(next);
            next = expression.next(next);
        }
        return ticks;
    }

    /**
     * Ticks with at least one recorded run between them and the next tick. Counting slots rather than rows means
     * an extra run (a startup catch-up) can't hide a missed tick elsewhere in the day; a catch-up only counts for
     * the slot it actually ran in.
     */
    static long coveredTicks(List<ZonedDateTime> ticks, List<LocalDateTime> runs) {
        long covered = 0;
        for (int i = 0; i < ticks.size(); i++) {
            LocalDateTime start = ticks.get(i).toLocalDateTime();
            LocalDateTime end = i + 1 < ticks.size() ? ticks.get(i + 1).toLocalDateTime() : LocalDateTime.MAX;
            if (runs.stream().anyMatch(r -> !r.isBefore(start) && r.isBefore(end))) covered++;
        }
        return covered;
    }
}
