package com.trading.market;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;

class GoogleFinancePriceServiceTest {

    private final GoogleFinancePriceService service = new GoogleFinancePriceService();

    /**
     * Builds minimal HTML that satisfies the CSS selector used by GoogleFinancePriceService.
     * Selector: div.N6SYTe span[jsname=Pdsbrc]
     */
    private static String buildHtml(String priceText) {
        return """
                <html><body>
                  <div class="ujg0He">
                    <div class="N6SYTe"><span jsname="Pdsbrc"><span>%s</span></span></div>
                  </div>
                </body></html>
                """.formatted(priceText);
    }

    @Test
    @DisplayName("parsePrice extracts integer price via Jsoup selector")
    void parsePrice_integer() {
        assertThat(service.parsePrice(buildHtml("2,450")))
                .isEqualByComparingTo(new BigDecimal("2450"));
    }

    @Test
    @DisplayName("parsePrice extracts decimal price via Jsoup selector")
    void parsePrice_decimal() {
        assertThat(service.parsePrice(buildHtml("2,450.75")))
                .isEqualByComparingTo(new BigDecimal("2450.75"));
    }

    @Test
    @DisplayName("parsePrice extracts small decimal price via Jsoup selector")
    void parsePrice_smallDecimal() {
        assertThat(service.parsePrice(buildHtml("55.82")))
                .isEqualByComparingTo(new BigDecimal("55.82"));
    }

    @Test
    @DisplayName("parsePrice returns null when selector finds nothing")
    void parsePrice_absent_returnsNull() {
        assertThat(service.parsePrice("<html><body>No price here</body></html>")).isNull();
    }

    @Test
    @DisplayName("getPrices returns empty map for empty symbol list")
    void getPrices_emptyList_returnsEmptyMap() {
        assertThat(service.getPrices(java.util.List.of())).isEmpty();
    }

    // --- memory-safe parsing (a real quote page is ~1.3 MB) ---

    @Test
    @DisplayName("parsePrice finds the price deep inside a large page, ignoring CSS that mentions the class")
    void parsePrice_largePage() {
        String css = "<style>.N6SYTe{font-weight:500}</style>";
        String filler = "<div class=\"x\">₹ filler</div>".repeat(40_000); // ~1.1 MB, non-Latin-1
        String html = "<html><head>" + css + "</head><body>" + filler
                + "<div class=\"N6SYTe\"><span jsname=\"Pdsbrc\" class=\"\"><span>₹861.35</span></span></div>"
                + filler + "</body></html>";

        assertThat(service.parsePrice(html)).isEqualByComparingTo("861.35");
    }

    @Test
    @DisplayName("parsePrice matches the price div when it carries extra classes")
    void parsePrice_extraClasses() {
        String html = "<div class=\"a N6SYTe b\"><span jsname=\"Pdsbrc\"><span>1,234.50</span></span></div>";
        assertThat(service.parsePrice(html)).isEqualByComparingTo("1234.50");
    }

    // --- caching and bounded concurrency ---

    private static final String PAGE = buildHtml("100.50");

    @Test
    @DisplayName("getPrices reuses a fetched price within the cache window and refetches after it")
    void getPrices_cachesWithinTtl() {
        AtomicInteger fetches = new AtomicInteger();
        MutableClock clock = new MutableClock();
        GoogleFinancePriceService cached = new GoogleFinancePriceService(symbol -> {
            fetches.incrementAndGet();
            return PAGE;
        }, clock);

        cached.getPrices(List.of("TCS", "INFY"));
        cached.getPrices(List.of("TCS", "INFY"));
        assertThat(fetches).hasValue(2);

        clock.advance(GoogleFinancePriceService.CACHE_TTL.plusSeconds(1));
        assertThat(cached.getPrices(List.of("TCS"))).containsEntry("TCS", new BigDecimal("100.50"));
        assertThat(fetches).hasValue(3);
    }

    @Test
    @DisplayName("getPrices does not cache a failed fetch")
    void getPrices_failureNotCached() {
        AtomicInteger fetches = new AtomicInteger();
        GoogleFinancePriceService flaky = new GoogleFinancePriceService(symbol -> {
            fetches.incrementAndGet();
            return null;
        }, new MutableClock());

        assertThat(flaky.getPrices(List.of("TCS"))).isEmpty();
        flaky.getPrices(List.of("TCS"));
        assertThat(fetches).hasValue(2);
    }

    @Test
    @DisplayName("getPrices never runs more than MAX_CONCURRENT_FETCHES page fetches at once")
    void getPrices_boundsConcurrency() {
        AtomicInteger inFlight = new AtomicInteger();
        AtomicInteger maxInFlight = new AtomicInteger();
        GoogleFinancePriceService bounded = new GoogleFinancePriceService(symbol -> {
            int now = inFlight.incrementAndGet();
            maxInFlight.accumulateAndGet(now, Math::max);
            try {
                Thread.sleep(20);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            } finally {
                inFlight.decrementAndGet();
            }
            return PAGE;
        }, new MutableClock());

        List<String> symbols = IntStream.range(0, 40).mapToObj(i -> "S" + i).toList();
        assertThat(bounded.getPrices(symbols)).hasSize(40);
        assertThat(maxInFlight.get()).isLessThanOrEqualTo(GoogleFinancePriceService.MAX_CONCURRENT_FETCHES);
    }

    private static final class MutableClock extends Clock {
        private Instant now = Instant.parse("2026-12-04T09:00:00Z");

        void advance(Duration d) {
            now = now.plus(d);
        }

        @Override public ZoneId getZone() { return ZoneOffset.UTC; }
        @Override public Clock withZone(ZoneId zone) { return this; }
        @Override public Instant instant() { return now; }
    }
}
