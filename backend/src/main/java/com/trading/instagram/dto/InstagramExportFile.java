package com.trading.instagram.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.databind.PropertyNamingStrategies;
import com.fasterxml.jackson.databind.annotation.JsonNaming;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.util.List;

/**
 * The JSON file written by Breakout Desk's "Export JSON" button (GET /api/export there).
 * Field names are snake_case in the file.
 */
@JsonIgnoreProperties(ignoreUnknown = true)
@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
public record InstagramExportFile(
        String format,
        Integer version,
        String exportedAt,

        @NotNull(message = "trades is required")
        @Size(max = InstagramExportFile.MAX_TRADES, message = "an import can hold at most 5000 trades")
        List<@Valid InstagramExportTrade> trades
) {
    public static final String FORMAT = "breakout-desk-trades";
    public static final int SUPPORTED_VERSION = 1;
    public static final int MAX_TRADES = 5000;
}
