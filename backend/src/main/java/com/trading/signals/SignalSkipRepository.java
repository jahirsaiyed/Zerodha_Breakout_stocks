package com.trading.signals;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Set;

public interface SignalSkipRepository extends JpaRepository<SignalSkip, SignalSkip.Key> {

    @Query("select s.signalId from SignalSkip s where s.userId = :userId")
    Set<Long> findSignalIdsByUserId(@Param("userId") Long userId);
}
