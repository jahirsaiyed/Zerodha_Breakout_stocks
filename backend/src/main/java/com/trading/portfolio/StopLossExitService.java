package com.trading.portfolio;

import com.trading.broker.BrokerAdapter;
import com.trading.broker.BrokerAdapterFactory;
import com.trading.broker.BrokerException;
import com.trading.broker.BrokerNetworkException;
import com.trading.broker.BrokerOrderDetail;
import com.trading.broker.BrokerOrderStatus;
import com.trading.broker.BrokerTokenException;
import com.trading.broker.GttStatusResult;
import com.trading.common.MarketHours;
import com.trading.portfolio.events.ExitAlertEvent;
import com.trading.portfolio.events.PositionClosedEvent;
import com.trading.portfolio.events.StopLossCheckSkippedEvent;
import com.trading.signals.OrderStatus;
import com.trading.signals.Position;
import com.trading.signals.PositionStatus;
import com.trading.signals.StopLossBasis;
import com.trading.users.UserConfig;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;

/**
 * Closing-basis stop-loss exits (hourly / daily / weekly), built to finish even when a step fails.
 *
 * <p>Two halves:
 * <ul>
 *   <li>{@link #checkBasis} runs at each candle close: a position whose LTP is below its stop is marked
 *       <em>SL due</em>. The check itself needs no lock, so a busy trade loop can't make it miss a close.</li>
 *   <li>{@link #processDueExits} runs every few minutes while the market is open and walks each due
 *       position towards a confirmed sell: cancel the target GTT, place a protected sell for no more than
 *       the shares actually held, wait for the fill, re-price an order that hasn't filled, retry one that
 *       was rejected. The position is closed as CLOSED_SL only when the sell is known to have filled.</li>
 * </ul>
 * Never two sells at once: an order is placed only when none is recorded, and Zerodha's order book is
 * checked first for one placed but not recorded (a timeout or crash after the broker call).
 * A breach found after the close (the 15:32 check, or a sell still unfilled at 15:30) is sold from
 * 09:15 the next trading day. The user is alerted when an exit keeps failing, can't be confirmed, a
 * price is missing, or the Zerodha session has expired.
 */
@Slf4j
@Service
public class StopLossExitService {

    /** Failed attempts before the user is told the exit needs a look (it keeps retrying after that). */
    static final int ALERT_AFTER_ATTEMPTS = 3;
    /** A sell still open this long is cancelled and re-placed at a fresh price. */
    static final Duration ORDER_STALE_AFTER = Duration.ofMinutes(3);
    /** A sell whose state can't be read for this long is reported to the user. */
    static final Duration UNCONFIRMED_ALERT_AFTER = Duration.ofMinutes(15);
    /** Shares one scheduler thread with every job, so a busy user is retried on the next tick. */
    private static final Duration LOCK_WAIT = Duration.ofSeconds(10);

    private final PortfolioDbService db;
    private final BrokerAdapterFactory brokerAdapterFactory;
    private final LivePriceService livePriceService;
    private final UserTradeLock tradeLock;
    private final ApplicationEventPublisher events;
    private final MarketHours marketHours;
    private final Clock clock;

    /** Last day a "no price" alert went out per position, so an hourly check alerts at most once a day. */
    private final Map<Long, LocalDate> noPriceAlerted = new ConcurrentHashMap<>();
    /** Last day an "expired session" alert went out per position. */
    private final Map<Long, LocalDate> sessionAlerted = new ConcurrentHashMap<>();

    @Autowired
    public StopLossExitService(PortfolioDbService db, BrokerAdapterFactory brokerAdapterFactory,
                               LivePriceService livePriceService, UserTradeLock tradeLock,
                               ApplicationEventPublisher events, MarketHours marketHours) {
        this(db, brokerAdapterFactory, livePriceService, tradeLock, events, marketHours, Clock.systemDefaultZone());
    }

    StopLossExitService(PortfolioDbService db, BrokerAdapterFactory brokerAdapterFactory,
                        LivePriceService livePriceService, UserTradeLock tradeLock,
                        ApplicationEventPublisher events, MarketHours marketHours, Clock clock) {
        this.db = db;
        this.brokerAdapterFactory = brokerAdapterFactory;
        this.livePriceService = livePriceService;
        this.tradeLock = tradeLock;
        this.events = events;
        this.marketHours = marketHours;
        this.clock = clock;
    }

    // ── Candle-close check ───────────────────────────────────────────────────

    /**
     * Marks every ACTIVE position of this basis whose LTP is below its stop as SL due, then, if the
     * market is open, starts selling them straight away.
     */
    public void checkBasis(StopLossBasis basis) {
        List<Position> positions = db.getActivePositionsByBasis(basis);
        if (!positions.isEmpty()) {
            Map<Long, List<Position>> byUser = positions.stream()
                    .collect(Collectors.groupingBy(p -> p.getUser().getId()));
            log.info("[SL-{}] START — {} active position(s) across {} user(s)", basis, positions.size(), byUser.size());
            byUser.forEach((userId, own) -> checkUser(userId, own, basis));
            log.info("[SL-{}] DONE", basis);
        }
        if (marketHours.isOpenNow()) {
            processDueExits();
        }
    }

    private void checkUser(Long userId, List<Position> positions, StopLossBasis basis) {
        Optional<UserConfig> config = db.getUserConfigByUserId(userId);
        if (config.isEmpty()) return;
        try {
            BrokerAdapter broker = brokerAdapterFactory.forUser(config.get());
            List<String> symbols = positions.stream().map(Position::getSymbol).distinct().toList();
            Map<String, BigDecimal> prices = HeldPrices.fetch(broker, livePriceService, config.get(), symbols, "SL-" + basis);
            for (Position pos : positions) {
                try {
                    checkPosition(pos, prices, basis);
                } catch (RuntimeException e) {
                    log.error("[SL-{}] pos={} symbol={} error: {}", basis, pos.getId(), pos.getSymbol(), e.getMessage(), e);
                }
            }
        } catch (BrokerTokenException e) {
            log.warn("[SL-{}] user={} skipped — token expired", basis, userId);
            events.publishEvent(new StopLossCheckSkippedEvent(userId, basis, positions.size(),
                    "your Zerodha session has expired (reconnect it so stops are watched)"));
        } catch (RuntimeException e) {
            log.error("[SL-{}] user={} error: {}", basis, userId, e.getMessage(), e);
            events.publishEvent(new StopLossCheckSkippedEvent(userId, basis, positions.size(),
                    "of an unexpected error"));
        }
    }

    private void checkPosition(Position pos, Map<String, BigDecimal> prices, StopLossBasis basis) {
        if (pos.getSlExitDueAt() != null) return; // already being sold
        BigDecimal ltp = prices.get(pos.getSymbol());
        if (ltp == null) {
            log.warn("[SL-{}] no LTP for pos={} symbol={} — check skipped", basis, pos.getId(), pos.getSymbol());
            LocalDate today = now().toLocalDate();
            if (!today.equals(noPriceAlerted.put(pos.getId(), today))) {
                events.publishEvent(new ExitAlertEvent(pos.getId(), pos.getSymbol(),
                        "No live price for " + pos.getSymbol() + ", so its " + basis.name().toLowerCase()
                                + " stop-loss check was skipped. Check the price against your stop in Kite."));
            }
            return;
        }
        BigDecimal stop = effectiveStop(pos);
        if (ltp.compareTo(stop) >= 0) return;

        log.info("[SL-{}] TRIGGERED pos={} symbol={} ltp={} sl={} ({}) — exit due",
                basis, pos.getId(), pos.getSymbol(), ltp, stop, pos.getBreakevenSl() != null ? "breakeven" : "signal");
        db.markSlExitDue(pos.getId(), now());
    }

    private static BigDecimal effectiveStop(Position pos) {
        return pos.getBreakevenSl() != null ? pos.getBreakevenSl() : pos.getSignal().getStopLoss();
    }

    // ── Driving due exits to a confirmed sell ────────────────────────────────

    /** Advances every SL-due position one step. Does nothing while the market is closed. */
    public void processDueExits() {
        if (!marketHours.isOpenNow()) return;
        List<Position> due = db.getPositionsWithSlExitDue();
        if (due.isEmpty()) return;

        Map<Long, List<Position>> byUser = due.stream().collect(Collectors.groupingBy(p -> p.getUser().getId()));
        log.info("[SL-EXIT] {} exit(s) due across {} user(s)", due.size(), byUser.size());
        byUser.forEach(this::processUser);
    }

    private void processUser(Long userId, List<Position> positions) {
        try {
            boolean ran = tradeLock.tryRun(userId, LOCK_WAIT, () -> advanceAll(userId, positions));
            if (!ran) log.info("[SL-EXIT] user={} busy — retrying next tick", userId);
        } catch (BrokerTokenException e) {
            log.warn("[SL-EXIT] user={} token expired — {} exit(s) waiting", userId, positions.size());
            // Once a day per position, separately from the one-time "stuck" alert, so a later stuck exit
            // (after the user reconnects) is still reported.
            LocalDate today = now().toLocalDate();
            positions.stream()
                    .filter(p -> !today.equals(sessionAlerted.put(p.getId(), today)))
                    .forEach(p -> events.publishEvent(new ExitAlertEvent(p.getId(), p.getSymbol(),
                            "Stop-loss hit on " + p.getSymbol() + " but your Zerodha session has expired, so it"
                                    + " can't be sold. Reconnect Zerodha and the app will sell it, or sell it in Kite.")));
        } catch (RuntimeException e) {
            log.error("[SL-EXIT] user={} error: {}", userId, e.getMessage(), e);
        }
    }

    private void advanceAll(Long userId, List<Position> positions) {
        UserConfig config = db.getUserConfigByUserId(userId).orElse(null);
        if (config == null) return;
        BrokerAdapter broker = brokerAdapterFactory.forUser(config);
        for (Position stale : positions) {
            // The list was read before taking the lock: act on the position as it is now.
            Optional<Position> current = currentDue(stale.getId());
            if (current.isEmpty()) continue;
            try {
                advance(config, broker, current.get());
            } catch (BrokerTokenException e) {
                throw e;
            } catch (RuntimeException e) {
                log.error("[SL-EXIT] pos={} symbol={} error: {}", stale.getId(), stale.getSymbol(), e.getMessage(), e);
            }
        }
    }

    private Optional<Position> currentDue(Long positionId) {
        return db.getPositionById(positionId)
                .filter(p -> p.getStatus() == PositionStatus.ACTIVE && p.getSlExitDueAt() != null);
    }

    private void advance(UserConfig config, BrokerAdapter broker, Position pos) {
        if (pos.getSlExitOrderId() != null && !settleWorkingOrder(broker, pos)) {
            return; // still working, filled, or its state is unknown: never place a second sell beside it
        }
        Optional<Position> fresh = currentDue(pos.getId()).filter(p -> p.getSlExitOrderId() == null);
        if (fresh.isPresent()) placeSell(config, broker, fresh.get());
    }

    /**
     * Follows the working sell. Returns true when it has ended without filling completely and a new sell
     * may be placed; false when it filled (position closed), is still working, or can't be read.
     */
    private boolean settleWorkingOrder(BrokerAdapter broker, Position pos) {
        String orderId = pos.getSlExitOrderId();
        if (placedOnEarlierDay(pos)) {
            return settleFromHoldings(broker, pos);
        }
        Optional<BrokerOrderDetail> detail = orderDetail(broker, pos, orderId);
        if (detail.isEmpty() || detail.get().status() == BrokerOrderStatus.UNKNOWN) {
            alertIfUnconfirmed(pos);
            return false;
        }

        if (detail.get().status() == BrokerOrderStatus.PENDING) {
            if (!isStale(pos)) return false;
            log.info("[SL-EXIT] pos={} order={} unfilled after {} — cancelling to re-price",
                    pos.getId(), orderId, ORDER_STALE_AFTER);
            try {
                broker.cancelOrder(orderId);
            } catch (BrokerTokenException e) {
                throw e;
            } catch (BrokerException e) {
                log.warn("[SL-EXIT] pos={} could not cancel order={}: {} — checking again next tick",
                        pos.getId(), orderId, e.getMessage());
            }
            detail = orderDetail(broker, pos, orderId);
            if (detail.isEmpty() || !isFinished(detail.get())) {
                alertIfUnconfirmed(pos);
                return false;
            }
        }

        BrokerOrderDetail d = detail.get();
        if (d.isFullyFilled()) {
            // A sell capped at the shares held covers fewer than the position: the rest left the account
            // some other way, so the P&L at this price is only an estimate for them.
            boolean coversAll = d.filledQuantity() <= 0 || d.filledQuantity() >= pos.getQuantity();
            complete(pos, d.avgPrice(), !coversAll);
            return false;
        }
        endUnfilled(pos, d);
        return true;
    }

    private Optional<BrokerOrderDetail> orderDetail(BrokerAdapter broker, Position pos, String orderId) {
        try {
            return Optional.of(broker.getOrderDetail(orderId));
        } catch (BrokerTokenException e) {
            throw e;
        } catch (BrokerException e) {
            log.warn("[SL-EXIT] pos={} could not read order={}: {} — checking again next tick",
                    pos.getId(), orderId, e.getMessage());
            return Optional.empty();
        }
    }

    private static boolean isFinished(BrokerOrderDetail d) {
        return d.isFullyFilled() || d.isFailed();
    }

    private boolean isStale(Position pos) {
        return olderThan(pos, ORDER_STALE_AFTER);
    }

    private boolean olderThan(Position pos, Duration age) {
        return pos.getSlExitPlacedAt() == null || !pos.getSlExitPlacedAt().plus(age).isAfter(now());
    }

    private void alertIfUnconfirmed(Position pos) {
        if (!olderThan(pos, UNCONFIRMED_ALERT_AFTER)) return;
        alertOnce(pos, "Stop-loss sell for " + pos.getSymbol() + " (order " + pos.getSlExitOrderId()
                + ") can't be confirmed with Zerodha. Check it in Kite; if it sold, record the exit from Positions.");
    }

    private boolean placedOnEarlierDay(Position pos) {
        return pos.getSlExitPlacedAt() != null
                && pos.getSlExitPlacedAt().toLocalDate().isBefore(now().toLocalDate());
    }

    /**
     * A sell from an earlier session can't be looked up (Kite's order book holds today's orders only), and a
     * DAY order is over by now: what the account still holds says how much of it filled. The exit price is
     * then the order's recorded price (the LTP it was placed against), marked as estimated.
     */
    private boolean settleFromHoldings(BrokerAdapter broker, Position pos) {
        int held;
        try {
            held = HeldQuantity.forPosition(broker, db, pos);
        } catch (BrokerTokenException e) {
            throw e;
        } catch (BrokerException e) {
            log.warn("[SL-EXIT] pos={} could not read holdings to settle an earlier order: {} — checking again next tick",
                    pos.getId(), e.getMessage());
            return false;
        }
        BigDecimal price = db.getOrderPrice(pos.getSlExitOrderId()).orElse(null);
        int sold = pos.getQuantity() - Math.min(held, pos.getQuantity());
        log.info("[SL-EXIT] pos={} order={} from an earlier session — qty={} still held={}",
                pos.getId(), pos.getSlExitOrderId(), pos.getQuantity(), held);

        if (sold >= pos.getQuantity()) {
            complete(pos, price, true);
            return false;
        }
        db.endSlExitOrder(pos.getId(), OrderStatus.CANCELLED, "Expired unfilled at market close", sold, price);
        return true;
    }

    private void complete(Position pos, BigDecimal exitPrice, boolean estimated) {
        BigDecimal carried = pos.getRealisedPnl() != null ? pos.getRealisedPnl() : BigDecimal.ZERO;
        BigDecimal pnl = exitPrice == null ? null : exitPrice.subtract(pos.getAvgEntryPrice())
                .multiply(BigDecimal.valueOf(pos.getQuantity()))
                .add(carried)
                .setScale(2, RoundingMode.HALF_UP);
        db.completeSlExit(pos.getId(), exitPrice, pnl, estimated || exitPrice == null);
        events.publishEvent(new PositionClosedEvent(pos.getId(), pos.getSymbol(), PositionStatus.CLOSED_SL, pnl));
        log.info("[SL-EXIT] CLOSED pos={} symbol={} qty={} exit={} pnl={} estimated={}",
                pos.getId(), pos.getSymbol(), pos.getQuantity(), exitPrice, pnl, estimated);
    }

    private void endUnfilled(Position pos, BrokerOrderDetail d) {
        if (d.filledQuantity() >= pos.getQuantity() && d.avgPrice() != null) {
            complete(pos, d.avgPrice(), false); // every share sold before the order was cancelled
            return;
        }
        boolean partlySold = d.filledQuantity() > 0 && d.avgPrice() != null;
        OrderStatus status = d.status() == BrokerOrderStatus.REJECTED ? OrderStatus.REJECTED : OrderStatus.CANCELLED;
        db.endSlExitOrder(pos.getId(), status, d.statusMessage(), partlySold ? d.filledQuantity() : 0, d.avgPrice());
        log.warn("[SL-EXIT] pos={} order={} ended {} (filled {}): {}",
                pos.getId(), pos.getSlExitOrderId(), d.status(), d.filledQuantity(), d.statusMessage());
        if (!partlySold) {
            noteFailure(pos, d.status() == BrokerOrderStatus.REJECTED
                    ? "Zerodha rejected the sell" + (d.statusMessage() != null ? ": " + d.statusMessage() : "")
                    : "the sell didn't fill");
        }
    }

    private void placeSell(UserConfig config, BrokerAdapter broker, Position pos) {
        String tag = "pos_" + pos.getId() + "_sl";
        if (adoptUnrecordedOrder(broker, pos, tag)) return;
        if (!targetGttOutOfTheWay(broker, pos)) return;

        int held;
        try {
            held = HeldQuantity.forPosition(broker, db, pos);
        } catch (BrokerException e) {
            if (e instanceof BrokerTokenException) throw e;
            log.warn("[SL-EXIT] pos={} could not read holdings: {} — retrying next tick", pos.getId(), e.getMessage());
            return;
        }
        if (held <= 0) {
            log.warn("[SL-EXIT] pos={} symbol={} no shares left in the account — not selling", pos.getId(), pos.getSymbol());
            alertOnce(pos, "Stop-loss hit on " + pos.getSymbol() + " but no shares of it are left in your Kite account,"
                    + " so nothing was sold. If you sold them yourself, record the exit from Positions.");
            return;
        }
        int qty = Math.min(pos.getQuantity(), held);

        Map<String, BigDecimal> prices = HeldPrices.fetch(broker, livePriceService, config, List.of(pos.getSymbol()), "SL-EXIT");
        BigDecimal ltp = prices.get(pos.getSymbol());
        if (ltp == null) {
            log.warn("[SL-EXIT] pos={} symbol={} no live price — retrying next tick", pos.getId(), pos.getSymbol());
            noteFailure(pos, "no live price was available");
            return;
        }

        try {
            // Protected sell (limit just under LTP): Kite's API rejects bare MARKET orders.
            String orderId = broker.placeMarketSellOrder(pos.getSymbol(), qty, ltp, tag);
            db.recordSlExitOrder(pos.getId(), orderId, qty, ltp, now());
            log.info("[SL-EXIT] sell placed pos={} symbol={} qty={} ltp={} order={}",
                    pos.getId(), pos.getSymbol(), qty, ltp, orderId);
        } catch (BrokerTokenException e) {
            throw e;
        } catch (BrokerNetworkException e) {
            // The order may have reached Zerodha: the next tick looks it up by tag before placing another.
            log.warn("[SL-EXIT] sell outcome unknown pos={} symbol={}: {}", pos.getId(), pos.getSymbol(), e.getMessage());
            noteFailure(pos, "Zerodha didn't answer: " + e.getMessage());
        } catch (BrokerException e) {
            log.error("[SL-EXIT] sell FAILED pos={} symbol={}: {}", pos.getId(), pos.getSymbol(), e.getMessage());
            noteFailure(pos, "the sell order failed: " + e.getMessage());
        }
    }

    /**
     * Finds a stop-loss sell placed for this position today but never recorded (the broker call timed out,
     * or the app stopped before writing it) and follows that one instead of placing another. Returns true
     * when an order was adopted or the order book couldn't be read (so nothing is placed this tick).
     */
    private boolean adoptUnrecordedOrder(BrokerAdapter broker, Position pos, String tag) {
        List<String> live;
        try {
            live = broker.getTodaysLiveOrFilledOrderIds(tag);
        } catch (BrokerTokenException e) {
            throw e;
        } catch (BrokerException e) {
            log.warn("[SL-EXIT] pos={} could not read today's orders: {} — retrying next tick", pos.getId(), e.getMessage());
            return true;
        }
        if (live.isEmpty()) return false;
        String orderId = live.get(0);
        log.warn("[SL-EXIT] pos={} found unrecorded stop-loss sell order={} — following it", pos.getId(), orderId);
        db.recordSlExitOrder(pos.getId(), orderId, pos.getQuantity(), null, now());
        return true;
    }

    /**
     * Cancels the target GTT so it can't sell the same shares. Returns false (no sell this tick) when the GTT
     * has already fired — the GTT reconcile books that sale — or its state can't be confirmed; after
     * {@link #ALERT_AFTER_ATTEMPTS} such ticks the stop-loss sell goes ahead anyway, since the stop matters more.
     */
    private boolean targetGttOutOfTheWay(BrokerAdapter broker, Position pos) {
        String gttId = pos.getGttOrderId();
        if (gttId == null) return true;
        try {
            broker.cancelGttOrder(gttId);
            db.setTargetGtt(pos.getId(), null, null);
            return true;
        } catch (BrokerTokenException e) {
            throw e;
        } catch (BrokerException e) {
            log.warn("[SL-EXIT] pos={} could not cancel target GTT {}: {}", pos.getId(), gttId, e.getMessage());
        }

        Optional<GttStatusResult> status;
        try {
            status = Optional.ofNullable(broker.getGttStatus(gttId));
        } catch (BrokerTokenException e) {
            throw e;
        } catch (BrokerException e) {
            status = Optional.empty();
        }
        if (status.isPresent() && status.get().triggered()) {
            log.info("[SL-EXIT] pos={} target GTT {} already fired — leaving the sale to the GTT reconcile", pos.getId(), gttId);
            return false;
        }
        int attempts = noteFailure(pos, "its target GTT " + gttId + " couldn't be cancelled");
        return attempts >= ALERT_AFTER_ATTEMPTS;
    }

    private int noteFailure(Position pos, String reason) {
        int attempts = db.addSlExitFailure(pos.getId());
        if (attempts >= ALERT_AFTER_ATTEMPTS) {
            alertOnce(pos, "Stop-loss hit on " + pos.getSymbol() + " but it hasn't sold after " + attempts
                    + " attempts (last: " + reason + "). The app keeps retrying every 5 minutes;"
                    + " check it in Kite.");
        }
        return attempts;
    }

    private void alertOnce(Position pos, String message) {
        if (pos.isSlExitAlerted()) return;
        db.markSlExitAlerted(pos.getId());
        pos.setSlExitAlerted(true);
        events.publishEvent(new ExitAlertEvent(pos.getId(), pos.getSymbol(), message));
    }

    private LocalDateTime now() {
        return LocalDateTime.now(clock);
    }
}
