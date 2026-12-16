package com.trading.autopilot;

import com.trading.portfolio.PortfolioEngine;
import com.trading.signals.Position;
import com.trading.signals.PositionRepository;
import com.trading.signals.PositionStatus;
import com.trading.signals.Signal;
import com.trading.signals.SignalSkipService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.util.Optional;

/**
 * Telegram commands that change autopilot state: /skip, /unskip, /cancel. Called by the bot poller
 * only for messages from the user's own configured chat. Every method returns the reply text and
 * never throws.
 *
 * <p>{@code NOT_SUPPORTED} suspends the poller's read-only transaction so the services underneath
 * run their own read-write transactions (Postgres rejects writes inside a read-only one).
 */
@Slf4j
@Component
@RequiredArgsConstructor
@Transactional(propagation = Propagation.NOT_SUPPORTED)
public class AutopilotCommands {

    private final SignalSkipService skipService;
    private final PositionRepository positionRepository;
    private final PortfolioEngine engine;
    private final com.trading.portfolio.ignored.IgnoredHoldingService ignoredHoldings;

    public String skip(Long userId, String arg) {
        Optional<Long> id = parseId(arg);
        if (id.isEmpty()) return "Usage: /skip <signal #number> — the number from the 'Queued for auto-trade' message.";
        try {
            Signal signal = skipService.skip(userId, id.get());
            return "Skipped #" + id.get() + " " + signal.getSymbol()
                    + " — autopilot won't trade it for you. Undo: /unskip " + id.get();
        } catch (IllegalArgumentException e) {
            return e.getMessage() + ".";
        }
    }

    public String unskip(Long userId, String arg) {
        Optional<Long> id = parseId(arg);
        if (id.isEmpty()) return "Usage: /unskip <signal #number>";
        skipService.unskip(userId, id.get());
        return "Autopilot may trade signal #" + id.get() + " for you again.";
    }

    public String ignore(Long userId, String arg) {
        if (arg == null || arg.isBlank()) return "Usage: /ignore <SYMBOL> — e.g. /ignore INFY";
        try {
            String symbol = ignoredHoldings.ignore(userId, arg);
            return "OK — no more unmanaged-holding alerts for " + symbol + ". Undo: /unignore " + symbol;
        } catch (IllegalArgumentException e) {
            return e.getMessage() + ".";
        }
    }

    public String unignore(Long userId, String arg) {
        if (arg == null || arg.isBlank()) return "Usage: /unignore <SYMBOL>";
        try {
            String symbol = ignoredHoldings.unignore(userId, arg);
            return "Alerts for " + symbol + " are back on.";
        } catch (IllegalArgumentException e) {
            return e.getMessage() + ".";
        }
    }

    public String cancel(Long userId, String arg) {
        Optional<Long> id = parseId(arg);
        if (id.isEmpty()) return "Usage: /cancel <order #number> — the number from the 'Order placed' message.";
        Optional<Position> pos = positionRepository.findById(id.get())
                .filter(p -> p.getUser() != null && userId.equals(p.getUser().getId()));
        if (pos.isEmpty()) return "No unfilled order #" + id.get() + " found for you.";
        if (pos.get().getStatus() != PositionStatus.PENDING_ENTRY) {
            return pos.get().getSymbol() + " (#" + id.get() + ") is " + describe(pos.get().getStatus())
                    + " — nothing to cancel. Use the Positions page to exit.";
        }
        try {
            engine.cancelPendingPosition(userId, id.get());
            return "Cancelled the " + pos.get().getSymbol() + " order (#" + id.get() + ").";
        } catch (IllegalStateException e) {
            return "Couldn't cancel #" + id.get() + ": " + e.getMessage();
        } catch (RuntimeException e) {
            log.error("[TELEGRAM] /cancel {} for user={} failed: {}", id.get(), userId, e.getMessage(), e);
            return "Couldn't cancel #" + id.get() + " — check the Orders page or Kite.";
        }
    }

    private static String describe(PositionStatus status) {
        return status == PositionStatus.ACTIVE ? "already filled" : "already " + status.name().toLowerCase().replace('_', ' ');
    }

    private static Optional<Long> parseId(String arg) {
        if (arg == null) return Optional.empty();
        String trimmed = arg.trim().replaceFirst("^#", "");
        if (!trimmed.matches("\\d{1,18}")) return Optional.empty();
        return Optional.of(Long.parseLong(trimmed));
    }
}
