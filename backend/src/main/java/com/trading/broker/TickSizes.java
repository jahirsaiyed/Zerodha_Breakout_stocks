package com.trading.broker;

import java.math.BigDecimal;
import java.math.RoundingMode;

/**
 * Rounds order prices to a stock's tick size. Kite rejects any price that is not a multiple of
 * the tick ("Tick size for this script is 0.10 ..."). NSE sets the tick by price band, so it
 * differs between stocks: the instrument list gives the exact value, and {@link #fallbackTick}
 * covers stocks missing from it.
 */
public final class TickSizes {

    /**
     * Kite Connect rejects bare MARKET regular orders via the API, so a "market" sell is a LIMIT
     * priced this far below the last traded price: it fills like a market order in normal
     * conditions while capping slippage.
     */
    static final BigDecimal MARKET_PROTECTION_BUFFER = new BigDecimal("0.01");

    private record Band(BigDecimal upTo, BigDecimal tick) {}

    // NSE equity tick sizes by price band (upper bound inclusive).
    private static final Band[] BANDS = {
            new Band(new BigDecimal("250"), new BigDecimal("0.01")),
            new Band(new BigDecimal("1000"), new BigDecimal("0.05")),
            new Band(new BigDecimal("5000"), new BigDecimal("0.10")),
            new Band(new BigDecimal("10000"), new BigDecimal("0.50")),
            new Band(new BigDecimal("20000"), new BigDecimal("1.00")),
    };
    private static final BigDecimal TOP_TICK = new BigDecimal("5.00");

    private TickSizes() {}

    /** NSE's tick for a price, for stocks whose tick isn't in the instrument list. */
    public static BigDecimal fallbackTick(BigDecimal price) {
        for (Band band : BANDS) {
            if (price.compareTo(band.upTo()) <= 0) return band.tick();
        }
        return TOP_TICK;
    }

    /** The tick at or below {@code price}. A price already on the tick is returned as is. */
    public static BigDecimal down(BigDecimal price, BigDecimal tick) {
        return round(price, tick, RoundingMode.FLOOR);
    }

    /** The tick at or above {@code price}. A price already on the tick is returned as is. */
    public static BigDecimal up(BigDecimal price, BigDecimal tick) {
        return round(price, tick, RoundingMode.CEILING);
    }

    /** LTP less {@link #MARKET_PROTECTION_BUFFER}, rounded down to the tick. */
    public static BigDecimal protectedSellPrice(BigDecimal ltp, BigDecimal tick) {
        return down(ltp.multiply(BigDecimal.ONE.subtract(MARKET_PROTECTION_BUFFER)), tick);
    }

    private static BigDecimal round(BigDecimal price, BigDecimal tick, RoundingMode mode) {
        if (price.remainder(tick).signum() == 0) return price;
        return price.divide(tick, 0, mode).multiply(tick);
    }
}
