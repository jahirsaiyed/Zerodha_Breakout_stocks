package com.trading.portfolio;

import com.trading.broker.BrokerAdapter;
import com.trading.broker.BrokerAdapterFactory;
import com.trading.broker.BrokerException;
import com.trading.broker.BrokerTokenException;
import com.trading.portfolio.events.ExitAlertEvent;
import com.trading.signals.Position;
import com.trading.signals.PositionStatus;
import com.trading.users.UserConfig;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;

/**
 * Puts back the target GTT of an ACTIVE position that should have one but doesn't: placing it failed
 * when the entry filled (rejected, network, expired session) or a re-placement after a quantity change
 * failed. Without it the take-profit would never fire. Runs after each GTT reconcile.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class TargetGttRepair {

    private static final Duration LOCK_WAIT = Duration.ofSeconds(10);

    private final PortfolioDbService db;
    private final BrokerAdapterFactory brokerAdapterFactory;
    private final UserTradeLock tradeLock;
    private final ApplicationEventPublisher events;

    /** Positions whose failed repair was already reported, so a GTT Zerodha keeps refusing alerts once. */
    private final Set<Long> reported = ConcurrentHashMap.newKeySet();

    public void repairMissingTargets() {
        List<Position> missing = db.getActivePositionsMissingTarget();
        if (missing.isEmpty()) return;

        Map<Long, List<Position>> byUser = missing.stream().collect(Collectors.groupingBy(p -> p.getUser().getId()));
        log.info("[GTT-REPAIR] {} position(s) without a target GTT across {} user(s)", missing.size(), byUser.size());
        byUser.forEach(this::repairUser);
    }

    private void repairUser(Long userId, List<Position> positions) {
        Optional<UserConfig> config = db.getUserConfigByUserId(userId);
        if (config.isEmpty()) return;
        try {
            BrokerAdapter broker = brokerAdapterFactory.forUser(config.get());
            boolean ran = tradeLock.tryRun(userId, LOCK_WAIT, () -> {
                for (Position pos : positions) {
                    try {
                        repair(config.get(), broker, pos);
                    } catch (BrokerTokenException e) {
                        throw e;
                    } catch (RuntimeException e) {
                        log.error("[GTT-REPAIR] pos={} error: {}", pos.getId(), e.getMessage(), e);
                    }
                }
            });
            if (!ran) log.info("[GTT-REPAIR] user={} busy — retrying next run", userId);
        } catch (BrokerTokenException e) {
            log.info("[GTT-REPAIR] user={} skipped — token expired", userId);
        } catch (RuntimeException e) {
            log.error("[GTT-REPAIR] user={} error: {}", userId, e.getMessage(), e);
        }
    }

    private void repair(UserConfig config, BrokerAdapter broker, Position stale) {
        // The list was read before taking the lock: act only if the position still lacks a target.
        Optional<Position> current = db.getPositionById(stale.getId())
                .filter(p -> p.getStatus() == PositionStatus.ACTIVE && p.getGttOrderId() == null
                        && p.getBreakevenSl() == null && p.getSlExitDueAt() == null);
        if (current.isEmpty()) return;
        Position pos = current.get();

        // Shares sold in Kite but not yet reconciled must not get a target: it could fire on stock bought later.
        int held = HeldQuantity.forPosition(broker, db, pos);
        if (held < pos.getQuantity()) {
            log.info("[GTT-REPAIR] pos={} symbol={} qty={} but held={} — waiting for the holdings check",
                    pos.getId(), pos.getSymbol(), pos.getQuantity(), held);
            return;
        }

        int bookQty = PortfolioEngine.targetBookQuantity(config, pos.getQuantity());
        try {
            String gttId = broker.placeGttTargetOrder(pos.getSymbol(), bookQty, stale.getSignal().getTarget(),
                    "pos_" + pos.getId());
            db.setTargetGtt(pos.getId(), gttId, bookQty);
            reported.remove(pos.getId());
            log.info("[GTT-REPAIR] pos={} symbol={} target GTT placed gttId={} qty={}",
                    pos.getId(), pos.getSymbol(), gttId, bookQty);
            events.publishEvent(new ExitAlertEvent(pos.getId(), pos.getSymbol(),
                    "Target order for " + pos.getSymbol() + " was missing and has been placed again (GTT "
                            + gttId + ", " + bookQty + " shares at ₹" + stale.getSignal().getTarget().toPlainString() + ")."));
        } catch (BrokerTokenException e) {
            throw e;
        } catch (BrokerException e) {
            log.warn("[GTT-REPAIR] pos={} symbol={} could not place target GTT: {}", pos.getId(), pos.getSymbol(), e.getMessage());
            if (reported.add(pos.getId())) {
                events.publishEvent(new ExitAlertEvent(pos.getId(), pos.getSymbol(),
                        pos.getSymbol() + " has no target order and placing one failed: " + e.getMessage()
                                + ". The app will keep trying; you can also set it in Kite."));
            }
        }
    }
}
