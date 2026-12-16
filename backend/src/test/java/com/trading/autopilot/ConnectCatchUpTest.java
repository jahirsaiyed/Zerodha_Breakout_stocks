package com.trading.autopilot;

import com.trading.notifications.NotificationService;
import com.trading.portfolio.PortfolioEngine;
import com.trading.portfolio.jobs.JobRunRecorder;
import com.trading.zerodha.events.ZerodhaConnectedEvent;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.scheduling.TaskScheduler;

import java.time.*;

import static com.trading.common.MarketHours.IST;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class ConnectCatchUpTest {

    @Mock TaskScheduler scheduler;
    @Mock PortfolioEngine engine;
    @Mock NotificationService notifications;
    @Mock JobRunRecorder jobRuns;

    private ConnectCatchUp at(int hour, int minute, int day, boolean enabled) {
        // 2026-12-16 is a Wednesday; 2026-12-19 a Saturday
        Clock clock = Clock.fixed(ZonedDateTime.of(2026, 12, day, hour, minute, 0, 0, IST).toInstant(), IST);
        return new ConnectCatchUp(enabled, scheduler, engine, notifications, jobRuns, clock);
    }

    @Test
    @DisplayName("connecting during market hours runs that user's trade loop a few seconds later")
    void marketHours_schedulesUserRun() {
        ConnectCatchUp catchUp = at(10, 30, 16, true);

        catchUp.onConnected(new ZerodhaConnectedEvent(7L));

        verify(notifications).notifyUser(eq(7L), contains("checking your signals now"));
        ArgumentCaptor<Runnable> run = ArgumentCaptor.forClass(Runnable.class);
        ArgumentCaptor<Instant> when = ArgumentCaptor.forClass(Instant.class);
        verify(scheduler).schedule(run.capture(), when.capture());
        assertThat(when.getValue()).isEqualTo(
                ZonedDateTime.of(2026, 12, 16, 10, 30, 5, 0, IST).toInstant());

        doAnswer(inv -> { ((Runnable) inv.getArgument(1)).run(); return null; })
                .when(jobRuns).record(eq("connect-catch-up"), any());
        run.getValue().run();
        verify(engine).runCoreLoopForUserId(7L);
    }

    @Test
    @DisplayName("before the open: confirm and leave it to the 09:15 run")
    void beforeOpen_noRun() {
        at(8, 5, 16, true).onConnected(new ZerodhaConnectedEvent(7L));

        verify(notifications).notifyUser(eq(7L), contains("starts at 09:15"));
        verifyNoInteractions(scheduler, engine);
    }

    @Test
    @DisplayName("after the close or at the weekend: just confirm")
    void closedOrWeekend_justConfirms() {
        at(16, 0, 16, true).onConnected(new ZerodhaConnectedEvent(7L));
        at(10, 30, 19, true).onConnected(new ZerodhaConnectedEvent(7L));

        verify(notifications, times(2)).notifyUser(7L, "Zerodha connected.");
        verifyNoInteractions(scheduler, engine);
    }

    @Test
    @DisplayName("AUTOPILOT_EVENT_TRADING=false: no catch-up run; the 15-minute loop still trades")
    void disabled_noRun() {
        at(10, 30, 16, false).onConnected(new ZerodhaConnectedEvent(7L));

        verify(notifications).notifyUser(7L, "Zerodha connected.");
        verifyNoInteractions(scheduler, engine);
    }

    @Test
    @DisplayName("a failing catch-up run is logged, not thrown into the scheduler")
    void runFailure_contained() {
        ConnectCatchUp catchUp = at(10, 30, 16, true);
        catchUp.onConnected(new ZerodhaConnectedEvent(7L));
        ArgumentCaptor<Runnable> run = ArgumentCaptor.forClass(Runnable.class);
        verify(scheduler).schedule(run.capture(), any(Instant.class));
        doThrow(new RuntimeException("boom")).when(jobRuns).record(anyString(), any());

        run.getValue().run(); // must not throw
    }
}
