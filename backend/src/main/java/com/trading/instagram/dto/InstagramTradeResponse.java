package com.trading.instagram.dto;

import com.trading.instagram.InstagramTrade;
import com.trading.signals.Signal;
import com.trading.signals.SignalStatus;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;

public record InstagramTradeResponse(
        Long id,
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
        String caption,
        Long signalId,
        SignalStatus signalStatus,
        LocalDateTime importedAt,
        LocalDateTime updatedAt
) {
    /** Call inside a session, or after the signal was fetch-joined. */
    public static InstagramTradeResponse from(InstagramTrade t) {
        Signal signal = t.getSignal();
        return new InstagramTradeResponse(
                t.getId(), t.getSymbol(), t.getTimeframe(), t.getChartDate(), t.getDirection(),
                t.getEntryLevel(), t.getStopLoss(), t.getStopLossNote(), List.copyOf(t.getTargets()),
                t.getPotentialMovePct(), t.getNotes(), t.getPostShortcode(), t.getPostUrl(),
                t.getPostDateUtc(), t.getImageIndex(), t.getCaption(),
                signal == null ? null : signal.getId(),
                signal == null ? null : signal.getStatus(),
                t.getImportedAt(), t.getUpdatedAt());
    }
}
