package com.trading.portfolio.ignored;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;

public interface IgnoredHoldingRepository extends JpaRepository<IgnoredHolding, IgnoredHolding.Key> {

    @Query("select i.symbol from IgnoredHolding i where i.userId = :userId order by i.symbol")
    List<String> findSymbolsByUserId(@Param("userId") Long userId);

    /** Idempotent insert; returns 1 if added, 0 if already ignored. */
    @Modifying
    @Query(value = "INSERT INTO ignored_holdings (user_id, symbol, created_at) VALUES (:userId, :symbol, NOW()) "
            + "ON CONFLICT (user_id, symbol) DO NOTHING", nativeQuery = true)
    int insertIfAbsent(@Param("userId") Long userId, @Param("symbol") String symbol);
}
