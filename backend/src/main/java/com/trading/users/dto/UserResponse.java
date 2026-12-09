package com.trading.users.dto;

import com.trading.users.User;

import java.time.Instant;
import java.time.LocalDateTime;

public record UserResponse(Long id, String name, String email, String role, Boolean active,
                           LocalDateTime createdAt, Instant lastLoginAt) {

    public static UserResponse from(User u) {
        return new UserResponse(u.getId(), u.getName(), u.getEmail(), u.getRole().name(), u.getActive(),
                u.getCreatedAt(), u.getLastLoginAt());
    }
}
