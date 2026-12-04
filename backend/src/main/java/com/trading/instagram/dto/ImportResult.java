package com.trading.instagram.dto;

/**
 * Outcome of importing an export file.
 *
 * @param added     setups not seen before
 * @param updated   setups already imported whose levels or text changed
 * @param unchanged setups already imported and identical
 * @param skipped   rows missing a symbol, post shortcode or image index
 */
public record ImportResult(int added, int updated, int unchanged, int skipped) {}
