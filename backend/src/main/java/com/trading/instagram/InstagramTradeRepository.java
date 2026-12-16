package com.trading.instagram;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import java.util.List;

public interface InstagramTradeRepository extends JpaRepository<InstagramTrade, Long> {

    /** All setups, newest post first, with their linked signal loaded (avoids N+1 on list). */
    @Query("SELECT t FROM InstagramTrade t LEFT JOIN FETCH t.signal " +
           "ORDER BY t.postDateUtc DESC, t.imageIndex ASC, t.id ASC")
    List<InstagramTrade> findAllWithSignal();

    /** Setups that have never been turned into a signal. */
    List<InstagramTrade> findBySignalIsNull();

    /** Whether a setup other than {@code id} was also turned into this signal. */
    boolean existsBySignalIdAndIdNot(Long signalId, Long id);

    @Query("SELECT DISTINCT t.symbol FROM InstagramTrade t ORDER BY t.symbol")
    List<String> findDistinctSymbols();
}
