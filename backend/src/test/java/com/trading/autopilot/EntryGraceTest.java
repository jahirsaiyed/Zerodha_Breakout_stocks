package com.trading.autopilot;

import com.trading.signals.Signal;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.LocalDateTime;
import java.time.ZoneId;

import static org.assertj.core.api.Assertions.assertThat;

class EntryGraceTest {

    private static final ZoneId IST = ZoneId.of("Asia/Kolkata");
    private static final LocalDateTime NOW = LocalDateTime.of(2026, 12, 17, 10, 40);

    private final EntryGrace grace = new EntryGrace(3, Clock.fixed(NOW.atZone(IST).toInstant(), IST));

    private static Signal signal(LocalDateTime added, LocalDateTime updated) {
        Signal s = new Signal();
        s.setAddedAt(added);
        s.setUpdatedAt(updated);
        return s;
    }

    @Test
    @DisplayName("tradable once 3 minutes have passed since it was added")
    void addedLongAgo_tradable() {
        assertThat(grace.isTradable(signal(NOW.minusMinutes(3), NOW.minusMinutes(3)))).isTrue();
        assertThat(grace.isTradable(signal(NOW.minusHours(5), NOW.minusHours(5)))).isTrue();
    }

    @Test
    @DisplayName("not tradable within 3 minutes of being added")
    void justAdded_notTradable() {
        assertThat(grace.isTradable(signal(NOW.minusMinutes(2), NOW.minusMinutes(2)))).isFalse();
    }

    @Test
    @DisplayName("an edit restarts the grace period (max of addedAt and updatedAt)")
    void recentlyEdited_notTradable() {
        assertThat(grace.isTradable(signal(NOW.minusHours(5), NOW.minusMinutes(1)))).isFalse();
        assertThat(grace.tradableAt(signal(NOW.minusHours(5), NOW.minusMinutes(1))))
                .isEqualTo(NOW.plusMinutes(2));
    }

    @Test
    @DisplayName("missing timestamps (legacy/test data) count as tradable")
    void nullTimestamps_tradable() {
        assertThat(grace.isTradable(signal(null, null))).isTrue();
    }

    @Test
    @DisplayName("grace of 0 disables the wait")
    void zeroGrace_alwaysTradable() {
        EntryGrace none = new EntryGrace(0, Clock.fixed(NOW.atZone(IST).toInstant(), IST));
        assertThat(none.isTradable(signal(NOW, NOW))).isTrue();
    }

    @Test
    @DisplayName("JVM in UTC: timestamps are UTC wall clock; tradableAtIst converts for messages")
    void utcJvm_convertsToIst() {
        ZoneId utc = ZoneId.of("UTC");
        LocalDateTime nowUtc = LocalDateTime.of(2026, 12, 17, 5, 10); // 10:40 IST
        EntryGrace utcGrace = new EntryGrace(3, Clock.fixed(nowUtc.atZone(utc).toInstant(), utc));
        Signal justAdded = signal(nowUtc.minusMinutes(1), nowUtc.minusMinutes(1));

        assertThat(utcGrace.isTradable(justAdded)).isFalse();
        assertThat(utcGrace.tradableAtIst(justAdded).toLocalTime()).isEqualTo(java.time.LocalTime.of(10, 42));
    }
}
