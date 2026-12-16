package com.trading.instagram;

import com.trading.portfolio.jobs.RecordedJob;
import com.trading.instagram.dto.AddToSignalsResult;
import com.trading.notifications.NotificationService;
import com.trading.users.UserConfigRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.stream.Collectors;

/**
 * Once a night, copies recent Instagram setups into signals when at least one user has
 * "Auto-add Instagram signals" switched on, then tells those users on Telegram what was added.
 * Signals are shared, so whether each user trades them is still up to their own auto-trade setting.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class InstagramAutoAddScheduler {

    private static final ZoneId IST = ZoneId.of("Asia/Kolkata");

    private final UserConfigRepository userConfigRepository;
    private final InstagramTradeService instagramTradeService;
    private final NotificationService notificationService;

    @RecordedJob("instagram-auto-add")
    @Scheduled(cron = "0 30 2 * * *", zone = "Asia/Kolkata")
    public void addRecentSetups() {
        List<Long> optedIn = userConfigRepository.findUserIdsWithAutoAddInstagramSignals();
        if (optedIn.isEmpty()) return;
        if (!userConfigRepository.existsAdminWithAutoAddInstagramSignals()) {
            log.info("[INSTAGRAM] nightly auto-add skipped — only admins' opt-in adds shared signals");
            return;
        }

        AddToSignalsResult result = instagramTradeService.addRecentToSignals(LocalDate.now(IST));
        List<AddToSignalsResult.Item> added = result.results().stream().filter(AddToSignalsResult.Item::added).toList();
        long failed = result.results().size() - added.size();
        log.info("[INSTAGRAM] nightly auto-add — added={} failed={}", added.size(), failed);
        if (added.isEmpty()) return;

        String message = message(added, failed);
        for (Long userId : optedIn) {
            try {
                notificationService.notifyUser(userId, message);
            } catch (Exception e) {
                log.warn("[INSTAGRAM] auto-add notice failed for userId={}: {}", userId, e.getMessage());
            }
        }
    }

    static String message(List<AddToSignalsResult.Item> added, long failed) {
        String symbols = added.stream().map(AddToSignalsResult.Item::symbol).collect(Collectors.joining(", "));
        return "Instagram: added " + added.size() + " new signal" + (added.size() == 1 ? "" : "s")
                + " overnight\n" + symbols
                + (failed > 0 ? "\n" + failed + " setup" + (failed == 1 ? "" : "s")
                        + " could not be added (see the Instagram page)" : "");
    }
}
