package com.trading.zerodha.quickconnect;

/** One generic message for every bad link, so the response reveals nothing about why. */
public class InvalidQuickConnectLinkException extends RuntimeException {
    public static final String MESSAGE =
            "This link has expired. Use the newest reminder, or connect from Settings.";

    public InvalidQuickConnectLinkException() {
        super(MESSAGE);
    }
}
