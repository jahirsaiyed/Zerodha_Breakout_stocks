package com.trading.portfolio.events;

import com.trading.signals.SignalSource;

import java.math.BigDecimal;

/** An entry order was sent to Zerodha (still unfilled). Carries what the Telegram message shows. */
public record OrderPlacedEvent(Long positionId, String symbol, String zerodhaOrderId,
                               int quantity, BigDecimal limitPrice, BigDecimal stopLoss, BigDecimal target,
                               SignalSource source) {}
