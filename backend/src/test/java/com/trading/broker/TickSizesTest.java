package com.trading.broker;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.math.BigDecimal;

import static org.assertj.core.api.Assertions.assertThat;

class TickSizesTest {

    @ParameterizedTest
    @CsvSource({
            "120.37, 0.01",
            "250.00, 0.01",
            "250.01, 0.05",
            "999.95, 0.05",
            "1561.87, 0.10",
            "5000.00, 0.10",
            "7500.00, 0.50",
            "15000.00, 1.00",
            "25000.00, 5.00"
    })
    @DisplayName("fallback tick follows NSE's price bands")
    void fallbackTick_byPriceBand(String price, String tick) {
        assertThat(TickSizes.fallbackTick(new BigDecimal(price))).isEqualByComparingTo(tick);
    }

    @ParameterizedTest
    @CsvSource({
            "1546.25, 0.10, 1546.20",
            "1546.20, 0.10, 1546.20",
            "787.2975, 0.05, 787.25",
            "122.2155, 0.01, 122.21"
    })
    @DisplayName("down rounds to the tick at or below the price")
    void down_roundsToTickBelow(String price, String tick, String expected) {
        assertThat(TickSizes.down(new BigDecimal(price), new BigDecimal(tick))).isEqualByComparingTo(expected);
    }

    @ParameterizedTest
    @CsvSource({
            "1546.25, 0.10, 1546.30",
            "1546.20, 0.10, 1546.20",
            "787.21, 0.05, 787.25"
    })
    @DisplayName("up rounds to the tick at or above the price")
    void up_roundsToTickAbove(String price, String tick, String expected) {
        assertThat(TickSizes.up(new BigDecimal(price), new BigDecimal(tick))).isEqualByComparingTo(expected);
    }

    @Test
    @DisplayName("a price already on the tick is returned unchanged, scale and all")
    void onTick_unchanged() {
        BigDecimal price = new BigDecimal("100");
        assertThat(TickSizes.down(price, new BigDecimal("0.05"))).isSameAs(price);
        assertThat(TickSizes.up(price, new BigDecimal("0.05"))).isSameAs(price);
    }

    @Test
    @DisplayName("protected sell price is 1% below LTP, rounded down to the stock's tick")
    void protectedSellPrice_usesTick() {
        // RANEHOLDIN-style case: LTP 1561.87, tick 0.10 → 1546.2513 → 1546.20 (0.05 rounding gave 1546.25, rejected)
        BigDecimal price = TickSizes.protectedSellPrice(new BigDecimal("1561.87"), new BigDecimal("0.10"));

        assertThat(price).isEqualByComparingTo("1546.20");
        assertThat(price.remainder(new BigDecimal("0.10"))).isEqualByComparingTo(BigDecimal.ZERO);
    }
}
