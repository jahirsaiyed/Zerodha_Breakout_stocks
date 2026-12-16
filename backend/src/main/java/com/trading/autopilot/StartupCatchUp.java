package com.trading.autopilot;

import com.trading.common.MarketHours;
import com.trading.instagram.InstagramAutoAddScheduler;
import com.trading.portfolio.HoldingsReconciler;
import com.trading.portfolio.PortfolioScheduler;
import com.trading.portfolio.jobs.JobRun;
import com.trading.portfolio.jobs.JobRunRepository;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.TaskScheduler;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.DayOfWeek;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZonedDateTime;
import java.util.Optional;

/**
 * After a restart or a wake-up from Render's free-plan sleep, catches up on what the sleeping server
 * missed instead of waiting for the next tick: fills, GTT exits, Kite sales and a trade run during
 * market hours; today's closing-basis stop-loss checks just after the close; the nightly Instagram
 * auto-add. Runs once, shortly after startup, on the shared scheduler thread (never alongside a job).
 * Each step goes through the scheduled method's bean, so it is recorded in {@code job_runs} like a tick.
 */
@Slf4j
@Component
public class StartupCatchUp {

    static final Duration DELAY = Duration.ofSeconds(30);
    private static final LocalTime SL_DAILY_AT = LocalTime.of(15, 25);
    private static final LocalTime SL_CLOSE_AT = LocalTime.of(15, 32);
    private static final int HOURLY_CHECK_MINUTE = 16;
    private static final int FIRST_HOURLY_CHECK = 10;
    private static final int LAST_HOURLY_CHECK = 15;
    static final Duration HOURLY_CATCH_UP_FOR = Duration.ofMinutes(15);
    private static final LocalTime INSTAGRAM_AT = LocalTime.of(2, 30);

    private final boolean eventTrading;
    private final TaskScheduler scheduler;
    private final PortfolioScheduler portfolio;
    private final HoldingsReconciler holdings;
    private final InstagramAutoAddScheduler instagram;
    private final JobRunRepository jobRuns;
    private final Clock clock;

    @Autowired
    public StartupCatchUp(@Value("${autopilot.event-trading:true}") boolean eventTrading, TaskScheduler scheduler,
                          PortfolioScheduler portfolio, HoldingsReconciler holdings,
                          InstagramAutoAddScheduler instagram, JobRunRepository jobRuns) {
        this(eventTrading, scheduler, portfolio, holdings, instagram, jobRuns, Clock.systemUTC());
    }

    StartupCatchUp(boolean eventTrading, TaskScheduler scheduler, PortfolioScheduler portfolio,
                   HoldingsReconciler holdings, InstagramAutoAddScheduler instagram, JobRunRepository jobRuns,
                   Clock clock) {
        this.eventTrading = eventTrading;
        this.scheduler = scheduler;
        this.portfolio = portfolio;
        this.holdings = holdings;
        this.instagram = instagram;
        this.jobRuns = jobRuns;
        this.clock = clock;
    }

    @EventListener(ApplicationReadyEvent.class)
    public void onReady() {
        scheduler.schedule(this::catchUp, clock.instant().plus(DELAY));
    }

    void catchUp() {
        ZonedDateTime now = ZonedDateTime.now(clock).withZoneSameInstant(MarketHours.IST);
        log.info("[CATCH-UP] after startup at {}", now.toLocalTime().withNano(0));
        if (MarketHours.isOpen(now)) {
            step("fill check", portfolio::checkOrderFills);
            step("stop-loss exits", portfolio::processStopLossExits); // sells left due before the restart
            step("GTT reconcile", portfolio::reconcileGttExits);
            step("holdings check", holdings::reconcileDuringMarket);
            missedHourlyClose(now).ifPresent(close -> {
                if (!ranSince("sl-hourly", close)) step("hourly stop-loss check", portfolio::checkHourlyStopLoss);
            });
            if (eventTrading) step("trade run", portfolio::runCoreLoop);
        }
        if (MarketHours.isTradingDay(now)) catchUpDailyStopLoss(now);
        if (!now.toLocalTime().isBefore(INSTAGRAM_AT) && !ranToday("instagram-auto-add", now)) {
            step("Instagram auto-add", instagram::addRecentSetups); // itself checks an admin opted in
        }
    }

    /**
     * Before 15:32 the daily (and Friday weekly) check sells while the market is open; from 15:32 on, the
     * close check only marks breaches due for 09:15. The LTP stays at the close all evening, so the close
     * check can still be caught up until midnight.
     */
    private void catchUpDailyStopLoss(ZonedDateTime now) {
        boolean friday = now.getDayOfWeek() == DayOfWeek.FRIDAY;
        if (inWindow(now, SL_DAILY_AT, SL_CLOSE_AT)) {
            if (!ranToday("sl-daily", now)) step("daily stop-loss check", portfolio::checkDailyStopLoss);
            if (friday && !ranToday("sl-weekly", now)) step("weekly stop-loss check", portfolio::checkWeeklyStopLoss);
        } else if (!now.toLocalTime().isBefore(SL_CLOSE_AT) && !ranToday("sl-close", now)) {
            step("closing stop-loss check", portfolio::checkClosingStopLoss);
        }
    }

    /**
     * The hourly candle close (hh:16) a check is still worth catching up: the latest one, if it is less
     * than {@link #HOURLY_CATCH_UP_FOR} ago. Later than that the LTP has moved too far from the close.
     */
    static Optional<LocalDateTime> missedHourlyClose(ZonedDateTime now) {
        LocalTime t = now.toLocalTime();
        LocalTime close = LocalTime.of(t.getHour(), HOURLY_CHECK_MINUTE);
        if (t.isBefore(close)) close = close.minusHours(1);
        if (close.getHour() < FIRST_HOURLY_CHECK || close.getHour() > LAST_HOURLY_CHECK) return Optional.empty();
        if (!t.isBefore(close.plus(HOURLY_CATCH_UP_FOR))) return Optional.empty();
        return Optional.of(now.toLocalDate().atTime(close));
    }

    private boolean ranSince(String job, LocalDateTime since) {
        return jobRuns.existsByJobAndOutcomeAndRanAtAfter(job, JobRun.Outcome.OK, since.minusSeconds(1));
    }

    private static boolean inWindow(ZonedDateTime now, LocalTime from, LocalTime until) {
        LocalTime t = now.toLocalTime();
        return !t.isBefore(from) && t.isBefore(until);
    }

    private boolean ranToday(String job, ZonedDateTime now) {
        return jobRuns.existsByJobAndOutcomeAndRanAtAfter(job, JobRun.Outcome.OK,
                now.toLocalDate().atStartOfDay());
    }

    private void step(String name, Runnable body) {
        try {
            body.run();
            log.info("[CATCH-UP] {} done", name);
        } catch (RuntimeException e) {
            log.error("[CATCH-UP] {} failed: {}", name, e.getMessage(), e);
        }
    }
}
