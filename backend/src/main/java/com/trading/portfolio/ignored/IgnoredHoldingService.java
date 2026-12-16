package com.trading.portfolio.ignored;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/** The user's list of holdings the unmanaged-holdings alert should leave alone. */
@Service
@RequiredArgsConstructor
public class IgnoredHoldingService {

    private static final Pattern SYMBOL = Pattern.compile("^[A-Z0-9&_-]{1,40}$");
    static final int MAX_IGNORED = 200;

    private final IgnoredHoldingRepository repository;

    @Transactional(readOnly = true)
    public List<String> list(Long userId) {
        return repository.findSymbolsByUserId(userId);
    }

    @Transactional(readOnly = true)
    public Set<String> symbols(Long userId) {
        return Set.copyOf(repository.findSymbolsByUserId(userId));
    }

    /** Adds a symbol (upper-cased); idempotent. Returns the stored symbol. */
    @Transactional
    public String ignore(Long userId, String rawSymbol) {
        String symbol = normalise(rawSymbol);
        List<String> current = repository.findSymbolsByUserId(userId);
        if (!current.contains(symbol) && current.size() >= MAX_IGNORED) {
            throw new IllegalArgumentException("You can ignore at most " + MAX_IGNORED + " symbols. Remove one first.");
        }
        repository.insertIfAbsent(userId, symbol);
        return symbol;
    }

    /** Removes a symbol; no-op if it wasn't ignored. Returns the normalised symbol. */
    @Transactional
    public String unignore(Long userId, String rawSymbol) {
        String symbol = normalise(rawSymbol);
        repository.deleteById(new IgnoredHolding.Key(userId, symbol));
        return symbol;
    }

    /** NSE trading symbol: letters, digits, &, _ and -, at most 40 characters. */
    static String normalise(String raw) {
        String symbol = raw == null ? "" : raw.trim().toUpperCase(Locale.ROOT);
        if (!SYMBOL.matcher(symbol).matches()) {
            throw new IllegalArgumentException("Not a valid stock symbol: use letters, digits, &, _ or - (e.g. INFY)");
        }
        return symbol;
    }
}
