package com.trading.auth;

import com.trading.auth.dto.LoginRequest;
import com.trading.users.User;
import com.trading.users.UserRepository;
import com.trading.users.UserRole;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.crypto.password.PasswordEncoder;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class MobileAuthServiceTest {

    @Mock UserRepository userRepository;
    @Mock RefreshTokenRepository refreshTokenRepository;
    @Mock PasswordEncoder passwordEncoder;
    @Mock JwtUtil jwtUtil;
    @InjectMocks MobileAuthService mobileAuthService;

    private final User user = User.builder().id(7L).name("Alice").email("alice@test.com")
            .passwordHash("hash").role(UserRole.USER).active(true).build();

    @Test
    void login_recordsTheSignInTime() {
        when(userRepository.findByEmail("alice@test.com")).thenReturn(Optional.of(user));
        when(passwordEncoder.matches("secret123", "hash")).thenReturn(true);
        when(jwtUtil.generateAccessToken(anyString(), anyString())).thenReturn("access");

        mobileAuthService.login(new LoginRequest("alice@test.com", "secret123"));

        verify(userRepository).recordLogin(eq(7L), any());
    }

    @Test
    void login_withWrongPassword_doesNotRecordASignIn() {
        when(userRepository.findByEmail("alice@test.com")).thenReturn(Optional.of(user));
        when(passwordEncoder.matches("wrong", "hash")).thenReturn(false);

        assertThatThrownBy(() -> mobileAuthService.login(new LoginRequest("alice@test.com", "wrong")))
                .isInstanceOf(BadCredentialsException.class);

        verify(userRepository, never()).recordLogin(anyLong(), any());
    }
}
