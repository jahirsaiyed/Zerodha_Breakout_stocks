package com.trading.broker;

/** Result of exchanging a Kite request_token: the access token and the Zerodha client id it belongs to. */
public record KiteSession(String accessToken, String userId) {

    /** The client id with only its first two characters shown, for logs and messages. */
    public String maskedUserId() {
        if (userId == null || userId.length() <= 2) return "**";
        return userId.substring(0, 2) + "*".repeat(userId.length() - 2);
    }
}
