package com.trading.signals;

import com.trading.signals.dto.CreateSignalRequest;
import com.trading.signals.dto.SignalResponse;
import com.trading.signals.dto.SyncLogResponse;
import com.trading.signals.dto.UpdateSignalRequest;
import com.trading.signals.events.SignalCreatedEvent;
import com.trading.signals.events.SignalCreatedEvent.Reason;
import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.List;

@Service
@RequiredArgsConstructor
public class SignalService {

    private static final List<PositionStatus> ACTIVE_POSITION_STATUSES =
            List.of(PositionStatus.PENDING_ENTRY, PositionStatus.ACTIVE);
    private static final int SYNC_LOG_PAGE_SIZE = 50;

    private final SignalRepository signalRepository;
    private final PositionRepository positionRepository;
    private final SignalSyncLogRepository syncLogRepository;
    private final InstrumentCacheService instrumentCacheService;
    private final ApplicationEventPublisher events;

    /** Active signals the user may see: shared ones plus their own personal ones. */
    @Transactional(readOnly = true)
    public List<Signal> findActiveSignals(Long userId) {
        return signalRepository.findByStatus(SignalStatus.ACTIVE).stream()
                .filter(s -> s.isVisibleTo(userId))
                .toList();
    }

    @Transactional(readOnly = true)
    public List<SignalResponse> list(SignalStatus status, Long userId) {
        List<Signal> signals = (status == null)
                ? signalRepository.findAll()
                : signalRepository.findByStatus(status);
        return signals.stream().filter(s -> s.isVisibleTo(userId)).map(SignalResponse::from).toList();
    }

    /**
     * Creates a personal signal for a Kite trade the user is recording that had no signal: only they
     * see it and it is never auto-traded, so no {@link SignalCreatedEvent}.
     */
    @Transactional
    public SignalResponse createPersonal(CreateSignalRequest req, Long ownerUserId) {
        Signal signal = buildValidated(req, SignalSource.MANUAL, null);
        signal.setOwnerUserId(ownerUserId);
        return SignalResponse.from(signalRepository.save(signal));
    }

    @Transactional
    public SignalResponse create(CreateSignalRequest req) {
        return createFromSource(req, SignalSource.MANUAL, null);
    }

    /**
     * Creates an ACTIVE signal with the same validation as a manual one, recording where it came from
     * (e.g. INSTAGRAM with a sourceRef identifying the post image and symbol).
     */
    @Transactional
    public SignalResponse createFromSource(CreateSignalRequest req, SignalSource source, String sourceRef) {
        Signal saved = signalRepository.save(buildValidated(req, source, sourceRef));
        events.publishEvent(new SignalCreatedEvent(saved.getId(), saved.getSymbol(), Reason.ADDED));
        return SignalResponse.from(saved);
    }

    private Signal buildValidated(CreateSignalRequest req, SignalSource source, String sourceRef) {
        String symbol = req.symbol().toUpperCase().trim();
        if (!instrumentCacheService.isValidNseSymbol(symbol)) {
            throw new IllegalArgumentException("'" + symbol + "' is not a valid NSE equity symbol.");
        }
        validatePrices(req.entryPrice(), req.stopLoss(), req.target());
        BigDecimal rrr = computeRiskReward(req.entryPrice(), req.stopLoss(), req.target());
        return Signal.builder()
                .symbol(symbol)
                .entryPrice(req.entryPrice())
                .stopLoss(req.stopLoss())
                .target(req.target())
                .riskRewardRatio(rrr)
                .source(source)
                .sourceRef(sourceRef)
                .status(SignalStatus.ACTIVE)
                .closingBasis(req.closingBasis())
                .notes(req.notes())
                .build();
    }

    @Transactional
    public SignalResponse update(Long id, UpdateSignalRequest req) {
        Signal signal = findActiveSignal(id);
        guardNoActivePosition(id);

        BigDecimal entryPrice  = req.entryPrice()  != null ? req.entryPrice()  : signal.getEntryPrice();
        BigDecimal stopLoss    = req.stopLoss()     != null ? req.stopLoss()    : signal.getStopLoss();
        BigDecimal target      = req.target()       != null ? req.target()      : signal.getTarget();

        validatePrices(entryPrice, stopLoss, target);
        boolean pricesChanged = entryPrice.compareTo(signal.getEntryPrice()) != 0
                || stopLoss.compareTo(signal.getStopLoss()) != 0
                || target.compareTo(signal.getTarget()) != 0;

        signal.setEntryPrice(entryPrice);
        signal.setStopLoss(stopLoss);
        signal.setTarget(target);
        signal.setRiskRewardRatio(computeRiskReward(entryPrice, stopLoss, target));
        if (req.closingBasis() != null) {
            signal.setClosingBasis(req.closingBasis());
        }
        if (req.notes() != null) {
            signal.setNotes(req.notes());
        }
        Signal saved = signalRepository.save(signal);
        if (pricesChanged) {
            events.publishEvent(new SignalCreatedEvent(saved.getId(), saved.getSymbol(), Reason.PRICES_CHANGED));
        }
        return SignalResponse.from(saved);
    }

    @Transactional
    public SignalResponse cancel(Long id) {
        Signal signal = findActiveSignal(id);
        guardNoActivePosition(id);
        signal.setStatus(SignalStatus.CANCELLED);
        return SignalResponse.from(signalRepository.save(signal));
    }

    /**
     * Permanently removes a signal that was never traded. Refused once any position, open or
     * closed, references it, because that history would lose its signal; cancel it instead.
     */
    @Transactional
    public void deleteUnused(Long id) {
        if (positionRepository.existsBySignalId(id)) {
            throw new IllegalArgumentException(
                    "Signal " + id + " has a position (open or closed), so it can only be cancelled");
        }
        signalRepository.deleteById(id);
    }

    @Transactional(readOnly = true)
    public List<SyncLogResponse> getSyncLog() {
        return syncLogRepository
                .findAllByOrderBySyncedAtDesc(PageRequest.of(0, SYNC_LOG_PAGE_SIZE))
                .stream()
                .map(SyncLogResponse::from)
                .toList();
    }

    // --- helpers ---

    private Signal findActiveSignal(Long id) {
        Signal signal = signalRepository.findById(id)
                .orElseThrow(() -> new IllegalArgumentException("Signal not found: " + id));
        if (signal.getStatus() != SignalStatus.ACTIVE) {
            throw new IllegalArgumentException("Signal " + id + " is not ACTIVE");
        }
        return signal;
    }

    private void guardNoActivePosition(Long signalId) {
        if (positionRepository.existsBySignalIdAndStatusIn(signalId, ACTIVE_POSITION_STATUSES)) {
            throw new IllegalArgumentException(
                    "Signal " + signalId + " has an active or pending position — cannot modify");
        }
    }

    private void validatePrices(BigDecimal entryPrice, BigDecimal stopLoss, BigDecimal target) {
        if (entryPrice.compareTo(stopLoss) <= 0) {
            throw new IllegalArgumentException("entry_price must be greater than stop_loss");
        }
        if (target.compareTo(entryPrice) <= 0) {
            throw new IllegalArgumentException("target must be greater than entry_price");
        }
    }

    private BigDecimal computeRiskReward(BigDecimal entry, BigDecimal sl, BigDecimal target) {
        BigDecimal reward = target.subtract(entry);
        BigDecimal risk   = entry.subtract(sl);
        return reward.divide(risk, 4, RoundingMode.HALF_UP);
    }
}
