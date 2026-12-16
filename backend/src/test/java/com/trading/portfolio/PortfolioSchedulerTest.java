package com.trading.portfolio;

import com.trading.common.MarketHours;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.scheduling.support.CronExpression;

import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class PortfolioSchedulerTest {

    @Mock PortfolioEngine engine;
    @Mock MarketHours marketHours;
    @InjectMocks PortfolioScheduler scheduler;

    @Test
    @DisplayName("core loop runs the engine during market hours")
    void runCoreLoop_marketOpen_runsEngine() {
        when(marketHours.isOpenNow()).thenReturn(true);
        scheduler.runCoreLoop();
        verify(engine).runCoreLoop();
    }

    @Test
    @DisplayName("core loop skips the 09:00 tick (market not open yet)")
    void runCoreLoop_marketClosed_skips() {
        when(marketHours.isOpenNow()).thenReturn(false);
        scheduler.runCoreLoop();
        verifyNoInteractions(engine);
    }

    @Test
    @DisplayName("fill check skips outside market hours")
    void checkOrderFills_marketClosed_skips() {
        when(marketHours.isOpenNow()).thenReturn(false);
        scheduler.checkOrderFills();
        verifyNoInteractions(engine);
    }

    @Test
    @DisplayName("core loop cron fires every 15 min with no gap at the top of the hour")
    void coreLoopCron_coversEveryQuarterHour() throws Exception {
        List<LocalTime> fires = firesBetween("runCoreLoop", "09:00", "10:59");
        assertThat(fires).containsExactly(
                LocalTime.of(9, 15), LocalTime.of(9, 30), LocalTime.of(9, 45),
                LocalTime.of(10, 0), LocalTime.of(10, 15), LocalTime.of(10, 30), LocalTime.of(10, 45));
    }

    @Test
    @DisplayName("fill check cron fires every 5 min including :00–:10")
    void fillCheckCron_noTopOfHourGap() throws Exception {
        List<LocalTime> fires = firesBetween("checkOrderFills", "09:50", "10:15");
        assertThat(fires).containsExactly(
                LocalTime.of(9, 55), LocalTime.of(10, 0), LocalTime.of(10, 5),
                LocalTime.of(10, 10), LocalTime.of(10, 15));
    }

    /** Fire times strictly after {@code from} up to and including {@code to}, on a Wednesday. */
    private List<LocalTime> firesBetween(String method, String from, String to) throws Exception {
        String cron = PortfolioScheduler.class.getMethod(method).getAnnotation(Scheduled.class).cron();
        CronExpression expr = CronExpression.parse(cron);
        LocalDateTime t = LocalDateTime.parse("2026-12-16T" + from);
        LocalDateTime end = LocalDateTime.parse("2026-12-16T" + to);
        List<LocalTime> out = new ArrayList<>();
        while ((t = expr.next(t)) != null && !t.isAfter(end)) {
            out.add(t.toLocalTime());
        }
        return out;
    }
}
