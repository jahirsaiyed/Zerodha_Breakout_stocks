package com.trading.portfolio.ignored;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class IgnoredHoldingServiceTest {

    @Mock IgnoredHoldingRepository repository;
    @InjectMocks IgnoredHoldingService service;

    @Test
    @DisplayName("ignore upper-cases and trims, then inserts idempotently")
    void ignore_normalises() {
        assertThat(service.ignore(1L, "  m&m ")).isEqualTo("M&M");
        verify(repository).insertIfAbsent(1L, "M&M");
    }

    @Test
    @DisplayName("ignore rejects blanks, spaces, odd characters and over-long symbols")
    void ignore_rejectsBadSymbols() {
        for (String bad : new String[]{null, "", "  ", "IN FY", "INFY;DROP", "A".repeat(41)}) {
            assertThatThrownBy(() -> service.ignore(1L, bad)).isInstanceOf(IllegalArgumentException.class);
        }
        verify(repository, never()).insertIfAbsent(anyLong(), anyString());
    }

    @Test
    @DisplayName("unignore deletes the normalised key")
    void unignore_deletes() {
        assertThat(service.unignore(1L, "infy")).isEqualTo("INFY");
        verify(repository).deleteById(new IgnoredHolding.Key(1L, "INFY"));
    }

    @Test
    void ignore_refusesBeyondTheCap() {
        java.util.List<String> full = java.util.stream.IntStream.range(0, IgnoredHoldingService.MAX_IGNORED)
                .mapToObj(i -> "S" + i).toList();
        org.mockito.Mockito.when(repository.findSymbolsByUserId(1L)).thenReturn(full);

        org.assertj.core.api.Assertions.assertThatThrownBy(() -> service.ignore(1L, "INFY"))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("at most 200");
        org.assertj.core.api.Assertions.assertThat(service.ignore(1L, "s5")).isEqualTo("S5"); // already there: fine
    }
}
