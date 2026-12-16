package com.trading.broker;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;

/** Parsing of Kite payloads used by the holdings reconciler (sample shapes from Kite Connect v3 docs). */
class ZerodhaApiClientParsingTest {

    private final ObjectMapper mapper = new ObjectMapper();

    private JsonNode json(String s) throws Exception {
        return mapper.readTree(s.replace('\'', '"'));
    }

    @Test
    @DisplayName("CNC day net quantities: sums CNC rows per symbol, ignores MIS/NRML")
    void parseCncDayNet_cncOnly() throws Exception {
        JsonNode positions = json("""
            {'net': [
              {'tradingsymbol':'INFY','exchange':'NSE','product':'CNC','quantity':-5},
              {'tradingsymbol':'INFY','exchange':'NSE','product':'MIS','quantity':-50},
              {'tradingsymbol':'TCS','exchange':'NSE','product':'CNC','quantity':3},
              {'tradingsymbol':'TCS','exchange':'BSE','product':'CNC','quantity':2},
              {'tradingsymbol':'SBIN','exchange':'NSE','product':'NRML','quantity':10}
            ], 'day': []}
            """);

        Map<String, Integer> net = ZerodhaApiClient.parseCncDayNet(positions);

        assertThat(net).containsOnly(Map.entry("INFY", -5), Map.entry("TCS", 5));
    }

    @Test
    @DisplayName("CNC day net quantities: empty when there is no net array")
    void parseCncDayNet_missing() throws Exception {
        assertThat(ZerodhaApiClient.parseCncDayNet(json("{}"))).isEmpty();
    }

    @Test
    @DisplayName("today's external sells: quantity-weighted over filled, untagged CNC SELL orders of the symbol")
    void parseTodaysExternalSells_weighted() throws Exception {
        JsonNode orders = json("""
            [
              {'tradingsymbol':'INFY','transaction_type':'SELL','product':'CNC','status':'COMPLETE','filled_quantity':4,'average_price':100},
              {'tradingsymbol':'INFY','transaction_type':'SELL','product':'CNC','status':'CANCELLED','filled_quantity':6,'average_price':110},
              {'tradingsymbol':'INFY','transaction_type':'SELL','product':'CNC','status':'REJECTED','filled_quantity':0,'average_price':0},
              {'tradingsymbol':'INFY','transaction_type':'BUY','product':'CNC','status':'COMPLETE','filled_quantity':9,'average_price':90},
              {'tradingsymbol':'INFY','transaction_type':'SELL','product':'MIS','status':'COMPLETE','filled_quantity':9,'average_price':80},
              {'tradingsymbol':'TCS','transaction_type':'SELL','product':'CNC','status':'COMPLETE','filled_quantity':1,'average_price':3000},
              {'tradingsymbol':'INFY','transaction_type':'SELL','product':'CNC','status':'COMPLETE','filled_quantity':5,'average_price':120,'tag':'pos_7_sl'}
            ]
            """);

        Optional<SellFill> fill = ZerodhaApiClient.parseTodaysExternalSells(orders, "INFY");

        // (4×100 + 6×110) / 10 = 106; the app's own pos_-tagged sell is excluded
        assertThat(fill).hasValueSatisfying(f -> {
            assertThat(f.avgPrice()).isEqualByComparingTo("106.00");
            assertThat(f.quantity()).isEqualTo(10);
        });
    }

    @Test
    @DisplayName("today's sell average: empty when the symbol had no filled sells today")
    void parseTodaysExternalSells_none() throws Exception {
        JsonNode orders = json("""
            [{'tradingsymbol':'INFY','transaction_type':'BUY','product':'CNC','status':'COMPLETE','filled_quantity':3,'average_price':100}]
            """);
        assertThat(ZerodhaApiClient.parseTodaysExternalSells(orders, "INFY")).isEmpty();
        assertThat(ZerodhaApiClient.parseTodaysExternalSells(json("[]"), "INFY")).isEmpty();
    }
}
