package com.trading.common;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.time.Clock;
import java.time.ZoneId;
import java.time.ZonedDateTime;

import static org.assertj.core.api.Assertions.assertThat;

class MarketHoursTest {

    private static final ZoneId IST = ZoneId.of("Asia/Kolkata");

    @ParameterizedTest(name = "{0} → {1}")
    @DisplayName("isOpen is true Mon–Fri from 09:15:00 IST through the 15:30 minute, false otherwise")
    @CsvSource({
            "2026-12-16T09:14:59, false",   // Wednesday, one second before open
            "2026-12-16T09:15:00, true",    // open
            "2026-12-16T12:00:00, true",
            "2026-12-16T15:30:00, true",    // close
            "2026-12-16T15:30:00.050, true", // late-firing 15:30 cron tick
            "2026-12-16T15:30:59, true",
            "2026-12-16T15:31:00, false",
            "2026-12-19T10:00:00, false",   // Saturday
            "2026-12-20T10:00:00, false",   // Sunday
            "2026-12-18T15:00:00, true",    // Friday
    })
    void isOpen_boundaries(String localDateTime, boolean expected) {
        ZonedDateTime at = java.time.LocalDateTime.parse(localDateTime).atZone(IST);
        assertThat(MarketHours.isOpen(at)).isEqualTo(expected);
    }

    @Test
    @DisplayName("isOpen converts other zones to IST before checking")
    void isOpen_convertsZone() {
        // 06:00 UTC = 11:30 IST on a Wednesday
        ZonedDateTime utc = ZonedDateTime.of(2026, 12, 16, 6, 0, 0, 0, ZoneId.of("UTC"));
        assertThat(MarketHours.isOpen(utc)).isTrue();
    }

    @Test
    @DisplayName("instance isOpenNow uses the injected clock")
    void isOpenNow_usesClock() {
        Clock open = Clock.fixed(ZonedDateTime.of(2026, 12, 16, 10, 0, 0, 0, IST).toInstant(), IST);
        Clock closed = Clock.fixed(ZonedDateTime.of(2026, 12, 16, 16, 0, 0, 0, IST).toInstant(), IST);
        assertThat(new MarketHours(open).isOpenNow()).isTrue();
        assertThat(new MarketHours(closed).isOpenNow()).isFalse();
    }
}
