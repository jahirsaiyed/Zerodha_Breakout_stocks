package com.trading.portfolio;

import com.trading.broker.*;
import com.trading.portfolio.dto.OrderPreviewResponse;
import com.trading.portfolio.events.*;
import com.trading.signals.*;
import com.trading.signals.dto.CreateSignalRequest;
import com.trading.signals.dto.SignalResponse;
import com.trading.users.UserConfig;
import com.trading.signals.StopLossBasis;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Duration;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.*;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * Orchestrates all portfolio lifecycle operations:
 * <ul>
 *   <li>{@link #runCoreLoop()} — places new entry orders</li>
 *   <li>{@link #checkOrderFills()} — detects fills / expirations</li>
 *   <li>{@link #reconcileGttExits()} — detects triggered GTT exits</li>
 *   <li>{@link #detectUnmanagedPositions()} — alerts on Zerodha holdings not tracked</li>
 *   <li>{@link #manualExit(Long)} — user-initiated market sell</li>
 *   <li>{@link #recordManualExit(Long, BigDecimal)} — records a close already done in Zerodha</li>
 * </ul>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class PortfolioEngine {

    private static final List<PositionStatus> ACTIVE_STATUSES =
            List.of(PositionStatus.PENDING_ENTRY, PositionStatus.ACTIVE);
    private static final String ALREADY_CLOSED_MESSAGE = "You already traded and closed this signal";

    /**
     * Scheduled loop: wait this long for a user's lock before skipping them this tick. Kept short because
     * all users share the single scheduler thread; a skipped user is picked up at the next tick.
     */
    private static final Duration SCHEDULED_LOCK_WAIT = Duration.ofSeconds(10);
    private static final Duration CATCH_UP_LOCK_WAIT = Duration.ofSeconds(1);
    /** HTTP Trade requests: kept under the Vercel /api proxy timeout so the user sees a clean 409. */
    private static final Duration MANUAL_LOCK_WAIT = Duration.ofSeconds(15);

    private final PortfolioDbService db;
    private final BrokerAdapterFactory brokerAdapterFactory;
    private final SignalScoringService scoringService;
    private final PositionSizingService sizingService;
    private final ApplicationEventPublisher events;
    private final SignalService signalService;
    private final LivePriceService livePriceService;
    private final UserTradeLock tradeLock;
    private final com.trading.autopilot.EntryGrace entryGrace;
    private final com.trading.portfolio.ignored.IgnoredHoldingService ignoredHoldings;

    // ── Core loop ────────────────────────────────────────────────────────────

    public void runCoreLoop() {
        List<UserConfig> users = db.getConnectedUsers();
        log.info("[TRADE] START — {} connected user(s)", users.size());
        for (UserConfig config : users) {
            try {
                boolean ran = tradeLock.tryRun(config.getUser().getId(), SCHEDULED_LOCK_WAIT,
                        () -> runCoreLoopForUser(config));
                if (!ran) {
                    log.info("[TRADE] user={} skipped — loop already running", config.getUser().getId());
                }
            } catch (BrokerTokenException e) {
                log.warn("[TRADE] user={} skipped — token expired", config.getUser().getId());
            } catch (Exception e) {
                log.error("[TRADE] user={} error: {}", config.getUser().getId(), e.getMessage(), e);
            }
        }
    }

    /** One user's trade run (e.g. the catch-up right after they connect Zerodha); same lock and rules. */
    public void runCoreLoopForUserId(Long userId) {
        try {
            // Short wait: this runs on the shared scheduler thread, and a busy lock means a run is under way.
            boolean ran = tradeLock.tryRun(userId, CATCH_UP_LOCK_WAIT, () -> {
                UserConfig config = db.getUserConfigByUserId(userId).orElse(null);
                if (config == null || !Boolean.TRUE.equals(config.getZerodhaConnected())) {
                    log.info("[TRADE] user={} catch-up skipped — not connected", userId);
                    return;
                }
                runCoreLoopForUser(config);
            });
            if (!ran) {
                log.info("[TRADE] user={} catch-up skipped — another run holds the lock", userId);
            }
        } catch (BrokerTokenException e) {
            log.warn("[TRADE] user={} catch-up skipped — token expired", userId);
        }
    }

    private void runCoreLoopForUser(UserConfig config) {
        Long userId = config.getUser().getId();

        if (Boolean.TRUE.equals(config.getTradingPaused())) {
            log.info("[TRADE] user={} skipped — trading paused", userId);
            return;
        }

        BrokerAdapter broker = brokerAdapterFactory.forUser(config);

        long occupied = db.countActivePositions(userId);
        int slots = config.getMaxPositions() - (int) occupied;
        log.info("[TRADE] user={} slots={}/{} (occupied={})", userId, slots, config.getMaxPositions(), occupied);
        if (slots <= 0) {
            log.info("[TRADE] user={} no free slots — skipping", userId);
            return;
        }

        // Symbols already held (DB + Zerodha holdings) to avoid duplicates.
        // If holdings fetch fails (network error), proceed conservatively with DB symbols only.
        Set<String> occupiedSymbols = db.getOccupiedSymbols(userId);
        try {
            broker.getHoldings().forEach(h -> occupiedSymbols.add(h.symbol()));
        } catch (BrokerNetworkException e) {
            log.warn("Core loop — could not fetch Zerodha holdings for user {}: {}, proceeding with DB symbols only",
                    userId, e.getMessage());
        }

        if (Boolean.TRUE.equals(config.getSyncPaused())) {
            log.info("[TRADE] user={} skipped — signal sync paused", userId);
            return;
        }

        List<Signal> candidates = db.getCandidateSignals(userId, occupiedSymbols,
                        !Boolean.FALSE.equals(config.getAutoTradeInstagram())).stream()
                .filter(entryGrace::isTradable) // new/edited signals wait out the grace period (heads-up + /skip)
                .toList();
        log.info("[TRADE] user={} occupiedSymbols={} candidates={}", userId, occupiedSymbols.size(), candidates.size());
        if (candidates.isEmpty()) {
            log.info("[TRADE] user={} no candidates — skipping", userId);
            return;
        }

        List<String> symbols = candidates.stream().map(Signal::getSymbol).distinct().toList();
        Map<String, BigDecimal> quotes;
        try {
            quotes = broker.getQuotes(symbols);
            log.info("[TRADE] user={} broker quotes fetched for {}/{} symbols", userId, quotes.size(), symbols.size());
        } catch (BrokerTokenException e) {
            log.warn("[TRADE] user={} quotes unavailable (permission denied) — falling back to Google Finance", userId);
            quotes = Map.of();
        } catch (BrokerNetworkException e) {
            log.warn("[TRADE] user={} quotes fetch failed: {} — falling back to Google Finance", userId, e.getMessage());
            quotes = Map.of();
        }
        List<ScoredSignal> ranked = scoringService.rank(candidates, quotes);
        log.info("[TRADE] user={} ranked={} signal(s)", userId, ranked.size());
        BigDecimal margin;
        try {
            margin = broker.getAvailableMargin();
            log.info("[TRADE] user={} available margin=₹{}", userId, margin);
        } catch (BrokerNetworkException e) {
            log.warn("[TRADE] user={} could not fetch margin: {} — skipping order placement", userId, e.getMessage());
            return;
        }

        int placed = 0;
        for (ScoredSignal ss : ranked) {
            if (placed >= slots) break;
            try {
                placeEntryOrder(config, broker, ss.signal(), margin);
                placed++;
            } catch (BrokerException e) {
                // Catch all broker errors (order rejection, network, config) per signal so a
                // failure on one signal does not abort placement of the remaining ranked signals.
                log.warn("[TRADE] user={} order failed for signal={}: {}", userId, ss.signal().getId(), e.getMessage());
            }
        }
        log.info("[TRADE] DONE user={} placed={}/{} slot(s)", userId, placed, slots);
    }

    private Long placeEntryOrder(UserConfig config, BrokerAdapter broker,
                                 Signal signal, BigDecimal margin) {
        Long userId = config.getUser().getId();

        // Pre-flight duplicate guard (layer 2 of 3 — DB constraint is layer 1)
        if (db.hasActivePosition(userId, signal.getId())) {
            log.warn("Pre-flight: duplicate position for user {} signal {} — skipping", userId, signal.getId());
            return null;
        }
        if (db.hasClosedPosition(userId, signal.getId())) {
            log.warn("Pre-flight: user {} already traded and closed signal {} — skipping", userId, signal.getId());
            return null;
        }

        int qty = sizingService.calculate(config, signal.getEntryPrice(), signal.getStopLoss(), margin);
        if (qty <= 0) {
            log.warn("[TRADE] user={} signal={} symbol={} entry={} — insufficient capital, skipping",
                    userId, signal.getId(), signal.getSymbol(), signal.getEntryPrice());
            return null;
        }

        log.info("[TRADE] placing order: user={} signal={} symbol={} qty={} entry={}",
                userId, signal.getId(), signal.getSymbol(), qty, signal.getEntryPrice());
        Long positionId = db.createPendingPosition(config, signal, qty);
        String tag = "pos_" + positionId; // layer 3: Zerodha tag = positionId

        try {
            String orderId = broker.placeLimitOrder(signal.getSymbol(), qty, signal.getEntryPrice(), tag);
            db.recordEntryOrder(positionId, config, signal, orderId, qty);
            events.publishEvent(new OrderPlacedEvent(positionId, signal.getSymbol(), orderId, qty,
                    signal.getEntryPrice(), signal.getStopLoss(), signal.getTarget(), signal.getSource()));
            log.info("[TRADE] order placed: pos={} orderId={} symbol={} qty={} price={}",
                    positionId, orderId, signal.getSymbol(), qty, signal.getEntryPrice());
            return positionId;
        } catch (BrokerException e) {
            // Any broker failure (order rejection OR network error) must roll back the pending position.
            // Without this, a failed placeLimitOrder leaves a stranded PENDING_ENTRY row in the DB.
            db.cancelPosition(positionId);
            log.error("[TRADE] order placement failed for pos={} signal={}: {}", positionId, signal.getId(), e.getMessage());
            throw e;
        }
    }

    // ── Manual order placement (user-initiated from signals screen) ───────────

    /**
     * Returns a preview of the order that would be placed for the given signal,
     * including estimated quantity, cost, and any blocking reason if canPlace=false.
     */
    public OrderPreviewResponse previewOrderForSignal(UserConfig config, Long signalId) {
        Long userId = config.getUser().getId();

        Signal signal = db.getSignalById(signalId)
                .filter(s -> s.isVisibleTo(userId)) // another user's personal signal doesn't exist for you
                .orElseThrow(() -> new IllegalArgumentException("Signal not found: " + signalId));

        if (signal.getStatus() != SignalStatus.ACTIVE) {
            return blocked(signal, 0, null, "Signal is no longer active");
        }
        if (Boolean.TRUE.equals(config.getTradingPaused())) {
            return blocked(signal, 0, null, "Trading is paused — enable it in Settings");
        }
        if (db.hasActivePosition(userId, signalId)) {
            return blocked(signal, 0, null, "You already have an open position for this signal");
        }
        if (db.hasClosedPosition(userId, signalId)) {
            return blocked(signal, 0, null, ALREADY_CLOSED_MESSAGE);
        }
        if (db.getOccupiedSymbols(userId).contains(signal.getSymbol())) {
            return blocked(signal, 0, null, "You already hold " + signal.getSymbol());
        }

        long occupied = db.countActivePositions(userId);
        int slots = config.getMaxPositions() - (int) occupied;
        if (slots <= 0) {
            return blocked(signal, 0, null, "No free slots (max " + config.getMaxPositions() + " positions)");
        }

        if (!Boolean.TRUE.equals(config.getZerodhaConnected())) {
            return blocked(signal, slots, null, "Zerodha account not connected");
        }

        BrokerAdapter broker;
        BigDecimal margin;
        try {
            broker = brokerAdapterFactory.forUser(config);
            margin = broker.getAvailableMargin();
        } catch (BrokerTokenException e) {
            return blocked(signal, slots, null, "Zerodha session expired — please reconnect");
        } catch (BrokerNetworkException e) {
            return blocked(signal, slots, null, "Could not fetch available margin: " + e.getMessage());
        }

        String warning = null;
        try {
            BigDecimal ltp = broker.getQuotes(List.of(signal.getSymbol())).get(signal.getSymbol());
            if (ltp != null && ltp.compareTo(signal.getEntryPrice()) > 0) {
                warning = "Current price ₹" + ltp.toPlainString() + " is above entry ₹"
                        + signal.getEntryPrice().toPlainString()
                        + ". A limit order at ₹" + signal.getEntryPrice().toPlainString()
                        + " will only fill if price drops back to the entry level.";
            }
        } catch (BrokerTokenException e) {
            log.warn("[PREVIEW] quotes unavailable (permission denied) for {} — skipping entry warning", signal.getSymbol());
        } catch (BrokerNetworkException e) {
            log.warn("[PREVIEW] could not fetch LTP for {} to validate entry: {}", signal.getSymbol(), e.getMessage());
        }

        int qty = sizingService.calculate(config, signal.getEntryPrice(), signal.getStopLoss(), margin);
        if (qty <= 0) {
            return blocked(signal, slots, margin,
                    "Insufficient margin to buy even 1 share at ₹" + signal.getEntryPrice().toPlainString());
        }

        BigDecimal cost = signal.getEntryPrice().multiply(BigDecimal.valueOf(qty));
        return new OrderPreviewResponse(
                signal.getId(), signal.getSymbol(),
                signal.getEntryPrice(), signal.getStopLoss(), signal.getTarget(), signal.getRiskRewardRatio(),
                qty, cost, slots, margin, true, null, warning);
    }

    /**
     * Places a limit entry order for the given signal on behalf of the user.
     * Returns the newly created position ID.
     */
    public Long placeOrderForSignal(UserConfig config, Long signalId) {
        return tradeLock.callOrThrow(config.getUser().getId(), MANUAL_LOCK_WAIT,
                () -> placeOrderForSignalLocked(config, signalId));
    }

    private Long placeOrderForSignalLocked(UserConfig config, Long signalId) {
        Signal signal = validateEntryGuardrails(config, signalId);

        BrokerAdapter broker = brokerAdapterFactory.forUser(config);

        BigDecimal margin;
        try {
            margin = broker.getAvailableMargin();
        } catch (BrokerNetworkException e) {
            throw new IllegalStateException("Could not fetch available margin: " + e.getMessage());
        }

        Long positionId = placeEntryOrder(config, broker, signal, margin);
        if (positionId == null) {
            throw new IllegalStateException("Order was not placed — insufficient margin or duplicate position");
        }
        return positionId;
    }

    /**
     * Shared entry guardrails for both automated ({@link #placeOrderForSignal}) and manually-recorded
     * ({@link #recordManualOrder}) entries: trading not paused, signal ACTIVE, no duplicate position
     * for this signal, symbol not already held, and a free position slot available.
     */
    private Signal validateEntryGuardrails(UserConfig config, Long signalId) {
        Long userId = config.getUser().getId();

        if (Boolean.TRUE.equals(config.getTradingPaused())) {
            throw new IllegalStateException("Trading is paused — enable it in Settings");
        }

        Signal signal = db.getSignalById(signalId)
                .orElseThrow(() -> new IllegalArgumentException("Signal not found: " + signalId));
        if (!signal.isVisibleTo(userId)) {
            throw new IllegalArgumentException("Signal not found: " + signalId);
        }
        if (signal.getStatus() != SignalStatus.ACTIVE) {
            throw new IllegalArgumentException("Signal is not active");
        }
        if (db.hasActivePosition(userId, signalId)) {
            throw new IllegalStateException("You already have an open position for this signal");
        }
        if (db.hasClosedPosition(userId, signalId)) {
            throw new IllegalStateException(ALREADY_CLOSED_MESSAGE);
        }
        if (db.getOccupiedSymbols(userId).contains(signal.getSymbol())) {
            throw new IllegalStateException("You already hold " + signal.getSymbol());
        }

        long occupied = db.countActivePositions(userId);
        if (occupied >= config.getMaxPositions()) {
            throw new IllegalStateException("No free position slots (max " + config.getMaxPositions() + ")");
        }
        return signal;
    }

    // ── Manual order recording ──────────────────────────────────────────────

    /**
     * Records a fill the user already executed manually in Zerodha (outside our broker integration) —
     * no order is placed. Applies the same guardrails as {@link #placeOrderForSignal} so a manual entry
     * can't bypass max-positions/duplicate-symbol/trading-paused invariants, then reuses {@link #handleFill}
     * to place the GTT target and activate the position exactly like an automated fill.
     */
    public Long recordManualOrder(UserConfig config, Long signalId, int quantity, BigDecimal avgPrice) {
        return tradeLock.callOrThrow(config.getUser().getId(), MANUAL_LOCK_WAIT,
                () -> recordManualOrderLocked(config, signalId, quantity, avgPrice));
    }

    private Long recordManualOrderLocked(UserConfig config, Long signalId, int quantity, BigDecimal avgPrice) {
        Signal signal = validateEntryGuardrails(config, signalId);
        BrokerAdapter broker = brokerAdapterFactory.forUser(config);

        Long positionId = db.createPendingPosition(config, signal, quantity, EntrySource.MANUAL);
        db.recordManualEntryOrder(positionId, config, signal, quantity, avgPrice);
        Position pos = db.getPositionById(positionId).orElseThrow();

        log.info("[MANUAL-ENTRY] recording pos={} symbol={} qty={} avgPrice={}",
                positionId, signal.getSymbol(), quantity, avgPrice);
        handleFill(config, broker, pos, new BrokerOrderDetail(BrokerOrderStatus.COMPLETE, quantity, avgPrice));

        return positionId;
    }

    /**
     * Same as {@link #recordManualOrder}, for a trade with no pre-existing tracked signal: creates a
     * MANUAL {@link Signal} first, then records the fill against it. If recording fails after the signal
     * was created, the signal is cancelled rather than left ACTIVE and unowned, where the next core-loop
     * cycle could otherwise pick it up and place a real order for it.
     */
    public Long recordManualOrderForNewSignal(UserConfig config, CreateSignalRequest signalRequest,
                                              int quantity, BigDecimal avgPrice) {
        // Personal: the user's own Kite trade must not become a signal other users see or auto-trade.
        SignalResponse created = signalService.createPersonal(signalRequest, config.getUser().getId());
        try {
            return recordManualOrder(config, created.id(), quantity, avgPrice);
        } catch (RuntimeException e) {
            try {
                signalService.cancel(created.id());
            } catch (RuntimeException cleanupError) {
                log.warn("[MANUAL-ENTRY] could not auto-cancel signal {} after failed recording: {}",
                        created.id(), cleanupError.getMessage());
            }
            throw e;
        }
    }

    private OrderPreviewResponse blocked(Signal signal, int slots, BigDecimal margin, String reason) {
        return new OrderPreviewResponse(
                signal.getId(), signal.getSymbol(),
                signal.getEntryPrice(), signal.getStopLoss(), signal.getTarget(), signal.getRiskRewardRatio(),
                0, BigDecimal.ZERO, slots, margin, false, reason, null);
    }

    // ── Fill detection ────────────────────────────────────────────────────────

    public void checkOrderFills() {
        List<Position> pending = db.getPendingEntryPositions();
        if (pending.isEmpty()) return;

        // Group by userId to create one broker adapter per user
        Map<Long, List<Position>> byUser = pending.stream()
                .collect(Collectors.groupingBy(p -> p.getUser().getId()));

        log.info("[FILL] START — {} pending position(s) across {} user(s)", pending.size(), byUser.size());
        for (Map.Entry<Long, List<Position>> entry : byUser.entrySet()) {
            db.getUserConfigByUserId(entry.getKey()).ifPresent(config -> {
                try {
                    BrokerAdapter broker = brokerAdapterFactory.forUser(config);
                    for (Position pos : entry.getValue()) {
                        try {
                            checkFillForPosition(config, broker, pos);
                        } catch (Exception e) {
                            log.error("[FILL] pos={} symbol={} error: {}", pos.getId(), pos.getSymbol(), e.getMessage(), e);
                        }
                    }
                } catch (BrokerTokenException e) {
                    log.warn("[FILL] user={} skipped — token expired", entry.getKey());
                }
            });
        }
    }

    private void checkFillForPosition(UserConfig config, BrokerAdapter broker, Position pos) {
        String orderId = pos.getEntryOrderId();
        if (orderId == null) return;

        log.info("[FILL] checking pos={} symbol={} order={}", pos.getId(), pos.getSymbol(), orderId);
        BrokerOrderDetail detail;
        try {
            detail = broker.getOrderDetail(orderId);
        } catch (BrokerOrderException e) {
            // Order aged out of Zerodha's day-scoped order book (e.g. "Couldn't find that order_id").
            log.warn("[FILL] order={} not found for pos={} symbol={}: {}", orderId, pos.getId(), pos.getSymbol(), e.getMessage());
            reconcileAgedOutEntry(broker, pos, orderId);
            return;
        } catch (BrokerNetworkException e) {
            log.warn("[FILL] could not get order detail for pos={}: {}", pos.getId(), e.getMessage());
            return;
        }

        if (detail.isFullyFilled() || detail.isPartiallyFilled()) {
            handleFill(config, broker, pos, detail);
        } else if (detail.isFailed()) {
            db.markPositionCancelled(pos.getId(), detail.statusMessage());
            events.publishEvent(new OrderCancelledEvent(pos.getId(), pos.getSymbol(), orderId, detail.status().name()));
            log.info("[FILL] CANCELLED pos={} symbol={} order={} status={}", pos.getId(), pos.getSymbol(), orderId, detail.status());
        } else {
            // Still PENDING — check expiry
            checkExpiry(config, broker, pos, orderId);
        }
    }

    /**
     * Settles a pending entry whose order Zerodha no longer has (its order book only holds today's
     * orders). Entry orders are DAY orders, so by now each one either filled on its day or expired
     * at that close, and the holdings show which. They are trusted only when nothing else could
     * explain them, because guessing FILLED places a live GTT sell against the shares:
     * <ul>
     *   <li>the order was placed before today (a today's order may still be live);</li>
     *   <li>this user has no other open position in the stock;</li>
     *   <li>holdings equal the ordered quantity → filled, at the holding's average price;</li>
     *   <li>no shares held → expired unfilled.</li>
     * </ul>
     * Anything else (partial fill, extra shares bought in Kite) is left for the user to confirm.
     */
    private void reconcileAgedOutEntry(BrokerAdapter broker, Position pos, String orderId) {
        Long userId = pos.getUser().getId();
        boolean placedBeforeToday = db.getEntryOrder(pos.getId())
                .map(Order::getPlacedAt)
                .filter(Objects::nonNull)
                .map(placedAt -> placedAt.toLocalDate().isBefore(LocalDate.now()))
                .orElse(false);
        boolean otherPositionInSymbol = Stream.concat(
                        db.getPositionsByStatus(userId, PositionStatus.ACTIVE).stream(),
                        db.getPositionsByStatus(userId, PositionStatus.PENDING_ENTRY).stream())
                .anyMatch(p -> !p.getId().equals(pos.getId()) && p.getSymbol().equalsIgnoreCase(pos.getSymbol()));
        if (!placedBeforeToday || otherPositionInSymbol) {
            askUserToReconcile(pos, orderId, !placedBeforeToday ? "placed today or date unknown" : "another open position in the stock");
            return;
        }

        List<Holding> held;
        try {
            held = broker.getHoldings().stream().filter(h -> h.symbol().equalsIgnoreCase(pos.getSymbol())).toList();
        } catch (BrokerException e) {
            log.warn("[FILL] pos={} could not read holdings to settle the aged-out order — retrying next check: {}",
                    pos.getId(), e.getMessage());
            return;
        }
        int heldQty = held.stream().mapToInt(Holding::quantity).sum();

        if (heldQty == 0) {
            db.markPositionCancelled(pos.getId(), "Entry order expired unfilled (no shares in Zerodha holdings)");
            events.publishEvent(new OrderExpiredEvent(pos.getId(), pos.getSymbol(), orderId));
            log.info("[FILL] EXPIRED pos={} symbol={} order={} — aged out with no shares held", pos.getId(), pos.getSymbol(), orderId);
        } else if (heldQty == pos.getQuantity() && held.size() == 1 && held.get(0).avgPrice().signum() > 0) {
            UserConfig config = db.getUserConfigByUserId(userId).orElseThrow();
            log.info("[FILL] pos={} symbol={} order={} aged out — holdings show all {} shares at {}; confirming fill",
                    pos.getId(), pos.getSymbol(), orderId, heldQty, held.get(0).avgPrice());
            handleFill(config, broker, pos,
                    new BrokerOrderDetail(BrokerOrderStatus.COMPLETE, heldQty, held.get(0).avgPrice()));
        } else {
            askUserToReconcile(pos, orderId, "holdings show " + heldQty + " of " + pos.getQuantity() + " shares");
        }
    }

    private void askUserToReconcile(Position pos, String orderId, String reason) {
        log.error("[FILL] order={} for pos={} symbol={} can't be settled automatically ({}) — needs manual reconciliation",
                orderId, pos.getId(), pos.getSymbol(), reason);
        events.publishEvent(new OrderLookupFailedEvent(pos.getId(), pos.getSymbol(), orderId));
    }

    private void handleFill(UserConfig config, BrokerAdapter broker,
                             Position pos, BrokerOrderDetail detail) {
        int filledQty = detail.filledQuantity() > 0 ? detail.filledQuantity() : pos.getQuantity();

        // For partial fill: cancel remaining open quantity on Zerodha
        if (detail.isPartiallyFilled()) {
            try { broker.cancelOrder(pos.getEntryOrderId()); }
            catch (Exception e) { log.warn("Could not cancel partial order {}: {}", pos.getEntryOrderId(), e.getMessage()); }
        }

        // Place single-leg GTT for the configured booking quantity. If partial profit booking is
        // enabled, only that share of the position is sold on trigger and the remainder stays
        // ACTIVE with SL moved to breakeven (avgEntryPrice); if disabled, the full quantity is
        // placed and a trigger closes the position entirely.
        Signal signal = pos.getSignal();
        int bookQty = targetBookQuantity(config, filledQty);
        String gttId = null;
        try {
            gttId = broker.placeGttTargetOrder(pos.getSymbol(), bookQty,
                    signal.getTarget(), "pos_" + pos.getId());
        } catch (BrokerException e) {
            // Any broker failure placing the GTT (rejected order, expired token, network) must not
            // block recording the fill itself — the entry already happened, so activate without a GTT.
            log.error("GTT target placement failed for pos {}: {} — position marked ACTIVE without GTT",
                    pos.getId(), e.getMessage());
        }

        db.activatePosition(pos.getId(), filledQty, detail.avgPrice(), gttId, bookQty);
        events.publishEvent(new OrderFilledEvent(pos.getId(), pos.getSymbol(), pos.getEntryOrderId(),
                filledQty, detail.avgPrice(), gttId));
        log.info("[FILL] FILLED pos={} symbol={} qty={} avgPrice={} gttId={} bookQty={}",
                pos.getId(), pos.getSymbol(), filledQty, detail.avgPrice(), gttId, bookQty);
    }

    /**
     * Quantity to place in the target GTT order. If the user has partial profit booking disabled,
     * the full filled quantity is booked (a trigger fully closes the position). Otherwise, the
     * configured percentage of the filled quantity is booked, clamped to leave at least 1 share
     * so the remainder can carry a breakeven stop-loss.
     */
    private int targetBookQuantity(UserConfig config, int filledQty) {
        if (!Boolean.TRUE.equals(config.getPartialProfitBookingEnabled())) {
            return filledQty;
        }
        BigDecimal pct = config.getPartialProfitBookingPercent();
        int qty = pct.multiply(BigDecimal.valueOf(filledQty))
                .divide(BigDecimal.valueOf(100), 0, RoundingMode.HALF_UP)
                .intValue();
        return Math.max(1, Math.min(qty, filledQty));
    }

    private void checkExpiry(UserConfig config, BrokerAdapter broker, Position pos, String orderId) {
        if (pos.getOpenedAt() == null) return; // no placed_at stored on position itself
        // Use entry order placed_at via db
        db.getEntryOrder(pos.getId()).ifPresent(order -> {
            long ageDays = ChronoUnit.DAYS.between(
                    order.getPlacedAt().toLocalDate(), LocalDate.now());
            if (ageDays >= config.getOrderExpiryDays()) {
                try { broker.cancelOrder(orderId); } catch (Exception e) {
                    log.warn("Could not cancel expired order {}: {}", orderId, e.getMessage());
                }
                db.markPositionCancelled(pos.getId());
                events.publishEvent(new OrderExpiredEvent(pos.getId(), pos.getSymbol(), orderId));
                log.info("[FILL] EXPIRED pos={} symbol={} order={} ageDays={}", pos.getId(), pos.getSymbol(), orderId, ageDays);
            }
        });
    }

    // ── GTT exit reconciliation ───────────────────────────────────────────────

    public void reconcileGttExits() {
        List<Position> active = db.getActivePositions();
        if (active.isEmpty()) return;

        Map<Long, List<Position>> byUser = active.stream()
                .filter(p -> p.getGttOrderId() != null)
                .collect(Collectors.groupingBy(p -> p.getUser().getId()));

        log.info("[GTT] START — {} active position(s) with GTT across {} user(s)",
                byUser.values().stream().mapToInt(List::size).sum(), byUser.size());
        for (Map.Entry<Long, List<Position>> entry : byUser.entrySet()) {
            db.getUserConfigByUserId(entry.getKey()).ifPresent(config -> {
                try {
                    BrokerAdapter broker = brokerAdapterFactory.forUser(config);
                    boolean ran = tradeLock.tryRun(entry.getKey(), SCHEDULED_LOCK_WAIT, () -> {
                        for (Position pos : entry.getValue()) {
                            try {
                                reconcileGtt(pos, broker);
                            } catch (BrokerTokenException e) {
                                throw e;
                            } catch (RuntimeException e) {
                                log.error("[GTT] pos={} error: {}", pos.getId(), e.getMessage(), e);
                            }
                        }
                    });
                    if (!ran) log.info("[GTT] user={} skipped — another run holds the lock", entry.getKey());
                } catch (BrokerTokenException e) {
                    log.warn("[GTT] user={} skipped — token expired", entry.getKey());
                } catch (RuntimeException e) {
                    log.error("[GTT] user={} error: {}", entry.getKey(), e.getMessage(), e);
                }
            });
        }
    }

    /** Outcome of checking one position's target GTT. */
    public enum GttCheck { NOT_TRIGGERED, TRIGGERED, UNKNOWN }

    /**
     * Checks the position's target GTT and books a triggered target (full or partial exit).
     * Package-private so {@link HoldingsReconciler} can run it before comparing holdings.
     */
    public GttCheck reconcileGtt(Position pos, BrokerAdapter broker) {
        log.info("[GTT] checking pos={} symbol={} gttId={}", pos.getId(), pos.getSymbol(), pos.getGttOrderId());
        GttStatusResult gttStatus;
        try {
            gttStatus = broker.getGttStatus(pos.getGttOrderId());
        } catch (BrokerTokenException e) {
            throw e;
        } catch (BrokerException e) {
            log.warn("[GTT] could not fetch gttId={} for pos={}: {}", pos.getGttOrderId(), pos.getId(), e.getMessage());
            return GttCheck.UNKNOWN;
        }

        if (!gttStatus.triggered()) return GttCheck.NOT_TRIGGERED;

        BigDecimal fillPrice = gttStatus.filledPrice();

        // GTT is single-leg target-only — a trigger always means target was reached.
        // soldQty is the quantity actually placed in the GTT at fill time (persisted on the
        // position, since the user's booking percentage can change afterward). Positions
        // activated before this field existed fall back to the legacy floor(qty/2) split.
        int soldQty = pos.getGttQuantity() != null ? pos.getGttQuantity() : Math.max(1, pos.getQuantity() / 2);
        int remainingQty = pos.getQuantity() - soldQty;

        if (remainingQty <= 0) {
            // qty=1 edge case: sell the only share → close fully
            BigDecimal pnl = fillPrice.subtract(pos.getAvgEntryPrice())
                    .multiply(BigDecimal.valueOf(soldQty))
                    .setScale(2, RoundingMode.HALF_UP);
            db.closePosition(pos.getId(), PositionStatus.CLOSED_TARGET, pnl, fillPrice);
            events.publishEvent(new PositionClosedEvent(pos.getId(), pos.getSymbol(), PositionStatus.CLOSED_TARGET, pnl));
            log.info("[GTT] CLOSED_TARGET (full) pos={} symbol={} pnl={}", pos.getId(), pos.getSymbol(), pnl);
            return GttCheck.TRIGGERED;
        }

        // Partial exit: sold soldQty shares; keep remainder ACTIVE at breakeven SL.
        BigDecimal breakevenSl = pos.getAvgEntryPrice();
        db.partialExitPosition(pos.getId(), remainingQty, breakevenSl);
        events.publishEvent(new TargetPartialExitEvent(
                pos.getId(), pos.getSymbol(), soldQty, remainingQty, fillPrice, breakevenSl));
        log.info("[GTT] PARTIAL_TARGET pos={} symbol={} sold={} remaining={} fillPrice={} breakevenSl={}",
                pos.getId(), pos.getSymbol(), soldQty, remainingQty, fillPrice, breakevenSl);
        return GttCheck.TRIGGERED;
    }

    // ── Closing-basis stop-loss check ─────────────────────────────────────────

    /**
     * Checks all ACTIVE positions whose signal has the given {@link StopLossBasis}.
     * At the moment this runs (scheduled to align with candle closes), the current LTP
     * approximates the closing price for that timeframe. If LTP is below the signal's
     * stop-loss, a market sell is placed immediately and the position is closed as SL.
     */
    public void checkClosingBasisStopLoss(StopLossBasis basis) {
        List<Position> positions = db.getActivePositionsByBasis(basis);
        if (positions.isEmpty()) return;

        Map<Long, List<Position>> byUser = positions.stream()
                .collect(Collectors.groupingBy(p -> p.getUser().getId()));

        log.info("[SL-{}] START — {} active position(s) across {} user(s)", basis, positions.size(), byUser.size());
        for (Map.Entry<Long, List<Position>> entry : byUser.entrySet()) {
            db.getUserConfigByUserId(entry.getKey()).ifPresent(config -> {
                try {
                    BrokerAdapter broker = brokerAdapterFactory.forUser(config);
                    List<String> symbols = entry.getValue().stream()
                            .map(Position::getSymbol).distinct().toList();
                    Map<String, BigDecimal> quotes = fetchQuotesSafe(broker, config, symbols, basis.name());
                    for (Position pos : entry.getValue()) {
                        try {
                            checkSlForPosition(pos, broker, quotes, basis);
                        } catch (Exception e) {
                            log.error("[SL-{}] pos={} symbol={} error: {}", basis, pos.getId(), pos.getSymbol(), e.getMessage(), e);
                        }
                    }
                } catch (BrokerTokenException e) {
                    log.warn("[SL-{}] user={} skipped — token expired", basis, entry.getKey());
                }
            });
        }
        log.info("[SL-{}] DONE", basis);
    }

    /**
     * Fetches LTP for the given symbols via the broker's quote API, falling back to
     * {@link LivePriceService} (holdings + day positions — no quote subscription required)
     * for any symbol the quote API couldn't price. All checked positions are held, so this
     * fallback covers API keys lacking quote-API permission without skipping the SL check.
     */
    private Map<String, BigDecimal> fetchQuotesSafe(BrokerAdapter broker, UserConfig config,
                                                     List<String> symbols, String tag) {
        Long userId = config.getUser().getId();
        Map<String, BigDecimal> quotes;
        try {
            quotes = new HashMap<>(broker.getQuotes(symbols));
        } catch (BrokerTokenException e) {
            log.warn("[SL-{}] user={} quotes unavailable (permission denied) — falling back to live holdings prices", tag, userId);
            quotes = new HashMap<>();
        } catch (BrokerNetworkException e) {
            log.warn("[SL-{}] user={} quotes fetch failed: {} — falling back to live holdings prices", tag, userId, e.getMessage());
            quotes = new HashMap<>();
        }

        Map<String, BigDecimal> fetched = quotes;
        Set<String> missing = symbols.stream().filter(s -> !fetched.containsKey(s)).collect(Collectors.toSet());
        if (!missing.isEmpty()) {
            Map<String, BigDecimal> fallback = livePriceService.getLivePrices(config, missing);
            quotes.putAll(fallback);
        }
        return quotes;
    }

    private void checkSlForPosition(Position pos, BrokerAdapter broker,
                                    Map<String, BigDecimal> quotes, StopLossBasis basis) {
        BigDecimal ltp = quotes.get(pos.getSymbol());
        if (ltp == null) {
            log.warn("[SL-{}] no LTP for pos={} symbol={} — skipping", basis, pos.getId(), pos.getSymbol());
            return;
        }
        Signal signal = pos.getSignal();
        BigDecimal effectiveSl = pos.getBreakevenSl() != null ? pos.getBreakevenSl() : signal.getStopLoss();
        if (ltp.compareTo(effectiveSl) >= 0) return; // SL not breached

        log.info("[SL-{}] effective SL for pos={} is {} ({})", basis, pos.getId(), effectiveSl,
                pos.getBreakevenSl() != null ? "breakeven" : "signal");

        log.info("[SL-{}] TRIGGERED pos={} symbol={} ltp={} sl={} — placing market sell",
                basis, pos.getId(), pos.getSymbol(), ltp, effectiveSl);

        // Cancel target GTT so it doesn't fire after we sell
        if (pos.getGttOrderId() != null) {
            try { broker.cancelGttOrder(pos.getGttOrderId()); }
            catch (Exception e) { log.warn("[SL-{}] could not cancel GTT {} for pos={}: {}",
                    basis, pos.getGttOrderId(), pos.getId(), e.getMessage()); }
        }

        String tag = "pos_" + pos.getId() + "_sl";
        try {
            // Protected sell (limit just under LTP): Kite's API rejects bare MARKET orders.
            String sellOrderId = broker.placeMarketSellOrder(pos.getSymbol(), pos.getQuantity(), ltp, tag);
            db.recordManualExitOrder(pos.getId(), sellOrderId);
            log.info("[SL-{}] market sell placed pos={} symbol={} qty={} order={}",
                    basis, pos.getId(), pos.getSymbol(), pos.getQuantity(), sellOrderId);
        } catch (BrokerException e) {
            log.error("[SL-{}] market sell FAILED pos={} symbol={}: {}", basis, pos.getId(), pos.getSymbol(), e.getMessage());
            return; // do not close position in DB if broker call failed
        }

        BigDecimal pnl = ltp.subtract(pos.getAvgEntryPrice())
                .multiply(BigDecimal.valueOf(pos.getQuantity()))
                .setScale(2, RoundingMode.HALF_UP);
        db.closePosition(pos.getId(), PositionStatus.CLOSED_SL, pnl, ltp);
        events.publishEvent(new PositionClosedEvent(pos.getId(), pos.getSymbol(), PositionStatus.CLOSED_SL, pnl));
        log.info("[SL-{}] CLOSED pos={} symbol={} pnl={}", basis, pos.getId(), pos.getSymbol(), pnl);
    }

    // ── Unmanaged position detection ──────────────────────────────────────────

    public void detectUnmanagedPositions() {
        List<UserConfig> users = db.getConnectedUsers();
        log.info("[UNMANAGED] scanning {} connected user(s)", users.size());
        for (UserConfig config : users) {
            try {
                BrokerAdapter broker = brokerAdapterFactory.forUser(config);
                Set<String> systemSymbols = db.getOccupiedSymbols(config.getUser().getId());
                Set<String> ignored = ignoredHoldings.symbols(config.getUser().getId()); // kept outside the app

                broker.getHoldings().stream()
                        .filter(h -> !systemSymbols.contains(h.symbol()))
                        .filter(h -> !ignored.contains(h.symbol()))
                        .forEach(h -> {
                            events.publishEvent(new UnmanagedPositionEvent(
                                    config.getUser().getId(), h.symbol(), h.quantity(), h.lastPrice()));
                            log.warn("[UNMANAGED] user={} symbol={} qty={} — not tracked in DB",
                                    config.getUser().getId(), h.symbol(), h.quantity());
                        });
            } catch (BrokerTokenException e) {
                log.warn("[UNMANAGED] user={} skipped — token expired", config.getUser().getId());
            }
        }
    }

    // ── Manual cancel (pending) ───────────────────────────────────────────────

    /**
     * Cancels the user's own unfilled entry. The position is marked CANCELLED only when Zerodha accepted
     * the cancel or reports the order already cancelled/rejected; if the order filled meanwhile or its
     * state can't be confirmed, it throws and the position is left for the fill check.
     *
     * @throws IllegalArgumentException the user has no PENDING_ENTRY position with that id
     * @throws IllegalStateException    Zerodha didn't confirm the cancel
     */
    public void cancelPendingPosition(Long userId, Long positionId) {
        tradeLock.callOrThrow(userId, MANUAL_LOCK_WAIT, () -> {
            cancelPendingPositionLocked(userId, positionId);
            return null;
        });
    }

    private void cancelPendingPositionLocked(Long userId, Long positionId) {
        Position pos = db.getPositionsByStatus(userId, PositionStatus.PENDING_ENTRY).stream()
                .filter(p -> p.getId().equals(positionId))
                .findFirst()
                .orElseThrow(() -> new IllegalArgumentException("Pending position not found: " + positionId));

        UserConfig config = db.getUserConfigByUserId(userId)
                .orElseThrow(() -> new IllegalStateException("No config for user " + userId));

        log.info("[CANCEL] START pos={} symbol={} user={}", positionId, pos.getSymbol(), pos.getUser().getId());
        BrokerAdapter broker = brokerAdapterFactory.forUser(config);

        String orderId = pos.getEntryOrderId();
        if (orderId != null) {
            try {
                broker.cancelOrder(orderId);
                log.info("[CANCEL] entry order cancelled pos={} order={}", positionId, orderId);
            } catch (BrokerTokenException e) {
                throw e;
            } catch (RuntimeException e) {
                log.warn("[CANCEL] could not cancel entry order {} for pos={}: {}", orderId, positionId, e.getMessage());
                confirmOrderGone(broker, orderId, positionId);
            }
        }

        db.markPositionCancelled(positionId);
        events.publishEvent(new OrderCancelledEvent(positionId, pos.getSymbol(), orderId, "manual_cancel"));
        log.info("[CANCEL] DONE pos={} symbol={}", positionId, pos.getSymbol());
    }

    /** After a failed cancel: proceed only if Zerodha says the order is already cancelled or rejected. */
    private void confirmOrderGone(BrokerAdapter broker, String orderId, Long positionId) {
        BrokerOrderStatus status;
        try {
            status = broker.getOrderDetail(orderId).status();
        } catch (BrokerTokenException e) {
            throw e;
        } catch (RuntimeException e) {
            status = BrokerOrderStatus.UNKNOWN;
        }
        if (status != BrokerOrderStatus.CANCELLED && status != BrokerOrderStatus.REJECTED) {
            log.warn("[CANCEL] pos={} left unchanged — order {} is {}", positionId, orderId, status);
            throw new IllegalStateException("Zerodha didn't confirm the cancel (order " + orderId + " is " + status
                    + "). If it filled, the position will show as active after the next fill check.");
        }
    }

    // ── Manual fill confirmation (admin) ────────────────────────────────────────

    /**
     * Manually confirms a fill for a pending position whose order can no longer be verified
     * with Zerodha (e.g. aged past the trading day — see {@link com.trading.portfolio.events.OrderLookupFailedEvent}).
     * The caller is asserting ground truth from Zerodha's own order/holdings view; this never
     * queries the broker to decide fill status, only to place the resulting GTT target order.
     */
    public Long confirmManualFill(Long positionId, int quantity, BigDecimal avgPrice) {
        Position pos = db.getPendingEntryPositions().stream()
                .filter(p -> p.getId().equals(positionId))
                .findFirst()
                .orElseThrow(() -> new IllegalArgumentException("Pending position not found: " + positionId));

        UserConfig config = db.getUserConfigByUserId(pos.getUser().getId())
                .orElseThrow(() -> new IllegalStateException("No config for user " + pos.getUser().getId()));

        log.info("[CONFIRM-FILL] START pos={} symbol={} qty={} avgPrice={}",
                positionId, pos.getSymbol(), quantity, avgPrice);
        BrokerAdapter broker = brokerAdapterFactory.forUser(config);

        handleFill(config, broker, pos, new BrokerOrderDetail(BrokerOrderStatus.COMPLETE, quantity, avgPrice));

        log.info("[CONFIRM-FILL] DONE pos={} symbol={}", positionId, pos.getSymbol());
        return positionId;
    }

    // ── Manual exit ───────────────────────────────────────────────────────────

    public void manualExit(Long positionId) {
        withPositionLock(positionId, () -> { manualExitLocked(positionId); return null; });
    }

    private void manualExitLocked(Long positionId) {
        Position pos = db.getActivePositions().stream()
                .filter(p -> p.getId().equals(positionId))
                .findFirst()
                .orElseThrow(() -> new IllegalArgumentException("Active position not found: " + positionId));

        UserConfig config = db.getUserConfigByUserId(pos.getUser().getId())
                .orElseThrow(() -> new IllegalStateException("No config for user " + pos.getUser().getId()));

        log.info("[MANUAL] START pos={} symbol={} user={}", positionId, pos.getSymbol(), pos.getUser().getId());
        BrokerAdapter broker = brokerAdapterFactory.forUser(config);

        // Cancel GTT so it doesn't fire after we sell
        if (pos.getGttOrderId() != null) {
            try { broker.cancelGttOrder(pos.getGttOrderId()); }
            catch (Exception e) { log.warn("[MANUAL] could not cancel GTT {}: {}", pos.getGttOrderId(), e.getMessage()); }
        }

        // Place a protected CNC "market" sell (LIMIT priced off LTP — see ZerodhaApiClient) to
        // actually exit the position. Do NOT mark the DB position closed if the broker call
        // fails — the stock is still held.
        String tag = "pos_" + positionId + "_manual";
        Map<String, BigDecimal> quotes = fetchQuotesSafe(broker, config, List.of(pos.getSymbol()), tag);
        BigDecimal ltp = quotes.get(pos.getSymbol());
        if (ltp == null) {
            throw new IllegalStateException("Could not fetch a live price for " + pos.getSymbol()
                    + " — cannot place a protected exit order. Try again shortly.");
        }
        String sellOrderId = broker.placeMarketSellOrder(pos.getSymbol(), pos.getQuantity(), ltp, tag);
        db.recordManualExitOrder(positionId, sellOrderId);
        log.info("[MANUAL] market sell placed pos={} symbol={} qty={} order={}",
                positionId, pos.getSymbol(), pos.getQuantity(), sellOrderId);

        db.closePosition(positionId, PositionStatus.CLOSED_MANUAL, null, null);
        events.publishEvent(new PositionClosedEvent(positionId, pos.getSymbol(),
                PositionStatus.CLOSED_MANUAL, null));
        log.info("[MANUAL] DONE pos={} symbol={}", positionId, pos.getSymbol());
    }

    /**
     * Same as {@link #manualExit}, for a position already closed directly in Zerodha — no broker
     * order is placed. Needed because a live sell order (manualExit) is rejected by Zerodha with
     * "Insufficient stock holding" once the holding is already gone, which would otherwise leave
     * the position stuck ACTIVE in this app forever with no way to close it.
     */
    public Long recordManualExit(Long positionId, BigDecimal exitPrice) {
        return withPositionLock(positionId, () -> recordManualExitLocked(positionId, exitPrice));
    }

    private Long recordManualExitLocked(Long positionId, BigDecimal exitPrice) {
        Position pos = requireActivePosition(positionId);
        UserConfig config = requireConfig(pos);

        log.info("[MANUAL] START (record) pos={} symbol={} user={} exitPrice={}",
                positionId, pos.getSymbol(), pos.getUser().getId(), exitPrice);
        BrokerAdapter broker = brokerAdapterFactory.forUser(config);

        // Cancel GTT so it doesn't fire against a position that no longer exists
        if (pos.getGttOrderId() != null) {
            try { broker.cancelGttOrder(pos.getGttOrderId()); }
            catch (Exception e) { log.warn("[MANUAL] could not cancel GTT {}: {}", pos.getGttOrderId(), e.getMessage()); }
        }

        db.recordRemoveOrder(positionId, config, null, pos.getQuantity(), exitPrice, OrderKind.MANUAL);

        BigDecimal realisedPnl = exitPrice.subtract(pos.getAvgEntryPrice())
                .multiply(BigDecimal.valueOf(pos.getQuantity()));
        db.closePosition(positionId, PositionStatus.CLOSED_MANUAL, realisedPnl, exitPrice);
        events.publishEvent(new PositionClosedEvent(positionId, pos.getSymbol(),
                PositionStatus.CLOSED_MANUAL, realisedPnl));
        log.info("[MANUAL] DONE (record) pos={} symbol={} pnl={}", positionId, pos.getSymbol(), realisedPnl);
        return positionId;
    }

    // ── Quantity adjustment (add/remove on an existing ACTIVE position) ────────

    /**
     * Adds to an ACTIVE position by placing a live market buy order, then confirms the actual
     * filled quantity and fill price with the broker (see {@link #awaitMarketFill}) before
     * touching the position — those numbers become the new quantity and cost basis, so this
     * never assumes the requested quantity landed or approximates the price from a quote.
     */
    public Long addQuantity(Long positionId, int addQty) {
        return withPositionLock(positionId, () -> addQuantityLocked(positionId, addQty));
    }

    private Long addQuantityLocked(Long positionId, int addQty) {
        Position pos = requireActivePosition(positionId);
        UserConfig config = requireConfig(pos);
        if (Boolean.TRUE.equals(config.getTradingPaused())) {
            throw new IllegalStateException("Trading is paused — enable it in Settings");
        }

        log.info("[ADD-QTY] START pos={} symbol={} +{}", positionId, pos.getSymbol(), addQty);
        BrokerAdapter broker = brokerAdapterFactory.forUser(config);

        String tag = "pos_" + positionId + "_add";
        String orderId = broker.placeMarketBuyOrder(pos.getSymbol(), addQty, tag);
        BrokerOrderDetail detail = awaitMarketFill(broker, orderId, pos.getSymbol());
        int filledQty = detail.filledQuantity() > 0 ? detail.filledQuantity() : addQty;
        BigDecimal fillPrice = detail.avgPrice();

        db.recordAddOrder(positionId, config, orderId, filledQty, fillPrice, OrderKind.MARKET);

        int newQty = pos.getQuantity() + filledQty;
        BigDecimal newAvgPrice = weightedAveragePrice(pos.getAvgEntryPrice(), pos.getQuantity(), fillPrice, filledQty);
        applyQuantityChange(config, broker, pos, newQty, newAvgPrice);

        log.info("[ADD-QTY] DONE pos={} symbol={} qty={} avgPrice={} order={}",
                positionId, pos.getSymbol(), newQty, newAvgPrice, orderId);
        return positionId;
    }

    /**
     * Same as {@link #addQuantity}, for shares the user already bought directly in Zerodha —
     * no broker order is placed; the asserted {@code avgPrice} is used for the weighted average.
     */
    public Long recordAddQuantity(Long positionId, int addQty, BigDecimal avgPrice) {
        return withPositionLock(positionId, () -> recordAddQuantityLocked(positionId, addQty, avgPrice));
    }

    private Long recordAddQuantityLocked(Long positionId, int addQty, BigDecimal avgPrice) {
        Position pos = requireActivePosition(positionId);
        UserConfig config = requireConfig(pos);

        log.info("[ADD-QTY] START (manual) pos={} symbol={} +{} avgPrice={}",
                positionId, pos.getSymbol(), addQty, avgPrice);
        BrokerAdapter broker = brokerAdapterFactory.forUser(config); // needed only for GTT recalculation

        db.recordAddOrder(positionId, config, null, addQty, avgPrice, OrderKind.MANUAL);

        int newQty = pos.getQuantity() + addQty;
        BigDecimal newAvgPrice = weightedAveragePrice(pos.getAvgEntryPrice(), pos.getQuantity(), avgPrice, addQty);
        applyQuantityChange(config, broker, pos, newQty, newAvgPrice);

        log.info("[ADD-QTY] DONE (manual) pos={} symbol={} qty={} avgPrice={}",
                positionId, pos.getSymbol(), newQty, newAvgPrice);
        return positionId;
    }

    /**
     * Removes part of an ACTIVE position by placing a live market sell order, then confirms the
     * actual filled quantity with the broker (see {@link #awaitMarketFill}) before touching the
     * position, rather than assuming the requested quantity sold. Rejects a removal that would
     * leave nothing behind — use {@link #manualExit} to close the position entirely.
     * avgEntryPrice is unaffected by a sell (cost basis of the remaining shares doesn't change).
     */
    public Long removeQuantity(Long positionId, int removeQty) {
        return withPositionLock(positionId, () -> removeQuantityLocked(positionId, removeQty));
    }

    private Long removeQuantityLocked(Long positionId, int removeQty) {
        Position pos = requireActivePosition(positionId);
        validateRemovalQty(pos, removeQty);
        UserConfig config = requireConfig(pos);

        log.info("[REMOVE-QTY] START pos={} symbol={} -{}", positionId, pos.getSymbol(), removeQty);
        BrokerAdapter broker = brokerAdapterFactory.forUser(config);

        String tag = "pos_" + positionId + "_remove";
        String orderId = broker.placeMarketSellOrder(pos.getSymbol(), removeQty, tag);
        BrokerOrderDetail detail = awaitMarketFill(broker, orderId, pos.getSymbol());
        int soldQty = detail.filledQuantity() > 0 ? detail.filledQuantity() : removeQty;

        db.recordRemoveOrder(positionId, config, orderId, soldQty, detail.avgPrice(), OrderKind.MARKET);

        int newQty = pos.getQuantity() - soldQty;
        applyQuantityChange(config, broker, pos, newQty, pos.getAvgEntryPrice());

        log.info("[REMOVE-QTY] DONE pos={} symbol={} qty={} order={}", positionId, pos.getSymbol(), newQty, orderId);
        return positionId;
    }

    /**
     * Same as {@link #removeQuantity}, for shares the user already sold directly in Zerodha —
     * no broker order is placed.
     */
    public Long recordRemoveQuantity(Long positionId, int removeQty, BigDecimal salePrice) {
        return withPositionLock(positionId, () -> recordRemoveQuantityLocked(positionId, removeQty, salePrice));
    }

    private Long recordRemoveQuantityLocked(Long positionId, int removeQty, BigDecimal salePrice) {
        Position pos = requireActivePosition(positionId);
        validateRemovalQty(pos, removeQty);
        UserConfig config = requireConfig(pos);

        log.info("[REMOVE-QTY] START (manual) pos={} symbol={} -{} salePrice={}",
                positionId, pos.getSymbol(), removeQty, salePrice);
        BrokerAdapter broker = brokerAdapterFactory.forUser(config); // needed only for GTT recalculation

        db.recordRemoveOrder(positionId, config, null, removeQty, salePrice, OrderKind.MANUAL);

        int newQty = pos.getQuantity() - removeQty;
        applyQuantityChange(config, broker, pos, newQty, pos.getAvgEntryPrice());

        log.info("[REMOVE-QTY] DONE (manual) pos={} symbol={} qty={}", positionId, pos.getSymbol(), newQty);
        return positionId;
    }

    /**
     * Runs a position change under the owning user's {@link UserTradeLock}, so it can't interleave with
     * the holdings reconciler or an order run for the same user. Unknown ids run unlocked and fail inside.
     */
    private <T> T withPositionLock(Long positionId, java.util.function.Supplier<T> body) {
        Long userId = db.getPositionById(positionId).map(p -> p.getUser().getId()).orElse(null);
        if (userId == null) return body.get();
        return tradeLock.callOrThrow(userId, MANUAL_LOCK_WAIT, body);
    }

    private Position requireActivePosition(Long positionId) {
        return db.getPositionById(positionId)
                .filter(p -> p.getStatus() == PositionStatus.ACTIVE)
                .orElseThrow(() -> new IllegalArgumentException("Active position not found: " + positionId));
    }

    private UserConfig requireConfig(Position pos) {
        return db.getUserConfigByUserId(pos.getUser().getId())
                .orElseThrow(() -> new IllegalStateException("No config for user " + pos.getUser().getId()));
    }

    private void validateRemovalQty(Position pos, int removeQty) {
        if (removeQty >= pos.getQuantity()) {
            throw new IllegalArgumentException(
                    "Cannot remove the entire position this way — use Close instead");
        }
    }

    private static final int FILL_POLL_ATTEMPTS = 3;
    private static final long FILL_POLL_DELAY_MS = 400;

    /**
     * Polls the broker for a just-placed market order's terminal outcome (filled or failed).
     * Market orders execute against available liquidity almost immediately, so a short bounded
     * poll is enough in practice — but this never falls back to assuming success. The filled
     * quantity and fill price get written into the position's quantity and cost basis, so a
     * guess here would silently corrupt them; if the order hasn't resolved to a fully-filled
     * state with a real fill price within the poll budget, this throws rather than guessing,
     * leaving it for the user to verify on Zerodha and reconcile via "Record only" if needed.
     */
    private BrokerOrderDetail awaitMarketFill(BrokerAdapter broker, String orderId, String symbol) {
        BrokerOrderDetail detail = null;
        for (int attempt = 1; attempt <= FILL_POLL_ATTEMPTS; attempt++) {
            detail = broker.getOrderDetail(orderId);
            boolean resolved = detail.isFailed()
                    || (detail.isFullyFilled() && detail.avgPrice() != null && detail.avgPrice().signum() > 0);
            if (resolved) break;
            if (attempt < FILL_POLL_ATTEMPTS) sleepBriefly(FILL_POLL_DELAY_MS);
        }

        if (detail.isFailed()) {
            throw new IllegalStateException("Order " + orderId + " for " + symbol
                    + " was not filled by the broker (status: " + detail.status() + ") — no changes were made.");
        }
        if (!detail.isFullyFilled() || detail.avgPrice() == null || detail.avgPrice().signum() <= 0) {
            throw new IllegalStateException("Order " + orderId + " for " + symbol
                    + " has not confirmed as filled yet — check Zerodha directly. The order was placed but "
                    + "this app's records were not updated; if it did fill, use \"Record only\" to reconcile.");
        }
        return detail;
    }

    private static void sleepBriefly(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private static BigDecimal weightedAveragePrice(BigDecimal existingAvg, int existingQty,
                                                    BigDecimal addPrice, int addQty) {
        BigDecimal existingCost = existingAvg.multiply(BigDecimal.valueOf(existingQty));
        BigDecimal addCost = addPrice.multiply(BigDecimal.valueOf(addQty));
        return existingCost.add(addCost)
                .divide(BigDecimal.valueOf(existingQty + addQty), 4, RoundingMode.HALF_UP);
    }

    /**
     * Updates quantity/avgPrice and, if the position currently has a target GTT, cancels and
     * re-places it for the configured booking percentage of the new total quantity — keeping the
     * partial-profit-booking behavior consistent after a manual quantity change. If there was no
     * GTT to begin with, none is placed (the position stays managed the way it already was).
     *
     * <p>The replacement is only placed if cancellation of the old GTT actually succeeded. If
     * cancellation fails, the old GTT may still be live on Zerodha — placing a second one anyway
     * would risk two competing triggers on the same symbol/target both firing and overselling.
     * In that case the old gttOrderId/gttQuantity is kept as-is (best-effort — it's now sized for
     * the old quantity, not the new one) and flagged for manual reconciliation.
     */
    private void applyQuantityChange(UserConfig config, BrokerAdapter broker, Position pos,
                                     int newQty, BigDecimal newAvgPrice) {
        String newGttId = pos.getGttOrderId();
        Integer newGttQuantity = pos.getGttQuantity();

        if (pos.getGttOrderId() != null) {
            boolean cancelled;
            try {
                broker.cancelGttOrder(pos.getGttOrderId());
                cancelled = true;
            } catch (Exception e) {
                cancelled = false;
                log.error("Could not cancel GTT {} for pos={} before quantity change: {} — skipping GTT " +
                        "re-placement to avoid a duplicate trigger; existing GTT (sized for the OLD quantity) " +
                        "left in place and needs manual reconciliation",
                        pos.getGttOrderId(), pos.getId(), e.getMessage());
            }

            if (cancelled) {
                int bookQty = targetBookQuantity(config, newQty);
                try {
                    newGttId = broker.placeGttTargetOrder(pos.getSymbol(), bookQty,
                            pos.getSignal().getTarget(), "pos_" + pos.getId());
                    newGttQuantity = bookQty;
                } catch (BrokerException e) {
                    log.error("Could not re-place target GTT for pos={} after quantity change: {} — position left without GTT",
                            pos.getId(), e.getMessage());
                    newGttId = null;
                    newGttQuantity = null;
                }
            }
        }

        db.adjustPositionQuantity(pos.getId(), pos.getQuantity(), newQty, newAvgPrice, newGttId, newGttQuantity);
    }
}
