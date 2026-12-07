package com.trading.notifications;

import com.trading.auth.JwtUtil;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;

import java.nio.charset.StandardCharsets;
import java.util.Base64;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(MailjetWebhookController.class)
@Import(com.trading.config.SecurityConfig.class)
@TestPropertySource(properties = {
        "cors.allowed-origins=http://localhost:3000",
        "jwt.secret=test-secret-key-that-is-at-least-64-characters-long-for-hmac-sha",
        "mailjet.webhook-username=hook",
        "mailjet.webhook-password=s3cret"
})
class MailjetWebhookControllerTest {

    @Autowired MockMvc mockMvc;
    @MockBean JwtUtil jwtUtil; // JwtFilter depends on this

    private static String basic(String user, String pass) {
        return "Basic " + Base64.getEncoder().encodeToString((user + ":" + pass).getBytes(StandardCharsets.UTF_8));
    }

    private static final String BOUNCE = """
            {"event":"bounce","time":1733300000,"MessageID":456,"email":"to@example.com",
             "CustomID":"password-reset","error_related_to":"recipient","error":"user unknown","hard_bounce":true}
            """;

    @Test
    void acceptsSingleEventWithCorrectCredentials() throws Exception {
        mockMvc.perform(post("/api/webhooks/mailjet").header("Authorization", basic("hook", "s3cret"))
                        .contentType(MediaType.APPLICATION_JSON).content(BOUNCE))
                .andExpect(status().isOk());
    }

    @Test
    void acceptsGroupedEvents() throws Exception {
        mockMvc.perform(post("/api/webhooks/mailjet").header("Authorization", basic("hook", "s3cret"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("[" + BOUNCE + ",{\"event\":\"sent\",\"MessageID\":457}]"))
                .andExpect(status().isOk());
    }

    @Test
    void rejectsWrongOrMissingCredentials() throws Exception {
        mockMvc.perform(post("/api/webhooks/mailjet").header("Authorization", basic("hook", "wrong"))
                        .contentType(MediaType.APPLICATION_JSON).content(BOUNCE))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(post("/api/webhooks/mailjet")
                        .contentType(MediaType.APPLICATION_JSON).content(BOUNCE))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void refusesEverythingWhenNoCredentialsConfigured() throws Exception {
        MailjetWebhookController unconfigured = new MailjetWebhookController("", "");
        org.assertj.core.api.Assertions.assertThat(
                unconfigured.receive(basic("", ""), null).getStatusCode().value()).isEqualTo(401);
    }
}
