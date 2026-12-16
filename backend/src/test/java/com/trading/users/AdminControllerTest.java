package com.trading.users;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.trading.auth.JwtUtil;
import com.trading.auth.reset.PasswordResetService;
import com.trading.portfolio.PortfolioEngine;
import com.trading.signals.InstrumentCacheService;
import com.trading.signals.SignalSyncLog;
import com.trading.signals.SignalSyncLogRepository;
import com.trading.users.dto.UserResponse;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.Import;
import org.springframework.data.domain.Pageable;
import org.springframework.http.MediaType;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;

import java.time.LocalDateTime;
import java.util.List;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@WebMvcTest(AdminController.class)
@Import(com.trading.config.SecurityConfig.class)
@TestPropertySource(properties = {
        "cors.allowed-origins=http://localhost:3000",
        "jwt.secret=test-secret-key-that-is-at-least-64-characters-long-for-hmac-sha"
})
class AdminControllerTest {

    @Autowired MockMvc mockMvc;
    @Autowired ObjectMapper objectMapper;

    @MockBean UserService userService;
    @MockBean UserConfigRepository userConfigRepository;
    @MockBean SignalSyncLogRepository syncLogRepository;
    @MockBean InstrumentCacheService instrumentCacheService;
    @MockBean PortfolioEngine portfolioEngine;
    @MockBean JwtUtil jwtUtil;
    @MockBean PasswordResetService passwordResetService;
    @MockBean com.trading.portfolio.HoldingsReconciler holdingsReconciler;

    // ── GET /admin/health ─────────────────────────────────────────────────────

    @Test
    @WithMockUser(username = "admin@test.com", roles = "ADMIN")
    @DisplayName("GET /admin/health returns health snapshot")
    void health_returnsSnapshot() throws Exception {
        SignalSyncLog log = new SignalSyncLog();
        log.setSyncedAt(LocalDateTime.of(2026, 8, 22, 9, 0));
        log.setSignalsAdded(5);
        log.setSignalsModified(2);

        when(syncLogRepository.findAllByOrderBySyncedAtDesc(any(Pageable.class))).thenReturn(List.of(log));
        when(instrumentCacheService.getCacheSize()).thenReturn(2000);
        when(userConfigRepository.findAll()).thenReturn(List.of());

        mockMvc.perform(get("/api/admin/health"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.instrumentCacheSize").value(2000))
                .andExpect(jsonPath("$.data.instrumentCacheLoaded").value(true))
                .andExpect(jsonPath("$.data.lastSyncAdded").value(5))
                .andExpect(jsonPath("$.data.lastSyncModified").value(2));
    }

    @Test
    @WithMockUser(username = "admin@test.com", roles = "ADMIN")
    @DisplayName("GET /admin/health returns safe defaults when no sync log exists")
    void health_noSyncLog_returnsDefaults() throws Exception {
        when(syncLogRepository.findAllByOrderBySyncedAtDesc(any(Pageable.class))).thenReturn(List.of());
        when(instrumentCacheService.getCacheSize()).thenReturn(0);
        when(userConfigRepository.findAll()).thenReturn(List.of());

        mockMvc.perform(get("/api/admin/health"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.instrumentCacheLoaded").value(false))
                .andExpect(jsonPath("$.data.lastSyncAt").isEmpty())
                .andExpect(jsonPath("$.data.lastSyncAdded").value(0));
    }

    @Test
    @DisplayName("GET /admin/health requires authentication")
    void health_unauthenticated_returns403() throws Exception {
        mockMvc.perform(get("/api/admin/health"))
                .andExpect(status().isForbidden());
    }

    // ── POST /admin/portfolio/reconcile-holdings ──────────────────────────────

    @Test
    @WithMockUser(username = "admin@test.com", roles = "ADMIN")
    @DisplayName("POST /admin/portfolio/reconcile-holdings runs the reconciler")
    void reconcileHoldings_runsReconciler() throws Exception {
        mockMvc.perform(post("/api/admin/portfolio/reconcile-holdings").with(csrf()))
                .andExpect(status().isOk());
        verify(holdingsReconciler).reconcileAll(false);
    }

    // ── GET /admin/users ──────────────────────────────────────────────────────

    @Test
    @WithMockUser(username = "admin@test.com", roles = "ADMIN")
    @DisplayName("GET /admin/users returns user list")
    void listUsers_returnsUsers() throws Exception {
        when(userService.getAllUsers()).thenReturn(List.of(
                new UserResponse(1L, "Alice", "alice@test.com", "USER", true,
                        java.time.LocalDateTime.of(2026, 1, 1, 9, 0),
                        java.time.Instant.parse("2026-12-08T03:30:00Z"))));

        mockMvc.perform(get("/api/admin/users"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0].email").value("alice@test.com"))
                .andExpect(jsonPath("$.data[0].createdAt").value("2026-01-01T09:00:00"))
                .andExpect(jsonPath("$.data[0].lastLoginAt").value("2026-12-08T03:30:00Z"));
    }

    @Test
    @DisplayName("GET /admin/users requires authentication")
    void listUsers_unauthenticated_returns403() throws Exception {
        mockMvc.perform(get("/api/admin/users"))
                .andExpect(status().isForbidden());
    }

    // ── PATCH /admin/users/{id}/status ────────────────────────────────────────

    @Test
    @WithMockUser(username = "admin@test.com", roles = "ADMIN")
    @DisplayName("PATCH /admin/users/{id}/status toggles user active status")
    void setStatus_validRequest_returns200() throws Exception {
        doNothing().when(userService).setUserActive(1L, false);

        mockMvc.perform(patch("/api/admin/users/1/status").param("active", "false"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true));

        verify(userService).setUserActive(1L, false);
    }

    // ── PUT /admin/users/{id}/password ────────────────────────────────────────

    @Test
    @WithMockUser(username = "admin@test.com", roles = "ADMIN")
    @DisplayName("PUT /admin/users/{id}/password resets the user's password")
    void resetPassword_validRequest_returns200() throws Exception {
        mockMvc.perform(put("/api/admin/users/2/password").with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"newPassword\":\"Temp-pass-123\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true));

        verify(passwordResetService).resetByAdmin(2L, "admin@test.com", "Temp-pass-123");
    }

    @Test
    @WithMockUser(username = "admin@test.com", roles = "ADMIN")
    @DisplayName("PUT /admin/users/{id}/password rejects a password shorter than 8 characters")
    void resetPassword_shortPassword_returns400() throws Exception {
        mockMvc.perform(put("/api/admin/users/2/password").with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"newPassword\":\"short\"}"))
                .andExpect(status().isBadRequest());

        verifyNoInteractions(passwordResetService);
    }

    @Test
    @WithMockUser(username = "user@test.com", roles = "USER")
    @DisplayName("PUT /admin/users/{id}/password is forbidden for non-admins")
    void resetPassword_nonAdmin_returns403() throws Exception {
        mockMvc.perform(put("/api/admin/users/2/password").with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"newPassword\":\"Temp-pass-123\"}"))
                .andExpect(status().isForbidden());

        verifyNoInteractions(passwordResetService);
    }
}
