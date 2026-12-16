package com.trading.zerodha.quickconnect;

import com.trading.common.ApiResponse;
import com.trading.zerodha.ZerodhaAuthController;
import com.trading.zerodha.ZerodhaAuthService;
import com.trading.broker.ZerodhaProperties;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.io.IOException;
import java.util.HashMap;
import java.util.Map;

/**
 * Public endpoints behind the one-tap link in the morning Telegram reminder (no app login).
 * The link token is the only credential; it can show the TOTP code and start Kite login, nothing more.
 */
@RestController
@RequestMapping("/api/zerodha/quick-connect")
@RequiredArgsConstructor
public class QuickConnectController {

    private final ZerodhaQuickConnectService quickConnect;
    private final ZerodhaProperties zerodhaProperties;

    public record TotpRequest(String token) {}

    /** Current TOTP code for the link's user; doesn't use the link up. 400 for any bad link. */
    @PostMapping(value = "/totp", consumes = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<ApiResponse<Map<String, String>>> totp(@RequestBody TotpRequest req) {
        try {
            Map<String, String> body = new HashMap<>();
            quickConnect.currentTotp(req == null ? null : req.token()).ifPresent(code -> body.put("code", code));
            return ResponseEntity.ok(ApiResponse.success(body));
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
                      HttpServletResponse response) throws IOException {
        ZerodhaAuthService.OAuthInitResult result;
        try {
            result = quickConnect.start(token);
        } catch (InvalidQuickConnectLinkException e) {
            response.sendRedirect(zerodhaProperties.getFrontendUrl() + "/zerodha/quick-connect?error=expired");
            return;
        }
        ZerodhaAuthController.addNonceCookie(response, result.nonce());
        ZerodhaAuthController.addQuickConnectCookie(response);
        response.setHeader("Referrer-Policy", "no-referrer"); // the page URL carries the link token
        response.sendRedirect(result.loginUrl());
    }
}
