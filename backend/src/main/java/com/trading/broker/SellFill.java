package com.trading.broker;

import java.math.BigDecimal;

/** Today's filled delivery sells of one symbol that this app did not place: average price and total quantity. */
public record SellFill(BigDecimal avgPrice, int quantity) {}
