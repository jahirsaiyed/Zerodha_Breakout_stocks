package com.trading.autopilot;

import com.trading.common.MarketHours;
import com.trading.signals.Signal;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.LocalDateTime;
import java.time.ZonedDateTime;

/**
 * Grace period before a new or edited signal may be traded automatically, so the user gets a
 * "Queued for auto-trade" message and a chance to /skip it. Measured from the later of
 * {@code addedAt} and {@code updatedAt}, so a price edit restarts the wait.
 * Manual Trade from the app is not affected.
 *
 * <p>Timestamps on {@link Signal} are Hibernate wall-clock times in the JVM's default zone (UTC on
 * Render), so comparisons use a clock in that zone; {@link #tradableAtIst} converts for messages.
 */
@Component
public class EntryGrace {

    private final int graceMinutes;
    private final Clock clock;

    @Autowired
    public EntryGrace(@Value("${autopilot.grace-minutes:3}") int graceMinutes) {
        this(graceMinutes, Clock.systemDefaultZone());
    }

    public EntryGrace(int graceMinutes, Clock clock) {
        this.graceMinutes = Math.max(0, graceMinutes);
        this.clock = clock;
    }

    public boolean isTradable(Signal signal) {
        return !tradableAt(signal).isAfter(now());
    }

    /** Earliest time the signal may be auto-traded, in the same zone as the signal's timestamps. */
    public LocalDateTime tradableAt(Signal signal) {
        LocalDateTime changed = latest(signal.getAddedAt(), signal.getUpdatedAt());
        return changed == null ? LocalDateTime.MIN : changed.plusMinutes(graceMinutes);
    }

    /** {@link #tradableAt} as an IST time, for user-facing messages. */
    public ZonedDateTime tradableAtIst(Signal signal) {
        LocalDateTime at = tradableAt(signal);
        if (at.equals(LocalDateTime.MIN)) return ZonedDateTime.now(clock).withZoneSameInstant(MarketHours.IST);
        return at.atZone(clock.getZone()).withZoneSameInstant(MarketHours.IST);
    }

    public int graceMinutes() {
        return graceMinutes;
    }

    private LocalDateTime now() {
        return LocalDateTime.now(clock);
    }

    private static LocalDateTime latest(LocalDateTime a, LocalDateTime b) {
        if (a == null) return b;
        if (b == null) return a;
        return a.isAfter(b) ? a : b;
    }
}
