package com.trading.signals;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Set;

/** Per-user "don't auto-trade this signal" choices. Manual Trade still works on a skipped signal. */
@Service
@RequiredArgsConstructor
public class SignalSkipService {

    private final SignalSkipRepository skipRepository;
    private final SignalRepository signalRepository;

    /** Skips an ACTIVE signal for the user (idempotent) and returns the signal. */
    @Transactional
    public Signal skip(Long userId, Long signalId) {
        Signal signal = signalRepository.findById(signalId)
                .filter(s -> s.getStatus() == SignalStatus.ACTIVE)
                .filter(s -> s.isVisibleTo(userId)) // personal signals aren't auto-traded; others mustn't see them
                .filter(s -> !s.isPersonal())
                .orElseThrow(() -> new IllegalArgumentException("No active signal #" + signalId));
        skipRepository.insertIfAbsent(userId, signalId); // atomic: app + Telegram at once is fine
        return signal;
    }

    @Transactional
    public void unskip(Long userId, Long signalId) {
        skipRepository.deleteById(new SignalSkip.Key(userId, signalId));
    }

    @Transactional(readOnly = true)
    public Set<Long> skippedSignalIds(Long userId) {
        return skipRepository.findSignalIdsByUserId(userId);
    }
}
