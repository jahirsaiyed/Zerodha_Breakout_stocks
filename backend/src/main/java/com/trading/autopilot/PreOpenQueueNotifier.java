package com.trading.autopilot;

import com.trading.common.MarketHours;
import com.trading.notifications.NotificationService;
import com.trading.portfolio.PortfolioDbService;
import com.trading.portfolio.jobs.RecordedJob;
import com.trading.signals.Signal;
import com.trading.users.UserConfig;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.ZonedDateTime;
import java.util.Comparator;
import java.util.List;

/**
 * 09:05 IST heads-up: the signals autopilot will try at the 09:15 open, so the user can /skip any
 * before orders go in. Covers signals added overnight, whose grace ended outside market hours.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class PreOpenQueueNotifier {

    private final PortfolioDbService db;
    private final NotificationService notifications;

    @Scheduled(cron = "0 5 9 * * MON-FRI", zone = "Asia/Kolkata")
    @RecordedJob("pre-open-queue")
    public void sendPreOpenQueue() {
        for (UserConfig config : db.getConnectedUsers()) {
            try {
                notifyUser(config);
            } catch (RuntimeException e) {
                log.error("[AUTOPILOT] user={} pre-open queue failed: {}", config.getUser().getId(), e.getMessage(), e);
            }
        }
    }

    private void notifyUser(UserConfig config) {
        if (Boolean.TRUE.equals(config.getTradingPaused()) || Boolean.TRUE.equals(config.getSyncPaused())) return;
        Long userId = config.getUser().getId();
        List<Signal> candidates = db.getCandidateSignals(userId, db.getOccupiedSymbols(userId),
                        !Boolean.FALSE.equals(config.getAutoTradeInstagram())).stream()
                .sorted(Comparator.comparing(Signal::getId))
                .toList();
        if (candidates.isEmpty()) return;

        int max = config.getMaxPositions();
        int free = Math.max(0, max - (int) db.countActivePositions(userId));
        String slots = free == 0
                ? "All " + max + " slots are in use — no new entries will be placed unless a position closes."
                : free + " of " + max + " slots free — the best-ranked signals are tried first.";
        ZonedDateTime open = ZonedDateTime.now(MarketHours.IST).with(MarketHours.OPEN);
        notifications.notifyUser(userId,
                AutopilotTradeTrigger.queuedMessage(candidates, open) + "\n" + slots);
    }
}
