package com.trading.smoke;

import com.trading.autopilot.AutopilotTradeTrigger;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.scheduling.TaskScheduler;

import static org.assertj.core.api.Assertions.assertThat;

/** Boots the whole application on in-memory H2 so bean wiring (aspects, schedulers, listeners) is checked. */
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:smoke;MODE=PostgreSQL;DB_CLOSE_DELAY=-1",
        "spring.datasource.username=sa", "spring.datasource.password=",
        "spring.datasource.driver-class-name=org.h2.Driver",
        "spring.jpa.hibernate.ddl-auto=create-drop",
        "spring.flyway.enabled=false",
        "jwt.secret=0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef",
        "encryption.key=MDEyMzQ1Njc4OWFiY2RlZjAxMjM0NTY3ODlhYmNkZWY=",
})
class ContextWiringSmokeTest {

    @Autowired AutopilotTradeTrigger trigger;
    @Autowired TaskScheduler scheduler;

    @Test
    void contextLoads() {
        assertThat(trigger).isNotNull();
        assertThat(scheduler).isNotNull();
    }
}
