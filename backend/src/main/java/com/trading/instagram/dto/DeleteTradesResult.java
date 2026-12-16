package com.trading.instagram.dto;

import java.util.List;

/** Per-setup outcome of "Delete": one setup being refused does not stop the others. */
public record DeleteTradesResult(List<Item> results) {

    public record Item(Long instagramTradeId, String symbol, boolean deleted, String error) {

        public static Item ok(Long id, String symbol) {
            return new Item(id, symbol, true, null);
        }

        public static Item failed(Long id, String symbol, String error) {
            return new Item(id, symbol, false, error);
        }
    }
}
