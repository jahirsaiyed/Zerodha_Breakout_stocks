package com.trading.portfolio.events;

import com.trading.signals.StopLossBasis;

/** A user's closing-basis stop-loss check could not run (e.g. Zerodha session expired). */
public record StopLossCheckSkippedEvent(Long userId, StopLossBasis basis, int positions, String reason) {}
