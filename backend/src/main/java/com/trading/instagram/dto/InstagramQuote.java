package com.trading.instagram.dto;

import java.math.BigDecimal;

/** Last traded price for one symbol on the Instagram tab. */
public record InstagramQuote(String symbol, BigDecimal ltp) {}
