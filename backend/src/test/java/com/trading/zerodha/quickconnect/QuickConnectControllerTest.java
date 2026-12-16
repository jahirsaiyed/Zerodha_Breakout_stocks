package com.trading.zerodha.quickconnect;

import com.trading.broker.ZerodhaProperties;
import com.trading.zerodha.ZerodhaAuthService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;

import java.util.Optional;

import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/** No @WithMockUser anywhere: these endpoints must work without an app login. */
@WebMvcTest(QuickConnectController.class)
@Import(com.trading.config.SecurityConfig.class)
@TestPropertySource(properties = "cors.allowed-origins=http://localhost:5173")
class QuickConnectControllerTest {

    @Autowired MockMvc mockMvc;
    @MockBean ZerodhaQuickConnectService quickConnect;
    @MockBean ZerodhaProperties zerodhaProperties;
    @MockBean com.trading.auth.JwtUtil jwtUtil;

    @Test
    @DisplayName("POST /totp with a valid link returns the code, unauthenticated")
    void totp_ok() throws Exception {
        when(quickConnect.currentTotp("tok")).thenReturn(Optional.of("123456"));

        mockMvc.perform(post("/api/zerodha/quick-connect/totp")
                        .contentType(MediaType.APPLICATION_JSON).content("{\"token\":\"tok\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.code").value("123456"));
    }

    @Test
    @DisplayName("POST /totp with a bad link returns a generic 400")
    void totp_bad() throws Exception {
        when(quickConnect.currentTotp("bad")).thenThrow(new InvalidQuickConnectLinkException());

        mockMvc.perform(post("/api/zerodha/quick-connect/totp")
                        .contentType(MediaType.APPLICATION_JSON).content("{\"token\":\"bad\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value(InvalidQuickConnectLinkException.MESSAGE));
    }

    @Test
    @DisplayName("POST /start sets the OAuth nonce cookie and redirects to Kite")
    void start_ok() throws Exception {
        when(quickConnect.start("tok")).thenReturn(new ZerodhaAuthService.OAuthInitResult("n1", "https://kite.zerodha.com/connect/login?x=1"));

        mockMvc.perform(post("/api/zerodha/quick-connect/start")
                        .contentType(MediaType.APPLICATION_FORM_URLENCODED).param("token", "tok"))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("https://kite.zerodha.com/connect/login?x=1"))
                .andExpect(header().string("Referrer-Policy", "no-referrer"))
                .andExpect(cookie().value("zerodha_oauth_nonce", "n1"))
                .andExpect(cookie().httpOnly("zerodha_oauth_nonce", true))
                .andExpect(cookie().path("zerodha_oauth_nonce", "/api/zerodha"))
                .andExpect(cookie().value("zerodha_oauth_quick", "1"));
    }

    @Test
    @DisplayName("POST /start with a bad link goes back to the page's expired state, no cookie")
    void start_bad() throws Exception {
        when(zerodhaProperties.getFrontendUrl()).thenReturn("https://app.example.com");
        when(quickConnect.start("bad")).thenThrow(new InvalidQuickConnectLinkException());

        mockMvc.perform(post("/api/zerodha/quick-connect/start")
                        .contentType(MediaType.APPLICATION_FORM_URLENCODED).param("token", "bad"))
                .andExpect(redirectedUrl("https://app.example.com/zerodha/quick-connect?error=expired"))
                .andExpect(cookie().doesNotExist("zerodha_oauth_nonce"));
    }
}
