package com.trading.autopilot;

import com.trading.common.MarketHours;
import com.trading.notifications.NotificationService;
import com.trading.portfolio.PortfolioDbService;
import com.trading.portfolio.PortfolioEngine;
import com.trading.portfolio.jobs.JobRunRecorder;
import com.trading.signals.Signal;
import com.trading.signals.SignalRepository;
import com.trading.signals.SignalSource;
import com.trading.signals.SignalStatus;
import com.trading.signals.events.SignalCreatedEvent;
import com.trading.signals.events.SignalCreatedEvent.Reason;
import com.trading.users.User;
import com.trading.users.UserConfig;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.scheduling.TaskScheduler;

import java.math.BigDecimal;
import java.time.*;
import java.util.*;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class AutopilotTradeTriggerTest {

    private static final ZoneId IST = MarketHours.IST;
    /** Wednesday 10:40 IST. */
    private static final ZonedDateTime NOW = ZonedDateTime.of(2026, 12, 16, 10, 40, 0, 0, IST);

    @Mock TaskScheduler scheduler;
    @Mock PortfolioEngine engine;
    @Mock PortfolioDbService db;
    @Mock SignalRepository signalRepository;
    @Mock NotificationService notifications;
    @Mock JobRunRecorder jobRuns;

    private final Clock clock = Clock.fixed(NOW.toInstant(), IST);
    private final EntryGrace grace = new EntryGrace(3, clock);
    private UserConfig user;

    @BeforeEach
    void setUp() {
        user = new UserConfig();
        user.setUser(User.builder().id(1L).build());
        when(db.getConnectedUsers()).thenReturn(List.of(user));
        when(db.getOccupiedSymbols(1L)).thenReturn(new HashSet<>());
        doAnswer(inv -> { inv.<Runnable>getArgument(1).run(); return null; }).when(jobRuns).record(anyString(), any());
    }

    private AutopilotTradeTrigger trigger(boolean enabled) {
        return new AutopilotTradeTrigger(enabled, scheduler, engine, db, signalRepository, grace,
                notifications, jobRuns, clock);
    }

    private static Signal signal(long id, String symbol, LocalDateTime changedAt) {
        Signal s = Signal.builder().id(id).symbol(symbol).status(SignalStatus.ACTIVE).source(SignalSource.GOOGLE_SHEET)
                .entryPrice(new BigDecimal("1500")).stopLoss(new BigDecimal("1450")).target(new BigDecimal("1650"))
                .build();
        s.setAddedAt(changedAt);
        s.setUpdatedAt(changedAt);
        return s;
    }

    private Runnable captureScheduled(Instant expectedAt) {
        ArgumentCaptor<Runnable> task = ArgumentCaptor.forClass(Runnable.class);
        verify(scheduler).schedule(task.capture(), eq(expectedAt));
        return task.getValue();
    }

    @Test
    @DisplayName("events within the batch window are flushed once, 30 s after the first")
    void batchesEvents() {
        AutopilotTradeTrigger t = trigger(true);
        t.onSignalCreated(new SignalCreatedEvent(1L, "INFY", Reason.ADDED));
        t.onSignalCreated(new SignalCreatedEvent(2L, "TCS", Reason.ADDED));

        verify(scheduler, times(1)).schedule(any(Runnable.class), eq(NOW.plusSeconds(30).toInstant()));
    }

    @Test
    @DisplayName("flush messages each connected user the queued candidates, then runs the loop at grace end")
    void flush_notifiesAndSchedulesRun() {
        LocalDateTime added = NOW.toLocalDateTime();
        Signal infy = signal(1L, "INFY", added);
        when(signalRepository.findAllById(any())).thenReturn(List.of(infy));
        when(db.getCandidateSignals(eq(1L), any(), anyBoolean(), any())).thenReturn(List.of(infy));

        AutopilotTradeTrigger t = trigger(true);
        t.onSignalCreated(new SignalCreatedEvent(1L, "INFY", Reason.ADDED));
        captureScheduled(NOW.plusSeconds(30).toInstant()).run();

        ArgumentCaptor<String> msg = ArgumentCaptor.forClass(String.class);
        verify(notifications).notifyUser(eq(1L), msg.capture());
        assertThat(msg.getValue()).contains("Queued for auto-trade at 10:43").contains("#1 INFY").contains("/skip 1");

        Instant runAt = NOW.plusMinutes(3).plusSeconds(5).toInstant();
        ArgumentCaptor<Runnable> run = ArgumentCaptor.forClass(Runnable.class);
        verify(scheduler).schedule(run.capture(), eq(runAt));
        run.getValue().run();
        verify(engine).runCoreLoop();
    }

    @Test
    @DisplayName("users for whom the signal isn't a candidate (skipped, paused, held) get no message")
    void flush_nonCandidateUser_noMessage() {
        Signal infy = signal(1L, "INFY", NOW.toLocalDateTime());
        when(signalRepository.findAllById(any())).thenReturn(List.of(infy));
        when(db.getCandidateSignals(eq(1L), any(), anyBoolean(), any())).thenReturn(List.of());

        AutopilotTradeTrigger t = trigger(true);
        t.onSignalCreated(new SignalCreatedEvent(1L, "INFY", Reason.ADDED));
        captureScheduled(NOW.plusSeconds(30).toInstant()).run();

        verify(notifications, never()).notifyUser(anyLong(), anyString());
    }

    @Test
    @DisplayName("trading-paused users get no message")
    void flush_pausedUser_noMessage() {
        user.setTradingPaused(true);
        Signal infy = signal(1L, "INFY", NOW.toLocalDateTime());
        when(signalRepository.findAllById(any())).thenReturn(List.of(infy));
        when(db.getCandidateSignals(eq(1L), any(), anyBoolean(), any())).thenReturn(List.of(infy));

        AutopilotTradeTrigger t = trigger(true);
        t.onSignalCreated(new SignalCreatedEvent(1L, "INFY", Reason.ADDED));
        captureScheduled(NOW.plusSeconds(30).toInstant()).run();

        verify(notifications, never()).notifyUser(anyLong(), anyString());
    }

    @Test
    @DisplayName("message lists at most 20 signals, then '…and N more'")
    void flush_capsList() {
        List<Signal> many = IntStream.rangeClosed(1, 25)
                .mapToObj(i -> signal(i, "SYM" + i, NOW.toLocalDateTime())).toList();
        when(signalRepository.findAllById(any())).thenReturn(many);
        when(db.getCandidateSignals(eq(1L), any(), anyBoolean(), any())).thenReturn(many);

        AutopilotTradeTrigger t = trigger(true);
        many.forEach(s -> t.onSignalCreated(new SignalCreatedEvent(s.getId(), s.getSymbol(), Reason.ADDED)));
        captureScheduled(NOW.plusSeconds(30).toInstant()).run();

        ArgumentCaptor<String> msg = ArgumentCaptor.forClass(String.class);
        verify(notifications).notifyUser(eq(1L), msg.capture());
        assertThat(msg.getValue()).contains("#20 SYM20").doesNotContain("#21 SYM21").contains("…and 5 more");
    }

    @Test
    @DisplayName("grace ending after market close: no message, no run (09:05 queue message and 09:15 loop take over)")
    void flush_afterClose_noRun() {
        Clock late = Clock.fixed(ZonedDateTime.of(2026, 12, 16, 15, 29, 0, 0, IST).toInstant(), IST);
        EntryGrace lateGrace = new EntryGrace(3, late);
        Signal infy = signal(1L, "INFY", LocalDateTime.of(2026, 12, 16, 15, 29));
        when(signalRepository.findAllById(any())).thenReturn(List.of(infy));
        when(db.getCandidateSignals(eq(1L), any(), anyBoolean(), any())).thenReturn(List.of(infy));

        AutopilotTradeTrigger t = new AutopilotTradeTrigger(true, scheduler, engine, db, signalRepository, lateGrace,
                notifications, jobRuns, late);
        t.onSignalCreated(new SignalCreatedEvent(1L, "INFY", Reason.ADDED));
        ArgumentCaptor<Runnable> flush = ArgumentCaptor.forClass(Runnable.class);
        verify(scheduler).schedule(flush.capture(), any(Instant.class));
        flush.getValue().run();

        verify(notifications, never()).notifyUser(anyLong(), anyString());
        verify(scheduler, times(1)).schedule(any(Runnable.class), any(Instant.class));
    }

    @Test
    @DisplayName("grace ending before 09:15 (after the 09:05 message): still announced, run just after the open")
    void flush_beforeOpen_announcedAndRunAtOpen() {
        ZonedDateTime tenPastNine = ZonedDateTime.of(2026, 12, 16, 9, 10, 0, 0, IST);
        Clock early = Clock.fixed(tenPastNine.toInstant(), IST);
        Signal infy = signal(1L, "INFY", tenPastNine.toLocalDateTime());
        when(signalRepository.findAllById(any())).thenReturn(List.of(infy));
        when(db.getCandidateSignals(eq(1L), any(), anyBoolean(), any())).thenReturn(List.of(infy));

        AutopilotTradeTrigger t = new AutopilotTradeTrigger(true, scheduler, engine, db, signalRepository,
                new EntryGrace(3, early), notifications, jobRuns, early);
        t.onSignalCreated(new SignalCreatedEvent(1L, "INFY", Reason.ADDED));
        ArgumentCaptor<Runnable> flush = ArgumentCaptor.forClass(Runnable.class);
        verify(scheduler).schedule(flush.capture(), eq(tenPastNine.plusSeconds(30).toInstant()));
        flush.getValue().run();

        verify(notifications).notifyUser(eq(1L), contains("Queued for auto-trade at 09:15"));
        verify(scheduler).schedule(any(Runnable.class), eq(tenPastNine.withMinute(15).plusSeconds(5).toInstant()));
    }

    @Test
    @DisplayName("all slots in use: the queue message says so")
    void flush_slotsFull_saysSo() {
        user.setMaxPositions(5);
        when(db.countActivePositions(1L)).thenReturn(5L);
        Signal infy = signal(1L, "INFY", NOW.toLocalDateTime());
        when(signalRepository.findAllById(any())).thenReturn(List.of(infy));
        when(db.getCandidateSignals(eq(1L), any(), anyBoolean(), any())).thenReturn(List.of(infy));

        AutopilotTradeTrigger t = trigger(true);
        t.onSignalCreated(new SignalCreatedEvent(1L, "INFY", Reason.ADDED));
        captureScheduled(NOW.plusSeconds(30).toInstant()).run();

        verify(notifications).notifyUser(eq(1L), contains("All 5 slots are in use"));
    }

    @Test
    @DisplayName("the candidate query is limited to the batch's signal ids")
    void flush_limitsCandidateQueryToBatch() {
        Signal infy = signal(1L, "INFY", NOW.toLocalDateTime());
        when(signalRepository.findAllById(any())).thenReturn(List.of(infy));

        AutopilotTradeTrigger t = trigger(true);
        t.onSignalCreated(new SignalCreatedEvent(1L, "INFY", Reason.ADDED));
        captureScheduled(NOW.plusSeconds(30).toInstant()).run();

        verify(db).getCandidateSignals(eq(1L), any(), anyBoolean(), eq(Set.of(1L)));
    }

    @Test
    @DisplayName("switched off (AUTOPILOT_EVENT_TRADING=false): events are ignored")
    void disabled_ignoresEvents() {
        trigger(false).onSignalCreated(new SignalCreatedEvent(1L, "INFY", Reason.ADDED));
        verifyNoInteractions(scheduler);
    }

    @Test
    @DisplayName("a cancelled-meanwhile signal is not announced")
    void flush_inactiveSignal_ignored() {
        Signal gone = signal(1L, "INFY", NOW.toLocalDateTime());
        gone.setStatus(SignalStatus.CANCELLED);
        when(signalRepository.findAllById(any())).thenReturn(List.of(gone));

        AutopilotTradeTrigger t = trigger(true);
        t.onSignalCreated(new SignalCreatedEvent(1L, "INFY", Reason.ADDED));
        captureScheduled(NOW.plusSeconds(30).toInstant()).run();

        verify(notifications, never()).notifyUser(anyLong(), anyString());
        verify(scheduler, times(1)).schedule(any(Runnable.class), any(Instant.class));
    }
}
