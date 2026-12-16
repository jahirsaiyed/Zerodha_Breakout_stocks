package com.trading.autopilot;

import com.trading.common.MarketHours;
import com.trading.notifications.NotificationService;
import com.trading.portfolio.PortfolioDbService;
import com.trading.portfolio.PortfolioEngine;
import com.trading.portfolio.jobs.JobRunRecorder;
import com.trading.signals.Signal;
import com.trading.signals.SignalRepository;
import com.trading.signals.SignalSource;
import com.trading.signals.SignalStatus;
import com.trading.signals.events.SignalCreatedEvent;
import com.trading.users.UserConfig;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.TaskScheduler;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionalEventListener;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Trades new or re-priced signals as soon as their grace period ends, instead of at the next
 * 15-minute tick. Signal events are batched for {@link #BATCH_WINDOW} (a sheet sync adding ten rows
 * gives one message and one run). Each affected user gets a "Queued for auto-trade" message with
 * {@code /skip} instructions; at grace end the normal core loop runs, which applies every usual rule
 * (slots, skips, closed signals, sizing, per-user lock).
 *
 * <p>Runs go through Spring's default single-threaded {@link TaskScheduler} on purpose: they queue
 * behind other scheduled jobs instead of racing them. {@code AUTOPILOT_EVENT_TRADING=false} turns this
 * off without a deploy; the scheduled loop keeps working.
 */
@Slf4j
@Component
public class AutopilotTradeTrigger {

    static final Duration BATCH_WINDOW = Duration.ofSeconds(30);
    /** Small margin so the run happens after every signal in the batch has left its grace period. */
    static final Duration RUN_MARGIN = Duration.ofSeconds(5);
    static final int MAX_LISTED = 20;
    private static final DateTimeFormatter HH_MM = DateTimeFormatter.ofPattern("HH:mm");

    private final boolean enabled;
    private final TaskScheduler scheduler;
    private final PortfolioEngine engine;
    private final PortfolioDbService db;
    private final SignalRepository signalRepository;
    private final EntryGrace grace;
    private final NotificationService notifications;
    private final JobRunRecorder jobRuns;
    private final Clock clock;

    private final Set<Long> pending = ConcurrentHashMap.newKeySet();
    private final AtomicBoolean flushScheduled = new AtomicBoolean();

    @Autowired
    public AutopilotTradeTrigger(@Value("${autopilot.event-trading:true}") boolean enabled,
                                 TaskScheduler scheduler, PortfolioEngine engine, PortfolioDbService db,
                                 SignalRepository signalRepository, EntryGrace grace,
                                 NotificationService notifications, JobRunRecorder jobRuns) {
        this(enabled, scheduler, engine, db, signalRepository, grace, notifications, jobRuns, Clock.systemUTC());
    }

    AutopilotTradeTrigger(boolean enabled, TaskScheduler scheduler, PortfolioEngine engine, PortfolioDbService db,
                          SignalRepository signalRepository, EntryGrace grace, NotificationService notifications,
                          JobRunRecorder jobRuns, Clock clock) {
        this.enabled = enabled;
        this.scheduler = scheduler;
        this.engine = engine;
        this.db = db;
        this.signalRepository = signalRepository;
        this.grace = grace;
        this.notifications = notifications;
        this.jobRuns = jobRuns;
        this.clock = clock;
    }

    /** After the saving transaction commits (or straight away when there was none). */
    @TransactionalEventListener(fallbackExecution = true)
    public void onSignalCreated(SignalCreatedEvent event) {
        if (!enabled || event.signalId() == null) return;
        pending.add(event.signalId());
        if (flushScheduled.compareAndSet(false, true)) {
            scheduler.schedule(this::flush, clock.instant().plus(BATCH_WINDOW));
        }
    }

    void flush() {
        flushScheduled.set(false); // an event arriving from here on starts a new batch
        Set<Long> ids = new HashSet<>();
        for (Long id : List.copyOf(pending)) {
            if (pending.remove(id)) ids.add(id);
        }
        try {
            announceAndSchedule(ids);
        } catch (RuntimeException e) {
            log.error("[AUTOPILOT] flush failed for signals {}: {}", ids, e.getMessage(), e);
        }
    }

    private void announceAndSchedule(Set<Long> ids) {
        List<Signal> signals = signalRepository.findAllById(ids).stream()
                .filter(s -> s.getStatus() == SignalStatus.ACTIVE)
                .sorted(Comparator.comparing(Signal::getId))
                .toList();
        if (signals.isEmpty()) return;

        ZonedDateTime runAt = signals.stream()
                .map(grace::tradableAtIst)
                .max(Comparator.naturalOrder())
                .map(t -> t.plus(RUN_MARGIN))
                .filter(t -> t.toInstant().isAfter(clock.instant()))
                .orElse(ZonedDateTime.now(clock).withZoneSameInstant(MarketHours.IST).plus(RUN_MARGIN));
        if (beforeTodaysOpen(runAt)) {
            // Grace ends before 09:15 on a trading day: the 09:05 message has gone, so announce now and
            // run just after the open (the 09:15 tick may already place it — the message is what matters).
            runAt = runAt.with(MarketHours.OPEN).plus(RUN_MARGIN);
        }
        if (!MarketHours.isOpen(runAt)) {
            log.info("[AUTOPILOT] {} signal(s) become tradable at {} — after the close, left to the next session "
                    + "(announced by its 09:05 message)", signals.size(), runAt.format(HH_MM));
            return;
        }

        Set<Long> batch = signals.stream().map(Signal::getId).collect(java.util.stream.Collectors.toSet());
        for (UserConfig config : db.getConnectedUsers()) {
            try {
                announce(config, batch, runAt);
            } catch (RuntimeException e) {
                log.error("[AUTOPILOT] user={} queue message failed: {}", config.getUser().getId(), e.getMessage(), e);
            }
        }
        scheduler.schedule(this::runNow, runAt.toInstant());
        log.info("[AUTOPILOT] {} signal(s) queued; trade run at {}", signals.size(), runAt.format(HH_MM));
    }

    private void announce(UserConfig config, Set<Long> batch, ZonedDateTime runAt) {
        if (Boolean.TRUE.equals(config.getTradingPaused()) || Boolean.TRUE.equals(config.getSyncPaused())) return;
        Long userId = config.getUser().getId();
        List<Signal> mine = db.getCandidateSignals(userId, db.getOccupiedSymbols(userId),
                        !Boolean.FALSE.equals(config.getAutoTradeInstagram()), batch).stream()
                .sorted(Comparator.comparing(Signal::getId))
                .toList();
        if (mine.isEmpty()) return;
        String message = queuedMessage(mine, runAt);
        if (config.getMaxPositions() != null && db.countActivePositions(userId) >= config.getMaxPositions()) {
            message += "\nAll " + config.getMaxPositions() + " slots are in use — it's only placed if one frees up first.";
        }
        notifications.notifyUser(userId, message);
    }

    private static boolean beforeTodaysOpen(ZonedDateTime at) {
        ZonedDateTime ist = at.withZoneSameInstant(MarketHours.IST);
        java.time.DayOfWeek day = ist.getDayOfWeek();
        return day != java.time.DayOfWeek.SATURDAY && day != java.time.DayOfWeek.SUNDAY
                && ist.toLocalTime().isBefore(MarketHours.OPEN);
    }

    static String queuedMessage(List<Signal> signals, ZonedDateTime runAt) {
        StringBuilder sb = new StringBuilder("Queued for auto-trade at ").append(runAt.format(HH_MM)).append(":\n");
        signals.stream().limit(MAX_LISTED).forEach(s -> sb
                .append("• #").append(s.getId()).append(' ').append(s.getSymbol())
                .append(" — entry ₹").append(plain(s.getEntryPrice()))
                .append(" · SL ₹").append(plain(s.getStopLoss()))
                .append(" · target ₹").append(plain(s.getTarget()))
                .append(" (").append(sourceLabel(s.getSource())).append(")\n"));
        if (signals.size() > MAX_LISTED) {
            sb.append("…and ").append(signals.size() - MAX_LISTED).append(" more\n");
        }
        Long example = signals.get(0).getId();
        return sb.append("Reply /skip ").append(example).append(" to leave one out (use its #number).").toString();
    }

    private void runNow() {
        if (!MarketHours.isOpen(ZonedDateTime.now(clock))) return;
        try {
            jobRuns.record("event-trade", engine::runCoreLoop);
        } catch (RuntimeException e) {
            log.error("[AUTOPILOT] event trade run failed: {}", e.getMessage(), e);
        }
    }

    private static String plain(BigDecimal value) {
        return value == null ? "–" : value.stripTrailingZeros().toPlainString();
    }

    private static String sourceLabel(SignalSource source) {
        if (source == null) return "Manual";
        return switch (source) {
            case GOOGLE_SHEET -> "Sheet";
            case INSTAGRAM -> "Instagram";
            default -> "Manual";
        };
    }
}
