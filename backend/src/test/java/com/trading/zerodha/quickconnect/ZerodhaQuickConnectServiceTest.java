package com.trading.zerodha.quickconnect;

import com.trading.users.User;
import com.trading.users.UserRepository;
import com.trading.zerodha.ZerodhaAuthService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import java.time.*;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class ZerodhaQuickConnectServiceTest {

    private static final LocalDateTime NOW = LocalDateTime.of(2026, 12, 17, 8, 0);
    private static final String RAW = "raw-token-abc";

    @Mock ZerodhaConnectTokenRepository tokens;
    @Mock UserRepository users;
    @Mock ZerodhaAuthService auth;

    private ZerodhaQuickConnectService service;

    @BeforeEach
    void setUp() {
        Clock clock = Clock.fixed(NOW.atZone(ZoneId.of("UTC")).toInstant(), ZoneId.of("UTC"));
        service = new ZerodhaQuickConnectService(tokens, users, auth, "https://app.example.com/", clock);
        when(users.findById(7L)).thenReturn(Optional.of(User.builder().id(7L).name("Jahir Saiyed").active(true).build()));
    }

    private void stored(LocalDateTime expiresAt, LocalDateTime usedAt) {
        when(tokens.findByTokenHash(ZerodhaQuickConnectService.sha256(RAW))).thenReturn(Optional.of(
                ZerodhaConnectToken.builder().userId(7L).tokenHash(ZerodhaQuickConnectService.sha256(RAW))
                        .expiresAt(expiresAt).usedAt(usedAt).build()));
    }

    @Test
    @DisplayName("issueLink stores only the hash, valid 30 min, and returns the page link")
    void issueLink_storesHash() {
        String link = service.issueLink(7L);

        assertThat(link).startsWith("https://app.example.com/zerodha/quick-connect#t=");
        String raw = link.substring(link.indexOf("t=") + 2);
        assertThat(raw).hasSizeGreaterThanOrEqualTo(43);
        ArgumentCaptor<ZerodhaConnectToken> saved = ArgumentCaptor.forClass(ZerodhaConnectToken.class);
        verify(tokens).save(saved.capture());
        assertThat(saved.getValue().getTokenHash()).isEqualTo(ZerodhaQuickConnectService.sha256(raw)).isNotEqualTo(raw);
        assertThat(saved.getValue().getExpiresAt()).isEqualTo(NOW.plusMinutes(30));
        assertThat(saved.getValue().getUserId()).isEqualTo(7L);
    }

    @Test
    @DisplayName("currentTotp returns the code without using the link up")
    void totp_valid_returnsCode() {
        stored(NOW.plusMinutes(10), null);
        when(auth.generateTotp(7L)).thenReturn("123456");

        assertThat(service.currentTotp(RAW))
                .isEqualTo(new ZerodhaQuickConnectService.TotpView("123456", "Ja***"));
        verify(tokens, never()).consume(anyString(), any());
    }

    @Test
    @DisplayName("currentTotp: no TOTP secret stored → empty")
    void totp_noSecret_empty() {
        stored(NOW.plusMinutes(10), null);
        assertThat(service.currentTotp(RAW).code()).isNull();
    }

    @Test
    @DisplayName("currentTotp still works up to 10 min after the link was used, then stops")
    void totp_afterUse_window() {
        stored(NOW.plusMinutes(10), NOW.minusMinutes(9));
        when(auth.generateTotp(7L)).thenReturn("123456");
        assertThat(service.currentTotp(RAW).code()).isEqualTo("123456");

        stored(NOW.plusMinutes(10), NOW.minusMinutes(11));
        assertThatThrownBy(() -> service.currentTotp(RAW)).isInstanceOf(InvalidQuickConnectLinkException.class);
    }

    @Test
    @DisplayName("currentTotp refuses expired, unknown and blank links, and inactive users")
    void totp_refusals() {
        stored(NOW.minusSeconds(1), null);
        assertThatThrownBy(() -> service.currentTotp(RAW)).isInstanceOf(InvalidQuickConnectLinkException.class);
        assertThatThrownBy(() -> service.currentTotp("other")).isInstanceOf(InvalidQuickConnectLinkException.class);
        assertThatThrownBy(() -> service.currentTotp(" ")).isInstanceOf(InvalidQuickConnectLinkException.class);

        stored(NOW.plusMinutes(10), null);
        when(users.findById(7L)).thenReturn(Optional.of(User.builder().id(7L).active(false).build()));
        assertThatThrownBy(() -> service.currentTotp(RAW)).isInstanceOf(InvalidQuickConnectLinkException.class);
        verify(auth, never()).generateTotp(anyLong());
    }

    @Test
    @DisplayName("start uses the link up once and starts Kite login for its user")
    void start_consumesAndInitiates() {
        stored(NOW.plusMinutes(10), null);
        when(tokens.consume(ZerodhaQuickConnectService.sha256(RAW), NOW)).thenReturn(1);
        ZerodhaAuthService.OAuthInitResult init = new ZerodhaAuthService.OAuthInitResult("nonce", "https://kite/login");
        when(auth.initiate(7L)).thenReturn(init);

        assertThat(service.start(RAW)).isEqualTo(init);
    }

    @Test
    @DisplayName("start refuses a link that was already used (consume updates nothing)")
    void start_alreadyUsed_refused() {
        stored(NOW.plusMinutes(10), NOW.minusMinutes(1));
        when(tokens.consume(anyString(), any())).thenReturn(0);

        assertThatThrownBy(() -> service.start(RAW)).isInstanceOf(InvalidQuickConnectLinkException.class);
    }

    @Test
    @DisplayName("start doesn't use the link up when Kite login can't be started")
    void start_initiateFails_linkKept() {
        stored(NOW.plusMinutes(10), null);
        when(auth.initiate(7L)).thenThrow(new IllegalStateException("API key missing"));

        assertThatThrownBy(() -> service.start(RAW)).isInstanceOf(IllegalStateException.class);
        verify(tokens, never()).consume(anyString(), any());
    }

    @Test
    @DisplayName("browser binding is per link and never equals the link itself")
    void browserBinding_perLink() {
        assertThat(ZerodhaQuickConnectService.browserBinding("a"))
                .isEqualTo(ZerodhaQuickConnectService.browserBinding(" a "))
                .isNotEqualTo(ZerodhaQuickConnectService.browserBinding("b"))
                .isNotEqualTo(ZerodhaQuickConnectService.sha256("a"));
    }

    @Test
    @DisplayName("start refuses an unknown link and an inactive user without using anything up")
    void start_unknownOrInactive_refused() {
        assertThatThrownBy(() -> service.start("nope")).isInstanceOf(InvalidQuickConnectLinkException.class);

        stored(NOW.plusMinutes(10), null);
        when(users.findById(7L)).thenReturn(Optional.of(User.builder().id(7L).active(false).build()));
        assertThatThrownBy(() -> service.start(RAW)).isInstanceOf(InvalidQuickConnectLinkException.class);
        verify(tokens, never()).consume(anyString(), any());
        verify(auth, never()).initiate(anyLong());
    }

    @Test
    @DisplayName("maskName shows only the first two letters")
    void maskName() {
        assertThat(ZerodhaQuickConnectService.maskName("Jahir Saiyed")).isEqualTo("Ja***");
        assertThat(ZerodhaQuickConnectService.maskName(" Al ")).isEqualTo("***");
        assertThat(ZerodhaQuickConnectService.maskName(null)).isEqualTo("***");
    }
}
