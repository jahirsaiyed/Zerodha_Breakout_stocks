package com.trading.zerodha;

import com.trading.broker.BrokerAdapterFactory;
import com.trading.broker.ZerodhaProperties;
import com.trading.common.EncryptionUtil;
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

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class ZerodhaAuthServiceTest {

    @Mock ZerodhaProperties props;
    @Mock BrokerAdapterFactory brokerAdapterFactory;
    @Mock EncryptionUtil encryptionUtil;
    @Mock UserConfigRepository userConfigRepository;
    @Mock org.springframework.context.ApplicationEventPublisher events;
    @InjectMocks ZerodhaAuthService zerodhaAuthService;

    private UserConfig baseConfig() {
        User user = User.builder().id(1L).build();
        return UserConfig.builder().user(user).zerodhaConnected(false).build();
    }

    @Test
    @DisplayName("initiate: server API key not configured → throws")
    void initiate_noServerApiKey_throws() {
        when(userConfigRepository.findByUser_Id(1L)).thenReturn(Optional.of(baseConfig()));
        when(props.getApiKey()).thenReturn(null);

        assertThatThrownBy(() -> zerodhaAuthService.initiate(1L))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("API key");
    }

    @Test
    @DisplayName("initiate: server API key configured → returns nonce and Zerodha login URL")
    void initiate_withServerApiKey_returnsNonceAndUrl() {
        when(userConfigRepository.findByUser_Id(1L)).thenReturn(Optional.of(baseConfig()));
        when(props.getApiKey()).thenReturn("serverApiKey");
        when(props.getLoginBaseUrl()).thenReturn("https://kite.zerodha.com/connect/login?v=3&api_key=");

        ZerodhaAuthService.OAuthInitResult result = zerodhaAuthService.initiate(1L);

        assertThat(result.nonce()).isNotBlank();
        assertThat(result.loginUrl()).contains("serverApiKey");
    }

    @Test
    @DisplayName("complete: unknown nonce → throws IllegalStateException")
    void complete_invalidNonce_throws() {
        assertThatThrownBy(() -> zerodhaAuthService.complete("bad-nonce", "requestToken"))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("not found");
    }

    @Test
    @DisplayName("complete: valid nonce → exchanges token and marks connected")
    void complete_success_storesEncryptedAccessToken() {
        // Seed a nonce via initiate()
        when(userConfigRepository.findByUser_Id(1L)).thenReturn(Optional.of(baseConfig()));
        when(props.getApiKey()).thenReturn("serverApiKey");
        when(props.getLoginBaseUrl()).thenReturn("https://kite.zerodha.com/connect/login?v=3&api_key=");
        ZerodhaAuthService.OAuthInitResult init = zerodhaAuthService.initiate(1L);

        // Setup for complete()
        UserConfig config = baseConfig();
        when(userConfigRepository.findByUser_Id(1L)).thenReturn(Optional.of(config));
        when(props.getApiKey()).thenReturn("serverApiKey");
        when(props.getApiSecret()).thenReturn("serverApiSecret");
        when(brokerAdapterFactory.exchangeToken("serverApiKey", "serverApiSecret", "reqToken123"))
                .thenReturn(new com.trading.broker.KiteSession("accessToken", "AB1234"));
        when(encryptionUtil.encrypt("accessToken")).thenReturn("encryptedAccessToken");

        zerodhaAuthService.complete(init.nonce(), "reqToken123");

        assertThat(config.getZerodhaConnected()).isTrue();
        assertThat(config.getZerodhaAccessToken()).isEqualTo("encryptedAccessToken");
        assertThat(config.getZerodhaUserId()).isEqualTo("AB1234");
        verify(userConfigRepository).save(config);
        verify(events).publishEvent(new com.trading.zerodha.events.ZerodhaConnectedEvent(1L));
    }

    @Test
    @DisplayName("isConnected: connected=true and access token present → returns true")
    void isConnected_trueWhenConnectedAndHasToken() {
        UserConfig config = baseConfig();
        config.setZerodhaConnected(true);
        config.setZerodhaAccessToken("someToken");
        when(userConfigRepository.findByUser_Id(1L)).thenReturn(Optional.of(config));

        assertThat(zerodhaAuthService.isConnected(1L)).isTrue();
    }

    @Test
    @DisplayName("isConnected: connected=false → returns false")
    void isConnected_falseWhenDisconnected() {
        when(userConfigRepository.findByUser_Id(1L)).thenReturn(Optional.of(baseConfig()));

        assertThat(zerodhaAuthService.isConnected(1L)).isFalse();
    }

    /** Runs initiate + complete for user 1 whose config is {@code config}, with Kite saying {@code kiteId}. */
    private void completeAs(UserConfig config, String kiteId) {
        when(userConfigRepository.findByUser_Id(1L)).thenReturn(Optional.of(config));
        when(props.getApiKey()).thenReturn("serverApiKey");
        when(props.getApiSecret()).thenReturn("serverApiSecret");
        when(props.getLoginBaseUrl()).thenReturn("https://kite.zerodha.com/connect/login?v=3&api_key=");
        String nonce = zerodhaAuthService.initiate(1L).nonce();
        when(brokerAdapterFactory.exchangeToken(anyString(), anyString(), anyString()))
                .thenReturn(new com.trading.broker.KiteSession("accessToken", kiteId));
        zerodhaAuthService.complete(nonce, "req");
    }

    @Test
    @DisplayName("complete refuses a different Zerodha account than the one this user connected")
    void complete_differentAccount_refused() {
        UserConfig config = baseConfig();
        config.setZerodhaUserId("AB1234");

        assertThatThrownBy(() -> completeAs(config, "XY9999"))
                .isInstanceOf(com.trading.zerodha.ZerodhaAccountMismatchException.class)
                .hasMessageContaining("Disconnect in Settings first");
        assertThat(config.getZerodhaUserId()).isEqualTo("AB1234");
        verify(userConfigRepository, never()).save(any());
        verify(events, never()).publishEvent(any());
    }

    @Test
    @DisplayName("complete refuses a Zerodha account already connected to another app user")
    void complete_accountOfAnotherUser_refused() {
        UserConfig other = UserConfig.builder()
                .user(com.trading.users.User.builder().id(2L).build()).zerodhaUserId("XY9999").build();
        when(userConfigRepository.findByZerodhaUserId("XY9999")).thenReturn(Optional.of(other));

        assertThatThrownBy(() -> completeAs(baseConfig(), "XY9999"))
                .isInstanceOf(com.trading.zerodha.ZerodhaAccountMismatchException.class)
                .hasMessageContaining("another app user");
        verify(userConfigRepository, never()).save(any());
    }

    @Test
    @DisplayName("complete refuses a session that doesn't name its Zerodha account")
    void complete_noKiteUserId_refused() {
        assertThatThrownBy(() -> completeAs(baseConfig(), ""))
                .isInstanceOf(IllegalStateException.class);
        verify(userConfigRepository, never()).save(any());
    }

    @Test
    @DisplayName("complete accepts the same account again (daily reconnect)")
    void complete_sameAccount_ok() {
        UserConfig config = baseConfig();
        config.setZerodhaUserId("AB1234");
        when(encryptionUtil.encrypt("accessToken")).thenReturn("enc");
        when(userConfigRepository.findByZerodhaUserId("AB1234")).thenReturn(Optional.of(config));

        completeAs(config, "AB1234");

        assertThat(config.getZerodhaConnected()).isTrue();
        verify(userConfigRepository).save(config);
    }

    @Test
    @DisplayName("disconnect: clears access token and sets connected=false")
    void disconnect_clearsTokenAndSetsConnectedFalse() {
        UserConfig config = baseConfig();
        config.setZerodhaAccessToken("someToken");
        config.setZerodhaConnected(true);
        when(userConfigRepository.findByUser_Id(1L)).thenReturn(Optional.of(config));

        config.setZerodhaUserId("AB1234");
        zerodhaAuthService.disconnect(1L);

        assertThat(config.getZerodhaUserId()).isNull();
        assertThat(config.getZerodhaAccessToken()).isNull();
        assertThat(config.getZerodhaConnected()).isFalse();
        verify(userConfigRepository).save(config);
    }

    @Test
    @DisplayName("generateTotp: no TOTP secret configured → returns null")
    void generateTotp_noTotpSecret_returnsNull() {
        UserConfig config = baseConfig();
        config.setZerodhaTotpSecret(null);
        when(userConfigRepository.findByUser_Id(1L)).thenReturn(Optional.of(config));

        assertThat(zerodhaAuthService.generateTotp(1L)).isNull();
    }
}
