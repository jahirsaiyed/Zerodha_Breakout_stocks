package com.trading.users;

import com.trading.common.EncryptionUtil;
import com.trading.users.dto.CreateUserRequest;
import com.trading.users.dto.UpdateConfigRequest;
import com.trading.users.dto.UserConfigResponse;
import com.trading.users.dto.UserResponse;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.crypto.password.PasswordEncoder;
import java.math.BigDecimal;
import java.util.Optional;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class UserServiceTest {

    @Mock UserRepository userRepository;
    @Mock UserConfigRepository userConfigRepository;
    @Mock PasswordEncoder passwordEncoder;
    @Mock EncryptionUtil encryptionUtil;
    @InjectMocks UserService userService;

    @Test
    void createUser_savesUserAndDefaultConfig() {
        when(userRepository.existsByEmail("alice@test.com")).thenReturn(false);
        when(passwordEncoder.encode("password123")).thenReturn("hashed");
        User saved = User.builder().id(1L).name("Alice").email("alice@test.com")
                .passwordHash("hashed").role(UserRole.USER).active(true).build();
        when(userRepository.save(any())).thenReturn(saved);

        UserResponse result = userService.createUser(
                new CreateUserRequest("Alice", "alice@test.com", "password123", null));

        assertThat(result.email()).isEqualTo("alice@test.com");
        assertThat(result.role()).isEqualTo("USER");
        verify(userConfigRepository).save(any(UserConfig.class));
    }

    @Test
    void createUser_throwsWhenEmailExists() {
        when(userRepository.existsByEmail("alice@test.com")).thenReturn(true);
        assertThatThrownBy(() -> userService.createUser(
                new CreateUserRequest("Alice", "alice@test.com", "pw", null)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("already registered");
    }

    @Test
    void setUserActive_throwsWhenUserNotFound() {
        when(userRepository.findById(99L)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> userService.setUserActive(99L, false))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void changePassword_correctCurrentPassword_updatesHash() {
        User user = User.builder().id(1L).email("alice@test.com").passwordHash("oldHash").build();
        when(userRepository.findByEmail("alice@test.com")).thenReturn(Optional.of(user));
        when(passwordEncoder.matches("oldPass", "oldHash")).thenReturn(true);
        when(passwordEncoder.encode("newPass123")).thenReturn("newHash");

        userService.changePassword("alice@test.com", "oldPass", "newPass123");

        verify(passwordEncoder).encode("newPass123");
        verify(userRepository).save(user);
        assertThat(user.getPasswordHash()).isEqualTo("newHash");
    }

    @Test
    void changePassword_wrongCurrentPassword_throwsIllegalArgument() {
        User user = User.builder().id(1L).email("alice@test.com").passwordHash("oldHash").build();
        when(userRepository.findByEmail("alice@test.com")).thenReturn(Optional.of(user));
        when(passwordEncoder.matches("wrongPass", "oldHash")).thenReturn(false);

        assertThatThrownBy(() -> userService.changePassword("alice@test.com", "wrongPass", "newPass123"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Current password is incorrect");

        verify(userRepository, never()).save(any());
    }

    @Test
    void changePassword_userNotFound_throwsIllegalArgument() {
        when(userRepository.findByEmail("nobody@test.com")).thenReturn(Optional.empty());

        assertThatThrownBy(() -> userService.changePassword("nobody@test.com", "old", "new12345"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("User not found");
    }

    @Test
    void updateConfig_appliesPartialProfitBookingFields() {
        User user = User.builder().id(1L).email("alice@test.com").build();
        UserConfig cfg = UserConfig.builder().user(user).build(); // defaults: enabled=true, percent=50
        when(userConfigRepository.findByUser_Email("alice@test.com")).thenReturn(Optional.of(cfg));
        when(userConfigRepository.save(any(UserConfig.class))).thenAnswer(inv -> inv.getArgument(0));

        UpdateConfigRequest req = new UpdateConfigRequest(
                null, null, null, null, null, null,
                null, null, null, null,
                false, BigDecimal.valueOf(30), null, null, null);

        UserConfigResponse response = userService.updateConfig("alice@test.com", req);

        assertThat(response.partialProfitBookingEnabled()).isFalse();
        assertThat(response.partialProfitBookingPercent()).isEqualByComparingTo(BigDecimal.valueOf(30));
    }

    @Test
    void updateConfig_leavesPartialProfitBookingFieldsUnchangedWhenNull() {
        User user = User.builder().id(1L).email("alice@test.com").build();
        UserConfig cfg = UserConfig.builder().user(user).build(); // defaults: enabled=true, percent=50
        when(userConfigRepository.findByUser_Email("alice@test.com")).thenReturn(Optional.of(cfg));
        when(userConfigRepository.save(any(UserConfig.class))).thenAnswer(inv -> inv.getArgument(0));

        UpdateConfigRequest req = new UpdateConfigRequest(
                null, null, null, null, null, null,
                null, null, null, null,
                null, null, null, null, null);

        UserConfigResponse response = userService.updateConfig("alice@test.com", req);

        assertThat(response.partialProfitBookingEnabled()).isTrue();
        assertThat(response.partialProfitBookingPercent()).isEqualByComparingTo(BigDecimal.valueOf(50));
    }

    @Test
    void newConfig_autoTradesInstagramSignalsAndSendsNearStopAlertsByDefault() {
        UserConfig cfg = UserConfig.builder().build();

        assertThat(cfg.getAutoTradeInstagram()).isTrue();
        assertThat(cfg.getNearStopAlertsEnabled()).isTrue();
    }

    @Test
    void newConfig_doesNotAutoAddInstagramSignalsUntilSwitchedOn() {
        assertThat(UserConfig.builder().build().getAutoAddInstagramSignals()).isFalse();
    }

    @Test
    void updateConfig_switchesOnAutoAddInstagramSignals() {
        User user = User.builder().id(1L).email("alice@test.com").build();
        UserConfig cfg = UserConfig.builder().user(user).build();
        when(userConfigRepository.findByUser_Email("alice@test.com")).thenReturn(Optional.of(cfg));
        when(userConfigRepository.save(any(UserConfig.class))).thenAnswer(inv -> inv.getArgument(0));

        UpdateConfigRequest req = new UpdateConfigRequest(
                null, null, null, null, null, null,
                null, null, null, null,
                null, null, null, null, true);

        assertThat(userService.updateConfig("alice@test.com", req).autoAddInstagramSignals()).isTrue();
    }
}
