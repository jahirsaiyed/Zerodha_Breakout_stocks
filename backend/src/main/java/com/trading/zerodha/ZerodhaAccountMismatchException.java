package com.trading.zerodha;

/** The Zerodha account that logged in isn't one this app user may connect (see ZerodhaAuthService#complete). */
public class ZerodhaAccountMismatchException extends IllegalStateException {
    public ZerodhaAccountMismatchException(String message) {
        super(message);
    }
}
