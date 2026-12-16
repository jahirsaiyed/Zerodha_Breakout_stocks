package com.trading.zerodha.quickconnect;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.LocalDateTime;
import java.util.Optional;

public interface ZerodhaConnectTokenRepository extends JpaRepository<ZerodhaConnectToken, Long> {

    Optional<ZerodhaConnectToken> findByTokenHash(String tokenHash);

    /** Marks the link used if it is still unused and unexpired; 1 = this caller won, 0 = refused. */
    @Modifying
    @Query("UPDATE ZerodhaConnectToken t SET t.usedAt = :now "
            + "WHERE t.tokenHash = :hash AND t.usedAt IS NULL AND t.expiresAt > :now")
    int consume(@Param("hash") String tokenHash, @Param("now") LocalDateTime now);

    @Modifying
    @Query("DELETE FROM ZerodhaConnectToken t WHERE t.expiresAt < :cutoff")
    int deleteExpiredBefore(@Param("cutoff") LocalDateTime cutoff);
}
