package com.trading.signals;

import com.trading.signals.dto.BulkSignalResult;
import com.trading.signals.dto.UpdateSignalRequest;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Bulk versions of cancel and SL-basis change. Each signal goes through {@link SignalService} in its own
 * transaction, so the same guardrails apply and one refusal (e.g. an open position) leaves the rest done.
 */
@Service
@RequiredArgsConstructor
public class SignalBulkService {

    private final SignalService signalService;
    private final SignalRepository signalRepository;

    public BulkSignalResult cancel(List<Long> ids) {
        return BulkRunner.run(ids, symbolLookup(ids), signalService::cancel);
    }

    public BulkSignalResult setClosingBasis(List<Long> ids, StopLossBasis basis) {
        UpdateSignalRequest change = new UpdateSignalRequest(null, null, null, basis, null);
        return BulkRunner.run(ids, symbolLookup(ids), id -> signalService.update(id, change));
    }

    private Function<Long, String> symbolLookup(List<Long> ids) {
        Map<Long, String> symbols = signalRepository.findAllById(ids).stream()
                .collect(Collectors.toMap(Signal::getId, Signal::getSymbol));
        return symbols::get;
    }
}
