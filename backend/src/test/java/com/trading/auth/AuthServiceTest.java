package com.trading.auth;

import com.trading.auth.dto.LoginRequest;
import com.trading.users.User;
import com.trading.users.UserRepository;
import com.trading.users.UserRole;
import com.trading.users.dto.UserResponse;
import jakarta.servlet.http.HttpServletResponse;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.crypto.password.PasswordEncoder;

import java.time.Instant;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class AuthServiceTest {

    @Mock UserRepository userRepository;
    @Mock PasswordEncoder passwordEncoder;
    @Mock JwtUtil jwtUtil;
    @Mock HttpServletResponse response;
    @InjectMocks AuthService authService;

    private User user;

    @BeforeEach
    void setUp() {
        user = User.builder().id(7L).name("Alice").email("alice@test.com")
                .passwordHash("hash").role(UserRole.USER).active(true).build();
        when(userRepository.findByEmail("alice@test.com")).thenReturn(Optional.of(user));
    }

    @Test
    void login_recordsTheSignInTime() {
        when(passwordEncoder.matches("secret123", "hash")).thenReturn(true);
        when(jwtUtil.generateToken(anyString(), anyString())).thenReturn("jwt");
        Instant before = Instant.now();

        UserResponse result = authService.login(new LoginRequest("alice@test.com", "secret123"), response);

        verify(userRepository).recordLogin(eq(7L), argThat(at -> !at.isBefore(before)));
        assertThat(result.lastLoginAt()).isNotNull().isAfterOrEqualTo(before);
    }

    @Test
    void login_withWrongPassword_doesNotRecordASignIn() {
        when(passwordEncoder.matches("wrong", "hash")).thenReturn(false);

        assertThatThrownBy(() -> authService.login(new LoginRequest("alice@test.com", "wrong"), response))
                .isInstanceOf(BadCredentialsException.class);

        verify(userRepository, never()).recordLogin(anyLong(), any());
    }

    @Test
    void login_toADeactivatedAccount_doesNotRecordASignIn() {
        user.setActive(false);

        assertThatThrownBy(() -> authService.login(new LoginRequest("alice@test.com", "secret123"), response))
                .isInstanceOf(BadCredentialsException.class);

        verify(userRepository, never()).recordLogin(anyLong(), any());
    }
}
