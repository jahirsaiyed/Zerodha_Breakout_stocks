package com.trading.portfolio;

import com.trading.broker.BrokerAdapter;
import com.trading.broker.BrokerAdapterFactory;
import com.trading.broker.BrokerException;
import com.trading.broker.BrokerTokenException;
import com.trading.broker.Holding;
import com.trading.broker.SellFill;
import com.trading.common.MarketHours;
import com.trading.notifications.NotificationService;
import com.trading.portfolio.PortfolioEngine.GttCheck;
import com.trading.portfolio.jobs.RecordedJob;
import com.trading.signals.Position;
import com.trading.signals.PositionStatus;
import com.trading.users.UserConfig;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.text.DecimalFormat;
import java.time.Clock;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Detects ACTIVE positions whose shares were sold directly in Kite and records the exit,
 * so they don't stay ACTIVE forever. Per user, under that user's {@link UserTradeLock}:
 * <ol>
 *   <li>Run the target-GTT reconcile first, so a triggered (partial) target is booked by
 *       {@link PortfolioEngine#reconcileGtt} and never counted a second time here. Positions whose
 *       GTT triggered or couldn't be checked are left for the next run.</li>
 *   <li>Held = holdings (incl. T1) + today's net delivery (CNC) quantity.</li>
 *   <li>Two-check rule: a shortfall is acted on only when the next run sees the same held quantity.</li>
 * </ol>
 * Guards: broker failure or an all-empty response skips the user. In {@link Mode#REPORT} (the default)
 * nothing is changed — the user is told what would be recorded, to validate Kite's numbers first.
 */
@Slf4j
@Component
public class HoldingsReconciler {

    /** Shared with the daily summary's Autopilot block. */
    public static final String HOLDINGS_CRON = "0 10,40 9-15 * * MON-FRI";


    public enum Mode { REPORT, APPLY }

    /** Short: every user is reconciled on the single scheduler thread; a skipped user is retried next run. */
    private static final Duration LOCK_WAIT = Duration.ofSeconds(10);

    private final PortfolioDbService db;
    private final BrokerAdapterFactory brokerAdapterFactory;
    private final PortfolioEngine engine;
    private final UserTradeLock tradeLock;
    private final NotificationService notifications;
    private final MarketHours marketHours;
    private final Clock clock;
    private final Mode mode;

    /** positionId → held quantity already reported (REPORT mode / no-price), so each finding is sent once. */
    private final Map<Long, Integer> reported = new ConcurrentHashMap<>();

    @Autowired
    public HoldingsReconciler(PortfolioDbService db, BrokerAdapterFactory brokerAdapterFactory,
                              PortfolioEngine engine, UserTradeLock tradeLock,
                              NotificationService notifications, MarketHours marketHours,
                              @Value("${autopilot.holdings-reconcile.mode:REPORT}") String mode) {
        this(db, brokerAdapterFactory, engine, tradeLock, notifications, marketHours,
                Clock.system(MarketHours.IST), parseMode(mode));
    }

    HoldingsReconciler(PortfolioDbService db, BrokerAdapterFactory brokerAdapterFactory,
                       PortfolioEngine engine, UserTradeLock tradeLock,
                       NotificationService notifications, MarketHours marketHours,
                       Clock clock, Mode mode) {
        this.db = db;
        this.brokerAdapterFactory = brokerAdapterFactory;
        this.engine = engine;
        this.tradeLock = tradeLock;
        this.notifications = notifications;
        this.marketHours = marketHours;
        this.clock = clock;
        this.mode = mode;
        log.info("[HOLDINGS] reconciler mode={}", mode);
    }

    /** Unknown values fall back to REPORT (never silently to APPLY) instead of failing startup. */
    static Mode parseMode(String value) {
        try {
            return Mode.valueOf(value.trim().toUpperCase(java.util.Locale.ROOT));
        } catch (IllegalArgumentException | NullPointerException e) {
            log.warn("[HOLDINGS] unknown autopilot.holdings-reconcile.mode '{}' — using REPORT", value);
            return Mode.REPORT;
        }
    }

    /** :10 and :40 past each hour, 09:40–15:10 IST (offset from the :00/:30 GTT reconcile). */
    @RecordedJob("holdings-reconcile")
    @Scheduled(cron = HOLDINGS_CRON, zone = "Asia/Kolkata")
    public void reconcileDuringMarket() {
        if (!marketHours.isOpenNow()) return;
        reconcileAll(false);
    }

    /** Once after close, with the daily "holdings check" line. */
    @RecordedJob("holdings-reconcile-eod")
    @Scheduled(cron = "0 40 15 * * MON-FRI", zone = "Asia/Kolkata")
    public void reconcileAfterClose() {
        reconcileAll(true);
    }

    public void reconcileAll(boolean sendDailyLine) {
        for (UserConfig config : db.getConnectedUsers()) {
            Long userId = config.getUser().getId();
            try {
                boolean ran = tradeLock.tryRun(userId, LOCK_WAIT, () -> reconcileUser(config, sendDailyLine));
                if (!ran) log.info("[HOLDINGS] user={} skipped — another run holds the lock", userId);
            } catch (BrokerTokenException e) {
                log.info("[HOLDINGS] user={} skipped — token expired", userId);
            } catch (RuntimeException e) {
                log.error("[HOLDINGS] user={} error: {}", userId, e.getMessage(), e);
            }
        }
    }

    private void reconcileUser(UserConfig config, boolean sendDailyLine) {
        Long userId = config.getUser().getId();
        List<Position> active = db.getPositionsByStatus(userId, PositionStatus.ACTIVE);
        if (active.isEmpty()) return;

        BrokerAdapter broker = brokerAdapterFactory.forUser(config);
        Set<Long> unsettled = reconcileTargetsFirst(active, broker);

        Snapshot snapshot;
        try {
            snapshot = snapshot(broker);
        } catch (BrokerTokenException e) {
            throw e;
        } catch (BrokerException e) {
            log.warn("[HOLDINGS] user={} skipped — could not fetch holdings: {}", userId, e.getMessage());
            return;
        }
        if (snapshot.held().isEmpty()) {
            log.warn("[HOLDINGS] user={} skipped — Kite returned no holdings or day positions while {} position(s) are ACTIVE",
                    userId, active.size());
            return;
        }

        Map<String, Long> perSymbol = active.stream()
                .collect(Collectors.groupingBy(Position::getSymbol, Collectors.counting()));
        int matched = 0;
        int differing = 0;
        for (Position pos : active) {
            if (unsettled.contains(pos.getId())) continue;
            if (pos.getSlExitOrderId() != null) {
                // The app's own stop-loss sell is working: StopLossExitService records how it fills.
                log.info("[HOLDINGS] user={} pos={} skipped — stop-loss sell in progress", userId, pos.getId());
                continue;
            }
            if (perSymbol.get(pos.getSymbol()) > 1) {
                log.warn("[HOLDINGS] user={} symbol={} has {} ACTIVE positions — skipped (ambiguous)",
                        userId, pos.getSymbol(), perSymbol.get(pos.getSymbol()));
                continue;
            }
            try {
                if (checkPosition(userId, broker, snapshot, pos)) matched++;
                else differing++;
            } catch (BrokerTokenException e) {
                throw e;
            } catch (RuntimeException e) {
                log.error("[HOLDINGS] user={} pos={} error: {}", userId, pos.getId(), e.getMessage(), e);
            }
        }

        if (sendDailyLine) {
            notifications.notifyUser(userId, dailyLine(matched, active.size(), differing));
        }
    }

    /** Returns true when Kite holds at least the position's quantity. */
    private boolean checkPosition(Long userId, BrokerAdapter broker, Snapshot snapshot, Position pos) {
        int held = Math.max(0, snapshot.held().getOrDefault(pos.getSymbol(), 0));
        if (held >= pos.getQuantity()) {
            if (pos.getExitSuspectedAt() != null) db.clearExitSuspected(pos.getId());
            reported.remove(pos.getId());
            return true;
        }
        boolean confirmed = pos.getExitSuspectedAt() != null
                && Integer.valueOf(held).equals(pos.getExitSuspectedQty());
        if (!confirmed) {
            db.markExitSuspected(pos.getId(), held, now());
            log.info("[HOLDINGS] user={} pos={} symbol={} qty={} held={} — suspected, will confirm next run",
                    userId, pos.getId(), pos.getSymbol(), pos.getQuantity(), held);
            return false;
        }
        recordSale(userId, broker, snapshot, pos, held);
        return false;
    }

    /** Runs the GTT reconcile for each position with a target; returns ids not safe to compare this run. */
    private Set<Long> reconcileTargetsFirst(List<Position> active, BrokerAdapter broker) {
        Set<Long> unsettled = new HashSet<>();
        for (Position pos : active) {
            if (pos.getGttOrderId() == null) continue;
            GttCheck check;
            try {
                check = engine.reconcileGtt(pos, broker);
            } catch (BrokerTokenException e) {
                throw e;
            } catch (RuntimeException e) {
                log.error("[HOLDINGS] pos={} GTT check failed: {}", pos.getId(), e.getMessage(), e);
                check = GttCheck.UNKNOWN;
            }
            if (check != GttCheck.NOT_TRIGGERED) unsettled.add(pos.getId());
        }
        return unsettled;
    }

    private Snapshot snapshot(BrokerAdapter broker) {
        Map<String, Integer> held = new HashMap<>();
        Map<String, BigDecimal> ltp = new HashMap<>();
        for (Holding h : broker.getHoldings()) {
            held.merge(h.symbol(), h.quantity(), Integer::sum);
            if (h.lastPrice() != null && h.lastPrice().signum() > 0) ltp.put(h.symbol(), h.lastPrice());
        }
        broker.getCncDayNetQuantities().forEach((symbol, qty) -> held.merge(symbol, qty, Integer::sum));
        return new Snapshot(held, ltp);
    }

    private void recordSale(Long userId, BrokerAdapter broker, Snapshot snapshot, Position stale, int held) {
        // The list was loaded before the broker calls: act only on the position as it is now.
        Optional<Position> current = db.getPositionById(stale.getId())
                .filter(p -> p.getStatus() == PositionStatus.ACTIVE && p.getQuantity() == stale.getQuantity());
        if (current.isEmpty()) {
            log.info("[HOLDINGS] pos={} changed during this run — re-checking next run", stale.getId());
            return;
        }
        Position pos = current.get();
        int soldQty = pos.getQuantity() - held;
        Optional<SellFill> sells = safely(() -> broker.getTodaysExternalSells(pos.getSymbol()));

        // A symbol missing from Kite's data is only evidence of a sale if Kite shows a sell of it today.
        // Otherwise it may be a partial Kite response or a renamed symbol — never close on that.
        if (!snapshot.held().containsKey(pos.getSymbol()) && sells.isEmpty()) {
            notifyOnce(userId, pos, held, pos.getSymbol() + " isn't in your Kite holdings and there's no sale of it today. "
                    + "Nothing was changed — if you sold it, record the exit from Positions.");
            return;
        }

        // Kite's own price is used only when today's sells account for exactly the shares that left.
        boolean exact = sells.isPresent() && sells.get().quantity() == soldQty;
        Optional<BigDecimal> price = exact
                ? Optional.of(sells.get().avgPrice())
                : lastPrice(broker, snapshot, pos.getSymbol()).or(() -> sells.map(SellFill::avgPrice));
        if (price.isEmpty()) {
            notifyOnce(userId, pos, held, pos.getSymbol()
                    + " looks sold in Kite but no price is available — record it from Positions.");
            return;
        }
        boolean estimated = !exact;

        String summary = describe(pos, held, soldQty, price.get(), estimated);
        if (mode == Mode.REPORT) {
            notifyOnce(userId, pos, held, "Would record: " + summary + " — no change made (report-only mode).");
            return;
        }

        if (held == 0) {
            engine.recordManualExit(pos.getId(), price.get());
            if (estimated) db.markExitPriceEstimated(pos.getId());
        } else {
            engine.recordRemoveQuantity(pos.getId(), soldQty, price.get());
        }
        db.clearExitSuspected(pos.getId());
        reported.remove(pos.getId());
        log.info("[HOLDINGS] user={} pos={} recorded: {}", userId, pos.getId(), summary);
        notifications.notifyUser(userId, summary);
    }

    private Optional<BigDecimal> lastPrice(BrokerAdapter broker, Snapshot snapshot, String symbol) {
        BigDecimal fromHoldings = snapshot.ltp().get(symbol);
        if (fromHoldings != null) return Optional.of(fromHoldings);
        return safely(() -> Optional.ofNullable(broker.getQuotes(List.of(symbol)).get(symbol)));
    }

    private static <T> Optional<T> safely(java.util.function.Supplier<Optional<T>> call) {
        try {
            return call.get();
        } catch (BrokerTokenException e) {
            throw e;
        } catch (BrokerException e) {
            return Optional.empty();
        }
    }

    private void notifyOnce(Long userId, Position pos, int held, String message) {
        Integer previous = reported.put(pos.getId(), held);
        if (previous != null && previous == held) return;
        notifications.notifyUser(userId, message);
    }

    private static String describe(Position pos, int held, int soldQty, BigDecimal price, boolean estimated) {
        String priceText = "₹" + money(price) + (estimated ? " (estimated price)" : "");
        if (held == 0) {
            BigDecimal pnl = price.subtract(pos.getAvgEntryPrice()).multiply(BigDecimal.valueOf(pos.getQuantity()));
            return "Detected " + pos.getSymbol() + " sold in Kite — exit @ " + priceText
                    + " (P&L ₹" + signedMoney(pnl) + ")";
        }
        return "Detected " + soldQty + " of " + pos.getQuantity() + " " + pos.getSymbol()
                + " sold in Kite @ " + priceText + " — position now " + held;
    }

    private String dailyLine(int matched, int total, int differing) {
        String modeText = mode == Mode.REPORT ? " (report-only)" : "";
        String line = "Holdings check" + modeText + ": " + matched + " of " + total + " position(s) match Kite";
        return differing > 0 ? line + ", " + differing + " differ" : line;
    }

    private LocalDateTime now() {
        return LocalDateTime.now(clock.withZone(MarketHours.IST));
    }

    private static String money(BigDecimal v) {
        return new DecimalFormat("#,##0.00").format(v.setScale(2, RoundingMode.HALF_UP));
    }

    private static String signedMoney(BigDecimal v) {
        return (v.signum() >= 0 ? "+" : "-") + money(v.abs());
    }

    private record Snapshot(Map<String, Integer> held, Map<String, BigDecimal> ltp) {}
}
