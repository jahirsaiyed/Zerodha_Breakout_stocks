package com.trading.zerodha;

import com.trading.broker.ZerodhaProperties;
import com.trading.common.ApiResponse;
import com.trading.portfolio.PortfolioDbService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import java.io.IOException;
import java.util.Arrays;
import java.util.Map;

/**
 * Zerodha OAuth endpoints.
 *
 * <h3>Flow</h3>
 * <ol>
 *   <li>{@code GET /api/zerodha/login} — authenticated; sets a short-lived nonce cookie
 *       and redirects the browser to the Zerodha login page.</li>
 *   <li>Zerodha redirects back to {@code GET /api/zerodha/callback?request_token=xxx&status=success}</li>
 *   <li>Backend reads the nonce cookie, exchanges the request_token, stores the encrypted
 *       access_token, then redirects to the frontend settings page.</li>
 * </ol>
 */
@Slf4j
@RestController
@RequestMapping("/api/zerodha")
@RequiredArgsConstructor
@Tag(name = "Zerodha", description = "Zerodha OAuth and token management")
public class ZerodhaAuthController {

    private static final String NONCE_COOKIE = "zerodha_oauth_nonce";
    /** Set by the one-tap quick-connect start: the callback then lands on that public page, not Settings. */
    private static final String QUICK_COOKIE = "zerodha_oauth_quick";
    private static final String QUICK_LANDING = "/zerodha/quick-connect";
    private static final int    NONCE_TTL_S  = 600; // 10 minutes

    private final ZerodhaAuthService zerodhaAuthService;
    private final ZerodhaProperties  zerodhaProperties;
    private final PortfolioDbService portfolioDbService;

    // ── GET /api/zerodha/login ───────────────────────────────────────────────

    @GetMapping("/login")
    @Operation(summary = "Initiate Zerodha OAuth login",
               description = "Sets a nonce cookie and redirects the user to the Zerodha login page")
    public void login(Authentication auth,
                      HttpServletResponse response) throws IOException {
        String frontendBase = zerodhaProperties.getFrontendUrl();

        ZerodhaAuthService.OAuthInitResult result;
        try {
            Long userId = portfolioDbService.getUserIdByEmail(auth.getName());
            result = zerodhaAuthService.initiate(userId);
        } catch (Exception e) {
            log.error("Zerodha login initiation failed for {}: {}", auth.getName(), e.getMessage());
            response.sendRedirect(frontendBase + "/settings?zerodha=error&reason=init_failed");
            return;
        }

        // Store nonce in a short-lived HttpOnly cookie so we can read it on callback
        addNonceCookie(response, result.nonce());
        clearCookie(response, QUICK_COOKIE); // an abandoned one-tap login mustn't redirect this one

        response.sendRedirect(result.loginUrl());
    }

    // ── GET /api/zerodha/callback ────────────────────────────────────────────

    @GetMapping("/callback")
    @Operation(summary = "Zerodha OAuth callback (public)",
               description = "Receives request_token from Zerodha, exchanges for access_token, redirects to frontend")
    public void callback(@RequestParam(required = false) String request_token,
                         @RequestParam(required = false) String status,
                         HttpServletRequest  request,
                         HttpServletResponse response) throws IOException {
        // Quick-connect users aren't signed into the app in that browser: send them to the public page.
        boolean quick = readCookie(request, QUICK_COOKIE) != null;
        if (quick) clearCookie(response, QUICK_COOKIE);
        String landing = zerodhaProperties.getFrontendUrl() + (quick ? QUICK_LANDING : "/settings");

        if (!"success".equalsIgnoreCase(status) || request_token == null) {
            log.warn("Zerodha callback with non-success status: {}", status);
            clearCookie(response, NONCE_COOKIE);
            response.sendRedirect(landing + "?zerodha=error");
            return;
        }

        String nonce = readCookie(request, NONCE_COOKIE);
        if (nonce == null) {
            log.warn("Zerodha callback: nonce cookie missing");
            response.sendRedirect(landing + "?zerodha=error&reason=session_expired");
            return;
        }

        clearCookie(response, NONCE_COOKIE);

        try {
            zerodhaAuthService.complete(nonce, request_token);
            if (isMobileClient(request)) {
                response.sendRedirect("zbs://zerodha-callback?status=connected");
            } else {
                response.sendRedirect(landing + "?zerodha=connected");
            }
        } catch (ZerodhaAccountMismatchException e) {
            log.warn("Zerodha OAuth callback refused: {}", e.getMessage());
            response.sendRedirect(landing + "?zerodha=error&reason=account_mismatch");
        } catch (Exception e) {
            log.error("Zerodha OAuth callback error: {}", e.getMessage(), e);
            response.sendRedirect(landing + "?zerodha=error&reason=token_exchange_failed");
        }
    }

    // ── GET /api/zerodha/status ──────────────────────────────────────────────

    @GetMapping("/status")
    @Operation(summary = "Check Zerodha connection status")
    public ResponseEntity<ApiResponse<Map<String, Object>>> status(Authentication auth) {
        Long userId = portfolioDbService.getUserIdByEmail(auth.getName());
        boolean connected = zerodhaAuthService.isConnected(userId);
        return ResponseEntity.ok(ApiResponse.success(Map.of("connected", connected)));
    }

    // ── DELETE /api/zerodha/disconnect ───────────────────────────────────────

    @DeleteMapping("/disconnect")
    @Operation(summary = "Disconnect Zerodha — clears the stored access token")
    public ResponseEntity<ApiResponse<Void>> disconnect(Authentication auth) {
        Long userId = portfolioDbService.getUserIdByEmail(auth.getName());
        zerodhaAuthService.disconnect(userId);
        return ResponseEntity.ok(ApiResponse.success(null));
    }

    // ── GET /api/zerodha/totp ────────────────────────────────────────────────

    @GetMapping("/totp")
    @Operation(summary = "Generate current TOTP code",
               description = "Returns the 6-digit TOTP code for the user's stored TOTP secret. "
                           + "Returns null if no TOTP secret is configured.")
    public ResponseEntity<ApiResponse<Map<String, String>>> totp(Authentication auth) {
        Long userId = portfolioDbService.getUserIdByEmail(auth.getName());
        String code = zerodhaAuthService.generateTotp(userId);
        return ResponseEntity.ok(ApiResponse.success(
                code != null ? Map.of("code", code) : Map.of()));
    }

    // ── Helpers ──────────────────────────────────────────────────────────────

    /** The short-lived HttpOnly cookie the callback reads; also set by the one-tap quick-connect start. */
    public static void addNonceCookie(HttpServletResponse response, String nonce) {
        response.addCookie(oauthCookie(NONCE_COOKIE, nonce, NONCE_TTL_S));
    }

    /** Marks the OAuth round trip as started from the one-tap link (see {@link #QUICK_COOKIE}). */
    public static void addQuickConnectCookie(HttpServletResponse response) {
        response.addCookie(oauthCookie(QUICK_COOKIE, "1", NONCE_TTL_S));
    }

    private static Cookie oauthCookie(String name, String value, int maxAge) {
        Cookie cookie = new Cookie(name, value);
        cookie.setHttpOnly(true);
        cookie.setSecure(false); // set to true in production behind HTTPS
        cookie.setPath("/api/zerodha");
        cookie.setMaxAge(maxAge);
        return cookie;
    }

    private static void clearCookie(HttpServletResponse response, String name) {
        response.addCookie(oauthCookie(name, "", 0));
    }

    private boolean isMobileClient(HttpServletRequest request) {
        String ua = request.getHeader("User-Agent");
        return ua != null && ua.contains("ZerodhaBreakoutMobile");
    }

    private static String readCookie(HttpServletRequest request, String name) {
        Cookie[] cookies = request.getCookies();
        if (cookies == null) return null;
        return Arrays.stream(cookies)
                .filter(c -> name.equals(c.getName()))
                .map(Cookie::getValue)
                .findFirst()
                .orElse(null);
    }
}
