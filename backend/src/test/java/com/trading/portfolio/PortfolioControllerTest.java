package com.trading.portfolio;

import com.trading.portfolio.dto.PositionResponse;
import com.trading.signals.Order;
import com.trading.signals.OrderKind;
import com.trading.signals.OrderStatus;
import com.trading.signals.OrderType;
import com.trading.signals.Position;
import com.trading.signals.PositionStatus;
import com.trading.users.User;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.Import;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;

import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
import org.springframework.http.MediaType;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@WebMvcTest(PortfolioController.class)
@Import({com.trading.config.SecurityConfig.class, LivePriceService.class})
@TestPropertySource(properties = {
        "cors.allowed-origins=http://localhost:3000",
        "jwt.secret=test-secret-key-that-is-at-least-64-characters-long-for-hmac-sha"
})
class PortfolioControllerTest {

    @Autowired MockMvc mockMvc;

    @MockBean PortfolioDbService db;
    @MockBean PortfolioEngine engine;
    @MockBean BulkOrderService bulkOrderService;
    @MockBean com.trading.broker.BrokerAdapterFactory brokerAdapterFactory;
    @MockBean com.trading.signals.OrderRepository orderRepository;
    @MockBean com.trading.auth.JwtUtil jwtUtil;

    @Test
    @WithMockUser(username = "user@example.com")
    @DisplayName("GET /api/portfolio/positions returns all positions for user")
    void getPositions_authenticated_returnsPositions() throws Exception {
        when(db.getUserIdByEmail("user@example.com")).thenReturn(1L);
        when(db.getAllPositionsForUser(1L)).thenReturn(List.of(buildPosition()));

        mockMvc.perform(get("/api/portfolio/positions"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].symbol").value("RELIANCE"))
                .andExpect(jsonPath("$[0].status").value("ACTIVE"));
    }

    @Test
    @WithMockUser(username = "user@example.com")
    @DisplayName("GET /api/portfolio/positions?status=ACTIVE filters by status")
    void getPositions_withStatusFilter_filtersCorrectly() throws Exception {
        when(db.getUserIdByEmail("user@example.com")).thenReturn(1L);
        when(db.getPositionsByStatus(1L, PositionStatus.ACTIVE)).thenReturn(List.of(buildPosition()));

        mockMvc.perform(get("/api/portfolio/positions").param("status", "ACTIVE"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].status").value("ACTIVE"));

        verify(db).getPositionsByStatus(1L, PositionStatus.ACTIVE);
        verify(db, never()).getAllPositionsForUser(anyLong());
    }

    @Test
    @DisplayName("GET /api/portfolio/positions requires authentication")
    void getPositions_unauthenticated_returns403() throws Exception {
        mockMvc.perform(get("/api/portfolio/positions"))
                .andExpect(status().isForbidden());
    }

    @Test
    @WithMockUser(username = "user@example.com")
    @DisplayName("POST /api/portfolio/positions/{id}/exit triggers manual exit")
    void manualExit_validPosition_returns200() throws Exception {
        Position pos = buildPosition();
        pos.setId(10L);

        when(db.getUserIdByEmail("user@example.com")).thenReturn(1L);
        when(db.getActivePositions()).thenReturn(List.of(pos));
        doNothing().when(engine).manualExit(10L);

        Position closed = buildPosition();
        closed.setId(10L);
        closed.setStatus(PositionStatus.CLOSED_MANUAL);
        when(db.getAllPositionsForUser(1L)).thenReturn(List.of(closed));

        mockMvc.perform(post("/api/portfolio/positions/10/exit"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("CLOSED_MANUAL"));

        verify(engine).manualExit(10L);
    }

    @Test
    @WithMockUser(username = "user@example.com")
    @DisplayName("POST /api/portfolio/positions/{id}/exit returns 400 for non-existent position")
    void manualExit_positionNotFound_returns400() throws Exception {
        when(db.getUserIdByEmail("user@example.com")).thenReturn(1L);
        when(db.getActivePositions()).thenReturn(List.of());

        mockMvc.perform(post("/api/portfolio/positions/99/exit"))
                .andExpect(status().isBadRequest());
    }

    @Test
    @WithMockUser(username = "user@example.com")
    @DisplayName("POST /api/portfolio/positions/{id}/record-exit records a close already done in Zerodha")
    void recordExit_validPosition_returns200() throws Exception {
        Position pos = buildPosition();
        pos.setId(10L);

        when(db.getUserIdByEmail("user@example.com")).thenReturn(1L);
        when(db.getActivePositions()).thenReturn(List.of(pos));
        when(engine.recordManualExit(10L, new BigDecimal("2450.00"))).thenReturn(10L);

        Position closed = buildPosition();
        closed.setId(10L);
        closed.setStatus(PositionStatus.CLOSED_MANUAL);
        when(db.getPositionById(10L)).thenReturn(Optional.of(closed));

        mockMvc.perform(post("/api/portfolio/positions/10/record-exit")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"exitPrice\":2450.00}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("CLOSED_MANUAL"));

        verify(engine).recordManualExit(10L, new BigDecimal("2450.00"));
    }

    @Test
    @WithMockUser(username = "user@example.com")
    @DisplayName("PATCH /positions/{id}/exit-price corrects an estimated exit for the caller")
    void correctExitPrice_ok() throws Exception {
        when(db.getUserIdByEmail("user@example.com")).thenReturn(1L);
        Position fixed = buildPosition();
        fixed.setId(10L);
        fixed.setStatus(PositionStatus.CLOSED_MANUAL);
        fixed.setExitPrice(new BigDecimal("2450.00"));
        when(db.correctEstimatedExitPrice(1L, 10L, new BigDecimal("2450.00"))).thenReturn(fixed);

        mockMvc.perform(patch("/api/portfolio/positions/10/exit-price")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"exitPrice\":2450.00}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.exitPrice").value(2450.00))
                .andExpect(jsonPath("$.exitPriceEstimated").value(false));
    }

    @Test
    @WithMockUser(username = "user@example.com")
    @DisplayName("PATCH /positions/{id}/exit-price: zero or missing price is a 400")
    void correctExitPrice_invalid() throws Exception {
        mockMvc.perform(patch("/api/portfolio/positions/10/exit-price")
                        .contentType(MediaType.APPLICATION_JSON).content("{\"exitPrice\":0}"))
                .andExpect(status().isBadRequest());
        verify(db, never()).correctEstimatedExitPrice(any(), any(), any());
    }

    @Test
    @WithMockUser(username = "user@example.com")
    @DisplayName("POST /api/portfolio/positions/{id}/record-exit returns 400 for non-existent position")
    void recordExit_positionNotFound_returns400() throws Exception {
        when(db.getUserIdByEmail("user@example.com")).thenReturn(1L);
        when(db.getActivePositions()).thenReturn(List.of());

        mockMvc.perform(post("/api/portfolio/positions/99/record-exit")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"exitPrice\":2450.00}"))
                .andExpect(status().isBadRequest());

        verify(engine, never()).recordManualExit(any(), any());
    }

    @Test
    @DisplayName("POST /api/portfolio/positions/{id}/record-exit requires authentication")
    void recordExit_unauthenticated_returns403() throws Exception {
        mockMvc.perform(post("/api/portfolio/positions/10/record-exit")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"exitPrice\":2450.00}"))
                .andExpect(status().isForbidden());
    }

    // ── POST /api/portfolio/positions/{id}/add-quantity & remove-quantity ──────

    @Test
    @WithMockUser(username = "user@example.com")
    @DisplayName("POST /api/portfolio/positions/{id}/add-quantity places a live order and returns the updated position")
    void addQuantity_validPosition_returns200() throws Exception {
        Position pos = buildPosition();

        when(db.getUserIdByEmail("user@example.com")).thenReturn(1L);
        when(db.getActivePositions()).thenReturn(List.of(pos));
        when(engine.addQuantity(10L, 2)).thenReturn(10L);

        Position updated = buildPosition();
        updated.setQuantity(7);
        when(db.getPositionById(10L)).thenReturn(Optional.of(updated));

        mockMvc.perform(post("/api/portfolio/positions/10/add-quantity")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"quantity\":2}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.quantity").value(7));

        verify(engine).addQuantity(10L, 2);
    }

    @Test
    @WithMockUser(username = "user@example.com")
    @DisplayName("POST /api/portfolio/positions/{id}/add-quantity returns 400 for non-existent or not-owned position")
    void addQuantity_positionNotFoundOrNotOwned_returns400() throws Exception {
        when(db.getUserIdByEmail("user@example.com")).thenReturn(1L);
        when(db.getActivePositions()).thenReturn(List.of());

        mockMvc.perform(post("/api/portfolio/positions/99/add-quantity")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"quantity\":2}"))
                .andExpect(status().isBadRequest());

        verify(engine, never()).addQuantity(any(), anyInt());
    }

    @Test
    @WithMockUser(username = "user@example.com")
    @DisplayName("POST /api/portfolio/positions/{id}/add-quantity rejects non-positive quantity")
    void addQuantity_invalidQuantity_returns400() throws Exception {
        mockMvc.perform(post("/api/portfolio/positions/10/add-quantity")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"quantity\":0}"))
                .andExpect(status().isBadRequest());

        verify(engine, never()).addQuantity(any(), anyInt());
    }

    @Test
    @WithMockUser(username = "user@example.com")
    @DisplayName("POST /api/portfolio/positions/{id}/record-add-quantity records a manual fill and returns the updated position")
    void recordAddQuantity_validPosition_returns200() throws Exception {
        Position pos = buildPosition();

        when(db.getUserIdByEmail("user@example.com")).thenReturn(1L);
        when(db.getActivePositions()).thenReturn(List.of(pos));
        when(engine.recordAddQuantity(10L, 2, new BigDecimal("2450.00"))).thenReturn(10L);

        Position updated = buildPosition();
        updated.setQuantity(7);
        when(db.getPositionById(10L)).thenReturn(Optional.of(updated));

        mockMvc.perform(post("/api/portfolio/positions/10/record-add-quantity")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"quantity\":2,\"avgPrice\":2450.00}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.quantity").value(7));

        verify(engine).recordAddQuantity(10L, 2, new BigDecimal("2450.00"));
    }

    @Test
    @WithMockUser(username = "user@example.com")
    @DisplayName("POST /api/portfolio/positions/{id}/remove-quantity places a live order and returns the updated position")
    void removeQuantity_validPosition_returns200() throws Exception {
        Position pos = buildPosition();

        when(db.getUserIdByEmail("user@example.com")).thenReturn(1L);
        when(db.getActivePositions()).thenReturn(List.of(pos));
        when(engine.removeQuantity(10L, 2)).thenReturn(10L);

        Position updated = buildPosition();
        updated.setQuantity(3);
        when(db.getPositionById(10L)).thenReturn(Optional.of(updated));

        mockMvc.perform(post("/api/portfolio/positions/10/remove-quantity")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"quantity\":2}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.quantity").value(3));

        verify(engine).removeQuantity(10L, 2);
    }

    @Test
    @WithMockUser(username = "user@example.com")
    @DisplayName("POST /api/portfolio/positions/{id}/remove-quantity returns 400 for non-existent or not-owned position")
    void removeQuantity_positionNotFoundOrNotOwned_returns400() throws Exception {
        when(db.getUserIdByEmail("user@example.com")).thenReturn(1L);
        when(db.getActivePositions()).thenReturn(List.of());

        mockMvc.perform(post("/api/portfolio/positions/99/remove-quantity")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"quantity\":2}"))
                .andExpect(status().isBadRequest());

        verify(engine, never()).removeQuantity(any(), anyInt());
    }

    @Test
    @WithMockUser(username = "user@example.com")
    @DisplayName("POST /api/portfolio/positions/{id}/record-remove-quantity records a manual sale and returns the updated position")
    void recordRemoveQuantity_validPosition_returns200() throws Exception {
        Position pos = buildPosition();

        when(db.getUserIdByEmail("user@example.com")).thenReturn(1L);
        when(db.getActivePositions()).thenReturn(List.of(pos));
        when(engine.recordRemoveQuantity(10L, 2, new BigDecimal("2450.00"))).thenReturn(10L);

        Position updated = buildPosition();
        updated.setQuantity(3);
        when(db.getPositionById(10L)).thenReturn(Optional.of(updated));

        mockMvc.perform(post("/api/portfolio/positions/10/record-remove-quantity")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"quantity\":2,\"avgPrice\":2450.00}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.quantity").value(3));

        verify(engine).recordRemoveQuantity(10L, 2, new BigDecimal("2450.00"));
    }

    @Test
    @DisplayName("POST /api/portfolio/positions/{id}/add-quantity requires authentication")
    void addQuantity_unauthenticated_returns403() throws Exception {
        mockMvc.perform(post("/api/portfolio/positions/10/add-quantity")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"quantity\":2}"))
                .andExpect(status().isForbidden());
    }

    @Test
    @WithMockUser(username = "user@example.com")
    @DisplayName("POST /api/portfolio/positions/{id}/confirm-fill activates the position")
    void confirmFill_validPosition_returns200() throws Exception {
        Position pending = buildPosition();
        pending.setId(10L);
        pending.setStatus(PositionStatus.PENDING_ENTRY);

        when(db.getUserIdByEmail("user@example.com")).thenReturn(1L);
        when(db.getPositionsByStatus(1L, PositionStatus.PENDING_ENTRY)).thenReturn(List.of(pending));

        Position activated = buildPosition();
        activated.setId(10L);
        activated.setStatus(PositionStatus.ACTIVE);
        activated.setQuantity(4);
        activated.setAvgEntryPrice(new BigDecimal("410.50"));
        when(db.getPositionById(10L)).thenReturn(Optional.of(activated));

        mockMvc.perform(post("/api/portfolio/positions/10/confirm-fill")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"quantity\":4,\"avgPrice\":410.50}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("ACTIVE"))
                .andExpect(jsonPath("$.quantity").value(4));

        verify(engine).confirmManualFill(10L, 4, new BigDecimal("410.50"));
    }

    @Test
    @WithMockUser(username = "user@example.com")
    @DisplayName("POST /api/portfolio/positions/{id}/confirm-fill returns 400 for non-existent or not-owned position")
    void confirmFill_positionNotFoundOrNotOwned_returns400() throws Exception {
        when(db.getUserIdByEmail("user@example.com")).thenReturn(1L);
        when(db.getPositionsByStatus(1L, PositionStatus.PENDING_ENTRY)).thenReturn(List.of());

        mockMvc.perform(post("/api/portfolio/positions/99/confirm-fill")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"quantity\":4,\"avgPrice\":410.50}"))
                .andExpect(status().isBadRequest());

        verify(engine, never()).confirmManualFill(any(), anyInt(), any());
    }

    @Test
    @WithMockUser(username = "user@example.com")
    @DisplayName("POST /api/portfolio/positions/{id}/confirm-fill rejects non-positive quantity")
    void confirmFill_invalidQuantity_returns400() throws Exception {
        mockMvc.perform(post("/api/portfolio/positions/10/confirm-fill")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"quantity\":0,\"avgPrice\":410.50}"))
                .andExpect(status().isBadRequest());

        verify(engine, never()).confirmManualFill(any(), anyInt(), any());
    }

    @Test
    @DisplayName("POST /api/portfolio/positions/{id}/confirm-fill requires authentication")
    void confirmFill_unauthenticated_returns403() throws Exception {
        mockMvc.perform(post("/api/portfolio/positions/10/confirm-fill")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"quantity\":4,\"avgPrice\":410.50}"))
                .andExpect(status().isForbidden());
    }

    // ── POST /api/portfolio/signals/{signalId}/manual-order ────────────────────

    @Test
    @WithMockUser(username = "user@example.com")
    @DisplayName("POST /api/portfolio/signals/{signalId}/manual-order records the trade and returns the position")
    void recordManualOrder_validRequest_returns200() throws Exception {
        when(db.getUserIdByEmail("user@example.com")).thenReturn(1L);
        when(db.getUserConfigByUserId(1L)).thenReturn(Optional.of(com.trading.users.UserConfig.builder().build()));
        when(engine.recordManualOrder(any(), eq(1L), eq(4), eq(new BigDecimal("2410.00")))).thenReturn(20L);

        Position activated = buildPosition();
        activated.setId(20L);
        activated.setQuantity(4);
        activated.setAvgEntryPrice(new BigDecimal("2410.00"));
        activated.setEntrySource(com.trading.signals.EntrySource.MANUAL);
        when(db.getPositionById(20L)).thenReturn(Optional.of(activated));

        mockMvc.perform(post("/api/portfolio/signals/1/manual-order")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"quantity\":4,\"avgPrice\":2410.00}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.entrySource").value("MANUAL"))
                .andExpect(jsonPath("$.quantity").value(4));

        verify(engine).recordManualOrder(any(), eq(1L), eq(4), eq(new BigDecimal("2410.00")));
    }

    @Test
    @WithMockUser(username = "user@example.com")
    @DisplayName("POST /api/portfolio/signals/{signalId}/manual-order rejects non-positive quantity")
    void recordManualOrder_invalidQuantity_returns400() throws Exception {
        mockMvc.perform(post("/api/portfolio/signals/1/manual-order")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"quantity\":0,\"avgPrice\":2410.00}"))
                .andExpect(status().isBadRequest());

        verify(engine, never()).recordManualOrder(any(), any(), anyInt(), any());
    }

    @Test
    @DisplayName("POST /api/portfolio/signals/{signalId}/manual-order requires authentication")
    void recordManualOrder_unauthenticated_returns403() throws Exception {
        mockMvc.perform(post("/api/portfolio/signals/1/manual-order")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"quantity\":4,\"avgPrice\":2410.00}"))
                .andExpect(status().isForbidden());
    }

    // ── POST /api/portfolio/manual-orders (freeform) ────────────────────────────

    @Test
    @WithMockUser(username = "user@example.com")
    @DisplayName("POST /api/portfolio/manual-orders creates the signal and records the trade")
    void recordManualOrderForNewSignal_validRequest_returns200() throws Exception {
        when(db.getUserIdByEmail("user@example.com")).thenReturn(1L);
        when(db.getUserConfigByUserId(1L)).thenReturn(Optional.of(com.trading.users.UserConfig.builder().build()));
        when(engine.recordManualOrderForNewSignal(any(), any(), eq(2), eq(new BigDecimal("3800.00"))))
                .thenReturn(21L);

        Position activated = buildPosition();
        activated.setId(21L);
        activated.setSymbol("TCS");
        activated.setQuantity(2);
        activated.setAvgEntryPrice(new BigDecimal("3800.00"));
        activated.setEntrySource(com.trading.signals.EntrySource.MANUAL);
        when(db.getPositionById(21L)).thenReturn(Optional.of(activated));

        String body = "{\"signal\":{\"symbol\":\"TCS\",\"entryPrice\":3800,\"stopLoss\":3700,"
                + "\"target\":4100,\"closingBasis\":\"DAILY\"},\"quantity\":2,\"avgPrice\":3800.00}";

        mockMvc.perform(post("/api/portfolio/manual-orders")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.symbol").value("TCS"))
                .andExpect(jsonPath("$.entrySource").value("MANUAL"));

        verify(engine).recordManualOrderForNewSignal(any(), any(), eq(2), eq(new BigDecimal("3800.00")));
    }

    @Test
    @DisplayName("POST /api/portfolio/manual-orders requires authentication")
    void recordManualOrderForNewSignal_unauthenticated_returns403() throws Exception {
        String body = "{\"signal\":{\"symbol\":\"TCS\",\"entryPrice\":3800,\"stopLoss\":3700,"
                + "\"target\":4100,\"closingBasis\":\"DAILY\"},\"quantity\":2,\"avgPrice\":3800.00}";

        mockMvc.perform(post("/api/portfolio/manual-orders")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isForbidden());
    }

    @Test
    @WithMockUser(username = "user@example.com")
    @DisplayName("GET /api/portfolio/orders returns orders for user")
    void getOrders_authenticated_returnsOrders() throws Exception {
        User user = User.builder().id(1L).email("user@example.com").name("Test").passwordHash("x").build();
        Order order = Order.builder()
                .id(1L).user(user).symbol("RELIANCE")
                .type(OrderType.ENTRY).orderKind(OrderKind.LIMIT)
                .quantity(5).status(OrderStatus.FILLED)
                .zerodhaOrderId("ZOrder123").build();

        when(db.getUserIdByEmail("user@example.com")).thenReturn(1L);
        when(orderRepository.findByUserIdOrderByPlacedAtDesc(eq(1L), any(Pageable.class)))
                .thenReturn(new PageImpl<>(List.of(order)));

        mockMvc.perform(get("/api/portfolio/orders"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].symbol").value("RELIANCE"))
                .andExpect(jsonPath("$[0].type").value("ENTRY"))
                .andExpect(jsonPath("$[0].zerodhaOrderId").value("ZOrder123"));
    }

    @Test
    @DisplayName("GET /api/portfolio/orders requires authentication")
    void getOrders_unauthenticated_returns403() throws Exception {
        mockMvc.perform(get("/api/portfolio/orders"))
                .andExpect(status().isForbidden());
    }

    // ── GET /api/portfolio/positions/live ───────────────────────────────────────

    @Test
    @WithMockUser(username = "user@example.com")
    @DisplayName("GET /api/portfolio/positions/live sources LTP from holdings, not the quote API")
    void getLivePositions_sourcesLtpFromHoldings() throws Exception {
        Position pos = buildPosition();
        pos.setAvgEntryPrice(new BigDecimal("152.18"));
        pos.setQuantity(29);

        com.trading.users.UserConfig config = com.trading.users.UserConfig.builder().build();

        when(db.getUserIdByEmail("user@example.com")).thenReturn(1L);
        when(db.getPositionsByStatus(1L, PositionStatus.ACTIVE)).thenReturn(List.of(pos));
        when(db.getUserConfigByUserId(1L)).thenReturn(Optional.of(config));

        com.trading.broker.BrokerAdapter broker = mock(com.trading.broker.BrokerAdapter.class);
        when(brokerAdapterFactory.forUser(config)).thenReturn(broker);
        when(broker.getHoldings()).thenReturn(List.of(
                new com.trading.broker.Holding("RELIANCE", 29, new BigDecimal("152.18"), new BigDecimal("155.00"))));
        when(broker.getDayPositions()).thenReturn(List.of());

        mockMvc.perform(get("/api/portfolio/positions/live"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].ltp").value(155.00))
                .andExpect(jsonPath("$[0].unrealisedPnl").value(81.78));

        verify(broker, never()).getQuotes(any());
    }

    @Test
    @WithMockUser(username = "user@example.com")
    @DisplayName("GET /api/portfolio/positions/live falls back to day positions for a same-day fill not yet in holdings")
    void getLivePositions_fallsBackToDayPositions() throws Exception {
        Position pos = buildPosition();
        pos.setAvgEntryPrice(new BigDecimal("527.35"));
        pos.setQuantity(4);

        com.trading.users.UserConfig config = com.trading.users.UserConfig.builder().build();

        when(db.getUserIdByEmail("user@example.com")).thenReturn(1L);
        when(db.getPositionsByStatus(1L, PositionStatus.ACTIVE)).thenReturn(List.of(pos));
        when(db.getUserConfigByUserId(1L)).thenReturn(Optional.of(config));

        com.trading.broker.BrokerAdapter broker = mock(com.trading.broker.BrokerAdapter.class);
        when(brokerAdapterFactory.forUser(config)).thenReturn(broker);
        when(broker.getHoldings()).thenReturn(List.of());
        when(broker.getDayPositions()).thenReturn(List.of(
                new com.trading.broker.Holding("RELIANCE", 4, new BigDecimal("527.35"), new BigDecimal("540.00"))));

        mockMvc.perform(get("/api/portfolio/positions/live"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].ltp").value(540.00));
    }

    @Test
    @WithMockUser(username = "user@example.com")
    @DisplayName("GET /api/portfolio/positions/live falls back to null LTP when broker call fails")
    void getLivePositions_brokerFails_returnsNullLtp() throws Exception {
        Position pos = buildPosition();
        com.trading.users.UserConfig config = com.trading.users.UserConfig.builder().build();

        when(db.getUserIdByEmail("user@example.com")).thenReturn(1L);
        when(db.getPositionsByStatus(1L, PositionStatus.ACTIVE)).thenReturn(List.of(pos));
        when(db.getUserConfigByUserId(1L)).thenReturn(Optional.of(config));

        com.trading.broker.BrokerAdapter broker = mock(com.trading.broker.BrokerAdapter.class);
        when(brokerAdapterFactory.forUser(config)).thenReturn(broker);
        when(broker.getHoldings()).thenThrow(new com.trading.broker.BrokerTokenException("no access token"));

        mockMvc.perform(get("/api/portfolio/positions/live"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].ltp").doesNotExist());
    }

    @Test
    @DisplayName("GET /api/portfolio/positions/live requires authentication")
    void getLivePositions_unauthenticated_returns403() throws Exception {
        mockMvc.perform(get("/api/portfolio/positions/live"))
                .andExpect(status().isForbidden());
    }

    private Position buildPosition() {
        User user = User.builder()
                .id(1L).email("user@example.com").name("Test").passwordHash("x").build();
        Position p = new Position();
        p.setId(10L);
        p.setUser(user);
        p.setSymbol("RELIANCE");
        p.setQuantity(5);
        p.setAvgEntryPrice(BigDecimal.valueOf(2400));
        p.setStatus(PositionStatus.ACTIVE);
        p.setOpenedAt(LocalDateTime.now());
        return p;
    }

    @Test
    @WithMockUser(username = "user@example.com")
    @DisplayName("POST /api/portfolio/signals/bulk/place-order places for the caller and returns per-signal results")
    void bulkPlaceOrder_returnsResults() throws Exception {
        com.trading.users.UserConfig config = com.trading.users.UserConfig.builder().build();
        when(db.getUserIdByEmail("user@example.com")).thenReturn(1L);
        when(db.getUserConfigByUserId(1L)).thenReturn(Optional.of(config));
        when(bulkOrderService.placeOrders(config, List.of(5L, 4L))).thenReturn(
                new com.trading.signals.dto.BulkSignalResult(List.of(
                        com.trading.signals.dto.BulkSignalResult.Item.ok(5L, "TCS"),
                        com.trading.signals.dto.BulkSignalResult.Item.failed(4L, "INFY", "No free position slots (max 1)"))));

        mockMvc.perform(post("/api/portfolio/signals/bulk/place-order")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"ids\":[5,4]}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.results[0].ok").value(true))
                .andExpect(jsonPath("$.results[1].error").value("No free position slots (max 1)"));
    }

    @Test
    @WithMockUser(username = "user@example.com")
    @DisplayName("POST /api/portfolio/signals/bulk/place-order rejects an empty selection")
    void bulkPlaceOrder_emptyIds_returns400() throws Exception {
        mockMvc.perform(post("/api/portfolio/signals/bulk/place-order")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"ids\":[]}"))
                .andExpect(status().isBadRequest());
        verifyNoInteractions(bulkOrderService);
    }
}
