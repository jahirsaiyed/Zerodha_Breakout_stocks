package com.trading.zerodha.quickconnect;

import com.trading.portfolio.jobs.RecordedJob;
import com.trading.users.User;
import com.trading.users.UserRepository;
import com.trading.zerodha.ZerodhaAuthService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.LocalDateTime;
import java.util.Base64;
import java.util.HexFormat;
import java.util.Optional;

/**
 * One-tap Zerodha connect links for the morning reminders. A link is valid for {@link #VALID_MINUTES}:
 * it shows the user's current TOTP code (without being used up, so link previews and reloads are
 * harmless) and starts Kite login exactly once. After it is used, the code stays visible for
 * {@link #TOTP_AFTER_USE_MINUTES} so the user can come back for a fresh code mid-login.
 * It never creates an app session and reveals nothing else.
 */
@Slf4j
@Service
public class ZerodhaQuickConnectService {

    static final long VALID_MINUTES = 30;
    static final long TOTP_AFTER_USE_MINUTES = 10;
    private static final int TOKEN_BYTES = 32;

    private final ZerodhaConnectTokenRepository tokens;
    private final UserRepository users;
    private final ZerodhaAuthService zerodhaAuthService;
    private final String frontendUrl;
    private final Clock clock;
    private final SecureRandom random = new SecureRandom();

    @Autowired
    public ZerodhaQuickConnectService(ZerodhaConnectTokenRepository tokens, UserRepository users,
                                      ZerodhaAuthService zerodhaAuthService,
                                      @Value("${app.frontend-url}") String frontendUrl) {
        this(tokens, users, zerodhaAuthService, frontendUrl, Clock.systemDefaultZone());
    }

    ZerodhaQuickConnectService(ZerodhaConnectTokenRepository tokens, UserRepository users,
                               ZerodhaAuthService zerodhaAuthService, String frontendUrl, Clock clock) {
        this.tokens = tokens;
        this.users = users;
        this.zerodhaAuthService = zerodhaAuthService;
        this.frontendUrl = frontendUrl.replaceAll("/+$", "");
        this.clock = clock;
    }

    /** Creates a fresh link for the user's reminder message (own transaction: callers may be read-only). */
    @Transactional(propagation = org.springframework.transaction.annotation.Propagation.REQUIRES_NEW)
    public String issueLink(Long userId) {
        String raw = newToken();
        tokens.save(ZerodhaConnectToken.builder()
                .userId(userId)
                .tokenHash(sha256(raw))
                .expiresAt(now().plusMinutes(VALID_MINUTES))
                .build());
        // After '#': browsers never send the fragment, so the token stays out of Vercel/proxy logs and Referer.
        return frontendUrl + "/zerodha/quick-connect#t=" + raw;
    }

    /**
     * What the page shows: the current TOTP code (null if no TOTP secret is stored) and whose app account
     * the link is for, masked, so someone tricked into opening another person's link can see it isn't theirs.
     */
    public record TotpView(String code, String account) {}

    /**
     * The link user's current TOTP code and masked account name.
     *
     * @throws InvalidQuickConnectLinkException unknown, expired or long-used link, or inactive user
     */
    @Transactional(readOnly = true)
    public TotpView currentTotp(String rawToken) {
        LocalDateTime now = now();
        ZerodhaConnectToken token = find(rawToken)
                .filter(t -> t.getExpiresAt().isAfter(now))
                .filter(t -> t.getUsedAt() == null || t.getUsedAt().plusMinutes(TOTP_AFTER_USE_MINUTES).isAfter(now))
                .orElseThrow(InvalidQuickConnectLinkException::new);
        User user = requireActive(token.getUserId());
        return new TotpView(zerodhaAuthService.generateTotp(token.getUserId()), maskName(user.getName()));
    }

    /** "Jahir Saiyed" → "Ja***"; enough to recognise your own account, little for anyone else. */
    static String maskName(String name) {
        String trimmed = name == null ? "" : name.trim();
        return trimmed.length() <= 2 ? "***" : trimmed.substring(0, 2) + "***";
    }

    /**
     * Uses the link up and starts Kite login for its user.
     *
     * @throws InvalidQuickConnectLinkException unknown, expired or already used link, or inactive user
     */
    @Transactional
    public ZerodhaAuthService.OAuthInitResult start(String rawToken) {
        String hash = sha256(rawToken == null ? "" : rawToken.trim());
        ZerodhaConnectToken token = tokens.findByTokenHash(hash).orElseThrow(InvalidQuickConnectLinkException::new);
        requireActive(token.getUserId());
        ZerodhaAuthService.OAuthInitResult result = zerodhaAuthService.initiate(token.getUserId()); // before using it up
        if (tokens.consume(hash, now()) != 1) throw new InvalidQuickConnectLinkException();
        log.info("[QUICK-CONNECT] link used, starting Kite login for userId={}", token.getUserId());
        return result;
    }

    /**
     * Value of the browser-binding cookie set when the page first shows the code. /start requires it,
     * so a link can only be started from the browser that opened it, never by a form on another site.
     */
    public static String browserBinding(String rawToken) {
        return sha256("browser-binding:" + (rawToken == null ? "" : rawToken.trim()));
    }

    @Scheduled(cron = "0 20 3 * * *", zone = "Asia/Kolkata")
    @RecordedJob("quick-connect-cleanup")
    @Transactional
    public void purgeExpired() {
        int deleted = tokens.deleteExpiredBefore(now().minusDays(1));
        if (deleted > 0) log.info("[QUICK-CONNECT] deleted {} expired link(s)", deleted);
    }

    private Optional<ZerodhaConnectToken> find(String rawToken) {
        if (rawToken == null || rawToken.isBlank()) return Optional.empty();
        return tokens.findByTokenHash(sha256(rawToken.trim()));
    }

    private User requireActive(Long userId) {
        return users.findById(userId)
                .filter(u -> Boolean.TRUE.equals(u.getActive()))
                .orElseThrow(InvalidQuickConnectLinkException::new);
    }

    private LocalDateTime now() {
        return LocalDateTime.now(clock);
    }

    private String newToken() {
        byte[] bytes = new byte[TOKEN_BYTES];
        random.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    static String sha256(String input) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(input.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 unavailable", e);
        }
    }
}
