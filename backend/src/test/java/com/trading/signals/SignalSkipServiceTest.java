package com.trading.signals;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class SignalSkipServiceTest {

    @Mock SignalSkipRepository skipRepository;
    @Mock SignalRepository signalRepository;
    @InjectMocks SignalSkipService service;

    private static Signal signal(long id, SignalStatus status) {
        return Signal.builder().id(id).symbol("INFY").status(status).build();
    }

    @Test
    @DisplayName("skip stores a per-user skip for an ACTIVE signal and returns it")
    void skip_active_saves() {
        when(signalRepository.findById(45L)).thenReturn(Optional.of(signal(45L, SignalStatus.ACTIVE)));

        Signal result = service.skip(1L, 45L);

        assertThat(result.getId()).isEqualTo(45L);
        verify(skipRepository).save(argThat(s -> s.getUserId() == 1L && s.getSignalId() == 45L));
    }

    @Test
    @DisplayName("skip is idempotent")
    void skip_alreadySkipped_noDuplicate() {
        when(signalRepository.findById(45L)).thenReturn(Optional.of(signal(45L, SignalStatus.ACTIVE)));
        when(skipRepository.existsById(new SignalSkip.Key(1L, 45L))).thenReturn(true);

        service.skip(1L, 45L);

        verify(skipRepository, never()).save(any());
    }

    @Test
    @DisplayName("skip rejects a missing or non-ACTIVE signal")
    void skip_notActive_throws() {
        when(signalRepository.findById(9L)).thenReturn(Optional.empty());
        when(signalRepository.findById(10L)).thenReturn(Optional.of(signal(10L, SignalStatus.CANCELLED)));

        assertThatThrownBy(() -> service.skip(1L, 9L)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.skip(1L, 10L)).isInstanceOf(IllegalArgumentException.class);
        verify(skipRepository, never()).save(any());
    }

    @Test
    @DisplayName("unskip deletes the user's skip")
    void unskip_deletes() {
        service.unskip(1L, 45L);
        verify(skipRepository).deleteById(new SignalSkip.Key(1L, 45L));
    }

    @Test
    @DisplayName("skippedSignalIds returns the user's skipped ids")
    void skippedIds() {
        when(skipRepository.findSignalIdsByUserId(1L)).thenReturn(Set.of(45L, 46L));
        assertThat(service.skippedSignalIds(1L)).containsExactlyInAnyOrder(45L, 46L);
    }
}
