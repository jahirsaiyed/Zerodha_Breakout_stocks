package com.trading.broker;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class ZerodhaBrokerAdapterTest {

    @Mock ZerodhaApiClient apiClient;
    private ZerodhaBrokerAdapter adapter;

    @BeforeEach
    void setUp() {
        adapter = new ZerodhaBrokerAdapter(apiClient);
    }

    // ── placeLimitOrder ───────────────────────────────────────────────────────

    @Test
    @DisplayName("placeLimitOrder delegates to apiClient and returns order ID")
    void placeLimitOrder_delegatesAndReturnsOrderId() {
        when(apiClient.placeLimitOrder("RELIANCE", 10, new BigDecimal("100"), "pos_1"))
                .thenReturn("order123");

        String orderId = adapter.placeLimitOrder("RELIANCE", 10, new BigDecimal("100"), "pos_1");

        assertThat(orderId).isEqualTo("order123");
        verify(apiClient).placeLimitOrder("RELIANCE", 10, new BigDecimal("100"), "pos_1");
    }

    // ── placeGttOcoOrder ──────────────────────────────────────────────────────

    @Test
    @DisplayName("placeGttOcoOrder fetches LTP then places GTT with lastPrice")
    void placeGttOcoOrder_fetchesLtpThenPlacesGtt() {
        when(apiClient.getQuotes(List.of("TCS")))
                .thenReturn(Map.of("TCS", new BigDecimal("3500")));
        when(apiClient.placeGttOcoOrder(eq("TCS"), eq(5),
                eq(new BigDecimal("3200")), eq(new BigDecimal("3900")),
                eq(new BigDecimal("3500")), eq("pos_2")))
                .thenReturn("gtt456");

        String gttId = adapter.placeGttOcoOrder("TCS", 5,
                new BigDecimal("3200"), new BigDecimal("3900"), "pos_2");

        assertThat(gttId).isEqualTo("gtt456");
        verify(apiClient).getQuotes(List.of("TCS"));
        verify(apiClient).placeGttOcoOrder("TCS", 5,
                new BigDecimal("3200"), new BigDecimal("3900"),
                new BigDecimal("3500"), "pos_2");
    }

    @Test
    @DisplayName("placeGttOcoOrder throws BrokerOrderException when LTP unavailable")
    void placeGttOcoOrder_ltpUnavailable_throws() {
        when(apiClient.getQuotes(List.of("UNKNOWN"))).thenReturn(Map.of());

        assertThatThrownBy(() -> adapter.placeGttOcoOrder(
                "UNKNOWN", 5, new BigDecimal("90"), new BigDecimal("120"), "pos_3"))
                .isInstanceOf(BrokerOrderException.class)
                .hasMessageContaining("LTP");
    }

    // ── placeGttTargetOrder ──────────────────────────────────────────────────

    @Test
    @DisplayName("placeGttTargetOrder fetches LTP then places single-leg GTT")
    void placeGttTargetOrder_fetchesLtpThenPlacesGtt() {
        when(apiClient.getQuotes(List.of("TCS")))
                .thenReturn(Map.of("TCS", new BigDecimal("3500")));
        when(apiClient.placeGttTargetOrder(eq("TCS"), eq(5),
                eq(new BigDecimal("3900")), eq(new BigDecimal("3500")), eq("pos_2")))
                .thenReturn("gtt789");

        String gttId = adapter.placeGttTargetOrder("TCS", 5, new BigDecimal("3900"), "pos_2");

        assertThat(gttId).isEqualTo("gtt789");
        verify(apiClient).placeGttTargetOrder("TCS", 5, new BigDecimal("3900"), new BigDecimal("3500"), "pos_2");
    }

    @Test
    @DisplayName("placeGttTargetOrder throws BrokerOrderException when LTP unavailable")
    void placeGttTargetOrder_ltpUnavailable_throws() {
        when(apiClient.getQuotes(List.of("UNKNOWN"))).thenReturn(Map.of());

        assertThatThrownBy(() -> adapter.placeGttTargetOrder(
                "UNKNOWN", 5, new BigDecimal("120"), "pos_3"))
                .isInstanceOf(BrokerOrderException.class)
                .hasMessageContaining("LTP");
    }

    // ── placeMarketSellOrder ─────────────────────────────────────────────────

    @Test
    @DisplayName("placeMarketSellOrder delegates to apiClient and returns order ID")
    void placeMarketSellOrder_delegatesAndReturnsOrderId() {
        when(apiClient.placeMarketSellOrder("RELIANCE", 10, "pos_1_manual")).thenReturn("sell123");

        String orderId = adapter.placeMarketSellOrder("RELIANCE", 10, "pos_1_manual");

        assertThat(orderId).isEqualTo("sell123");
        verify(apiClient).placeMarketSellOrder("RELIANCE", 10, "pos_1_manual");
    }

    // ── cancelOrder ──────────────────────────────────────────────────────────

    @Test
    @DisplayName("cancelOrder delegates to apiClient")
    void cancelOrder_delegates() {
        adapter.cancelOrder("order123");
        verify(apiClient).cancelOrder("order123");
    }

    // ── cancelGttOrder ────────────────────────────────────────────────────────

    @Test
    @DisplayName("cancelGttOrder delegates to apiClient")
    void cancelGttOrder_delegates() {
        adapter.cancelGttOrder("gtt456");
        verify(apiClient).cancelGttOrder("gtt456");
    }

    // ── getOrderDetail ────────────────────────────────────────────────────────

    @Test
    @DisplayName("getOrderDetail delegates and returns detail")
    void getOrderDetail_returnsDetail() {
        BrokerOrderDetail detail = new BrokerOrderDetail(BrokerOrderStatus.COMPLETE, 10, new BigDecimal("100"));
        when(apiClient.getOrderDetail("order123")).thenReturn(detail);

        BrokerOrderDetail result = adapter.getOrderDetail("order123");
        assertThat(result.status()).isEqualTo(BrokerOrderStatus.COMPLETE);
        assertThat(result.filledQuantity()).isEqualTo(10);
    }

    @Test
    @DisplayName("getGttStatus delegates and returns result")
    void getGttStatus_returnsResult() {
        GttStatusResult triggered = new GttStatusResult(true, new BigDecimal("90"));
        when(apiClient.getGttStatus("gtt456")).thenReturn(triggered);

        GttStatusResult result = adapter.getGttStatus("gtt456");
        assertThat(result.triggered()).isTrue();
        assertThat(result.filledPrice()).isEqualByComparingTo("90");
    }

    // ── getHoldings ───────────────────────────────────────────────────────────

    @Test
    @DisplayName("getHoldings delegates and returns list")
    void getHoldings_delegatesAndReturns() {
        List<Holding> holdings = List.of(
                new Holding("RELIANCE", 10, new BigDecimal("2400"), new BigDecimal("2500")));
        when(apiClient.getHoldings()).thenReturn(holdings);

        assertThat(adapter.getHoldings()).hasSize(1)
                .first().extracting(Holding::symbol).isEqualTo("RELIANCE");
    }

    // ── getDayPositions ───────────────────────────────────────────────────────

    @Test
    @DisplayName("getDayPositions delegates and returns list")
    void getDayPositions_delegatesAndReturns() {
        List<Holding> positions = List.of(
                new Holding("AIIL", 4, new BigDecimal("527.35"), new BigDecimal("540.00")));
        when(apiClient.getDayPositions()).thenReturn(positions);

        assertThat(adapter.getDayPositions()).hasSize(1)
                .first().extracting(Holding::symbol).isEqualTo("AIIL");
    }

    // ── reconciler helpers ────────────────────────────────────────────────────

    @Test
    @DisplayName("getCncDayNetQuantities delegates to apiClient")
    void getCncDayNetQuantities_delegates() {
        when(apiClient.getCncDayNetQuantities()).thenReturn(Map.of("INFY", -5));
        assertThat(adapter.getCncDayNetQuantities()).containsEntry("INFY", -5);
    }

    @Test
    @DisplayName("getTodaysExternalSells delegates to apiClient")
    void getTodaysExternalSells_delegates() {
        SellFill fill = new SellFill(new BigDecimal("106"), 10);
        when(apiClient.getTodaysExternalSells("INFY")).thenReturn(java.util.Optional.of(fill));
        assertThat(adapter.getTodaysExternalSells("INFY")).contains(fill);
    }

    // ── getAvailableMargin ────────────────────────────────────────────────────

    @Test
    @DisplayName("getAvailableMargin delegates and returns value")
    void getAvailableMargin_delegates() {
        when(apiClient.getAvailableMargin()).thenReturn(new BigDecimal("50000"));

        assertThat(adapter.getAvailableMargin()).isEqualByComparingTo("50000");
    }

    // ── getQuotes ─────────────────────────────────────────────────────────────

    @Test
    @DisplayName("getQuotes delegates and returns map")
    void getQuotes_delegates() {
        Map<String, BigDecimal> quotes = Map.of("RELIANCE", new BigDecimal("2500"));
        when(apiClient.getQuotes(List.of("RELIANCE"))).thenReturn(quotes);

        assertThat(adapter.getQuotes(List.of("RELIANCE"))).containsEntry("RELIANCE", new BigDecimal("2500"));
    }

    // ── BrokerTokenException propagates ──────────────────────────────────────

    @Test
    @DisplayName("BrokerTokenException from apiClient propagates without wrapping")
    void brokerTokenException_propagatesDirectly() {
        when(apiClient.getAvailableMargin()).thenThrow(new BrokerTokenException("Token expired"));

        assertThatThrownBy(() -> adapter.getAvailableMargin())
                .isInstanceOf(BrokerTokenException.class)
                .hasMessage("Token expired");
    }

    // ── tick sizes ───────────────────────────────────────────────────────────

    @Test
    @DisplayName("protected sell is priced on the stock's own tick from the instrument list")
    void protectedSell_usesInstrumentTick() {
        ZerodhaBrokerAdapter withTicks = new ZerodhaBrokerAdapter(apiClient,
                symbol -> java.util.Optional.of(new BigDecimal("0.10")));
        when(apiClient.placeLimitSellOrder("RANEHOLDIN", 31, new BigDecimal("1546.20"), "exit_1")).thenReturn("o1");

        String id = withTicks.placeMarketSellOrder("RANEHOLDIN", 31, new BigDecimal("1561.87"), "exit_1");

        assertThat(id).isEqualTo("o1");
    }

    @Test
    @DisplayName("protected sell falls back to NSE price-band ticks when the stock isn't in the instrument list")
    void protectedSell_fallsBackToBandTick() {
        when(apiClient.placeLimitSellOrder(eq("RANEHOLDIN"), eq(31), any(), eq("exit_1"))).thenReturn("o1");

        adapter.placeMarketSellOrder("RANEHOLDIN", 31, new BigDecimal("1561.87"), "exit_1");

        verify(apiClient).placeLimitSellOrder("RANEHOLDIN", 31, new BigDecimal("1546.20"), "exit_1");
    }

    @Test
    @DisplayName("entry buy limit is rounded up to the tick")
    void limitBuy_roundedUpToTick() {
        ZerodhaBrokerAdapter withTicks = new ZerodhaBrokerAdapter(apiClient,
                symbol -> java.util.Optional.of(new BigDecimal("0.10")));

        withTicks.placeLimitOrder("RANEHOLDIN", 5, new BigDecimal("1561.87"), "pos_1");

        verify(apiClient).placeLimitOrder("RANEHOLDIN", 5, new BigDecimal("1561.90"), "pos_1");
    }

    @Test
    @DisplayName("GTT target is rounded down and the stop trigger up, both to the tick")
    void gttPrices_roundedToTick() {
        ZerodhaBrokerAdapter withTicks = new ZerodhaBrokerAdapter(apiClient,
                symbol -> java.util.Optional.of(new BigDecimal("0.10")));
        when(apiClient.getQuotes(List.of("RANEHOLDIN"))).thenReturn(Map.of("RANEHOLDIN", new BigDecimal("1561.87")));

        withTicks.placeGttOcoOrder("RANEHOLDIN", 5, new BigDecimal("1480.33"), new BigDecimal("1720.47"), "pos_1");
        withTicks.placeGttTargetOrder("RANEHOLDIN", 5, new BigDecimal("1720.47"), "pos_1");

        verify(apiClient).placeGttOcoOrder("RANEHOLDIN", 5, new BigDecimal("1480.40"), new BigDecimal("1720.40"),
                new BigDecimal("1561.87"), "pos_1");
        verify(apiClient).placeGttTargetOrder("RANEHOLDIN", 5, new BigDecimal("1720.40"),
                new BigDecimal("1561.87"), "pos_1");
    }
}
