package com.trading.signals;

import com.trading.broker.BrokerException;
import com.trading.signals.dto.BulkSignalResult;
import lombok.extern.slf4j.Slf4j;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.function.Consumer;
import java.util.function.Function;

/**
 * Runs one action per signal id, in the given order with duplicates dropped, and records each outcome.
 * Messages users can act on (bad input, broken guardrail, broker refusal) are passed through, the same
 * ones the single-signal endpoints return; anything else is logged and reported generically.
 */
@Slf4j
public final class BulkRunner {

    static final String UNEXPECTED_ERROR = "Unexpected error — see server logs";

    private BulkRunner() {}

    public static BulkSignalResult run(Collection<Long> ids, Function<Long, String> symbolOf, Consumer<Long> action) {
        List<BulkSignalResult.Item> results = new ArrayList<>();
        for (Long id : new LinkedHashSet<>(ids)) {
            String symbol = symbolOf.apply(id);
            try {
                action.accept(id);
                results.add(BulkSignalResult.Item.ok(id, symbol));
            } catch (IllegalArgumentException | IllegalStateException | BrokerException e) {
                results.add(BulkSignalResult.Item.failed(id, symbol, e.getMessage()));
            } catch (RuntimeException e) {
                log.error("Bulk action failed for signal {}: {}", id, e.getMessage(), e);
                results.add(BulkSignalResult.Item.failed(id, symbol, UNEXPECTED_ERROR));
            }
        }
        return new BulkSignalResult(List.copyOf(results));
    }
}
