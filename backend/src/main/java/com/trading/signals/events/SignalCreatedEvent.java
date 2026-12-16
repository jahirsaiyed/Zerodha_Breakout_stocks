package com.trading.signals.events;

/**
 * A signal became tradable: newly added (manual, sheet, Instagram) or its entry / SL / target changed.
 * Published inside the saving transaction; autopilot listens after commit and schedules a trade run
 * for when the grace period ends.
 */
public record SignalCreatedEvent(Long signalId, String symbol, Reason reason) {

    public enum Reason { ADDED, PRICES_CHANGED }
}
