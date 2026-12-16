package com.trading.autopilot;

import com.trading.portfolio.PortfolioEngine;
import com.trading.signals.*;
import com.trading.users.User;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class AutopilotCommandsTest {

    @Mock SignalSkipService skipService;
    @Mock PositionRepository positionRepository;
    @Mock PortfolioEngine engine;
    @InjectMocks AutopilotCommands commands;

    private static Position position(long id, long userId, PositionStatus status) {
        return Position.builder().id(id).symbol("INFY").status(status)
                .user(User.builder().id(userId).build()).build();
    }

    @Test
    @DisplayName("/skip 45 skips the signal for this user")
    void skip_ok() {
        when(skipService.skip(1L, 45L)).thenReturn(Signal.builder().id(45L).symbol("INFY").build());
        assertThat(commands.skip(1L, "45")).contains("Skipped #45 INFY").contains("/unskip 45");
    }

    @Test
    @DisplayName("/skip with a bad or missing number explains usage; unknown signal says so")
    void skip_badInput() {
        assertThat(commands.skip(1L, "")).contains("Usage: /skip");
        assertThat(commands.skip(1L, "abc")).contains("Usage: /skip");
        when(skipService.skip(1L, 9L)).thenThrow(new IllegalArgumentException("No active signal #9"));
        assertThat(commands.skip(1L, "9")).contains("No active signal #9");
    }

    @Test
    @DisplayName("/unskip 45 removes the skip")
    void unskip_ok() {
        assertThat(commands.unskip(1L, "45")).contains("#45");
        verify(skipService).unskip(1L, 45L);
    }

    @Test
    @DisplayName("/cancel cancels this user's pending entry")
    void cancel_ok() {
        when(positionRepository.findById(10L)).thenReturn(Optional.of(position(10, 1, PositionStatus.PENDING_ENTRY)));
        assertThat(commands.cancel(1L, "10")).contains("Cancelled").contains("INFY");
        verify(engine).cancelPendingPosition(10L);
    }

    @Test
    @DisplayName("/cancel refuses another user's position without revealing it")
    void cancel_otherUser_refused() {
        when(positionRepository.findById(10L)).thenReturn(Optional.of(position(10, 2, PositionStatus.PENDING_ENTRY)));
        assertThat(commands.cancel(1L, "10")).contains("No unfilled order #10");
        verify(engine, never()).cancelPendingPosition(anyLong());
    }

    @Test
    @DisplayName("/cancel on a filled position says it's too late")
    void cancel_filled_refused() {
        when(positionRepository.findById(10L)).thenReturn(Optional.of(position(10, 1, PositionStatus.ACTIVE)));
        assertThat(commands.cancel(1L, "10")).contains("already filled");
        verify(engine, never()).cancelPendingPosition(anyLong());
    }

    @Test
    @DisplayName("/cancel reports an engine failure instead of throwing")
    void cancel_engineFails() {
        when(positionRepository.findById(10L)).thenReturn(Optional.of(position(10, 1, PositionStatus.PENDING_ENTRY)));
        doThrow(new IllegalStateException("broker down")).when(engine).cancelPendingPosition(10L);
        assertThat(commands.cancel(1L, "10")).contains("Couldn't cancel");
    }
}
