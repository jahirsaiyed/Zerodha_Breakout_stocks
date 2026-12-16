package com.trading.portfolio;

import com.trading.broker.BrokerTokenException;
import com.trading.signals.BulkRunner;
import com.trading.signals.Signal;
import com.trading.signals.dto.BulkSignalResult;
import com.trading.users.UserConfig;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Places live entry orders for several signals, one after another in the order given (the page sends them
 * best rank first). Each goes through {@link PortfolioEngine#placeOrderForSignal}, which re-reads margin and
 * free slots, so later signals see the earlier orders and fail cleanly once slots or margin run out.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class BulkOrderService {

    static final String SKIPPED_TOKEN_EXPIRED = "Skipped — Zerodha session expired, reconnect and retry";

    private final PortfolioEngine engine;
    private final PortfolioDbService db;
    private final UserTradeLock tradeLock;

    /** One lock wait for the whole batch (the per-signal calls re-enter it), so N signals can't wait N × 15 s. */
    private static final Duration BATCH_LOCK_WAIT = Duration.ofSeconds(15);

    public BulkSignalResult placeOrders(UserConfig config, List<Long> signalIds) {
        log.info("[BULK-ENTRY] user={} placing orders for {} signals", config.getUser().getId(), signalIds.size());
        AtomicBoolean tokenExpired = new AtomicBoolean(false);
        return tradeLock.callOrThrow(config.getUser().getId(), BATCH_LOCK_WAIT, () -> BulkRunner.run(signalIds,
                id -> db.getSignalById(id).filter(s -> s.isVisibleTo(config.getUser().getId()))
                        .map(Signal::getSymbol).orElse(null),
                id -> {
                    // Once Zerodha rejects the session, every later call would fail the same way: skip them.
                    if (tokenExpired.get()) throw new IllegalStateException(SKIPPED_TOKEN_EXPIRED);
                    try {
                        engine.placeOrderForSignal(config, id);
                    } catch (BrokerTokenException e) {
                        tokenExpired.set(true);
                        throw e;
                    }
                }));
    }
}
