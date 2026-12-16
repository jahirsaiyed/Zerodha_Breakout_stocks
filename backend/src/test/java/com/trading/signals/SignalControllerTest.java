package com.trading.signals;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.trading.market.GoogleFinancePriceService;
import com.trading.portfolio.SignalScoringService;
import com.trading.signals.dto.BulkSignalResult;
import com.trading.signals.dto.CreateSignalRequest;
import com.trading.signals.dto.SignalResponse;
import com.trading.signals.dto.SyncLogResponse;
import com.trading.signals.dto.UpdateSignalRequest;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@WebMvcTest(SignalController.class)
@Import(com.trading.config.SecurityConfig.class)
@TestPropertySource(properties = {
        "cors.allowed-origins=http://localhost:3000",
        "jwt.secret=test-secret-key-that-is-at-least-64-characters-long-for-hmac-sha"
})
class SignalControllerTest {

    @Autowired MockMvc mockMvc;
    @Autowired ObjectMapper objectMapper;

    @MockBean SignalService signalService;
    @MockBean SheetSyncService sheetSyncService;
    @MockBean GoogleFinancePriceService googleFinancePriceService;
    @MockBean SignalScoringService scoringService;
    @MockBean SignalBulkService bulkService;
    @MockBean com.trading.portfolio.PortfolioDbService portfolioDbService;
    @MockBean com.trading.auth.JwtUtil jwtUtil;

    private static final SignalResponse SAMPLE = new SignalResponse(
            1L, "RELIANCE",
            new BigDecimal("100"), new BigDecimal("90"), new BigDecimal("120"),
            new BigDecimal("2.0000"),
            SignalSource.MANUAL, null, SignalStatus.ACTIVE, StopLossBasis.DAILY, null,
            LocalDateTime.now(), LocalDateTime.now(), false);

    @Test
    @WithMockUser
    @DisplayName("GET /api/signals returns 200 with list")
    void list_returns200() throws Exception {
        when(signalService.list(isNull(), any())).thenReturn(List.of(SAMPLE));

        mockMvc.perform(get("/api/signals"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data[0].symbol").value("RELIANCE"));
    }

    @Test
    @WithMockUser
    @DisplayName("GET /api/signals?status=ACTIVE filters by status")
    void list_withStatus_returns200() throws Exception {
        when(signalService.list(eq(SignalStatus.ACTIVE), any())).thenReturn(List.of(SAMPLE));

        mockMvc.perform(get("/api/signals").param("status", "ACTIVE"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0].status").value("ACTIVE"));
    }

    @Test
    @WithMockUser(roles = "ADMIN")
    @DisplayName("POST /api/signals valid request returns 201")
    void create_valid_returns201() throws Exception {
        CreateSignalRequest req = new CreateSignalRequest(
                "RELIANCE", new BigDecimal("100"), new BigDecimal("90"), new BigDecimal("120"), StopLossBasis.DAILY, null);
        when(signalService.create(any())).thenReturn(SAMPLE);

        mockMvc.perform(post("/api/signals")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(req)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.id").value(1));
    }

    @Test
    @WithMockUser(roles = "ADMIN")
    @DisplayName("POST /api/signals missing symbol returns 400")
    void create_missingSymbol_returns400() throws Exception {
        String body = "{\"entryPrice\":100,\"stopLoss\":90,\"target\":120}";

        mockMvc.perform(post("/api/signals")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.success").value(false));
    }

    @Test
    @WithMockUser(roles = "ADMIN")
    @DisplayName("POST /api/signals business rule violation returns 400")
    void create_invalidPrices_returns400() throws Exception {
        CreateSignalRequest req = new CreateSignalRequest(
                "X", new BigDecimal("90"), new BigDecimal("100"), new BigDecimal("120"), StopLossBasis.DAILY, null);
        when(signalService.create(any())).thenThrow(
                new IllegalArgumentException("entry_price must be greater than stop_loss"));

        mockMvc.perform(post("/api/signals")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(req)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.success").value(false))
                .andExpect(jsonPath("$.error").value("entry_price must be greater than stop_loss"));
    }

    @Test
    @WithMockUser(roles = "ADMIN")
    @DisplayName("PUT /api/signals/{id} returns 200 with updated signal")
    void update_returns200() throws Exception {
        UpdateSignalRequest req = new UpdateSignalRequest(
                new BigDecimal("105"), new BigDecimal("92"), new BigDecimal("130"), null, null);
        when(signalService.update(eq(1L), any())).thenReturn(SAMPLE);

        mockMvc.perform(put("/api/signals/1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(req)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true));
    }

    @Test
    @WithMockUser(roles = "ADMIN")
    @DisplayName("DELETE /api/signals/{id} returns 200 with cancelled signal")
    void cancel_returns200() throws Exception {
        SignalResponse cancelled = new SignalResponse(
                1L, "RELIANCE", new BigDecimal("100"), new BigDecimal("90"), new BigDecimal("120"),
                new BigDecimal("2.0000"), SignalSource.MANUAL, null, SignalStatus.CANCELLED,
                StopLossBasis.DAILY, null, LocalDateTime.now(), LocalDateTime.now(), false);
        when(signalService.cancel(1L)).thenReturn(cancelled);

        mockMvc.perform(delete("/api/signals/1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("CANCELLED"));
    }

    @Test
    @WithMockUser
    @DisplayName("GET /api/signals/sync-log returns 200 with list")
    void syncLog_returns200() throws Exception {
        SyncLogResponse entry = new SyncLogResponse(
                1L, LocalDateTime.now(), SignalSource.MANUAL, 2, 0, 0, null);
        when(signalService.getSyncLog()).thenReturn(List.of(entry));

        mockMvc.perform(get("/api/signals/sync-log"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0].signalsAdded").value(2));
    }

    @Test
    @WithMockUser(roles = "ADMIN")
    @DisplayName("POST /api/signals/sync returns 200 with sync result")
    void syncNow_returns200() throws Exception {
        when(sheetSyncService.sync()).thenReturn(new SyncResult(1, 0, 0, 0));

        mockMvc.perform(post("/api/signals/sync"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.added").value(1));
    }

    @Test
    @WithMockUser
    @DisplayName("GET /api/signals/quotes returns empty list when no active signals")
    void quotes_noActiveSignals_returnsEmpty() throws Exception {
        when(signalService.findActiveSignals(any())).thenReturn(List.of());

        mockMvc.perform(get("/api/signals/quotes"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data").isEmpty());
    }

    @Test
    @WithMockUser
    @DisplayName("GET /api/signals/quotes returns null ltp when Google Finance unavailable")
    void quotes_googleFinanceUnavailable_returnsNullLtp() throws Exception {
        Signal sig = Signal.builder()
                .symbol("RELIANCE").entryPrice(new BigDecimal("100"))
                .stopLoss(new BigDecimal("90")).target(new BigDecimal("120"))
                .riskRewardRatio(new BigDecimal("2.0000"))
                .source(SignalSource.MANUAL).status(SignalStatus.ACTIVE).build();
        when(signalService.findActiveSignals(any())).thenReturn(List.of(sig));
        when(googleFinancePriceService.getPricesFast(any())).thenReturn(Map.of());
        when(scoringService.rankWithPrices(any(), any())).thenReturn(List.of());

        mockMvc.perform(get("/api/signals/quotes"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data[0].ltp").doesNotExist());
    }

    @Test
    @WithMockUser
    @DisplayName("GET /api/signals/quotes returns ltp and diff when prices are available")
    void quotes_withPrices_returnsLtpAndDiff() throws Exception {
        Signal sig = Signal.builder()
                .symbol("RELIANCE").entryPrice(new BigDecimal("100"))
                .stopLoss(new BigDecimal("90")).target(new BigDecimal("120"))
                .riskRewardRatio(new BigDecimal("2.0000"))
                .source(SignalSource.MANUAL).status(SignalStatus.ACTIVE).build();
        when(signalService.findActiveSignals(any())).thenReturn(List.of(sig));
        when(googleFinancePriceService.getPricesFast(any())).thenReturn(Map.of("RELIANCE", new BigDecimal("103")));
        when(scoringService.rankWithPrices(any(), any())).thenReturn(List.of());

        mockMvc.perform(get("/api/signals/quotes"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0].ltp").value(103))
                .andExpect(jsonPath("$.data[0].diffFromEntryPct").value(3.00));
    }

    @Test
    @DisplayName("GET /api/signals unauthenticated returns 401 or 403")
    void list_unauthenticated_returns401or403() throws Exception {
        mockMvc.perform(get("/api/signals"))
                .andExpect(status().is4xxClientError());
    }

    @Test
    @WithMockUser(roles = "ADMIN")
    @DisplayName("POST /api/signals/bulk/cancel returns the per-signal results")
    void bulkCancel_returnsResults() throws Exception {
        when(bulkService.cancel(List.of(1L, 2L))).thenReturn(new BulkSignalResult(List.of(
                BulkSignalResult.Item.ok(1L, "TCS"),
                BulkSignalResult.Item.failed(2L, "INFY", "has an open position"))));

        mockMvc.perform(post("/api/signals/bulk/cancel")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"ids\":[1,2]}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.results[0].ok").value(true))
                .andExpect(jsonPath("$.data.results[1].symbol").value("INFY"))
                .andExpect(jsonPath("$.data.results[1].error").value("has an open position"));
    }

    @Test
    @WithMockUser(roles = "ADMIN")
    @DisplayName("POST /api/signals/bulk/cancel rejects an empty selection")
    void bulkCancel_emptyIds_returns400() throws Exception {
        mockMvc.perform(post("/api/signals/bulk/cancel")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"ids\":[]}"))
                .andExpect(status().isBadRequest());
    }

    @Test
    @WithMockUser(roles = "ADMIN")
    @DisplayName("POST /api/signals/bulk/cancel rejects more than 100 signals")
    void bulkCancel_tooMany_returns400() throws Exception {
        String ids = java.util.stream.LongStream.rangeClosed(1, 101)
                .mapToObj(Long::toString).collect(java.util.stream.Collectors.joining(","));
        mockMvc.perform(post("/api/signals/bulk/cancel")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"ids\":[" + ids + "]}"))
                .andExpect(status().isBadRequest());
    }

    @Test
    @WithMockUser(roles = "ADMIN")
    @DisplayName("POST /api/signals/bulk/closing-basis passes the basis through")
    void bulkClosingBasis_returnsResults() throws Exception {
        when(bulkService.setClosingBasis(List.of(1L), StopLossBasis.HOURLY))
                .thenReturn(new BulkSignalResult(List.of(BulkSignalResult.Item.ok(1L, "TCS"))));

        mockMvc.perform(post("/api/signals/bulk/closing-basis")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"ids\":[1],\"closingBasis\":\"HOURLY\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.results[0].ok").value(true));
    }

    @Test
    @WithMockUser(roles = "ADMIN")
    @DisplayName("POST /api/signals/bulk/closing-basis requires a basis")
    void bulkClosingBasis_missingBasis_returns400() throws Exception {
        mockMvc.perform(post("/api/signals/bulk/closing-basis")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"ids\":[1]}"))
                .andExpect(status().isBadRequest());
    }

    // ── admin-only changes (signals are shared and auto-traded) ──────────────

    @Test
    @WithMockUser(roles = "USER")
    @DisplayName("regular users can't create, edit, cancel, bulk-change or sync signals (403)")
    void regularUser_cannotChangeSignals() throws Exception {
        CreateSignalRequest req = new CreateSignalRequest(
                "RELIANCE", new BigDecimal("100"), new BigDecimal("90"), new BigDecimal("120"), StopLossBasis.DAILY, null);
        String body = objectMapper.writeValueAsString(req);
        mockMvc.perform(post("/api/signals").contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isForbidden());
        mockMvc.perform(put("/api/signals/1").contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isForbidden());
        mockMvc.perform(delete("/api/signals/1")).andExpect(status().isForbidden());
        mockMvc.perform(post("/api/signals/bulk/cancel").contentType(MediaType.APPLICATION_JSON).content("{\"ids\":[1]}"))
                .andExpect(status().isForbidden());
        mockMvc.perform(post("/api/signals/sync")).andExpect(status().isForbidden());
        org.mockito.Mockito.verifyNoInteractions(signalService, bulkService, sheetSyncService);
    }

    @Test
    @WithMockUser(roles = "USER")
    @DisplayName("regular users can still list signals")
    void regularUser_canList() throws Exception {
        when(signalService.list(any(), any())).thenReturn(java.util.List.of());
        mockMvc.perform(get("/api/signals")).andExpect(status().isOk());
    }
}
