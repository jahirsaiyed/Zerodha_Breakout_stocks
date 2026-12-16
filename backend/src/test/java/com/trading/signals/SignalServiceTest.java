package com.trading.signals;

import com.trading.signals.dto.CreateSignalRequest;
import com.trading.signals.dto.SignalResponse;
import com.trading.signals.dto.UpdateSignalRequest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;
import static org.mockito.Mockito.lenient;

@ExtendWith(MockitoExtension.class)
class SignalServiceTest {

    @Mock SignalRepository signalRepository;
    @Mock PositionRepository positionRepository;
    @Mock SignalSyncLogRepository syncLogRepository;
    @Mock InstrumentCacheService instrumentCacheService;
    @Mock org.springframework.context.ApplicationEventPublisher events;

    private SignalService signalService;

    @BeforeEach
    void setUp() {
        // Instrument cache returns true by default (fail-open — all symbols valid)
        lenient().when(instrumentCacheService.isValidNseSymbol(any())).thenReturn(true);
        signalService = new SignalService(signalRepository, positionRepository,
                syncLogRepository, instrumentCacheService, events);
    }

    // --- deleteUnused ---

    @Test
    @DisplayName("deleteUnused: removes a signal nobody traded")
    void deleteUnused_removesUntradedSignal() {
        when(positionRepository.existsBySignalId(7L)).thenReturn(false);

        signalService.deleteUnused(7L);

        verify(signalRepository).deleteById(7L);
    }

    @Test
    @DisplayName("deleteUnused: refuses once any position, even a closed one, references the signal")
    void deleteUnused_refusesWhenAnyPositionExists() {
        when(positionRepository.existsBySignalId(7L)).thenReturn(true);

        assertThatThrownBy(() -> signalService.deleteUnused(7L))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("has a position");
        verify(signalRepository, never()).deleteById(any());
    }

    // --- create ---

    @Test
    @DisplayName("create: valid input saves signal with correct R:R and uppercased symbol")
    void create_validInput_savesSignalWithCorrectRRR() {
        CreateSignalRequest req = new CreateSignalRequest(
                "reliance", new BigDecimal("100"), new BigDecimal("90"), new BigDecimal("120"), StopLossBasis.DAILY, null);

        Signal saved = Signal.builder()
                .id(1L).symbol("RELIANCE")
                .entryPrice(new BigDecimal("100")).stopLoss(new BigDecimal("90"))
                .target(new BigDecimal("120")).riskRewardRatio(new BigDecimal("2.0000"))
                .source(SignalSource.MANUAL).status(SignalStatus.ACTIVE)
                .build();
        when(signalRepository.save(any())).thenReturn(saved);

        SignalResponse result = signalService.create(req);

        assertThat(result.symbol()).isEqualTo("RELIANCE");
        assertThat(result.riskRewardRatio()).isEqualByComparingTo("2.0000");
        verify(signalRepository).save(any(Signal.class));
        verify(events).publishEvent(new com.trading.signals.events.SignalCreatedEvent(1L, "RELIANCE", com.trading.signals.events.SignalCreatedEvent.Reason.ADDED));
    }

    @Test
    @DisplayName("create: entry <= stopLoss throws IllegalArgumentException")
    void create_entryLeThanStopLoss_throws() {
        CreateSignalRequest req = new CreateSignalRequest(
                "INFY", new BigDecimal("90"), new BigDecimal("100"), new BigDecimal("120"), StopLossBasis.DAILY, null);

        assertThatThrownBy(() -> signalService.create(req))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("entry_price must be greater than stop_loss");
    }

    @Test
    @DisplayName("create: target <= entry throws IllegalArgumentException")
    void create_targetLeEntry_throws() {
        CreateSignalRequest req = new CreateSignalRequest(
                "INFY", new BigDecimal("100"), new BigDecimal("90"), new BigDecimal("95"), StopLossBasis.DAILY, null);

        assertThatThrownBy(() -> signalService.create(req))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("target must be greater than entry_price");
    }

    // --- update ---

    @Test
    @DisplayName("update: ACTIVE signal with no active position is updated")
    void update_activeSignalNoPosition_updated() {
        Signal signal = Signal.builder()
                .id(1L).symbol("TCS")
                .entryPrice(new BigDecimal("100")).stopLoss(new BigDecimal("90"))
                .target(new BigDecimal("120")).riskRewardRatio(new BigDecimal("2.0000"))
                .status(SignalStatus.ACTIVE).source(SignalSource.MANUAL).build();
        when(signalRepository.findById(1L)).thenReturn(Optional.of(signal));
        when(positionRepository.existsBySignalIdAndStatusIn(eq(1L), any())).thenReturn(false);
        when(signalRepository.save(any())).thenReturn(signal);

        UpdateSignalRequest req = new UpdateSignalRequest(
                new BigDecimal("105"), new BigDecimal("92"), new BigDecimal("130"), StopLossBasis.WEEKLY, "updated");
        signalService.update(1L, req);

        assertThat(signal.getEntryPrice()).isEqualByComparingTo("105");
        assertThat(signal.getNotes()).isEqualTo("updated");
        verify(signalRepository).save(signal);
        verify(events).publishEvent(new com.trading.signals.events.SignalCreatedEvent(1L, "TCS", com.trading.signals.events.SignalCreatedEvent.Reason.PRICES_CHANGED));
    }

    @Test
    @DisplayName("update: notes-only edit does not publish a signal event (grace not restarted)")
    void update_notesOnly_noEvent() {
        Signal signal = Signal.builder()
                .id(1L).symbol("TCS")
                .entryPrice(new BigDecimal("100")).stopLoss(new BigDecimal("90"))
                .target(new BigDecimal("120")).riskRewardRatio(new BigDecimal("2.0000"))
                .status(SignalStatus.ACTIVE).source(SignalSource.MANUAL).build();
        when(signalRepository.findById(1L)).thenReturn(Optional.of(signal));
        when(positionRepository.existsBySignalIdAndStatusIn(eq(1L), any())).thenReturn(false);
        when(signalRepository.save(any())).thenReturn(signal);

        signalService.update(1L, new UpdateSignalRequest(new BigDecimal("100.00"), null, null, null, "note"));

        verify(events, never()).publishEvent(any());
    }

    @Test
    @DisplayName("update: signal not found throws")
    void update_signalNotFound_throws() {
        when(signalRepository.findById(99L)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> signalService.update(99L,
                new UpdateSignalRequest(null, null, null, null, null)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Signal not found");
    }

    @Test
    @DisplayName("update: signal with active position throws")
    void update_signalHasActivePosition_throws() {
        Signal signal = Signal.builder().id(1L).status(SignalStatus.ACTIVE).build();
        when(signalRepository.findById(1L)).thenReturn(Optional.of(signal));
        when(positionRepository.existsBySignalIdAndStatusIn(eq(1L), any())).thenReturn(true);

        assertThatThrownBy(() -> signalService.update(1L,
                new UpdateSignalRequest(null, null, null, null, null)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("active or pending position");
    }

    // --- cancel ---

    @Test
    @DisplayName("cancel: ACTIVE signal with no position set to CANCELLED")
    void cancel_activeSignal_setCancelled() {
        Signal signal = Signal.builder().id(1L).status(SignalStatus.ACTIVE)
                .source(SignalSource.MANUAL).build();
        when(signalRepository.findById(1L)).thenReturn(Optional.of(signal));
        when(positionRepository.existsBySignalIdAndStatusIn(eq(1L), any())).thenReturn(false);
        when(signalRepository.save(any())).thenReturn(signal);

        signalService.cancel(1L);

        assertThat(signal.getStatus()).isEqualTo(SignalStatus.CANCELLED);
    }

    @Test
    @DisplayName("cancel: non-ACTIVE signal throws")
    void cancel_nonActiveSignal_throws() {
        Signal signal = Signal.builder().id(2L).status(SignalStatus.EXPIRED).build();
        when(signalRepository.findById(2L)).thenReturn(Optional.of(signal));

        assertThatThrownBy(() -> signalService.cancel(2L))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("not ACTIVE");
    }

    // --- list ---

    @Test
    @DisplayName("list: null status returns all signals")
    void list_nullStatus_returnsAll() {
        Signal s = Signal.builder().id(1L).symbol("X").entryPrice(BigDecimal.TEN)
                .stopLoss(BigDecimal.ONE).target(new BigDecimal("20"))
                .riskRewardRatio(new BigDecimal("1.0000"))
                .source(SignalSource.MANUAL).status(SignalStatus.ACTIVE).build();
        when(signalRepository.findAll()).thenReturn(List.of(s));

        List<SignalResponse> result = signalService.list(null, 1L);

        assertThat(result).hasSize(1);
        verify(signalRepository).findAll();
        verify(signalRepository, never()).findByStatus(any());
    }

    @Test
    @DisplayName("list: with status filters by status")
    void list_withStatus_filtersByStatus() {
        when(signalRepository.findByStatus(SignalStatus.ACTIVE)).thenReturn(List.of());

        signalService.list(SignalStatus.ACTIVE, 1L);

        verify(signalRepository).findByStatus(SignalStatus.ACTIVE);
        verify(signalRepository, never()).findAll();
    }

    // --- personal signals ---

    @Test
    @DisplayName("list shows shared signals and the caller's own personal ones, not other users' personal ones")
    void list_hidesOtherUsersPersonalSignals() {
        Signal shared = Signal.builder().id(1L).symbol("TCS").riskRewardRatio(BigDecimal.ONE)
                .source(SignalSource.GOOGLE_SHEET).status(SignalStatus.ACTIVE).build();
        Signal mine = Signal.builder().id(2L).symbol("INFY").riskRewardRatio(BigDecimal.ONE)
                .source(SignalSource.MANUAL).status(SignalStatus.ACTIVE).ownerUserId(1L).build();
        Signal theirs = Signal.builder().id(3L).symbol("WIPRO").riskRewardRatio(BigDecimal.ONE)
                .source(SignalSource.MANUAL).status(SignalStatus.ACTIVE).ownerUserId(2L).build();
        when(signalRepository.findByStatus(SignalStatus.ACTIVE)).thenReturn(List.of(shared, mine, theirs));

        assertThat(signalService.list(SignalStatus.ACTIVE, 1L)).extracting(SignalResponse::symbol)
                .containsExactly("TCS", "INFY");
        assertThat(signalService.findActiveSignals(1L)).extracting(Signal::getSymbol).containsExactly("TCS", "INFY");
    }

    @Test
    @DisplayName("createPersonal stores the owner and publishes no auto-trade event")
    void createPersonal_ownedNoEvent() {
        when(signalRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));
        CreateSignalRequest req = new CreateSignalRequest(
                "infy", new BigDecimal("100"), new BigDecimal("90"), new BigDecimal("120"), StopLossBasis.DAILY, null);

        SignalResponse result = signalService.createPersonal(req, 7L);

        assertThat(result.personal()).isTrue();
        verify(signalRepository).save(argThat(s -> Long.valueOf(7L).equals(s.getOwnerUserId())));
        verify(events, never()).publishEvent(any());
    }
}
