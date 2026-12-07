package com.trading.auth;

import com.trading.auth.dto.ForgotPasswordRequest;
import com.trading.auth.dto.LoginRequest;
import com.trading.auth.dto.ResetPasswordRequest;
import com.trading.auth.reset.PasswordResetService;
import com.trading.common.ApiResponse;
import com.trading.users.dto.UserResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/auth")
@RequiredArgsConstructor
@Tag(name = "Auth", description = "Login and logout")
public class AuthController {
    static final String RESET_REQUESTED_MESSAGE =
            "If that email belongs to an account, a reset link is on its way to your Telegram bot or email.";

    private final AuthService authService;
    private final PasswordResetService passwordResetService;

    @PostMapping("/login")
    @Operation(summary = "Login", description = "Authenticates credentials and sets an HttpOnly JWT cookie")
    public ResponseEntity<ApiResponse<UserResponse>> login(
            @RequestBody @Valid LoginRequest req, HttpServletResponse response) {
        return ResponseEntity.ok(ApiResponse.success(authService.login(req, response)));
    }

    @DeleteMapping("/logout")
    @Operation(summary = "Logout", description = "Clears the JWT cookie")
    public ResponseEntity<ApiResponse<Void>> logout(HttpServletResponse response) {
        authService.logout(response);
        return ResponseEntity.ok(ApiResponse.success(null));
    }

    @PostMapping("/password/forgot")
    @Operation(summary = "Forgot password",
               description = "Sends a one-time reset link to the user's Telegram bot, or by email. "
                           + "Always answers the same way, whether or not the account exists.")
    public ResponseEntity<ApiResponse<String>> forgotPassword(@RequestBody @Valid ForgotPasswordRequest req) {
        passwordResetService.requestReset(req.email());
        return ResponseEntity.ok(ApiResponse.success(RESET_REQUESTED_MESSAGE));
    }

    @PostMapping("/password/reset")
    @Operation(summary = "Reset password", description = "Sets a new password using a one-time reset link token")
    public ResponseEntity<ApiResponse<Void>> resetPassword(@RequestBody @Valid ResetPasswordRequest req) {
        passwordResetService.resetPassword(req.token(), req.newPassword());
        return ResponseEntity.ok(ApiResponse.success(null));
    }

    @GetMapping("/health")
    @Operation(summary = "Health check", description = "Public liveness probe for uptime monitoring")
    public ResponseEntity<ApiResponse<String>> health() {
        return ResponseEntity.ok(ApiResponse.success("ok"));
    }
}
