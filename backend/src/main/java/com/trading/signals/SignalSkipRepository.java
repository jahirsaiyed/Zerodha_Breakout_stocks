package com.trading.signals;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Set;

public interface SignalSkipRepository extends JpaRepository<SignalSkip, SignalSkip.Key> {

    @Query("select s.signalId from SignalSkip s where s.userId = :userId")
    Set<Long> findSignalIdsByUserId(@Param("userId") Long userId);

    /** Idempotent insert; returns 1 if a row was added, 0 if the skip already existed. */
    @Modifying
    @Query(value = "INSERT INTO signal_skips (user_id, signal_id, created_at) VALUES (:userId, :signalId, NOW()) "
            + "ON CONFLICT (user_id, signal_id) DO NOTHING", nativeQuery = true)
    int insertIfAbsent(@Param("userId") Long userId, @Param("signalId") Long signalId);
}
