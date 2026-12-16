package com.trading.instagram;

import com.trading.instagram.dto.AddToSignalsResult;
import com.trading.instagram.dto.DeleteTradesResult;
import com.trading.instagram.dto.ImportResult;
import com.trading.instagram.dto.InstagramQuote;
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
import java.util.List;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@WebMvcTest(InstagramController.class)
@Import(com.trading.config.SecurityConfig.class)
@TestPropertySource(properties = {
        "cors.allowed-origins=http://localhost:3000",
        "jwt.secret=test-secret-key-that-is-at-least-64-characters-long-for-hmac-sha"
})
class InstagramControllerTest {

    @Autowired MockMvc mockMvc;

    @MockBean InstagramTradeService service;
    @MockBean com.trading.auth.JwtUtil jwtUtil;

    @Test
    @DisplayName("GET /api/instagram/trades requires authentication")
    void list_unauthenticated() throws Exception {
        mockMvc.perform(get("/api/instagram/trades")).andExpect(status().is4xxClientError());
        verifyNoInteractions(service);
    }

    @Test
    @WithMockUser
    @DisplayName("GET /api/instagram/trades returns the list")
    void list_returns200() throws Exception {
        when(service.list()).thenReturn(List.of());
        mockMvc.perform(get("/api/instagram/trades"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data").isArray());
    }

    @Test
    @WithMockUser
    @DisplayName("GET /api/instagram/quotes returns symbol prices")
    void quotes_returns200() throws Exception {
        when(service.quotes()).thenReturn(List.of(new InstagramQuote("FORTIS", new BigDecimal("851.40"))));
        mockMvc.perform(get("/api/instagram/quotes"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0].symbol").value("FORTIS"))
                .andExpect(jsonPath("$.data[0].ltp").value(851.40));
    }

    @Test
    @WithMockUser(roles = "ADMIN")
    @DisplayName("POST /api/instagram/import reads the snake_case export file")
    void import_readsSnakeCase() throws Exception {
        when(service.importExport(any())).thenReturn(new ImportResult(1, 0, 0, 0));
        String body = """
                {"format":"breakout-desk-trades","version":1,"exported_at":"2026-12-04T10:00:00",
                 "trades":[{"symbol":"FORTIS","entry_level":839,"stop_loss":801,"targets":[978],
                            "post_shortcode":"ABC","image_index":0,"image_file":"ignored.webp"}]}
                """;

        mockMvc.perform(post("/api/instagram/import").with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.added").value(1));
    }

    @Test
    @WithMockUser(roles = "ADMIN")
    @DisplayName("POST /api/instagram/import without trades is a 400")
    void import_missingTrades_400() throws Exception {
        mockMvc.perform(post("/api/instagram/import").with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"format\":\"breakout-desk-trades\"}"))
                .andExpect(status().isBadRequest());
        verifyNoInteractions(service);
    }

    @Test
    @WithMockUser(roles = "ADMIN")
    @DisplayName("POST /api/instagram/trades/add-to-signals returns per-row results")
    void addToSignals_returnsResults() throws Exception {
        when(service.addToSignals(List.of(1L, 2L))).thenReturn(new AddToSignalsResult(List.of(
                AddToSignalsResult.Item.ok(1L, "FORTIS", 10L),
                AddToSignalsResult.Item.failed(2L, "XYZ", "no target on the chart"))));

        mockMvc.perform(post("/api/instagram/trades/add-to-signals").with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"ids\":[1,2]}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.results[0].added").value(true))
                .andExpect(jsonPath("$.data.results[0].signalId").value(10))
                .andExpect(jsonPath("$.data.results[1].error").value("no target on the chart"));
    }

    @Test
    @WithMockUser(roles = "ADMIN")
    @DisplayName("POST /api/instagram/trades/add-to-signals with no ids is a 400")
    void addToSignals_empty_400() throws Exception {
        mockMvc.perform(post("/api/instagram/trades/add-to-signals").with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"ids\":[]}"))
                .andExpect(status().isBadRequest());
        verifyNoInteractions(service);
    }

    @Test
    @WithMockUser(roles = "ADMIN")
    @DisplayName("POST /api/instagram/trades/delete returns per-row results")
    void deleteTrades_returnsResults() throws Exception {
        when(service.deleteTrades(List.of(1L, 2L))).thenReturn(new DeleteTradesResult(List.of(
                DeleteTradesResult.Item.ok(1L, "FORTIS"),
                DeleteTradesResult.Item.failed(2L, "XYZ", "has a position"))));

        mockMvc.perform(post("/api/instagram/trades/delete").with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"ids\":[1,2]}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.results[0].deleted").value(true))
                .andExpect(jsonPath("$.data.results[1].error").value("has a position"));
    }

    @Test
    @WithMockUser(roles = "ADMIN")
    @DisplayName("POST /api/instagram/trades/delete with no ids is a 400")
    void deleteTrades_empty_400() throws Exception {
        mockMvc.perform(post("/api/instagram/trades/delete").with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"ids\":[]}"))
                .andExpect(status().isBadRequest());
        verifyNoInteractions(service);
    }

    @Test
    @WithMockUser(roles = "USER")
    @DisplayName("regular users can't delete Instagram setups (403)")
    void regularUser_cannotDelete() throws Exception {
        mockMvc.perform(post("/api/instagram/trades/delete").with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"ids\":[1]}"))
                .andExpect(status().isForbidden());
        verifyNoInteractions(service);
    }

    @Test
    @WithMockUser(roles = "USER")
    @DisplayName("regular users can't import Instagram setups or add them to signals (403)")
    void regularUser_cannotImportOrAdd() throws Exception {
        mockMvc.perform(post("/api/instagram/import").contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isForbidden());
        mockMvc.perform(post("/api/instagram/trades/add-to-signals").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"ids\":[1]}"))
                .andExpect(status().isForbidden());
    }
}
