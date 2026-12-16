package com.trading.common;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeParseException;
import java.util.HashSet;
import java.util.Set;

/**
 * NSE regular trading session: Monday–Friday, 09:15–15:30 IST, except the exchange's trading holidays.
 * The whole 15:30 minute counts as open, so a cron tick at 15:30 that fires a few milliseconds late still runs.
 *
 * <p>Holidays come from {@code nse-holidays.txt} on the classpath, updated each December from NSE's
 * circular. A year with no dates there is treated as having no holidays (and logged at startup), so an
 * out-of-date list degrades to the old behaviour: Kite rejects orders on the holiday and callers roll back.
 */
@Slf4j
@Component
public class MarketHours {

    public static final ZoneId IST = ZoneId.of("Asia/Kolkata");
    public static final LocalTime OPEN = LocalTime.of(9, 15);
    public static final LocalTime CLOSE = LocalTime.of(15, 30);

    static final String HOLIDAYS_RESOURCE = "nse-holidays.txt";
    private static final Set<LocalDate> HOLIDAYS = loadHolidays(HOLIDAYS_RESOURCE);

    private final Clock clock;

    @Autowired
    public MarketHours() {
        this(Clock.system(IST));
        int year = now().getYear();
        if (HOLIDAYS.stream().noneMatch(d -> d.getYear() == year)) {
            log.warn("[MARKET] {} lists no NSE holidays for {} — holidays will be treated as trading days. "
                    + "Add this year's dates from NSE's circular.", HOLIDAYS_RESOURCE, year);
        }
    }

    public MarketHours(Clock clock) {
        this.clock = clock;
    }

    /** Mon–Fri in IST, excluding NSE trading holidays. */
    public static boolean isTradingDay(ZonedDateTime at) {
        return isTradingDay(at.withZoneSameInstant(IST).toLocalDate());
    }

    public static boolean isTradingDay(LocalDate date) {
        DayOfWeek day = date.getDayOfWeek();
        return day != DayOfWeek.SATURDAY && day != DayOfWeek.SUNDAY && !HOLIDAYS.contains(date);
    }

    public static boolean isHoliday(LocalDate date) {
        return HOLIDAYS.contains(date);
    }

    /**
     * True on the week's last trading day — usually Friday, earlier when Friday (or more) is a holiday.
     * Weekly candles close then, so the weekly stop-loss check runs on that day.
     */
    public static boolean isLastTradingDayOfWeek(LocalDate date) {
        if (!isTradingDay(date)) return false;
        for (LocalDate next = date.plusDays(1); next.getDayOfWeek() != DayOfWeek.SATURDAY; next = next.plusDays(1)) {
            if (isTradingDay(next)) return false;
        }
        return true;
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

    public boolean isTradingDayNow() {
        return isTradingDay(now());
    }

    public ZonedDateTime now() {
        return ZonedDateTime.now(clock).withZoneSameInstant(IST);
    }

    /** Reads one ISO date per line; '#' starts a comment and text after the date is ignored. */
    static Set<LocalDate> loadHolidays(String resource) {
        Set<LocalDate> dates = new HashSet<>();
        InputStream in = MarketHours.class.getClassLoader().getResourceAsStream(resource);
        if (in == null) {
            log.warn("[MARKET] {} not found — NSE holidays will be treated as trading days", resource);
            return Set.of();
        }
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8))) {
            String line;
            while ((line = reader.readLine()) != null) {
                String text = line.strip();
                if (text.isEmpty() || text.startsWith("#")) continue;
                String token = text.split("\\s+", 2)[0];
                try {
                    dates.add(LocalDate.parse(token));
                } catch (DateTimeParseException e) {
                    log.error("[MARKET] {}: ignoring unreadable line '{}'", resource, text);
                }
            }
        } catch (IOException e) {
            log.error("[MARKET] could not read {}: {}", resource, e.getMessage());
        }
        return Set.copyOf(dates);
    }
}
