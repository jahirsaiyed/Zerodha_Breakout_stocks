package com.trading.auth.reset;

import com.trading.common.EncryptionUtil;
import com.trading.notifications.EmailService;
import com.trading.notifications.TelegramApiClient;
import com.trading.users.User;
import com.trading.users.UserConfig;
import com.trading.users.UserConfigRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/**
 * Delivers a reset link: to the user's own Telegram bot when one is connected,
 * otherwise (or if Telegram fails) by email.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class PasswordResetSender {

    public enum Channel { TELEGRAM, EMAIL, NONE }

    static final String EMAIL_SUBJECT = "Reset your Breakout password";
    /** Mailjet echoes this back in delivery events, so bounces of reset emails are recognisable. */
    static final String EMAIL_CUSTOM_ID = "password-reset";

    private final UserConfigRepository userConfigRepository;
    private final TelegramApiClient telegramClient;
    private final EncryptionUtil encryptionUtil;
    private final EmailService emailService;

    public Channel send(User user, String link, long validMinutes) {
        String text = message(link, validMinutes);
        if (sendTelegram(user, text)) return Channel.TELEGRAM;
        if (emailService.send(user.getEmail(), EMAIL_SUBJECT, text, EMAIL_CUSTOM_ID)) return Channel.EMAIL;
        return Channel.NONE;
    }

    private boolean sendTelegram(User user, String text) {
        UserConfig cfg = userConfigRepository.findByUser_Id(user.getId()).orElse(null);
        if (cfg == null || cfg.getTelegramBotToken() == null
                || cfg.getTelegramChatId() == null || cfg.getTelegramChatId().isBlank()) {
            return false;
        }
        try {
            String token = encryptionUtil.decrypt(cfg.getTelegramBotToken());
            return telegramClient.sendMessage(token, cfg.getTelegramChatId(), text) != null;
        } catch (RuntimeException e) {
            log.warn("[RESET] Telegram delivery failed for userId={}: {}", user.getId(), e.getMessage());
            return false;
        }
    }

    static String message(String link, long validMinutes) {
        return "Someone asked to reset your Breakout password.\n\n"
                + "Open this link to choose a new one (it works once, for " + validMinutes + " minutes):\n"
                + link + "\n\n"
                + "If this wasn't you, ignore this message — your password stays the same.";
    }
}
