package com.trading.portfolio;

import com.trading.signals.*;
import com.trading.users.UserConfig;
import com.trading.users.UserConfigRepository;
import com.trading.users.UserRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * Encapsulates all @Transactional DB operations for the portfolio engine.
 * Exists as a separate bean so PortfolioEngine can call @Transactional methods
 * through the Spring proxy (avoiding self-invocation issues).
 */
@Service
@RequiredArgsConstructor
public class PortfolioDbService {

    private static final List<PositionStatus> ACTIVE_STATUSES =
            List.of(PositionStatus.PENDING_ENTRY, PositionStatus.ACTIVE);
    /** A full exit by any route. CANCELLED (entry never filled) is not a close, so the signal stays tradeable. */
    private static final List<PositionStatus> CLOSED_STATUSES =
            List.of(PositionStatus.CLOSED_TARGET, PositionStatus.CLOSED_SL, PositionStatus.CLOSED_MANUAL);
    /** Open or closed: either way the user has already traded the signal and must not be entered again. */
    private static final List<PositionStatus> TRADED_STATUSES =
            Stream.concat(ACTIVE_STATUSES.stream(), CLOSED_STATUSES.stream()).toList();

    private final UserConfigRepository userConfigRepository;
    private final UserRepository userRepository;
    private final SignalRepository signalRepository;
    private final PositionRepository positionRepository;
    private final OrderRepository orderRepository;
    private final com.trading.signals.SignalSkipRepository signalSkipRepository;

    @Transactional(readOnly = true)
    public List<UserConfig> getConnectedUsers() {
        return userConfigRepository.findByZerodhaConnectedTrue();
    }

    @Transactional(readOnly = true)
    public Optional<UserConfig> getUserConfigByUserId(Long userId) {
        return userConfigRepository.findByUser_Id(userId);
    }

    @Transactional(readOnly = true)
    public long countActivePositions(Long userId) {
        return positionRepository.countByUserIdAndStatusIn(userId, ACTIVE_STATUSES);
    }

    @Transactional(readOnly = true)
    public Set<String> getOccupiedSymbols(Long userId) {
        return positionRepository.findByUserIdAndStatusIn(userId, ACTIVE_STATUSES)
                .stream().map(Position::getSymbol).collect(Collectors.toSet());
    }

    @Transactional(readOnly = true)
    public List<Signal> getCandidateSignals(Long userId, Set<String> occupiedSymbols, boolean includeInstagram) {
        return getCandidateSignals(userId, occupiedSymbols, includeInstagram, null);
    }

    /** As above, limited to {@code onlyIds} (null = all) before the per-signal position check. */
    @Transactional(readOnly = true)
    public List<Signal> getCandidateSignals(Long userId, Set<String> occupiedSymbols, boolean includeInstagram,
                                            Set<Long> onlyIds) {
        Set<Long> skipped = signalSkipRepository.findSignalIdsByUserId(userId);
        return signalRepository.findByStatus(SignalStatus.ACTIVE).stream()
                .filter(s -> !s.isPersonal()) // personal signals are never auto-traded
                .filter(s -> onlyIds == null || onlyIds.contains(s.getId()))
                .filter(s -> !skipped.contains(s.getId()))
                .filter(s -> includeInstagram || s.getSource() != SignalSource.INSTAGRAM)
                .filter(s -> !occupiedSymbols.contains(s.getSymbol()))
                .filter(s -> !positionRepository.existsByUserIdAndSignalIdAndStatusIn(
                        userId, s.getId(), TRADED_STATUSES))
                .toList();
    }

    /** True once the user has fully exited a position on this signal; signals are shared, so this is per user. */
    @Transactional(readOnly = true)
    public boolean hasClosedPosition(Long userId, Long signalId) {
        return positionRepository.existsByUserIdAndSignalIdAndStatusIn(userId, signalId, CLOSED_STATUSES);
    }

    @Transactional(readOnly = true)
    public boolean hasActivePosition(Long userId, Long signalId) {
        return positionRepository.existsByUserIdAndSignalIdAndStatusIn(
                userId, signalId, ACTIVE_STATUSES);
    }

    @Transactional
    public Long createPendingPosition(UserConfig config, Signal signal, int quantity) {
        return createPendingPosition(config, signal, quantity, EntrySource.AUTO);
    }

    @Transactional
    public Long createPendingPosition(UserConfig config, Signal signal, int quantity, EntrySource entrySource) {
        Position position = Position.builder()
                .user(config.getUser())
                .signal(signal)
                .symbol(signal.getSymbol())
                .quantity(quantity)
                .status(PositionStatus.PENDING_ENTRY)
                .entrySource(entrySource)
                .build();
        return positionRepository.save(position).getId();
    }

    @Transactional
    public void recordEntryOrder(Long positionId, UserConfig config, Signal signal,
                                 String zerodhaOrderId, int quantity) {
        Position position = positionRepository.findById(positionId).orElseThrow();

        Order order = Order.builder()
                .user(config.getUser())
                .position(position)
                .zerodhaOrderId(zerodhaOrderId)
                .type(OrderType.ENTRY)
                .orderKind(OrderKind.LIMIT)
                .symbol(signal.getSymbol())
                .quantity(quantity)
                .price(signal.getEntryPrice())
                .status(OrderStatus.PENDING)
                .build();
        orderRepository.save(order);

        position.setEntryOrderId(zerodhaOrderId);
        positionRepository.save(position);
    }

    /**
     * Records the entry Order for a manually-recorded fill: no Zerodha order_id (the user placed
     * it directly in Zerodha, outside our broker integration), priced at the user-asserted avgPrice
     * rather than the signal's entry price.
     */
    @Transactional
    public void recordManualEntryOrder(Long positionId, UserConfig config, Signal signal,
                                       int quantity, BigDecimal avgPrice) {
        Position position = positionRepository.findById(positionId).orElseThrow();

        Order order = Order.builder()
                .user(config.getUser())
                .position(position)
                .zerodhaOrderId(null)
                .type(OrderType.ENTRY)
                .orderKind(OrderKind.MANUAL)
                .symbol(signal.getSymbol())
                .quantity(quantity)
                .price(avgPrice)
                .status(OrderStatus.PENDING)
                .build();
        orderRepository.save(order);
    }

    @Transactional
    public void cancelPosition(Long positionId) {
        positionRepository.findById(positionId).ifPresent(p -> {
            p.setStatus(PositionStatus.CANCELLED);
            positionRepository.save(p);
        });
    }

    @Transactional(readOnly = true)
    public List<Position> getPendingEntryPositions() {
        return positionRepository.findByStatusFetchSignal(PositionStatus.PENDING_ENTRY);
    }

    @Transactional(readOnly = true)
    public List<Position> getActivePositions() {
        return positionRepository.findByStatus(PositionStatus.ACTIVE);
    }

    @Transactional(readOnly = true)
    public List<Position> getActivePositionsByBasis(StopLossBasis basis) {
        return positionRepository.findActiveBySignalClosingBasis(basis);
    }

    /**
     * Records a partial exit at target: reduces qty, sets breakeven SL, clears GTT id.
     * Position status stays ACTIVE so the closing-basis scheduler can handle the remainder.
     */
    @Transactional
    public void partialExitPosition(Long positionId, int remainingQty, BigDecimal breakevenSl) {
        Position position = positionRepository.findById(positionId).orElseThrow();
        position.setQuantity(remainingQty);
        position.setBreakevenSl(breakevenSl);
        position.setGttOrderId(null);
        position.setGttQuantity(null);
        positionRepository.save(position);
    }

    @Transactional
    public void activatePosition(Long positionId, int filledQty,
                                 BigDecimal avgPrice, String gttId, Integer gttQuantity) {
        Position position = positionRepository.findById(positionId).orElseThrow();
        position.setStatus(PositionStatus.ACTIVE);
        position.setQuantity(filledQty);
        position.setAvgEntryPrice(avgPrice);
        position.setGttOrderId(gttId);
        position.setGttQuantity(gttId != null ? gttQuantity : null);
        position.setOpenedAt(LocalDateTime.now());
        positionRepository.save(position);

        // Mark entry order as filled
        orderRepository.findFirstByPositionIdAndType(positionId, OrderType.ENTRY)
                .ifPresent(o -> { o.setStatus(OrderStatus.FILLED); orderRepository.save(o); });
    }

    @Transactional
    public void markPositionCancelled(Long positionId) {
        markPositionCancelled(positionId, null);
    }

    /** Cancels the position and its entry order, keeping the broker's reason on the order when given. */
    @Transactional
    public void markPositionCancelled(Long positionId, String reason) {
        Position position = positionRepository.findById(positionId).orElseThrow();
        position.setStatus(PositionStatus.CANCELLED);
        positionRepository.save(position);

        orderRepository.findFirstByPositionIdAndType(positionId, OrderType.ENTRY)
                .ifPresent(o -> {
                    o.setStatus(OrderStatus.CANCELLED);
                    if (reason != null) o.setStatusMessage(truncate(reason, 500));
                    orderRepository.save(o);
                });
    }

    private static String truncate(String s, int max) {
        return s.length() <= max ? s : s.substring(0, max);
    }

    @Transactional
    public void recordManualExitOrder(Long positionId, String zerodhaOrderId) {
        Position position = positionRepository.findById(positionId).orElseThrow();
        Order order = Order.builder()
                .user(position.getUser())
                .position(position)
                .zerodhaOrderId(zerodhaOrderId)
                .type(OrderType.EXIT_MANUAL)
                .orderKind(OrderKind.MARKET)
                .symbol(position.getSymbol())
                .quantity(position.getQuantity())
                .status(OrderStatus.PENDING)
                .build();
        orderRepository.save(order);
    }

    /**
     * Records an ADD order (buy more of an already-ACTIVE position). {@code kind} is MARKET for a
     * live broker order (status PENDING, never later reconciled — mirrors {@link #recordManualExitOrder})
     * or MANUAL for a trade the user already made directly in Zerodha (status FILLED immediately,
     * since it's an already-done fact — mirrors {@link #recordManualEntryOrder}).
     */
    @Transactional
    public void recordAddOrder(Long positionId, UserConfig config, String zerodhaOrderId,
                               int quantity, BigDecimal price, OrderKind kind) {
        Position position = positionRepository.findById(positionId).orElseThrow();
        Order order = Order.builder()
                .user(config.getUser())
                .position(position)
                .zerodhaOrderId(zerodhaOrderId)
                .type(OrderType.ADD)
                .orderKind(kind)
                .symbol(position.getSymbol())
                .quantity(quantity)
                .price(price)
                .status(kind == OrderKind.MANUAL ? OrderStatus.FILLED : OrderStatus.PENDING)
                .build();
        orderRepository.save(order);
    }

    /**
     * Records a partial manual sell (reduces quantity without closing the position). Reuses
     * {@link OrderType#EXIT_MANUAL} — a partial manual sell is the same category as a full manual
     * exit, just for less than the full quantity.
     */
    @Transactional
    public void recordRemoveOrder(Long positionId, UserConfig config, String zerodhaOrderId,
                                  int quantity, BigDecimal price, OrderKind kind) {
        Position position = positionRepository.findById(positionId).orElseThrow();
        Order order = Order.builder()
                .user(config.getUser())
                .position(position)
                .zerodhaOrderId(zerodhaOrderId)
                .type(OrderType.EXIT_MANUAL)
                .orderKind(kind)
                .symbol(position.getSymbol())
                .quantity(quantity)
                .price(price)
                .status(kind == OrderKind.MANUAL ? OrderStatus.FILLED : OrderStatus.PENDING)
                .build();
        orderRepository.save(order);
    }

    /**
     * Applies a quantity change (add or remove) to an ACTIVE position via an atomic conditional
     * update: the write only succeeds if the position's quantity still equals
     * {@code expectedQuantity} — the value the caller (in {@link PortfolioEngine}) based its
     * computation of {@code newQuantity}/{@code newAvgPrice} on. This guards against a lost
     * update if the position was modified concurrently between that read and this write (e.g. a
     * scheduler-triggered target/SL exit, or another add/remove call) — without it, this write
     * would silently overwrite whatever the concurrent change did.
     *
     * <p>Throws if no row matched (position was modified concurrently, or doesn't exist). Note
     * this runs after the caller has already placed any live broker order for a live add/remove —
     * that order can't be undone, so a thrown exception here still needs human reconciliation via
     * the Orders page, same as any other broker-call-succeeded-but-DB-write-failed case in this
     * app (e.g. GTT re-placement failure).
     */
    @Transactional
    public void adjustPositionQuantity(Long positionId, int expectedQuantity, int newQuantity,
                                       BigDecimal newAvgPrice, String gttId, Integer gttQuantity) {
        Integer normalizedGttQuantity = gttId != null ? gttQuantity : null;
        int updated = positionRepository.updateQuantityIfUnchanged(
                positionId, expectedQuantity, newQuantity, newAvgPrice, gttId, normalizedGttQuantity);
        if (updated == 0) {
            throw new IllegalStateException("Position " + positionId
                    + " was modified concurrently — please refresh and try again.");
        }
    }

    @Transactional
    public void closePosition(Long positionId, PositionStatus closeStatus, BigDecimal realisedPnl,
                              BigDecimal exitPrice) {
        Position position = positionRepository.findById(positionId).orElseThrow();
        position.setStatus(closeStatus);
        position.setRealisedPnl(realisedPnl);
        position.setExitPrice(exitPrice);
        position.setClosedAt(LocalDateTime.now());
        positionRepository.save(position);
    }

    // ── Closing-basis stop-loss exits ────────────────────────────────────────

    @Transactional(readOnly = true)
    public List<Position> getPositionsWithSlExitDue() {
        return positionRepository.findByStatusAndSlExitDueAtIsNotNull(PositionStatus.ACTIVE);
    }

    /** Marks the stop as breached; a position already marked keeps its first breach time. */
    @Transactional
    public void markSlExitDue(Long positionId, LocalDateTime at) {
        positionRepository.findById(positionId).ifPresent(p -> {
            if (p.getSlExitDueAt() != null) return;
            p.setSlExitDueAt(at);
            positionRepository.save(p);
        });
    }

    /** Records a stop-loss sell placed at Zerodha: on the position (so it is awaited) and in Orders. */
    @Transactional
    public void recordSlExitOrder(Long positionId, String zerodhaOrderId, int quantity, BigDecimal price,
                                  LocalDateTime at) {
        Position position = positionRepository.findById(positionId).orElseThrow();
        position.setSlExitOrderId(zerodhaOrderId);
        position.setSlExitPlacedAt(at);
        positionRepository.save(position);
        orderRepository.save(Order.builder()
                .user(position.getUser())
                .position(position)
                .zerodhaOrderId(zerodhaOrderId)
                .type(OrderType.EXIT_SL)
                .orderKind(OrderKind.MARKET)
                .symbol(position.getSymbol())
                .quantity(quantity)
                .price(price)
                .status(OrderStatus.PENDING)
                .build());
    }

    /**
     * The working stop-loss sell ended without filling completely (cancelled, rejected, expired): forget it so
     * a new one can go in. Shares it did sell ({@code soldQty} at {@code soldPrice}; 0 for none) leave the
     * position in the same transaction, their P&amp;L carried in realisedPnl until the rest is sold — so a crash
     * can't count them twice.
     */
    @Transactional
    public void endSlExitOrder(Long positionId, OrderStatus finalStatus, String statusMessage,
                               int soldQty, BigDecimal soldPrice) {
        Position position = positionRepository.findById(positionId).orElseThrow();
        if (soldQty > 0 && soldPrice != null && soldQty < position.getQuantity()) {
            BigDecimal soldPnl = soldPrice.subtract(position.getAvgEntryPrice()).multiply(BigDecimal.valueOf(soldQty));
            BigDecimal carried = position.getRealisedPnl() != null ? position.getRealisedPnl() : BigDecimal.ZERO;
            position.setQuantity(position.getQuantity() - soldQty);
            position.setRealisedPnl(carried.add(soldPnl));
        }
        String orderId = position.getSlExitOrderId();
        position.setSlExitOrderId(null);
        position.setSlExitPlacedAt(null);
        positionRepository.save(position);
        if (orderId == null) return;
        orderRepository.findFirstByZerodhaOrderId(orderId).ifPresent(o -> {
            o.setStatus(finalStatus);
            if (statusMessage != null) o.setStatusMessage(truncate(statusMessage, 500));
            orderRepository.save(o);
        });
    }

    @Transactional(readOnly = true)
    public Optional<BigDecimal> getOrderPrice(String zerodhaOrderId) {
        if (zerodhaOrderId == null) return Optional.empty();
        return orderRepository.findFirstByZerodhaOrderId(zerodhaOrderId).map(Order::getPrice);
    }

    /** Counts one failed stop-loss sell attempt; returns the new total. */
    @Transactional
    public int addSlExitFailure(Long positionId) {
        Position position = positionRepository.findById(positionId).orElseThrow();
        position.setSlExitAttempts(position.getSlExitAttempts() + 1);
        positionRepository.save(position);
        return position.getSlExitAttempts();
    }

    @Transactional
    public void markSlExitAlerted(Long positionId) {
        positionRepository.findById(positionId).ifPresent(p -> {
            p.setSlExitAlerted(true);
            positionRepository.save(p);
        });
    }

    /**
     * Closes the position as CLOSED_SL once the stop-loss sell is known to have filled. {@code estimated} when
     * the exit price is not Zerodha's fill price (the sale was inferred from holdings).
     */
    @Transactional
    public void completeSlExit(Long positionId, BigDecimal exitPrice, BigDecimal realisedPnl, boolean estimated) {
        Position position = positionRepository.findById(positionId).orElseThrow();
        String orderId = position.getSlExitOrderId();
        position.setStatus(PositionStatus.CLOSED_SL);
        position.setExitPrice(exitPrice);
        position.setExitPriceEstimated(estimated);
        position.setRealisedPnl(realisedPnl);
        position.setClosedAt(LocalDateTime.now());
        position.setSlExitOrderId(null);
        positionRepository.save(position);
        if (orderId == null) return;
        orderRepository.findFirstByZerodhaOrderId(orderId).ifPresent(o -> {
            o.setStatus(OrderStatus.FILLED);
            orderRepository.save(o);
        });
    }

    // ── Target GTT bookkeeping ───────────────────────────────────────────────

    @Transactional(readOnly = true)
    public List<Position> getActivePositionsMissingTarget() {
        return positionRepository.findActiveMissingTarget();
    }

    /** Sets (or, with a null id, clears) the position's target GTT. */
    @Transactional
    public void setTargetGtt(Long positionId, String gttId, Integer gttQuantity) {
        positionRepository.findById(positionId).ifPresent(p -> {
            p.setGttOrderId(gttId);
            p.setGttQuantity(gttId != null ? gttQuantity : null);
            positionRepository.save(p);
        });
    }

    // ── Holdings reconciler state ────────────────────────────────────────────

    @Transactional
    public void markExitSuspected(Long positionId, int heldQty, LocalDateTime at) {
        positionRepository.findById(positionId).ifPresent(p -> {
            p.setExitSuspectedAt(at);
            p.setExitSuspectedQty(heldQty);
            positionRepository.save(p);
        });
    }

    @Transactional
    public void clearExitSuspected(Long positionId) {
        positionRepository.findById(positionId).ifPresent(p -> {
            p.setExitSuspectedAt(null);
            p.setExitSuspectedQty(null);
            positionRepository.save(p);
        });
    }

    @Transactional
    public void markExitPriceEstimated(Long positionId) {
        positionRepository.findById(positionId).ifPresent(p -> {
            p.setExitPriceEstimated(true);
            positionRepository.save(p);
        });
    }

    /**
     * Replaces an estimated exit price (recorded from LTP when a position sold in Kite had no sell order
     * to read) with the real one: recomputes realised P&L, fixes the recorded exit order and clears the
     * flag. Only the owner's closed positions whose exit is still marked estimated.
     */
    @Transactional
    public Position correctEstimatedExitPrice(Long userId, Long positionId, BigDecimal exitPrice) {
        Position pos = positionRepository.findById(positionId)
                .filter(p -> p.getUser() != null && userId.equals(p.getUser().getId()))
                .orElseThrow(() -> new IllegalArgumentException("Position not found: " + positionId));
        if (!pos.isExitPriceEstimated() || pos.getStatus() != PositionStatus.CLOSED_MANUAL) {
            throw new IllegalArgumentException("Only an estimated exit price can be corrected.");
        }
        BigDecimal pnl = exitPrice.subtract(pos.getAvgEntryPrice())
                .multiply(BigDecimal.valueOf(pos.getQuantity()))
                .setScale(2, java.math.RoundingMode.HALF_UP);
        pos.setExitPrice(exitPrice);
        pos.setRealisedPnl(pnl);
        pos.setExitPriceEstimated(false);
        positionRepository.save(pos);
        orderRepository.findByPositionId(positionId).stream()
                .filter(o -> o.getType() == OrderType.EXIT_MANUAL && o.getOrderKind() == OrderKind.MANUAL)
                .max(java.util.Comparator.comparing(Order::getId))
                .ifPresent(o -> {
                    o.setPrice(exitPrice);
                    orderRepository.save(o);
                });
        return pos;
    }

    @Transactional(readOnly = true)
    public Optional<Order> getEntryOrder(Long positionId) {
        return orderRepository.findFirstByPositionIdAndType(positionId, OrderType.ENTRY);
    }

    @Transactional(readOnly = true)
    public List<Position> getAllPositionsForUser(Long userId) {
        return positionRepository.findByUserId(userId);
    }

    @Transactional(readOnly = true)
    public List<Position> getPositionsByStatus(Long userId, PositionStatus status) {
        return positionRepository.findByUserIdAndStatus(userId, status);
    }

    @Transactional(readOnly = true)
    public Long getUserIdByEmail(String email) {
        return userRepository.findByEmail(email)
                .orElseThrow(() -> new IllegalStateException("User not found: " + email))
                .getId();
    }

    @Transactional(readOnly = true)
    public Optional<Signal> getSignalById(Long signalId) {
        return signalRepository.findById(signalId);
    }

    @Transactional(readOnly = true)
    public Optional<Position> getPositionById(Long positionId) {
        return positionRepository.findByIdFetchSignal(positionId);
    }
}
