package com.trading.notifications;

import com.fasterxml.jackson.databind.JsonNode;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Base64;
import java.util.Set;

/**
 * Receives Mailjet event callbacks (register the URL under Account → Event Tracking, as
 * {@code https://USER:PASSWORD@<backend>/api/webhooks/mailjet}). Failed deliveries — bounce,
 * blocked, spam — are logged so an administrator can see why a user never got their email.
 * Accepts one event per call (Version 1) or a grouped array (Version 2). Always answers 200
 * once authenticated, so Mailjet doesn't keep retrying events we have already seen.
 */
@Slf4j
@RestController
@RequestMapping("/api/webhooks/mailjet")
@Tag(name = "Webhooks", description = "Inbound provider callbacks")
public class MailjetWebhookController {

    private static final Set<String> FAILURE_EVENTS = Set.of("bounce", "blocked", "spam");

    private final String expectedAuth;

    public MailjetWebhookController(@Value("${mailjet.webhook-username:}") String username,
                                    @Value("${mailjet.webhook-password:}") String password) {
        this.expectedAuth = username.isBlank() || password.isBlank() ? null
                : "Basic " + Base64.getEncoder().encodeToString(
                        (username + ":" + password).getBytes(StandardCharsets.UTF_8));
    }

    @PostMapping
    @Operation(summary = "Mailjet event webhook", description = "Basic-auth protected; logs delivery failures")
    public ResponseEntity<Void> receive(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth,
                                        @RequestBody(required = false) JsonNode body) {
        if (!authorised(auth)) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }
        if (body != null && body.isArray()) {
            body.forEach(MailjetWebhookController::handle);
        } else if (body != null) {
            handle(body);
        }
        return ResponseEntity.ok().build();
    }

    private boolean authorised(String auth) {
        if (expectedAuth == null || auth == null) return false;
        return MessageDigest.isEqual(expectedAuth.getBytes(StandardCharsets.UTF_8),
                auth.getBytes(StandardCharsets.UTF_8));
    }

    /** Logs the event without the recipient's address, which is personal data. */
    static void handle(JsonNode event) {
        String type = event.path("event").asText("");
        String messageId = event.path("MessageID").asText("?");
        String customId = event.path("CustomID").asText("");
        if (FAILURE_EVENTS.contains(type)) {
            log.warn("[EMAIL] Mailjet {} for messageId={} customId={} reason={}/{} hardBounce={}",
                    type, messageId, customId,
                    event.path("error_related_to").asText(""), event.path("error").asText(""),
                    event.path("hard_bounce").asText(""));
        } else {
            log.info("[EMAIL] Mailjet {} for messageId={} customId={}", type, messageId, customId);
        }
    }
}
