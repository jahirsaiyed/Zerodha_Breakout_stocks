package com.trading.instagram.dto;

import java.util.List;

/** Per-trade outcome of "Add to signals": one trade failing does not stop the others. */
public record AddToSignalsResult(List<Item> results) {

    public record Item(Long instagramTradeId, String symbol, boolean added, Long signalId, String error) {

        public static Item ok(Long id, String symbol, Long signalId) {
            return new Item(id, symbol, true, signalId, null);
        }

        public static Item failed(Long id, String symbol, String error) {
            return new Item(id, symbol, false, null, error);
        }
    }
}
