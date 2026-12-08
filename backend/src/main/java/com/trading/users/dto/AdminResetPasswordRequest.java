package com.trading.users.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record AdminResetPasswordRequest(
        @NotBlank(message = "New password is required")
        @Size(min = 8, max = 128, message = "New password must be 8 to 128 characters")
        String newPassword
) {}
