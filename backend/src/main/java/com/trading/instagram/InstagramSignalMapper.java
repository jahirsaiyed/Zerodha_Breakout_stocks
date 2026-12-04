package com.trading.instagram;

import com.trading.signals.StopLossBasis;
import com.trading.signals.dto.CreateSignalRequest;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/** Turns an Instagram setup into a signal: final target, closing basis from the stop note or timeframe. */
final class InstagramSignalMapper {

    private static final Pattern HOURLY_TIMEFRAME = Pattern.compile("^\\d*H$|.*HOUR.*|^\\d+M(IN)?$");
    private static final int MAX_NOTES = 2000;

    private InstagramSignalMapper() {}

    /** Throws IllegalArgumentException with a user-facing reason when the setup cannot become a signal. */
    static CreateSignalRequest toCreateRequest(InstagramTrade t) {
        if (t.getEntryLevel() == null) {
            throw new IllegalArgumentException("no entry level on the chart");
        }
        if (t.getStopLoss() == null) {
            throw new IllegalArgumentException("no stop loss on the chart");
        }
        BigDecimal target = finalTarget(t.getTargets());
        if (target == null) {
            throw new IllegalArgumentException("no target on the chart");
        }
        return new CreateSignalRequest(t.getSymbol(), t.getEntryLevel(), t.getStopLoss(), target,
                closingBasis(t.getStopLossNote(), t.getTimeframe()), notes(t));
    }

    static BigDecimal finalTarget(List<BigDecimal> targets) {
        if (targets == null) {
            return null;
        }
        return targets.stream().max(Comparator.naturalOrder()).orElse(null);
    }

    /**
     * The stop note says how the stop is judged (DCB = daily close basis), so it wins over the timeframe.
     * Otherwise: weekly/monthly charts → WEEKLY, intraday charts → HOURLY, everything else → DAILY.
     */
    static StopLossBasis closingBasis(String stopLossNote, String timeframe) {
        String note = upper(stopLossNote);
        if (note.contains("WCB") || note.contains("WEEKLY")) return StopLossBasis.WEEKLY;
        if (note.contains("HCB") || note.contains("HOURLY")) return StopLossBasis.HOURLY;
        if (note.contains("DCB") || note.contains("DAILY")) return StopLossBasis.DAILY;

        String tf = upper(timeframe).replace(" ", "");
        if (tf.isEmpty()) return StopLossBasis.DAILY;
        if (tf.equals("W") || tf.equals("1W") || tf.startsWith("WEEK")
                || tf.equals("M") || tf.equals("1M") || tf.startsWith("MONTH")) {
            return StopLossBasis.WEEKLY;
        }
        if (HOURLY_TIMEFRAME.matcher(tf).matches()) return StopLossBasis.HOURLY;
        return StopLossBasis.DAILY;
    }

    /** Identifies the setup so a signal can be traced back to its post image. */
    static String sourceRef(InstagramTrade t) {
        return "IG:" + t.getPostShortcode() + "#" + t.getImageIndex() + ":" + t.getSymbol();
    }

    private static String notes(InstagramTrade t) {
        List<String> parts = new ArrayList<>();
        parts.add("Instagram" + (t.getChartDate() != null ? " " + t.getChartDate() : "")
                + (t.getTimeframe() != null ? " (" + t.getTimeframe() + ")" : ""));
        if (t.getTargets() != null && t.getTargets().size() > 1) {
            parts.add("Targets: " + t.getTargets().stream().map(BigDecimal::toPlainString)
                    .collect(Collectors.joining(" / ")));
        }
        if (t.getStopLossNote() != null && !t.getStopLossNote().isBlank()) {
            parts.add("Stop: " + t.getStopLossNote());
        }
        if (t.getNotes() != null && !t.getNotes().isBlank()) {
            parts.add(t.getNotes().strip());
        }
        if (t.getPostUrl() != null) {
            parts.add(t.getPostUrl());
        }
        String joined = String.join(" · ", parts);
        return joined.length() > MAX_NOTES ? joined.substring(0, MAX_NOTES) : joined;
    }

    private static String upper(String s) {
        return s == null ? "" : s.trim().toUpperCase(Locale.ROOT);
    }
}
