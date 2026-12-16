package com.trading.portfolio;

/** Another order placement for the same user is still running; the caller should retry shortly. */
public class TradeLockBusyException extends RuntimeException {
    public TradeLockBusyException() {
        super("Another order placement is in progress — try again shortly");
    }
}
