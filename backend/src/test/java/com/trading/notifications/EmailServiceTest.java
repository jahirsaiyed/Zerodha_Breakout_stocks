package com.trading.notifications;

import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

import java.nio.charset.StandardCharsets;
import java.util.Base64;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.*;
import static org.springframework.test.web.client.response.MockRestResponseCreators.*;

class EmailServiceTest {

    private static final String BASE = "https://api.mailjet.test";

    private record Setup(EmailService service, MockRestServiceServer server) {}

    private static Setup setup(String apiKey, String secret, String from) {
        RestClient.Builder builder = RestClient.builder().baseUrl(BASE);
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        return new Setup(new EmailService(builder.build(), apiKey, secret, from, "Breakout"), server);
    }

    @Test
    void notConfigured_sendsNothing() {
        Setup noKey = setup("", "secret", "no-reply@example.com");
        Setup noFrom = setup("key", "secret", "");

        assertThat(noKey.service().send("a@example.com", "s", "b", "x")).isFalse();
        assertThat(noFrom.service().send("a@example.com", "s", "b", "x")).isFalse();
        noKey.server().verify();
        noFrom.server().verify();
    }

    @Test
    void configured_postsToSendApiWithBasicAuth() {
        Setup s = setup("key", "secret", "no-reply@example.com");
        String basic = "Basic " + Base64.getEncoder().encodeToString("key:secret".getBytes(StandardCharsets.UTF_8));
        s.server().expect(requestTo(BASE + "/v3.1/send"))
                .andExpect(method(HttpMethod.POST))
                .andExpect(header("Authorization", basic))
                .andExpect(jsonPath("$.Messages[0].From.Email").value("no-reply@example.com"))
                .andExpect(jsonPath("$.Messages[0].From.Name").value("Breakout"))
                .andExpect(jsonPath("$.Messages[0].To[0].Email").value("to@example.com"))
                .andExpect(jsonPath("$.Messages[0].Subject").value("Subject"))
                .andExpect(jsonPath("$.Messages[0].TextPart").value("Body"))
                .andExpect(jsonPath("$.Messages[0].CustomID").value("password-reset"))
                .andRespond(withSuccess("""
                        {"Messages":[{"Status":"success","To":[{"Email":"to@example.com","MessageID":456}]}]}
                        """, MediaType.APPLICATION_JSON));

        assertThat(s.service().send("to@example.com", "Subject", "Body", "password-reset")).isTrue();
        s.server().verify();
    }

    @Test
    void errorStatusInBody_returnsFalse() {
        Setup s = setup("key", "secret", "no-reply@example.com");
        s.server().expect(requestTo(BASE + "/v3.1/send"))
                .andRespond(withSuccess("{\"Messages\":[{\"Status\":\"error\",\"Errors\":[]}]}",
                        MediaType.APPLICATION_JSON));

        assertThat(s.service().send("to@example.com", "s", "b", "x")).isFalse();
    }

    @Test
    void httpError_returnsFalse() {
        Setup s = setup("key", "secret", "no-reply@example.com");
        s.server().expect(requestTo(BASE + "/v3.1/send")).andRespond(withStatus(HttpStatus.UNAUTHORIZED));

        assertThat(s.service().send("to@example.com", "s", "b", "x")).isFalse();
    }
}
