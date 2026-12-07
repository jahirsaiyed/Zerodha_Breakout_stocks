package com.trading.auth.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record ResetPasswordRequest(
        @NotBlank(message = "Reset link is missing its token")
        @Size(max = 200, message = "Reset link is invalid")
        String token,

        @NotBlank(message = "New password is required")
        @Size(min = 8, max = 128, message = "New password must be 8 to 128 characters")
        String newPassword
) {}
