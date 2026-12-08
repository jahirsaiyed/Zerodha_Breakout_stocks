package com.trading.auth.reset;

import com.trading.auth.RefreshTokenRepository;
import com.trading.notifications.NotificationService;
import com.trading.users.User;
import com.trading.users.UserRepository;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Async;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.LocalDateTime;
import java.util.Base64;
import java.util.HexFormat;

/**
 * "Forgot password": issues a one-time link and resets the password with it.
 * Requests never reveal whether an account exists; the work runs in the background so
 * the response is the same and equally fast either way.
 */
@Slf4j
@Service
public class PasswordResetService {

    static final long VALID_MINUTES = 30;
    static final int MAX_REQUESTS_PER_WINDOW = 3;
    static final long REQUEST_WINDOW_MINUTES = 15;
    static final String INVALID_LINK = "This reset link is invalid or has expired. Please request a new one.";
    private static final int TOKEN_BYTES = 32;

    private final UserRepository userRepository;
    private final PasswordResetTokenRepository tokenRepository;
    private final RefreshTokenRepository refreshTokenRepository;
    private final PasswordResetSender sender;
    private final NotificationService notificationService;
    private final PasswordEncoder passwordEncoder;
    private final String frontendUrl;
    private final SecureRandom random = new SecureRandom();

    public PasswordResetService(UserRepository userRepository, PasswordResetTokenRepository tokenRepository,
                                RefreshTokenRepository refreshTokenRepository, PasswordResetSender sender,
                                NotificationService notificationService, PasswordEncoder passwordEncoder,
                                @Value("${app.frontend-url}") String frontendUrl) {
        this.userRepository = userRepository;
        this.tokenRepository = tokenRepository;
        this.refreshTokenRepository = refreshTokenRepository;
        this.sender = sender;
        this.notificationService = notificationService;
        this.passwordEncoder = passwordEncoder;
        this.frontendUrl = frontendUrl.replaceAll("/+$", "");
    }

    @Async
    @Transactional
    public void requestReset(String email) {
        userRepository.findByEmail(email.trim())
                .filter(User::getActive)
                .ifPresentOrElse(this::issue, () -> log.info("[RESET] request for an unknown or inactive account"));
    }

    private void issue(User user) {
        LocalDateTime now = LocalDateTime.now();
        long recent = tokenRepository.countByUser_IdAndCreatedAtAfter(
                user.getId(), now.minusMinutes(REQUEST_WINDOW_MINUTES));
        if (recent >= MAX_REQUESTS_PER_WINDOW) {
            log.warn("[RESET] too many requests for userId={} — not sending another link", user.getId());
            return;
        }
        String rawToken = newToken();
        tokenRepository.save(PasswordResetToken.builder()
                .user(user)
                .tokenHash(sha256(rawToken))
                .expiresAt(now.plusMinutes(VALID_MINUTES))
                .build());
        String link = frontendUrl + "/reset-password?token=" + rawToken;
        PasswordResetSender.Channel channel = sender.send(user, link, VALID_MINUTES);
        if (channel == PasswordResetSender.Channel.NONE) {
            log.warn("[RESET] no way to reach userId={}: no Telegram bot connected and Mailjet email not configured or failed",
                    user.getId());
        } else {
            log.info("[RESET] link sent to userId={} via {}", user.getId(), channel);
        }
    }

    /** Sets a new password from a valid link, then closes every open link and mobile session. */
    @Transactional
    public void resetPassword(String rawToken, String newPassword) {
        LocalDateTime now = LocalDateTime.now();
        PasswordResetToken token = tokenRepository.findByTokenHashWithUser(sha256(rawToken.trim()))
                .filter(t -> t.isUsable(now))
                .filter(t -> Boolean.TRUE.equals(t.getUser().getActive()))
                .orElseThrow(() -> new IllegalArgumentException(INVALID_LINK));

        User user = token.getUser();
        user.setPasswordHash(passwordEncoder.encode(newPassword));
        userRepository.save(user);
        tokenRepository.markAllUsedForUser(user.getId(), now);
        refreshTokenRepository.revokeAllForUser(user.getId());
        log.info("[RESET] password reset for userId={}", user.getId());

        notifyChanged(user, "Your Breakout password was just changed. If this wasn't you, contact your administrator.");
    }

    /**
     * An admin sets a new password for another user — for someone who has no Telegram bot and no
     * email, or is locked out. Closes every open reset link and mobile session, and tells the user.
     * Admins change their own password with Change password, which asks for the current one.
     */
    @Transactional
    public void resetByAdmin(Long userId, String adminEmail, String newPassword) {
        User user = userRepository.findById(userId)
                .orElseThrow(() -> new IllegalArgumentException("User not found: " + userId));
        if (user.getEmail().equalsIgnoreCase(adminEmail)) {
            throw new IllegalArgumentException("Use Change password in Settings to change your own password");
        }
        user.setPasswordHash(passwordEncoder.encode(newPassword));
        userRepository.save(user);
        tokenRepository.markAllUsedForUser(user.getId(), LocalDateTime.now());
        refreshTokenRepository.revokeAllForUser(user.getId());
        log.info("[RESET] password for userId={} reset by an admin", user.getId());
        notifyChanged(user, "Your Breakout password was reset by an administrator. "
                + "Sign in with the new password they give you, then change it in Settings.");
    }

    private void notifyChanged(User user, String message) {
        try {
            notificationService.notifyUser(user.getId(), message);
        } catch (RuntimeException e) {
            log.warn("[RESET] could not send change notice to userId={}: {}", user.getId(), e.getMessage());
        }
    }

    private String newToken() {
        byte[] bytes = new byte[TOKEN_BYTES];
        random.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    static String sha256(String input) {
        try {
            byte[] hash = MessageDigest.getInstance("SHA-256").digest(input.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(hash);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 unavailable", e);
        }
    }
}
