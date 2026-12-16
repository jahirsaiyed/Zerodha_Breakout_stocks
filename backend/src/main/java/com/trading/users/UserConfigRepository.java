package com.trading.users;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import java.util.List;
import java.util.Optional;

public interface UserConfigRepository extends JpaRepository<UserConfig, Long> {
    Optional<UserConfig> findByUser(User user);
    Optional<UserConfig> findByUser_Email(String email);
    List<UserConfig> findByZerodhaConnectedTrue();
    Optional<UserConfig> findByUser_Id(Long userId);

    Optional<UserConfig> findByZerodhaUserId(String zerodhaUserId);

    @Query("SELECT c.user.id FROM UserConfig c WHERE c.autoAddInstagramSignals = true")
    List<Long> findUserIdsWithAutoAddInstagramSignals();

    /** Signals are shared, so only an admin's opt-in may create them. */
    @Query("SELECT COUNT(c) > 0 FROM UserConfig c WHERE c.autoAddInstagramSignals = true "
            + "AND c.user.role = com.trading.users.UserRole.ADMIN")
    boolean existsAdminWithAutoAddInstagramSignals();
}
