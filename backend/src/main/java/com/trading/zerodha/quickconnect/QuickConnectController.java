package com.trading.zerodha.quickconnect;

import com.trading.common.ApiResponse;
import com.trading.zerodha.ZerodhaAuthController;
import com.trading.zerodha.ZerodhaAuthService;
import com.trading.broker.ZerodhaProperties;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseCookie;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.io.IOException;
import java.util.HashMap;
import java.util.Map;

/**
 * Public endpoints behind the one-tap link in the morning Telegram reminder (no app login).
 * The link token is the only credential; it can show the TOTP code and start Kite login, nothing more.
 */
@Slf4j
@RestController
@RequestMapping("/api/zerodha/quick-connect")
@RequiredArgsConstructor
public class QuickConnectController {

    static final String BINDING_COOKIE = "zerodha_qc_bind";
    private static final String COOKIE_PATH = "/api/zerodha/quick-connect";

    private final ZerodhaQuickConnectService quickConnect;
    private final ZerodhaProperties zerodhaProperties;

    public record TotpRequest(String token) {}

    /** Current TOTP code for the link's user; doesn't use the link up. 400 for any bad link. */
    @PostMapping(value = "/totp", consumes = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<ApiResponse<Map<String, String>>> totp(@RequestBody TotpRequest req) {
        try {
            String token = req == null ? null : req.token();
            ZerodhaQuickConnectService.TotpView view = quickConnect.currentTotp(token);
            Map<String, String> body = new HashMap<>();
            if (view.code() != null) body.put("code", view.code());
            body.put("account", view.account());
            // SameSite=Strict: only sent back on same-site requests, i.e. the form on this page.
            ResponseCookie binding = ResponseCookie.from(BINDING_COOKIE, ZerodhaQuickConnectService.browserBinding(token))
                    .httpOnly(true).sameSite("Strict").path(COOKIE_PATH)
                    .maxAge(java.time.Duration.ofMinutes(ZerodhaQuickConnectService.VALID_MINUTES)).build();
            return ResponseEntity.ok().header(HttpHeaders.SET_COOKIE, binding.toString()).body(ApiResponse.success(body));
        } catch (InvalidQuickConnectLinkException e) {
            return ResponseEntity.badRequest().body(new ApiResponse<>(false, null, InvalidQuickConnectLinkException.MESSAGE));
        }
    }

    /**
     * Top-level form POST from the quick-connect page: uses the link up, sets the OAuth nonce cookie
     * and redirects to Kite login. A bad link goes back to the page in its "expired" state.
     */
    @PostMapping(value = "/start", consumes = MediaType.APPLICATION_FORM_URLENCODED_VALUE)
    public void start(@RequestParam(name = "token", required = false) String token,
                      HttpServletRequest request, HttpServletResponse response) throws IOException {
        String page = zerodhaProperties.getFrontendUrl() + "/zerodha/quick-connect";
        if (!ZerodhaQuickConnectService.browserBinding(token).equals(readCookie(request, BINDING_COOKIE))) {
            log.warn("[QUICK-CONNECT] start refused — not from the browser that opened the link");
            response.sendRedirect(page + "?error=expired");
            return;
        }
        ZerodhaAuthService.OAuthInitResult result;
        try {
            result = quickConnect.start(token);
        } catch (InvalidQuickConnectLinkException e) {
            response.sendRedirect(page + "?error=expired");
            return;
        } catch (RuntimeException e) { // e.g. Kite API key not configured: never show raw JSON in the browser
            log.error("[QUICK-CONNECT] start failed: {}", e.getMessage());
            response.sendRedirect(page + "?zerodha=error&reason=init_failed");
            return;
        }
        ZerodhaAuthController.addNonceCookie(response, result.nonce());
        ZerodhaAuthController.addQuickConnectCookie(response);
        response.setHeader("Referrer-Policy", "no-referrer"); // the page URL carries the link token
        response.sendRedirect(result.loginUrl());
    }

    private static String readCookie(HttpServletRequest request, String name) {
        if (request.getCookies() == null) return null;
        for (jakarta.servlet.http.Cookie c : request.getCookies()) {
            if (name.equals(c.getName())) return c.getValue();
        }
        return null;
    }
}
