package com.trading.instagram.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.databind.PropertyNamingStrategies;
import com.fasterxml.jackson.databind.annotation.JsonNaming;

import java.math.BigDecimal;
import java.util.List;

/** One trade setup as it appears in a Breakout Desk export. All fields are untrusted model output. */
@JsonIgnoreProperties(ignoreUnknown = true)
@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
public record InstagramExportTrade(
        String symbol,
        String timeframe,
        String chartDate,
        String direction,
        BigDecimal entryLevel,
        BigDecimal stopLoss,
        String stopLossNote,
        List<BigDecimal> targets,
        BigDecimal potentialMovePct,
        String notes,
        String postShortcode,
        String postUrl,
        String postDateUtc,
        Integer imageIndex,
        String caption
) {}
