package com.trading.broker;

import lombok.extern.slf4j.Slf4j;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;

/**
 * {@link BrokerAdapter} implementation backed by the Zerodha Kite Connect API.
 * One instance per user; created by {@link BrokerAdapterFactory}.
 */
@Slf4j
public class ZerodhaBrokerAdapter implements BrokerAdapter {

    private final ZerodhaApiClient apiClient;
    /** Symbol → tick size from the NSE instrument list; empty when the symbol isn't listed. */
    private final Function<String, Optional<BigDecimal>> tickLookup;

    public ZerodhaBrokerAdapter(ZerodhaApiClient apiClient, Function<String, Optional<BigDecimal>> tickLookup) {
        this.apiClient = apiClient;
        this.tickLookup = tickLookup;
    }

    /** Without an instrument list: every price is rounded to NSE's price-band tick. */
    public ZerodhaBrokerAdapter(ZerodhaApiClient apiClient) {
        this(apiClient, symbol -> Optional.empty());
    }

    @Override
    public String placeLimitOrder(String symbol, int quantity, BigDecimal price, String tag) {
        BigDecimal onTick = TickSizes.up(price, tickFor(symbol, price));
        log.debug("Placing limit order: symbol={} qty={} price={} tag={}", symbol, quantity, onTick, tag);
        return apiClient.placeLimitOrder(symbol, quantity, onTick, tag);
    }

    @Override
    public String placeMarketSellOrder(String symbol, int quantity, String tag) {
        log.debug("Placing market sell: symbol={} qty={} tag={}", symbol, quantity, tag);
        return apiClient.placeMarketSellOrder(symbol, quantity, tag);
    }

    @Override
    public String placeMarketSellOrder(String symbol, int quantity, BigDecimal ltp, String tag) {
        BigDecimal limitPrice = TickSizes.protectedSellPrice(ltp, tickFor(symbol, ltp));
        log.debug("Placing protected market sell: symbol={} qty={} ltp={} limit={} tag={}",
                symbol, quantity, ltp, limitPrice, tag);
        return apiClient.placeLimitSellOrder(symbol, quantity, limitPrice, tag);
    }

    @Override
    public String placeMarketBuyOrder(String symbol, int quantity, String tag) {
        log.debug("Placing market buy: symbol={} qty={} tag={}", symbol, quantity, tag);
        return apiClient.placeMarketBuyOrder(symbol, quantity, tag);
    }

    @Override
    public String placeGttOcoOrder(String symbol, int quantity,
                                   BigDecimal stopLoss, BigDecimal target, String tag) {
        // Zerodha GTT requires the current last price in the condition
        BigDecimal lastPrice = fetchLastPrice(symbol);
        // Stop rounds up (triggers no later than asked), target rounds down (fills no later than asked).
        BigDecimal stop = TickSizes.up(stopLoss, tickFor(symbol, stopLoss));
        BigDecimal tgt = TickSizes.down(target, tickFor(symbol, target));
        log.debug("Placing GTT OCO: symbol={} qty={} sl={} target={} ltp={} tag={}",
                symbol, quantity, stop, tgt, lastPrice, tag);
        return apiClient.placeGttOcoOrder(symbol, quantity, stop, tgt, lastPrice, tag);
    }

    @Override
    public String placeGttTargetOrder(String symbol, int quantity, BigDecimal target, String tag) {
        BigDecimal lastPrice = fetchLastPrice(symbol);
        BigDecimal tgt = TickSizes.down(target, tickFor(symbol, target));
        log.debug("Placing GTT target: symbol={} qty={} target={} ltp={} tag={}",
                symbol, quantity, tgt, lastPrice, tag);
        return apiClient.placeGttTargetOrder(symbol, quantity, tgt, lastPrice, tag);
    }

    @Override
    public void cancelOrder(String orderId) {
        log.debug("Cancelling order: {}", orderId);
        apiClient.cancelOrder(orderId);
    }

    @Override
    public void cancelGttOrder(String gttId) {
        log.debug("Cancelling GTT: {}", gttId);
        apiClient.cancelGttOrder(gttId);
    }

    @Override
    public BrokerOrderDetail getOrderDetail(String orderId) {
        return apiClient.getOrderDetail(orderId);
    }

    @Override
    public GttStatusResult getGttStatus(String gttId) {
        return apiClient.getGttStatus(gttId);
    }

    @Override
    public List<Holding> getHoldings() {
        return apiClient.getHoldings();
    }

    @Override
    public List<Holding> getDayPositions() {
        return apiClient.getDayPositions();
    }

    @Override
    public Map<String, Integer> getCncDayNetQuantities() {
        return apiClient.getCncDayNetQuantities();
    }

    @Override
    public Optional<SellFill> getTodaysExternalSells(String symbol) {
        return apiClient.getTodaysExternalSells(symbol);
    }

    @Override
    public List<String> getTodaysLiveOrFilledOrderIds(String tag) {
        return apiClient.getTodaysLiveOrFilledOrderIds(tag);
    }

    @Override
    public BigDecimal getAvailableMargin() {
        return apiClient.getAvailableMargin();
    }

    @Override
    public Map<String, BigDecimal> getQuotes(List<String> symbols) {
        return apiClient.getQuotes(symbols);
    }

    @Override
    public String refreshAccessToken(String apiKey, String apiSecret, String requestToken) {
        return apiClient.refreshAccessToken(apiKey, apiSecret, requestToken);
    }

    private BigDecimal fetchLastPrice(String symbol) {
        Map<String, BigDecimal> quotes = apiClient.getQuotes(List.of(symbol));
        BigDecimal ltp = quotes.get(symbol);
        if (ltp == null) {
            throw new BrokerOrderException("Could not fetch LTP for " + symbol + " — cannot place GTT");
        }
        return ltp;
    }

    private BigDecimal tickFor(String symbol, BigDecimal price) {
        return tickLookup.apply(symbol).orElseGet(() -> {
            BigDecimal tick = TickSizes.fallbackTick(price);
            log.warn("No tick size for {} in the instrument list — using NSE band tick {}", symbol, tick);
            return tick;
        });
    }
}
