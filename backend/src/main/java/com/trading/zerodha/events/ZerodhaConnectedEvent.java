package com.trading.zerodha.events;

/** A user finished Zerodha login and has a fresh access token. */
public record ZerodhaConnectedEvent(Long userId) {}
