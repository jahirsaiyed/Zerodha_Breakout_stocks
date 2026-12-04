package com.trading.market;

import lombok.extern.slf4j.Slf4j;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Element;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.ResponseEntity;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestTemplate;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executor;
import java.util.concurrent.Executors;
import java.util.concurrent.Semaphore;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Fetches last-traded prices for NSE equity symbols from Google Finance.
 *
 * <p>Uses the public {@code https://www.google.com/finance/quote/SYMBOL:NSE} page and reads the
 * headline price from the server-rendered HTML. Individual failures are logged at DEBUG and
 * skipped so a single unavailable symbol never blocks the rest.
 *
 * <p>Memory: each quote page is ~1.3 MB of HTML. Building a full Jsoup DOM for dozens of pages at
 * once exhausted the heap on a 512 MB host, so this service (a) parses only a small window around
 * the price element, (b) runs at most {@link #MAX_CONCURRENT_FETCHES} fetches at a time, and
 * (c) reuses a fetched price for {@link #CACHE_TTL}, which also keeps repeated page loads from
 * hammering Google.
 */
@Slf4j
@Service
public class GoogleFinancePriceService {

    static final int MAX_CONCURRENT_FETCHES = 4;
    static final Duration CACHE_TTL = Duration.ofSeconds(60);

    private static final String QUOTE_URL = "https://www.google.com/finance/quote/%s:NSE";
    // Google Finance moved to a new "beta" layout (Sept 2026); the price sits in a
    // span[jsname=Pdsbrc] inside the headline price div (class N6SYTe).
    private static final String PRICE_SELECTOR = "div.N6SYTe span[jsname=Pdsbrc]";
    /** Opening tag of the price div; CSS rules mentioning ".N6SYTe" do not match. */
    private static final Pattern PRICE_DIV = Pattern.compile("<div[^>]*\\bclass=\"[^\"]*\\bN6SYTe\\b");
    /** The price span follows the div's opening tag within a few dozen characters. */
    private static final int PRICE_WINDOW_CHARS = 2_000;
    private static final String USER_AGENT =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0 Safari/537.36";

    private static final Executor VIRTUAL_EXECUTOR = Executors.newVirtualThreadPerTaskExecutor();

    private final Function<String, String> pageFetcher;
    private final Clock clock;
    private final Semaphore fetchPermits = new Semaphore(MAX_CONCURRENT_FETCHES);
    private final Map<String, CachedPrice> cache = new ConcurrentHashMap<>();

    private record CachedPrice(BigDecimal price, Instant fetchedAt) {}

    @Autowired
    public GoogleFinancePriceService() {
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(3_000);
        factory.setReadTimeout(6_000);
        RestTemplate restTemplate = new RestTemplate(factory);
        this.pageFetcher = symbol -> fetchPage(restTemplate, symbol);
        this.clock = Clock.systemUTC();
    }

    /** For tests: supply the page fetcher (symbol → HTML, or null on failure) and the clock. */
    GoogleFinancePriceService(Function<String, String> pageFetcher, Clock clock) {
        this.pageFetcher = pageFetcher;
        this.clock = clock;
    }

    /**
     * Returns a map of symbol → last price for every symbol that could be fetched.
     * Symbols where the fetch or parse fails are absent from the result (not null-valued).
     */
    public Map<String, BigDecimal> getPrices(List<String> symbols) {
        if (symbols.isEmpty()) return Map.of();

        List<CompletableFuture<Map.Entry<String, Optional<BigDecimal>>>> futures = symbols.stream()
                .distinct()
                .map(symbol -> CompletableFuture.supplyAsync(
                        () -> Map.entry(symbol, Optional.ofNullable(priceOf(symbol))), VIRTUAL_EXECUTOR))
                .toList();

        Map<String, BigDecimal> result = new LinkedHashMap<>();
        for (CompletableFuture<Map.Entry<String, Optional<BigDecimal>>> future : futures) {
            try {
                Map.Entry<String, Optional<BigDecimal>> entry = future.get();
                entry.getValue().ifPresent(price -> result.put(entry.getKey(), price));
            } catch (Exception e) {
                log.debug("Price fetch interrupted: {}", e.getMessage());
            }
        }
        return result;
    }

    private BigDecimal priceOf(String symbol) {
        CachedPrice hit = cache.get(symbol);
        if (hit != null && hit.fetchedAt().plus(CACHE_TTL).isAfter(clock.instant())) {
            return hit.price();
        }
        BigDecimal price = fetchBounded(symbol);
        if (price != null) {
            cache.put(symbol, new CachedPrice(price, clock.instant()));
        }
        return price;
    }

    /** Fetches and parses under a permit, so only a few ~1.3 MB pages are in memory at once. */
    private BigDecimal fetchBounded(String symbol) {
        try {
            fetchPermits.acquire();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return null;
        }
        try {
            String html = pageFetcher.apply(symbol);
            return html == null ? null : parsePrice(html);
        } catch (Exception e) {
            log.debug("Could not fetch Google Finance price for {}: {}", symbol, e.getMessage());
            return null;
        } finally {
            fetchPermits.release();
        }
    }

    private static String fetchPage(RestTemplate restTemplate, String symbol) {
        HttpHeaders headers = new HttpHeaders();
        headers.set(HttpHeaders.USER_AGENT, USER_AGENT);
        ResponseEntity<String> response = restTemplate.exchange(
                String.format(QUOTE_URL, symbol), HttpMethod.GET, new HttpEntity<>(headers), String.class);
        return response.getBody();
    }

    /** Parses only the small window around the price div, never the whole page. Package-private for tests. */
    BigDecimal parsePrice(String html) {
        Matcher m = PRICE_DIV.matcher(html);
        if (!m.find()) {
            log.debug("Price element not found in Google Finance HTML (selector={})", PRICE_SELECTOR);
            return null;
        }
        String window = html.substring(m.start(), Math.min(html.length(), m.start() + PRICE_WINDOW_CHARS));
        Element el = Jsoup.parseBodyFragment(window).selectFirst(PRICE_SELECTOR);
        if (el == null) {
            log.debug("Price span not found next to the price div (selector={})", PRICE_SELECTOR);
            return null;
        }
        String text = el.text().replaceAll("[^0-9.]", "");
        try {
            return new BigDecimal(text);
        } catch (NumberFormatException e) {
            log.debug("Unparseable price text: '{}'", el.text());
            return null;
        }
    }
}
