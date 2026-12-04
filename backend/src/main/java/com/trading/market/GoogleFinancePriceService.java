package com.trading.market;

import lombok.extern.slf4j.Slf4j;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Element;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.Reader;
import java.io.StringReader;
import java.io.UncheckedIOException;
import java.math.BigDecimal;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.GZIPInputStream;

/**
 * Fetches last-traded prices for NSE equity symbols from Google Finance.
 *
 * <p>Uses the public {@code https://www.google.com/finance/quote/SYMBOL:NSE} page and reads the
 * headline price from the server-rendered HTML. Individual failures are logged at DEBUG and
 * skipped so a single unavailable symbol never blocks the rest.
 *
 * <p>Speed: pages are requested gzip-compressed (~200 KB instead of ~1.3 MB) and read as a
 * stream that stops as soon as the price has been seen. Concurrent requests for the same symbol
 * share one fetch, and a symbol whose fetch just failed is not retried for {@link #FAILURE_BACKOFF}.
 *
 * <p>Two read modes:
 * <ul>
 *   <li>{@link #getPrices} waits for every symbol: for trading decisions.</li>
 *   <li>{@link #getPricesFast} answers within {@link #FAST_BUDGET}: for the UI. It serves a
 *       recently stale price at once while refreshing it in the background, and leaves out any
 *       symbol not fetched in time; that fetch keeps going and fills the cache for the next call.</li>
 * </ul>
 *
 * <p>Memory: only a small rolling buffer of each page is kept, and at most
 * {@link #MAX_CONCURRENT_FETCHES} fetches run at once.
 */
@Slf4j
@Service
public class GoogleFinancePriceService {

    static final int MAX_CONCURRENT_FETCHES = 8;
    /** A price younger than this is served without refetching. */
    static final Duration CACHE_TTL = Duration.ofSeconds(60);
    /** {@link #getPricesFast} still serves a price this old while it refreshes it. */
    static final Duration MAX_STALENESS = Duration.ofMinutes(15);
    /** After a failed fetch, the symbol is not fetched again for this long. */
    static final Duration FAILURE_BACKOFF = Duration.ofSeconds(30);
    /** How long {@link #getPricesFast} waits for symbols with no usable cached price. */
    static final Duration FAST_BUDGET = Duration.ofMillis(2_500);

    private static final String QUOTE_URL = "https://www.google.com/finance/quote/%s:NSE";
    // Google Finance moved to a new "beta" layout (Sept 2026); the price sits in a
    // span[jsname=Pdsbrc] inside the headline price div (class N6SYTe).
    private static final String PRICE_SELECTOR = "div.N6SYTe span[jsname=Pdsbrc]";
    /** Opening tag of the price div; CSS rules mentioning ".N6SYTe" do not match. */
    private static final Pattern PRICE_DIV = Pattern.compile("<div[^>]*\\bclass=\"[^\"]*\\bN6SYTe\\b");
    /** The price span follows the div's opening tag within a few dozen characters. */
    private static final int PRICE_WINDOW_CHARS = 2_000;
    /** Characters kept between reads so a div tag split across two chunks is still matched. */
    private static final int CHUNK_OVERLAP_CHARS = 1_024;
    private static final int READ_CHUNK_CHARS = 16_384;
    private static final Duration CONNECT_TIMEOUT = Duration.ofSeconds(3);
    private static final Duration REQUEST_TIMEOUT = Duration.ofSeconds(6);
    private static final String USER_AGENT =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0 Safari/537.36";

    private static final ExecutorService VIRTUAL_EXECUTOR = Executors.newVirtualThreadPerTaskExecutor();

    /** Symbol → page body as a character stream, or null when the page could not be fetched. */
    private final Function<String, Reader> pageFetcher;
    private final Clock clock;
    private final Semaphore fetchPermits = new Semaphore(MAX_CONCURRENT_FETCHES);
    private final Map<String, CachedPrice> cache = new ConcurrentHashMap<>();
    private final Map<String, Instant> lastFailure = new ConcurrentHashMap<>();
    private final Map<String, CompletableFuture<BigDecimal>> inFlight = new ConcurrentHashMap<>();

    private record CachedPrice(BigDecimal price, Instant fetchedAt) {}

    @Autowired
    public GoogleFinancePriceService() {
        HttpClient client = HttpClient.newBuilder()
                .connectTimeout(CONNECT_TIMEOUT)
                .followRedirects(HttpClient.Redirect.NORMAL)
                .executor(VIRTUAL_EXECUTOR)
                .build();
        this.pageFetcher = symbol -> fetchPage(client, symbol);
        this.clock = Clock.systemUTC();
    }

    /** For tests: supply the page fetcher (symbol → HTML, or null on failure) and the clock. */
    GoogleFinancePriceService(Function<String, String> htmlFetcher, Clock clock) {
        this.pageFetcher = symbol -> {
            String html = htmlFetcher.apply(symbol);
            return html == null ? null : new StringReader(html);
        };
        this.clock = clock;
    }

    /**
     * Returns symbol → last price for every symbol that could be fetched, waiting for all fetches.
     * Symbols where the fetch or parse fails are absent from the result (not null-valued).
     */
    public Map<String, BigDecimal> getPrices(List<String> symbols) {
        if (symbols.isEmpty()) return Map.of();
        Instant now = clock.instant();
        Map<String, BigDecimal> result = new LinkedHashMap<>();
        Map<String, CompletableFuture<BigDecimal>> pending = new LinkedHashMap<>();

        for (String symbol : new LinkedHashSet<>(symbols)) {
            CachedPrice hit = cache.get(symbol);
            if (isFresh(hit, now)) {
                result.put(symbol, hit.price());
            } else if (!inBackoff(symbol, now)) {
                pending.put(symbol, refresh(symbol));
            }
        }
        pending.forEach((symbol, future) -> {
            BigDecimal price = future.join();
            if (price != null) result.put(symbol, price);
        });
        return result;
    }

    /**
     * Returns prices for the UI within {@link #FAST_BUDGET}. A price up to {@link #MAX_STALENESS}
     * old is returned immediately (and refreshed in the background); symbols with no usable
     * price are fetched, and those not done in time are left out of this result.
     */
    public Map<String, BigDecimal> getPricesFast(List<String> symbols) {
        return getPricesFast(symbols, FAST_BUDGET);
    }

    Map<String, BigDecimal> getPricesFast(List<String> symbols, Duration budget) {
        if (symbols.isEmpty()) return Map.of();
        Instant now = clock.instant();
        Map<String, BigDecimal> result = new LinkedHashMap<>();
        Map<String, CompletableFuture<BigDecimal>> pending = new LinkedHashMap<>();

        for (String symbol : new LinkedHashSet<>(symbols)) {
            CachedPrice hit = cache.get(symbol);
            if (isFresh(hit, now)) {
                result.put(symbol, hit.price());
                continue;
            }
            boolean usable = hit != null && hit.fetchedAt().plus(MAX_STALENESS).isAfter(now);
            if (usable) result.put(symbol, hit.price());
            if (inBackoff(symbol, now)) continue;
            CompletableFuture<BigDecimal> future = refresh(symbol);
            if (!usable) pending.put(symbol, future);
        }

        awaitUpTo(pending.values(), budget);
        pending.forEach((symbol, future) -> {
            BigDecimal price = future.getNow(null);
            if (price != null) result.put(symbol, price);
        });
        return result;
    }

    private static void awaitUpTo(Collection<CompletableFuture<BigDecimal>> futures, Duration budget) {
        if (futures.isEmpty()) return;
        try {
            CompletableFuture.allOf(futures.toArray(CompletableFuture[]::new))
                    .get(budget.toMillis(), TimeUnit.MILLISECONDS);
        } catch (TimeoutException e) {
            log.debug("Price fetch budget of {} ms used up; returning what is ready", budget.toMillis());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (Exception e) {
            log.debug("Price fetch wait failed: {}", e.getMessage());
        }
    }

    private boolean isFresh(CachedPrice hit, Instant now) {
        return hit != null && hit.fetchedAt().plus(CACHE_TTL).isAfter(now);
    }

    private boolean inBackoff(String symbol, Instant now) {
        Instant failedAt = lastFailure.get(symbol);
        return failedAt != null && failedAt.plus(FAILURE_BACKOFF).isAfter(now);
    }

    /** Starts a fetch for the symbol, or joins the one already running. Never completes exceptionally. */
    private CompletableFuture<BigDecimal> refresh(String symbol) {
        CompletableFuture<BigDecimal> mine = new CompletableFuture<>();
        CompletableFuture<BigDecimal> running = inFlight.putIfAbsent(symbol, mine);
        if (running != null) return running;

        VIRTUAL_EXECUTOR.execute(() -> {
            BigDecimal price = null;
            try {
                price = fetchBounded(symbol);
            } finally {
                if (price != null) {
                    cache.put(symbol, new CachedPrice(price, clock.instant()));
                    lastFailure.remove(symbol);
                } else {
                    lastFailure.put(symbol, clock.instant());
                }
                inFlight.remove(symbol, mine);
                mine.complete(price);
            }
        });
        return mine;
    }

    /** Fetches and parses under a permit, so only a few pages are being read at once. */
    private BigDecimal fetchBounded(String symbol) {
        try {
            fetchPermits.acquire();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return null;
        }
        try (Reader page = pageFetcher.apply(symbol)) {
            return page == null ? null : extractPrice(page);
        } catch (Exception e) {
            log.debug("Could not fetch Google Finance price for {}: {}", symbol, e.getMessage());
            return null;
        } finally {
            fetchPermits.release();
        }
    }

    private static Reader fetchPage(HttpClient client, String symbol) {
        HttpRequest request = HttpRequest.newBuilder(URI.create(String.format(QUOTE_URL, symbol)))
                .timeout(REQUEST_TIMEOUT)
                .header("User-Agent", USER_AGENT)
                .header("Accept-Encoding", "gzip")
                .GET()
                .build();
        try {
            HttpResponse<InputStream> response = client.send(request, HttpResponse.BodyHandlers.ofInputStream());
            InputStream body = response.body();
            if (response.statusCode() != 200) {
                body.close();
                log.debug("Google Finance returned HTTP {} for {}", response.statusCode(), symbol);
                return null;
            }
            boolean gzip = response.headers().firstValue("Content-Encoding")
                    .map(v -> v.equalsIgnoreCase("gzip")).orElse(false);
            return new InputStreamReader(gzip ? new GZIPInputStream(body) : body, StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return null;
        }
    }

    /** Parses a whole page held in memory. Package-private for tests. */
    BigDecimal parsePrice(String html) {
        try {
            return extractPrice(new StringReader(html));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /**
     * Reads the page in chunks, keeping only a small tail between reads, and stops as soon as the
     * window after the price div is in hand. Only that window is handed to Jsoup.
     */
    private BigDecimal extractPrice(Reader page) throws IOException {
        StringBuilder buf = new StringBuilder(READ_CHUNK_CHARS + CHUNK_OVERLAP_CHARS);
        char[] chunk = new char[READ_CHUNK_CHARS];
        int divAt = -1;
        int n;
        while ((n = page.read(chunk)) != -1) {
            buf.append(chunk, 0, n);
            if (divAt < 0) {
                Matcher m = PRICE_DIV.matcher(buf);
                if (m.find()) {
                    divAt = m.start();
                } else if (buf.length() > CHUNK_OVERLAP_CHARS) {
                    buf.delete(0, buf.length() - CHUNK_OVERLAP_CHARS);
                }
            }
            if (divAt >= 0 && buf.length() - divAt >= PRICE_WINDOW_CHARS) break;
        }
        if (divAt < 0) {
            log.debug("Price element not found in Google Finance HTML (selector={})", PRICE_SELECTOR);
            return null;
        }
        return parseWindow(buf.substring(divAt, Math.min(buf.length(), divAt + PRICE_WINDOW_CHARS)));
    }

    private static BigDecimal parseWindow(String window) {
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
