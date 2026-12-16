package com.trading.portfolio.events;

/**
 * An exit the app is responsible for (stop-loss sell, target GTT) needs the user's attention:
 * it failed, is stuck, or left something behind in Kite. {@code message} is shown as-is.
 */
public record ExitAlertEvent(Long positionId, String symbol, String message) {}
