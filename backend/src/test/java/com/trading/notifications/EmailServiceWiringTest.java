package com.trading.notifications;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.boot.autoconfigure.web.client.RestClientAutoConfiguration;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.junit.jupiter.SpringJUnitConfig;

import static org.assertj.core.api.Assertions.assertThat;

/** Spring can build the service from configuration (it has a second, test-only constructor). */
@SpringJUnitConfig(EmailService.class)
@ImportAutoConfiguration(RestClientAutoConfiguration.class)
@TestPropertySource(properties = {
        "mailjet.api-key=key", "mailjet.secret-key=secret", "app.mail.from=no-reply@example.com"
})
class EmailServiceWiringTest {

    @Autowired EmailService emailService;

    @Test
    void createdFromConfiguration() {
        assertThat(emailService.isConfigured()).isTrue();
    }
}
