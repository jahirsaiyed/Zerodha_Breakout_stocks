package com.trading.auth.reset;

import com.trading.auth.RefreshTokenRepository;
import com.trading.notifications.NotificationService;
import com.trading.users.User;
import com.trading.users.UserRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.crypto.password.PasswordEncoder;

import java.time.LocalDateTime;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class PasswordResetServiceTest {

    @Mock UserRepository userRepository;
    @Mock PasswordResetTokenRepository tokenRepository;
    @Mock RefreshTokenRepository refreshTokenRepository;
    @Mock PasswordResetSender sender;
    @Mock NotificationService notificationService;
    @Mock PasswordEncoder passwordEncoder;

    private PasswordResetService service;

    @BeforeEach
    void setUp() {
        service = new PasswordResetService(userRepository, tokenRepository, refreshTokenRepository, sender,
                notificationService, passwordEncoder, "https://app.example.com/");
    }

    private static User user(boolean active) {
        return User.builder().id(7L).name("Demo").email("demo@example.com").passwordHash("old").active(active).build();
    }

    // --- request ---

    @Test
    @DisplayName("request stores only a hash of the token and sends a link that contains the raw token")
    void request_issuesHashedTokenAndSendsLink() {
        User u = user(true);
        when(userRepository.findByEmail("demo@example.com")).thenReturn(Optional.of(u));
        when(tokenRepository.countByUser_IdAndCreatedAtAfter(eq(7L), any())).thenReturn(0L);
        when(sender.send(any(), anyString(), anyLong())).thenReturn(PasswordResetSender.Channel.TELEGRAM);

        service.requestReset("  demo@example.com ");

        ArgumentCaptor<PasswordResetToken> saved = ArgumentCaptor.forClass(PasswordResetToken.class);
        verify(tokenRepository).save(saved.capture());
        ArgumentCaptor<String> link = ArgumentCaptor.forClass(String.class);
        verify(sender).send(eq(u), link.capture(), eq(PasswordResetService.VALID_MINUTES));

        assertThat(link.getValue()).startsWith("https://app.example.com/reset-password?token=");
        String raw = link.getValue().substring(link.getValue().indexOf("token=") + 6);
        assertThat(raw).hasSizeGreaterThanOrEqualTo(40);
        assertThat(saved.getValue().getTokenHash()).isEqualTo(PasswordResetService.sha256(raw)).isNotEqualTo(raw);
        assertThat(saved.getValue().getExpiresAt())
                .isBetween(LocalDateTime.now().plusMinutes(29), LocalDateTime.now().plusMinutes(31));
    }

    @Test
    @DisplayName("request for an unknown email does nothing (and reveals nothing)")
    void request_unknownEmail_noop() {
        when(userRepository.findByEmail("nobody@example.com")).thenReturn(Optional.empty());

        service.requestReset("nobody@example.com");

        verifyNoInteractions(tokenRepository, sender);
    }

    @Test
    @DisplayName("request for a deactivated account does nothing")
    void request_inactiveUser_noop() {
        when(userRepository.findByEmail("demo@example.com")).thenReturn(Optional.of(user(false)));

        service.requestReset("demo@example.com");

        verifyNoInteractions(tokenRepository, sender);
    }

    @Test
    @DisplayName("request is throttled after 3 links in 15 minutes")
    void request_throttled() {
        when(userRepository.findByEmail("demo@example.com")).thenReturn(Optional.of(user(true)));
        when(tokenRepository.countByUser_IdAndCreatedAtAfter(eq(7L), any()))
                .thenReturn((long) PasswordResetService.MAX_REQUESTS_PER_WINDOW);

        service.requestReset("demo@example.com");

        verify(tokenRepository, never()).save(any());
        verifyNoInteractions(sender);
    }

    // --- reset ---

    private PasswordResetToken token(User u, LocalDateTime expiresAt, LocalDateTime usedAt) {
        return PasswordResetToken.builder().id(1L).user(u).tokenHash(PasswordResetService.sha256("raw"))
                .expiresAt(expiresAt).usedAt(usedAt).build();
    }

    @Test
    @DisplayName("reset sets the new password, closes all links and mobile sessions, and tells the user")
    void reset_valid() {
        User u = user(true);
        when(tokenRepository.findByTokenHashWithUser(PasswordResetService.sha256("raw")))
                .thenReturn(Optional.of(token(u, LocalDateTime.now().plusMinutes(10), null)));
        when(passwordEncoder.encode("newpassword1")).thenReturn("hashed");

        service.resetPassword(" raw ", "newpassword1");

        assertThat(u.getPasswordHash()).isEqualTo("hashed");
        verify(userRepository).save(u);
        verify(tokenRepository).markAllUsedForUser(eq(7L), any());
        verify(refreshTokenRepository).revokeAllForUser(7L);
        verify(notificationService).notifyUser(eq(7L), contains("password was just changed"));
    }

    @Test
    @DisplayName("reset still succeeds when the change notice can't be sent")
    void reset_noticeFailure_ignored() {
        User u = user(true);
        when(tokenRepository.findByTokenHashWithUser(any()))
                .thenReturn(Optional.of(token(u, LocalDateTime.now().plusMinutes(10), null)));
        when(passwordEncoder.encode(any())).thenReturn("hashed");
        doThrow(new RuntimeException("telegram down")).when(notificationService).notifyUser(any(), any());

        service.resetPassword("raw", "newpassword1");

        assertThat(u.getPasswordHash()).isEqualTo("hashed");
    }

    @Test
    @DisplayName("reset rejects an expired link")
    void reset_expired() {
        when(tokenRepository.findByTokenHashWithUser(any()))
                .thenReturn(Optional.of(token(user(true), LocalDateTime.now().minusMinutes(1), null)));

        assertThatThrownBy(() -> service.resetPassword("raw", "newpassword1"))
                .isInstanceOf(IllegalArgumentException.class).hasMessage(PasswordResetService.INVALID_LINK);
        verify(userRepository, never()).save(any());
    }

    @Test
    @DisplayName("reset rejects a link that was already used")
    void reset_used() {
        when(tokenRepository.findByTokenHashWithUser(any())).thenReturn(Optional.of(
                token(user(true), LocalDateTime.now().plusMinutes(10), LocalDateTime.now().minusMinutes(2))));

        assertThatThrownBy(() -> service.resetPassword("raw", "newpassword1"))
                .hasMessage(PasswordResetService.INVALID_LINK);
    }

    @Test
    @DisplayName("reset rejects an unknown token and a deactivated account")
    void reset_unknownOrInactive() {
        when(tokenRepository.findByTokenHashWithUser(PasswordResetService.sha256("nope"))).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.resetPassword("nope", "newpassword1"))
                .hasMessage(PasswordResetService.INVALID_LINK);

        when(tokenRepository.findByTokenHashWithUser(PasswordResetService.sha256("raw")))
                .thenReturn(Optional.of(token(user(false), LocalDateTime.now().plusMinutes(10), null)));
        assertThatThrownBy(() -> service.resetPassword("raw", "newpassword1"))
                .hasMessage(PasswordResetService.INVALID_LINK);
        verifyNoInteractions(passwordEncoder);
    }

    // --- admin reset ---

    @Test
    @DisplayName("admin reset sets the new hash, closes open links and mobile sessions, and tells the user")
    void adminReset_setsPasswordAndRevokes() {
        User target = user(true);
        when(userRepository.findById(7L)).thenReturn(Optional.of(target));
        when(passwordEncoder.encode("Temp-pass-123")).thenReturn("new-hash");

        service.resetByAdmin(7L, "admin@example.com", "Temp-pass-123");

        assertThat(target.getPasswordHash()).isEqualTo("new-hash");
        verify(userRepository).save(target);
        verify(tokenRepository).markAllUsedForUser(eq(7L), any(LocalDateTime.class));
        verify(refreshTokenRepository).revokeAllForUser(7L);
        verify(notificationService).notifyUser(eq(7L), contains("administrator"));
    }

    @Test
    @DisplayName("admin reset still succeeds when the change notice cannot be sent")
    void adminReset_notifyFailureIgnored() {
        when(userRepository.findById(7L)).thenReturn(Optional.of(user(true)));
        when(passwordEncoder.encode(anyString())).thenReturn("new-hash");
        doThrow(new RuntimeException("telegram down")).when(notificationService).notifyUser(anyLong(), anyString());

        service.resetByAdmin(7L, "admin@example.com", "Temp-pass-123");

        verify(refreshTokenRepository).revokeAllForUser(7L);
    }

    @Test
    @DisplayName("admin reset refuses an unknown user")
    void adminReset_unknownUser() {
        when(userRepository.findById(99L)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.resetByAdmin(99L, "admin@example.com", "Temp-pass-123"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("not found");
        verify(userRepository, never()).save(any());
    }

    @Test
    @DisplayName("admin cannot reset their own password this way — they must use Change password")
    void adminReset_ownAccountRefused() {
        User self = User.builder().id(7L).email("admin@example.com").passwordHash("old").active(true).build();
        when(userRepository.findById(7L)).thenReturn(Optional.of(self));

        assertThatThrownBy(() -> service.resetByAdmin(7L, "admin@example.com", "Temp-pass-123"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Change password");
        verify(userRepository, never()).save(any());
        verifyNoInteractions(refreshTokenRepository);
    }
}
