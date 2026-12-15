package com.trading.signals.dto;

import java.util.List;

/** Per-signal outcome of a bulk action: one signal failing does not stop the others. */
public record BulkSignalResult(List<Item> results) {

    public record Item(Long signalId, String symbol, boolean ok, String error) {

        public static Item ok(Long signalId, String symbol) {
            return new Item(signalId, symbol, true, null);
        }

        public static Item failed(Long signalId, String symbol, String error) {
            return new Item(signalId, symbol, false, error);
        }
    }
}
