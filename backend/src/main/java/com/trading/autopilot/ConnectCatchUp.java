package com.trading.autopilot;

import com.trading.common.MarketHours;
import com.trading.notifications.NotificationService;
import com.trading.portfolio.PortfolioEngine;
import com.trading.portfolio.jobs.JobRunRecorder;
import com.trading.zerodha.events.ZerodhaConnectedEvent;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.TaskScheduler;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionalEventListener;

import java.time.Clock;
import java.time.Duration;
import java.time.ZonedDateTime;

/**
 * Right after a user connects Zerodha: confirm on Telegram and, during market hours, run their trade
 * loop at once instead of waiting for the next 15-minute tick (the "token expired" catch-up).
 * Before the open the 09:15 run picks everything up; after the close there is nothing to do.
 */
@Slf4j
@Component
public class ConnectCatchUp {

    /** Lets the callback's transaction and redirect finish before the run starts. */
    static final Duration DELAY = Duration.ofSeconds(5);

    private final boolean enabled;
    private final TaskScheduler scheduler;
    private final PortfolioEngine engine;
    private final NotificationService notifications;
    private final JobRunRecorder jobRuns;
    private final Clock clock;

    @Autowired
    public ConnectCatchUp(@Value("${autopilot.event-trading:true}") boolean enabled, TaskScheduler scheduler,
                          PortfolioEngine engine, NotificationService notifications, JobRunRecorder jobRuns) {
        this(enabled, scheduler, engine, notifications, jobRuns, Clock.systemUTC());
    }

    ConnectCatchUp(boolean enabled, TaskScheduler scheduler, PortfolioEngine engine,
                   NotificationService notifications, JobRunRecorder jobRuns, Clock clock) {
        this.enabled = enabled;
        this.scheduler = scheduler;
        this.engine = engine;
        this.notifications = notifications;
        this.jobRuns = jobRuns;
        this.clock = clock;
    }

    /**
     * Runs after the callback commits. Nothing happens on the request thread: the Telegram message and the
     * run go to the scheduler, so a slow Telegram can't delay the redirect and the message isn't sent from
     * inside an already-committed transaction.
     */
    @TransactionalEventListener(fallbackExecution = true)
    public void onConnected(ZerodhaConnectedEvent event) {
        ZonedDateTime now = ZonedDateTime.now(clock).withZoneSameInstant(MarketHours.IST);
        scheduler.schedule(() -> handle(event.userId(), now), now.toInstant());
    }

    private void handle(Long userId, ZonedDateTime now) {
        try {
            if (enabled && MarketHours.isOpen(now.plus(DELAY))) {
                notifications.notifyUser(userId, "Zerodha connected. Autopilot is checking your signals now.");
                scheduler.schedule(() -> runFor(userId), now.plus(DELAY).toInstant());
            } else if (MarketHours.isTradingDay(now) && now.toLocalTime().isBefore(MarketHours.OPEN)) {
                notifications.notifyUser(userId, "Zerodha connected. Autopilot starts at 09:15.");
            } else {
                notifications.notifyUser(userId, "Zerodha connected.");
            }
        } catch (RuntimeException e) {
            log.error("[AUTOPILOT] user={} connect catch-up failed: {}", userId, e.getMessage(), e);
        }
    }

    private void runFor(Long userId) {
        try {
            jobRuns.record("connect-catch-up", () -> engine.runCoreLoopForUserId(userId));
        } catch (RuntimeException e) {
            log.error("[AUTOPILOT] user={} catch-up run failed: {}", userId, e.getMessage(), e);
        }
    }
}
