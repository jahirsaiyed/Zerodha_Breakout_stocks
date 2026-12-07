package com.trading.auth.reset;

import com.trading.auth.RefreshToken;
import com.trading.auth.RefreshTokenRepository;
import com.trading.users.User;
import com.trading.users.UserRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.test.context.TestPropertySource;

import java.time.LocalDateTime;

import static org.assertj.core.api.Assertions.assertThat;

@DataJpaTest
@TestPropertySource(properties = {
        "spring.flyway.enabled=false",
        "spring.jpa.hibernate.ddl-auto=create-drop",
        "spring.jpa.properties.hibernate.dialect=org.hibernate.dialect.H2Dialect"
})
class PasswordResetTokenRepositoryTest {

    @Autowired private PasswordResetTokenRepository tokenRepository;
    @Autowired private RefreshTokenRepository refreshTokenRepository;
    @Autowired private UserRepository userRepository;

    private User user(String email) {
        return userRepository.save(User.builder().name("U").email(email).passwordHash("x").build());
    }

    private PasswordResetToken token(User u, String hash) {
        return tokenRepository.save(PasswordResetToken.builder()
                .user(u).tokenHash(hash).expiresAt(LocalDateTime.now().plusMinutes(30)).build());
    }

    @Test
    void findByHash_countRecent_andMarkAllUsed() {
        User a = user("a@example.com");
        User b = user("b@example.com");
        token(a, "h1");
        token(a, "h2");
        token(b, "h3");

        assertThat(tokenRepository.findByTokenHashWithUser("h2")).get()
                .extracting(t -> t.getUser().getEmail()).isEqualTo("a@example.com");
        assertThat(tokenRepository.countByUser_IdAndCreatedAtAfter(a.getId(), LocalDateTime.now().minusMinutes(15)))
                .isEqualTo(2);

        assertThat(tokenRepository.markAllUsedForUser(a.getId(), LocalDateTime.now())).isEqualTo(2);
        assertThat(tokenRepository.markAllUsedForUser(a.getId(), LocalDateTime.now())).isZero();
        assertThat(tokenRepository.markAllUsedForUser(b.getId(), LocalDateTime.now())).isEqualTo(1);
    }

    @Test
    void revokeAllForUser_revokesOnlyThatUsersRefreshTokens() {
        User a = user("a@example.com");
        User b = user("b@example.com");
        refreshTokenRepository.save(RefreshToken.builder().user(a).tokenHash("r1")
                .expiresAt(LocalDateTime.now().plusDays(1)).build());
        refreshTokenRepository.save(RefreshToken.builder().user(b).tokenHash("r2")
                .expiresAt(LocalDateTime.now().plusDays(1)).build());

        assertThat(refreshTokenRepository.revokeAllForUser(a.getId())).isEqualTo(1);
        assertThat(refreshTokenRepository.findByTokenHash("r2")).get().extracting(RefreshToken::isRevoked)
                .isEqualTo(false);
    }
}
