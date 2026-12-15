package com.trading.signals;

import com.trading.signals.dto.BulkSignalResult;
import com.trading.signals.dto.UpdateSignalRequest;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class SignalBulkServiceTest {

    @Mock SignalService signalService;
    @Mock SignalRepository signalRepository;
    @InjectMocks SignalBulkService bulkService;

    private static Signal signal(long id, String symbol) {
        return Signal.builder().id(id).symbol(symbol).build();
    }

    @Test
    @DisplayName("cancel cancels every signal and keeps going after one is refused")
    void cancel_reportsPerSignal() {
        when(signalRepository.findAllById(List.of(1L, 2L, 3L)))
                .thenReturn(List.of(signal(1, "TCS"), signal(2, "INFY"), signal(3, "WIPRO")));
        when(signalService.cancel(1L)).thenReturn(null);
        when(signalService.cancel(3L)).thenReturn(null);
        when(signalService.cancel(2L)).thenThrow(
                new IllegalArgumentException("Signal 2 has an active or pending position — cannot modify"));

        BulkSignalResult result = bulkService.cancel(List.of(1L, 2L, 3L));

        assertThat(result.results()).containsExactly(
                BulkSignalResult.Item.ok(1L, "TCS"),
                BulkSignalResult.Item.failed(2L, "INFY", "Signal 2 has an active or pending position — cannot modify"),
                BulkSignalResult.Item.ok(3L, "WIPRO"));
        verify(signalService).cancel(1L);
        verify(signalService).cancel(3L);
    }

    @Test
    @DisplayName("cancel acts once per id when the selection repeats one")
    void cancel_dropsDuplicateIds() {
        when(signalRepository.findAllById(List.of(1L, 1L))).thenReturn(List.of(signal(1, "TCS")));

        BulkSignalResult result = bulkService.cancel(List.of(1L, 1L));

        assertThat(result.results()).hasSize(1);
        verify(signalService, times(1)).cancel(1L);
    }

    @Test
    @DisplayName("cancel reports an unknown id without a symbol")
    void cancel_unknownId() {
        when(signalRepository.findAllById(List.of(9L))).thenReturn(List.of());
        when(signalService.cancel(9L)).thenThrow(new IllegalArgumentException("Signal not found: 9"));

        BulkSignalResult result = bulkService.cancel(List.of(9L));

        assertThat(result.results()).containsExactly(
                BulkSignalResult.Item.failed(9L, null, "Signal not found: 9"));
    }

    @Test
    @DisplayName("cancel hides the message of an unexpected error")
    void cancel_unexpectedErrorIsGeneric() {
        when(signalRepository.findAllById(List.of(1L))).thenReturn(List.of(signal(1, "TCS")));
        when(signalService.cancel(1L)).thenThrow(new RuntimeException("connection reset by db-host-7"));

        BulkSignalResult result = bulkService.cancel(List.of(1L));

        assertThat(result.results().get(0).ok()).isFalse();
        assertThat(result.results().get(0).error()).isEqualTo(BulkRunner.UNEXPECTED_ERROR);
    }

    @Test
    @DisplayName("setClosingBasis changes only the basis on each signal")
    void setClosingBasis_updatesBasisOnly() {
        when(signalRepository.findAllById(List.of(1L, 2L)))
                .thenReturn(List.of(signal(1, "TCS"), signal(2, "INFY")));

        BulkSignalResult result = bulkService.setClosingBasis(List.of(1L, 2L), StopLossBasis.WEEKLY);

        ArgumentCaptor<UpdateSignalRequest> req = ArgumentCaptor.forClass(UpdateSignalRequest.class);
        verify(signalService).update(eq(1L), req.capture());
        verify(signalService).update(eq(2L), any());
        assertThat(req.getValue()).isEqualTo(new UpdateSignalRequest(null, null, null, StopLossBasis.WEEKLY, null));
        assertThat(result.results()).allMatch(BulkSignalResult.Item::ok);
    }
}
