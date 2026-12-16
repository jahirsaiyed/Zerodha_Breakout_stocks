package com.trading.broker;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

/**
 * Broker-agnostic trading interface. Each user gets their own instance
 * (created by {@link BrokerAdapterFactory}) with their own credentials.
 *
 * <p>Implementations must handle:
 * <ul>
 *   <li>{@link BrokerNetworkException} — transient, callers may retry</li>
 *   <li>{@link BrokerTokenException} — expired token, user must re-authenticate</li>
 *   <li>{@link BrokerOrderException} — order rejected, caller logs and alerts</li>
 * </ul>
 */
public interface BrokerAdapter {

    /**
     * Places a CNC limit buy order for the given symbol.
     * @return broker-assigned order ID
     */
    String placeLimitOrder(String symbol, int quantity, BigDecimal price, String tag);

    /**
     * Places a CNC market sell order (used for manual exits).
     * @return broker-assigned order ID
     */
    String placeMarketSellOrder(String symbol, int quantity, String tag);

    /**
     * Places a protected CNC "market" sell order — a LIMIT order priced just below the given
     * last traded price — used to close a position on demand. Kite Connect rejects bare MARKET
     * orders via the API ("Market orders without market protection are not allowed via API"),
     * so callers with a fresh LTP should prefer this over {@link #placeMarketSellOrder(String, int, String)}.
     * @return broker-assigned order ID
     */
    String placeMarketSellOrder(String symbol, int quantity, BigDecimal ltp, String tag);

    /**
     * Places a CNC market buy order (used to add quantity to an existing position).
     * @return broker-assigned order ID
     */
    String placeMarketBuyOrder(String symbol, int quantity, String tag);

    /**
     * Places a two-leg GTT OCO order (stop-loss + target) for a held position.
     * @return broker-assigned GTT trigger ID
     */
    String placeGttOcoOrder(String symbol, int quantity, BigDecimal stopLoss, BigDecimal target, String tag);

    /**
     * Places a single-leg GTT order for the target price only (used when SL is managed
     * by the closing-basis scheduler instead of a GTT leg).
     * @return broker-assigned GTT trigger ID
     */
    String placeGttTargetOrder(String symbol, int quantity, BigDecimal target, String tag);

    /** Cancels a regular order by order ID. */
    void cancelOrder(String orderId);

    /** Cancels a GTT trigger by trigger ID. */
    void cancelGttOrder(String gttId);

    /** Returns full detail of a regular order (status, filled qty, avg price). */
    BrokerOrderDetail getOrderDetail(String orderId);

    /** Returns the GTT trigger status. */
    GttStatusResult getGttStatus(String gttId);

    /** Returns all holdings (long positions) in the user's demat account. */
    List<Holding> getHoldings();

    /**
     * Returns today's net day positions — covers a position filled today that hasn't
     * settled into holdings yet (Kite settles CNC holdings T+1).
     */
    List<Holding> getDayPositions();

    /** Returns available cash margin for the equity segment. */
    /**
     * Today's net delivery (CNC) quantity per symbol — negative when shares were sold today.
     * Added to {@link #getHoldings()} quantities to get what the account holds right now.
     */
    Map<String, Integer> getCncDayNetQuantities();

    /**
     * Today's filled delivery sells of {@code symbol} not placed by this app (untagged): average price
     * and total quantity. Empty if there were none today.
     */
    java.util.Optional<SellFill> getTodaysExternalSells(String symbol);

    /**
     * Ids of today's orders tagged exactly {@code tag} that are working or filled (not cancelled or
     * rejected) — finds an order that was placed but never recorded, e.g. after a timeout.
     */
    List<String> getTodaysLiveOrFilledOrderIds(String tag);

    BigDecimal getAvailableMargin();

    /**
     * Returns last traded prices for the given symbols.
     * @param symbols NSE trading symbols (e.g. "RELIANCE", "TCS")
     * @return map of symbol → last price; absent if quote unavailable
     */
    Map<String, BigDecimal> getQuotes(List<String> symbols);

    /**
     * Exchanges a Zerodha request token (obtained after web login) for an access token.
     * @return new access token (store encrypted in user_configs)
     */
    String refreshAccessToken(String apiKey, String apiSecret, String requestToken);
}
