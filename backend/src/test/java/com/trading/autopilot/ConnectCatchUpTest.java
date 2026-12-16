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

    /** onConnected hands the work to the scheduler; run that first task like the scheduler would. */
    private void connect(ConnectCatchUp catchUp) {
        catchUp.onConnected(new ZerodhaConnectedEvent(7L));
        ArgumentCaptor<Runnable> first = ArgumentCaptor.forClass(Runnable.class);
        verify(scheduler, atLeastOnce()).schedule(first.capture(), any(Instant.class));
        first.getAllValues().get(first.getAllValues().size() - 1).run();
    }

    private ConnectCatchUp at(int hour, int minute, int day, boolean enabled) {
        // 2026-12-16 is a Wednesday; 2026-12-19 a Saturday
        Clock clock = Clock.fixed(ZonedDateTime.of(2026, 12, day, hour, minute, 0, 0, IST).toInstant(), IST);
        return new ConnectCatchUp(enabled, scheduler, engine, notifications, jobRuns, clock);
    }

    @Test
    @DisplayName("connecting during market hours runs that user's trade loop a few seconds later")
    void marketHours_schedulesUserRun() {
        ConnectCatchUp catchUp = at(10, 30, 16, true);

        connect(catchUp);

        verifyNoInteractions(engine); // nothing on the request thread
        verify(notifications).notifyUser(eq(7L), contains("checking your signals now"));
        ArgumentCaptor<Runnable> run = ArgumentCaptor.forClass(Runnable.class);
        ArgumentCaptor<Instant> when = ArgumentCaptor.forClass(Instant.class);
        verify(scheduler, times(2)).schedule(run.capture(), when.capture());
        assertThat(when.getAllValues().get(1)).isEqualTo(
                ZonedDateTime.of(2026, 12, 16, 10, 30, 5, 0, IST).toInstant());

        doAnswer(inv -> { ((Runnable) inv.getArgument(1)).run(); return null; })
                .when(jobRuns).record(eq("connect-catch-up"), any());
        run.getAllValues().get(1).run();
        verify(engine).runCoreLoopForUserId(7L);
    }

    @Test
    @DisplayName("before the open: confirm and leave it to the 09:15 run")
    void beforeOpen_noRun() {
        connect(at(8, 5, 16, true));

        verify(notifications).notifyUser(eq(7L), contains("starts at 09:15"));
        verify(scheduler, times(1)).schedule(any(Runnable.class), any(Instant.class));
        verifyNoInteractions(engine);
    }

    @Test
    @DisplayName("after the close or at the weekend: just confirm")
    void closedOrWeekend_justConfirms() {
        connect(at(16, 0, 16, true));
        connect(at(10, 30, 19, true));

        verify(notifications, times(2)).notifyUser(7L, "Zerodha connected.");
        verify(scheduler, times(2)).schedule(any(Runnable.class), any(Instant.class));
        verifyNoInteractions(engine);
    }

    @Test
    @DisplayName("AUTOPILOT_EVENT_TRADING=false: no catch-up run; the 15-minute loop still trades")
    void disabled_noRun() {
        connect(at(10, 30, 16, false));

        verify(notifications).notifyUser(7L, "Zerodha connected.");
        verify(scheduler, times(1)).schedule(any(Runnable.class), any(Instant.class));
        verifyNoInteractions(engine);
    }

    @Test
    @DisplayName("a failing catch-up run is logged, not thrown into the scheduler")
    void runFailure_contained() {
        connect(at(10, 30, 16, true));
        ArgumentCaptor<Runnable> run = ArgumentCaptor.forClass(Runnable.class);
        verify(scheduler, times(2)).schedule(run.capture(), any(Instant.class));
        doThrow(new RuntimeException("boom")).when(jobRuns).record(anyString(), any());

        run.getAllValues().get(1).run(); // must not throw
    }
}
