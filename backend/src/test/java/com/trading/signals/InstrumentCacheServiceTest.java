package com.trading.signals;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;

import static org.assertj.core.api.Assertions.assertThat;

class InstrumentCacheServiceTest {

    private static final String CSV = """
            instrument_token,exchange_token,tradingsymbol,name,last_price,expiry,strike,tick_size,lot_size,instrument_type,segment,exchange
            1,1,RANEHOLDIN,RANE HOLDINGS,0,,0,0.1,1,EQ,NSE,NSE
            2,2,TCS,TATA CONSULTANCY,0,,0,0.05,1,EQ,NSE,NSE
            3,3,NIFTY24DECFUT,NIFTY,0,,0,0.05,50,FUT,NFO-FUT,NSE
            4,4,BADTICK,BROKEN ROW,0,,0,abc,1,EQ,NSE,NSE
            """;

    @Test
    @DisplayName("keeps each equity's tick size from the instrument list")
    void loadsTickSizes() {
        InstrumentCacheService cache = new InstrumentCacheService();

        cache.load(CSV);

        assertThat(cache.tickSize("RANEHOLDIN")).contains(new BigDecimal("0.1"));
        assertThat(cache.tickSize("tcs")).contains(new BigDecimal("0.05"));
        assertThat(cache.tickSize("NIFTY24DECFUT")).isEmpty();
        assertThat(cache.tickSize("BADTICK")).isEmpty();
        assertThat(cache.isValidNseSymbol("BADTICK")).isTrue();
        assertThat(cache.getCacheSize()).isEqualTo(3);
    }

    @Test
    @DisplayName("has no tick size before the list is loaded")
    void emptyBeforeLoad() {
        assertThat(new InstrumentCacheService().tickSize("TCS")).isEmpty();
    }
}
