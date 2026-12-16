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
            "2026-12-25T11:00:00, false",   // Christmas (Friday) — NSE holiday
            "2026-10-02T11:00:00, false",   // Gandhi Jayanti (Friday) — NSE holiday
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
    @DisplayName("the shipped holiday list loads: all 15 weekday NSE holidays of 2026, none on a weekend")
    void holidayList_loads() {
        java.util.Set<java.time.LocalDate> holidays = MarketHours.loadHolidays(MarketHours.HOLIDAYS_RESOURCE);
        assertThat(holidays.stream().filter(d -> d.getYear() == 2026)).hasSize(15);
        assertThat(holidays).allSatisfy(d -> assertThat(d.getDayOfWeek().getValue()).isLessThanOrEqualTo(5));
        assertThat(MarketHours.isHoliday(java.time.LocalDate.of(2026, 1, 26))).isTrue();
        assertThat(MarketHours.isTradingDay(java.time.LocalDate.of(2026, 12, 24))).isTrue();
        assertThat(MarketHours.isTradingDay(java.time.LocalDate.of(2026, 12, 25))).isFalse();
    }

    @Test
    @DisplayName("a missing holiday file means no holidays, not a crash")
    void holidayList_missing() {
        assertThat(MarketHours.loadHolidays("no-such-file.txt")).isEmpty();
    }

    @ParameterizedTest(name = "{0} → {1}")
    @DisplayName("last trading day of the week: Friday, or the day before a Friday holiday")
    @CsvSource({
            "2026-12-18, true",   // ordinary Friday
            "2026-12-17, false",  // Thursday before a trading Friday
            "2026-12-24, true",   // Thursday before Christmas Friday
            "2026-12-25, false",  // the holiday itself
            "2026-10-01, true",   // Thursday before Gandhi Jayanti Friday
            "2026-12-19, false",  // Saturday
    })
    void lastTradingDayOfWeek(String date, boolean expected) {
        assertThat(MarketHours.isLastTradingDayOfWeek(java.time.LocalDate.parse(date))).isEqualTo(expected);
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
