package com.trading.zerodha;

import com.trading.broker.BrokerAdapterFactory;
import com.trading.broker.KiteSession;
import com.trading.broker.ZerodhaProperties;
import com.trading.common.EncryptionUtil;
import com.trading.users.UserConfig;
import com.trading.users.UserConfigRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Handles the Zerodha OAuth 2-step flow:
 * <ol>
 *   <li>Build the Zerodha login URL for the user and store a nonce → userId mapping</li>
 *   <li>On callback, validate the nonce, exchange the request_token for an access_token,
 *       encrypt and persist it</li>
 * </ol>
 *
 * <p>Nonce state is kept in an in-memory map with a 10-minute TTL — suitable for a
 * small private system where only a handful of users log in concurrently.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ZerodhaAuthService {

    private static final int NONCE_TTL_SECONDS = 600; // 10 minutes

    private final ZerodhaProperties props;
    private final BrokerAdapterFactory brokerAdapterFactory;
    private final EncryptionUtil encryptionUtil;
    private final UserConfigRepository userConfigRepository;
    private final org.springframework.context.ApplicationEventPublisher events;

    /** In-flight OAuth states: nonce → (userId, expiresAt) */
    private final ConcurrentHashMap<String, OAuthPending> pending = new ConcurrentHashMap<>();

    // ── Initiate ─────────────────────────────────────────────────────────────

    /**
     * Generate a nonce, store it, and return the Zerodha login URL.
     * The nonce will be stored as a short-lived cookie by the controller.
     */
    @Transactional(readOnly = true)
    public OAuthInitResult initiate(Long userId) {
        // Verify the user has a config row (creates a scoped check without per-user API key)
        userConfigRepository.findByUser_Id(userId)
                .orElseThrow(() -> new IllegalStateException("No user config for userId=" + userId));

        String apiKey = props.getApiKey();
        if (apiKey == null || apiKey.isBlank()) {
            throw new IllegalStateException(
                    "Zerodha API key is not configured on the server. Contact the administrator.");
        }

        String nonce = UUID.randomUUID().toString();
        pending.put(nonce, new OAuthPending(userId, Instant.now().plusSeconds(NONCE_TTL_SECONDS)));

        String loginUrl = props.getLoginBaseUrl() + apiKey;
        return new OAuthInitResult(nonce, loginUrl);
    }

    // ── Complete ──────────────────────────────────────────────────────────────

    /**
     * Exchange the Zerodha request_token for an access_token and persist it encrypted.
     *
     * @param nonce        the nonce from the OAuth cookie
     * @param requestToken the request_token provided by Zerodha in the callback
     */
    @Transactional
    public void complete(String nonce, String requestToken) {
        OAuthPending state = pending.remove(nonce);
        if (state == null) {
            throw new IllegalStateException("OAuth state not found — login may have expired, please try again.");
        }
        if (Instant.now().isAfter(state.expiresAt())) {
            throw new IllegalStateException("OAuth nonce expired — please start the Zerodha login again.");
        }

        UserConfig config = userConfigRepository.findByUser_Id(state.userId())
                .orElseThrow(() -> new IllegalStateException("User config not found for userId=" + state.userId()));

        String apiKey    = props.getApiKey();
        String apiSecret = props.getApiSecret();
        if (apiKey == null || apiKey.isBlank() || apiSecret == null || apiSecret.isBlank()) {
            throw new IllegalStateException(
                    "Zerodha API credentials are not configured on the server. Contact the administrator.");
        }

        KiteSession session = brokerAdapterFactory.exchangeToken(apiKey, apiSecret, requestToken);
        requireSameZerodhaAccount(config, session);

        config.setZerodhaAccessToken(encryptionUtil.encrypt(session.accessToken()));
        config.setZerodhaUserId(session.userId());
        config.setZerodhaConnected(true);
        userConfigRepository.save(config);

        log.info("Zerodha OAuth completed successfully for userId={}", state.userId());
        events.publishEvent(new com.trading.zerodha.events.ZerodhaConnectedEvent(state.userId()));
    }

    /**
     * Refuses a login whose Zerodha account is not this user's: one already connected to another app
     * user, or a different one from the account this user connected before (Disconnect resets that).
     * Stops a forged or hijacked login from putting someone's broker session in the wrong account.
     */
    private void requireSameZerodhaAccount(UserConfig config, KiteSession session) {
        Long userId = config.getUser().getId();
        String kiteId = session.userId();
        if (kiteId == null || kiteId.isBlank()) {
            throw new IllegalStateException("Zerodha didn't say which account logged in — please try again.");
        }
        if (config.getZerodhaUserId() != null && !config.getZerodhaUserId().equals(kiteId)) {
            log.warn("[ZERODHA] userId={} refused: logged in as {} but connected account is different",
                    userId, session.maskedUserId());
            throw new ZerodhaAccountMismatchException("That Zerodha account isn't the one connected to your app account. "
                    + "Disconnect in Settings first to switch accounts.");
        }
        userConfigRepository.findByZerodhaUserId(kiteId)
                .filter(other -> !other.getUser().getId().equals(userId))
                .ifPresent(other -> {
                    log.warn("[ZERODHA] userId={} refused: account {} is connected to another app user",
                            userId, session.maskedUserId());
                    throw new ZerodhaAccountMismatchException("That Zerodha account is connected to another app user.");
                });
    }

    // ── Status ────────────────────────────────────────────────────────────────

    @Transactional(readOnly = true)
    public boolean isConnected(Long userId) {
        return userConfigRepository.findByUser_Id(userId)
                .map(c -> Boolean.TRUE.equals(c.getZerodhaConnected())
                        && c.getZerodhaAccessToken() != null)
                .orElse(false);
    }

    // ── Disconnect ────────────────────────────────────────────────────────────

    @Transactional
    public void disconnect(Long userId) {
        UserConfig config = userConfigRepository.findByUser_Id(userId)
                .orElseThrow(() -> new IllegalStateException("No user config for userId=" + userId));
        config.setZerodhaAccessToken(null);
        config.setZerodhaUserId(null); // the next login may be a different Zerodha account
        config.setZerodhaConnected(false);
        userConfigRepository.save(config);
        log.info("Zerodha disconnected for userId={}", userId);
    }

    // ── TOTP ──────────────────────────────────────────────────────────────────

    /**
     * Generate the current TOTP code for the user's stored TOTP secret.
     * Returns null if the user has not configured a TOTP secret.
     */
    @Transactional(readOnly = true)
    public String generateTotp(Long userId) {
        return userConfigRepository.findByUser_Id(userId)
                .map(UserConfig::getZerodhaTotpSecret)
                .filter(s -> s != null && !s.isBlank())
                .map(encryptedSecret -> TotpUtil.generate(encryptionUtil.decrypt(encryptedSecret)))
                .orElse(null);
    }

    // ── Cleanup ───────────────────────────────────────────────────────────────

    @Scheduled(fixedDelay = 60_000)
    public void cleanupExpiredNonces() {
        Instant now = Instant.now();
        int removed = (int) pending.entrySet().stream()
                .filter(e -> now.isAfter(e.getValue().expiresAt()))
                .peek(e -> pending.remove(e.getKey()))
                .count();
        if (removed > 0) {
            log.debug("Cleaned {} expired OAuth nonces", removed);
        }
    }

    // ── Records ───────────────────────────────────────────────────────────────

    public record OAuthInitResult(String nonce, String loginUrl) {}
    record OAuthPending(Long userId, Instant expiresAt) {}
}
