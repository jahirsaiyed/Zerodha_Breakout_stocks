package com.trading.auth.reset;

import com.trading.common.EncryptionUtil;
import com.trading.notifications.EmailService;
import com.trading.notifications.TelegramApiClient;
import com.trading.users.User;
import com.trading.users.UserConfig;
import com.trading.users.UserConfigRepository;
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
class PasswordResetSenderTest {

    @Mock UserConfigRepository userConfigRepository;
    @Mock TelegramApiClient telegramClient;
    @Mock EncryptionUtil encryptionUtil;
    @Mock EmailService emailService;
    @InjectMocks PasswordResetSender sender;

    private static final User USER = User.builder().id(7L).email("demo@example.com").build();
    private static final String LINK = "https://app.example.com/reset-password?token=abc";

    private void withBot() {
        UserConfig cfg = UserConfig.builder().user(USER).telegramBotToken("enc").telegramChatId("123").build();
        when(userConfigRepository.findByUser_Id(7L)).thenReturn(Optional.of(cfg));
        when(encryptionUtil.decrypt("enc")).thenReturn("bot-token");
    }

    @Test
    @DisplayName("uses the user's Telegram bot when connected")
    void telegramFirst() {
        withBot();
        when(telegramClient.sendMessage(eq("bot-token"), eq("123"), contains(LINK))).thenReturn("123");

        assertThat(sender.send(USER, LINK, 30)).isEqualTo(PasswordResetSender.Channel.TELEGRAM);
        verifyNoInteractions(emailService);
    }

    @Test
    @DisplayName("falls back to email when Telegram delivery fails")
    void telegramFails_email() {
        withBot();
        when(telegramClient.sendMessage(any(), any(), any())).thenReturn(null);
        when(emailService.send(eq("demo@example.com"), eq(PasswordResetSender.EMAIL_SUBJECT), contains(LINK),
                eq(PasswordResetSender.EMAIL_CUSTOM_ID)))
                .thenReturn(true);

        assertThat(sender.send(USER, LINK, 30)).isEqualTo(PasswordResetSender.Channel.EMAIL);
    }

    @Test
    @DisplayName("emails users without a Telegram bot")
    void noBot_email() {
        when(userConfigRepository.findByUser_Id(7L)).thenReturn(Optional.empty());
        when(emailService.send(any(), any(), any(), any())).thenReturn(true);

        assertThat(sender.send(USER, LINK, 30)).isEqualTo(PasswordResetSender.Channel.EMAIL);
        verifyNoInteractions(telegramClient);
    }

    @Test
    @DisplayName("reports NONE when neither channel works")
    void nothingWorks_none() {
        when(userConfigRepository.findByUser_Id(7L)).thenReturn(Optional.of(UserConfig.builder().user(USER).build()));
        when(emailService.send(any(), any(), any(), any())).thenReturn(false);

        assertThat(sender.send(USER, LINK, 30)).isEqualTo(PasswordResetSender.Channel.NONE);
    }

    @Test
    @DisplayName("message carries the link and its lifetime")
    void message_text() {
        assertThat(PasswordResetSender.message(LINK, 30)).contains(LINK).contains("30 minutes")
                .contains("If this wasn't you");
    }
}
