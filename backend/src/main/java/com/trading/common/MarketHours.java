package com.trading.common;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.DayOfWeek;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;

/**
 * NSE regular trading session: Monday–Friday, 09:15–15:30 IST. The whole 15:30 minute counts as open,
 * so a cron tick at 15:30 that fires a few milliseconds late still runs.
 * Market holidays are not modelled — on a holiday Kite rejects orders and callers roll back,
 * the same as every scheduled job behaves today.
 */
@Component
public class MarketHours {

    public static final ZoneId IST = ZoneId.of("Asia/Kolkata");
    public static final LocalTime OPEN = LocalTime.of(9, 15);
    public static final LocalTime CLOSE = LocalTime.of(15, 30);

    private final Clock clock;

    @Autowired
    public MarketHours() {
        this(Clock.system(IST));
    }

    public MarketHours(Clock clock) {
        this.clock = clock;
    }

    /** Mon–Fri in IST (holidays not modelled). */
    public static boolean isTradingDay(ZonedDateTime at) {
        DayOfWeek day = at.withZoneSameInstant(IST).getDayOfWeek();
        return day != DayOfWeek.SATURDAY && day != DayOfWeek.SUNDAY;
    }

    public static boolean isOpen(ZonedDateTime at) {
        ZonedDateTime ist = at.withZoneSameInstant(IST);
        if (!isTradingDay(ist)) {
            return false;
        }
        LocalTime time = ist.toLocalTime();
        return !time.isBefore(OPEN) && time.isBefore(CLOSE.plusMinutes(1));
    }

    public boolean isOpenNow() {
        return isOpen(ZonedDateTime.now(clock));
    }

    public ZonedDateTime now() {
        return ZonedDateTime.now(clock).withZoneSameInstant(IST);
    }
}
