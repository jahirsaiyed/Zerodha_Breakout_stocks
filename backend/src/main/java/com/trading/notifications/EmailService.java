package com.trading.notifications;

import com.fasterxml.jackson.databind.JsonNode;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;

import java.util.List;
import java.util.Map;

/**
 * Sends plain-text email through the Mailjet Send API v3.1. Email is optional: without
 * MAILJET_API_KEY, MAILJET_SECRET_KEY and MAIL_FROM, {@link #send} does nothing and returns false.
 */
@Slf4j
@Service
public class EmailService {

    private static final int TIMEOUT_MS = 10_000;

    private final RestClient client;
    private final String apiKey;
    private final String secretKey;
    private final String from;
    private final String fromName;

    @Autowired
    public EmailService(RestClient.Builder builder,
                        @Value("${mailjet.base-url:https://api.mailjet.com}") String baseUrl,
                        @Value("${mailjet.api-key:}") String apiKey,
                        @Value("${mailjet.secret-key:}") String secretKey,
                        @Value("${app.mail.from:}") String from,
                        @Value("${app.mail.from-name:Breakout}") String fromName) {
        this(builder.baseUrl(baseUrl).requestFactory(timeouts()).build(), apiKey, secretKey, from, fromName);
    }

    /** For tests: a client already pointed at Mailjet (or a mock of it). */
    EmailService(RestClient client, String apiKey, String secretKey, String from, String fromName) {
        this.client = client;
        this.apiKey = apiKey;
        this.secretKey = secretKey;
        this.from = from;
        this.fromName = fromName;
    }

    private static SimpleClientHttpRequestFactory timeouts() {
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(TIMEOUT_MS);
        factory.setReadTimeout(TIMEOUT_MS);
        return factory;
    }

    public boolean isConfigured() {
        return !apiKey.isBlank() && !secretKey.isBlank() && !from.isBlank();
    }

    /**
     * @param customId tag Mailjet echoes back in delivery events (e.g. "password-reset")
     * @return true when Mailjet accepted the message
     */
    public boolean send(String to, String subject, String text, String customId) {
        if (!isConfigured()) {
            log.warn("[EMAIL] Mailjet not configured (MAILJET_API_KEY / MAILJET_SECRET_KEY / MAIL_FROM) — not sent");
            return false;
        }
        Map<String, Object> message = Map.of(
                "From", Map.of("Email", from, "Name", fromName),
                "To", List.of(Map.of("Email", to)),
                "Subject", subject,
                "TextPart", text,
                "CustomID", customId);
        try {
            JsonNode response = client.post()
                    .uri("/v3.1/send")
                    .headers(h -> h.setBasicAuth(apiKey, secretKey))
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(Map.of("Messages", List.of(message)))
                    .retrieve()
                    .body(JsonNode.class);
            String status = response == null ? "" : response.path("Messages").path(0).path("Status").asText("");
            if ("success".equals(status)) {
                log.info("[EMAIL] accepted by Mailjet, customId={} messageId={}", customId,
                        response.path("Messages").path(0).path("To").path(0).path("MessageID").asText("?"));
                return true;
            }
            log.warn("[EMAIL] Mailjet did not accept the message, status='{}'", status);
            return false;
        } catch (RestClientResponseException e) {
            log.warn("[EMAIL] Mailjet rejected the request: HTTP {}", e.getStatusCode().value());
            return false;
        } catch (RestClientException e) {
            log.warn("[EMAIL] Mailjet request failed: {}", e.getMessage());
            return false;
        }
    }
}
