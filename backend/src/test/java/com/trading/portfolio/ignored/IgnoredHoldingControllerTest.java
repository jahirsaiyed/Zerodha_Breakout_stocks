package com.trading.portfolio.ignored;

import com.trading.portfolio.PortfolioDbService;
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

import java.util.List;

import static org.mockito.Mockito.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@WebMvcTest(IgnoredHoldingController.class)
@Import(com.trading.config.SecurityConfig.class)
@TestPropertySource(properties = "cors.allowed-origins=http://localhost:5173")
class IgnoredHoldingControllerTest {

    @Autowired MockMvc mockMvc;
    @MockBean IgnoredHoldingService service;
    @MockBean PortfolioDbService portfolioDbService;
    @MockBean com.trading.auth.JwtUtil jwtUtil;

    @Test
    @WithMockUser(username = "u@test")
    @DisplayName("list, add and remove act on the signed-in user's own list")
    void crud() throws Exception {
        when(portfolioDbService.getUserIdByEmail("u@test")).thenReturn(7L);
        when(service.list(7L)).thenReturn(List.of("ITC"));

        mockMvc.perform(get("/api/users/me/ignored-holdings"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data[0]").value("ITC"));
        mockMvc.perform(post("/api/users/me/ignored-holdings").with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"symbol\":\"itc\"}"))
                .andExpect(status().isOk());
        mockMvc.perform(delete("/api/users/me/ignored-holdings/ITC").with(csrf()))
                .andExpect(status().isOk());

        verify(service).ignore(7L, "itc");
        verify(service).unignore(7L, "ITC");
    }

    @Test
    @WithMockUser(username = "u@test")
    @DisplayName("a bad symbol is a 400 with the reason")
    void badSymbol_400() throws Exception {
        when(portfolioDbService.getUserIdByEmail("u@test")).thenReturn(7L);
        when(service.ignore(7L, "IN FY")).thenThrow(new IllegalArgumentException("Not a valid stock symbol"));

        mockMvc.perform(post("/api/users/me/ignored-holdings").with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"symbol\":\"IN FY\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("Not a valid stock symbol"));
    }

    @Test
    @DisplayName("requires sign-in")
    void unauthenticated() throws Exception {
        mockMvc.perform(get("/api/users/me/ignored-holdings")).andExpect(status().is4xxClientError());
        verifyNoInteractions(service);
    }
}
