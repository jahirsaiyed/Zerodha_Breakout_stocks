package com.trading.portfolio;

import com.trading.broker.BrokerAdapter;
import com.trading.broker.BrokerNetworkException;
import com.trading.broker.BrokerTokenException;
import com.trading.users.UserConfig;
import lombok.extern.slf4j.Slf4j;

import java.math.BigDecimal;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Last traded prices for symbols the user holds: the broker's quote API first, then
 * {@link LivePriceService} (holdings + day positions, no quote subscription needed) for any symbol
 * the quote API couldn't price. Covers API keys without quote permission.
 */
@Slf4j
final class HeldPrices {

    private HeldPrices() {}

    static Map<String, BigDecimal> fetch(BrokerAdapter broker, LivePriceService livePrices, UserConfig config,
                                         Collection<String> symbols, String tag) {
        Long userId = config.getUser().getId();
        List<String> wanted = List.copyOf(symbols);
        Map<String, BigDecimal> prices;
        try {
            prices = new HashMap<>(broker.getQuotes(wanted));
        } catch (BrokerTokenException e) {
            log.warn("[{}] user={} quotes unavailable (permission denied) — falling back to live holdings prices", tag, userId);
            prices = new HashMap<>();
        } catch (BrokerNetworkException e) {
            log.warn("[{}] user={} quotes fetch failed: {} — falling back to live holdings prices", tag, userId, e.getMessage());
            prices = new HashMap<>();
        }

        Map<String, BigDecimal> fetched = prices;
        Set<String> missing = wanted.stream().filter(s -> !fetched.containsKey(s)).collect(Collectors.toSet());
        if (!missing.isEmpty()) {
            prices.putAll(livePrices.getLivePrices(config, missing));
        }
        return prices;
    }
}
