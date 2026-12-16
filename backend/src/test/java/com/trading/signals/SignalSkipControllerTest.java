package com.trading.signals;

import com.trading.portfolio.PortfolioDbService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.web.servlet.MockMvc;

import java.util.Set;

import static org.mockito.Mockito.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@WebMvcTest(SignalSkipController.class)
class SignalSkipControllerTest {

    @Autowired MockMvc mockMvc;
    @MockBean SignalSkipService skipService;
    @MockBean PortfolioDbService portfolioDbService;
    @MockBean com.trading.auth.JwtUtil jwtUtil;

    @Test
    @WithMockUser(username = "alice@test.com")
    @DisplayName("GET /api/signals/skips returns the signed-in user's skipped ids")
    void skips_returnsIds() throws Exception {
        when(portfolioDbService.getUserIdByEmail("alice@test.com")).thenReturn(7L);
        when(skipService.skippedSignalIds(7L)).thenReturn(Set.of(45L));

        mockMvc.perform(get("/api/signals/skips"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0]").value(45));
    }

    @Test
    @WithMockUser(username = "alice@test.com")
    @DisplayName("POST and DELETE /api/signals/{id}/skip act for the signed-in user only")
    void skipAndUnskip_useSignedInUser() throws Exception {
        when(portfolioDbService.getUserIdByEmail("alice@test.com")).thenReturn(7L);

        mockMvc.perform(post("/api/signals/45/skip").with(csrf())).andExpect(status().isOk());
        mockMvc.perform(delete("/api/signals/45/skip").with(csrf())).andExpect(status().isOk());

        verify(skipService).skip(7L, 45L);
        verify(skipService).unskip(7L, 45L);
    }

    @Test
    @DisplayName("skip endpoints require authentication")
    void skip_unauthenticated() throws Exception {
        mockMvc.perform(post("/api/signals/45/skip").with(csrf())).andExpect(status().is4xxClientError());
    }
}
