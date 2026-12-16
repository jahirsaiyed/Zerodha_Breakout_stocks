package com.trading.portfolio;

import com.trading.portfolio.jobs.RecordedJob;
import com.trading.notifications.NotificationService;
import com.trading.signals.Position;
import com.trading.signals.PositionRepository;
import com.trading.signals.PositionStatus;
import com.trading.users.UserConfig;
import com.trading.users.UserConfigRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Warns a user on Telegram when an active position trades within {@link #NEAR_STOP_PCT}% above
 * its stop loss — at most once per position per trading day, and only for users who keep
 * near-stop alerts on and have a Telegram bot connected.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class NearStopAlertScheduler {

    static final BigDecimal NEAR_STOP_PCT = BigDecimal.valueOf(2);
    private static final ZoneId IST = ZoneId.of("Asia/Kolkata");

    private final UserConfigRepository userConfigRepository;
    private final PositionRepository positionRepository;
    private final NotificationService notificationService;
    private final LivePriceService livePriceService;

    @RecordedJob("near-stop-alerts")
    @Scheduled(cron = "0 7/15 9-15 * * MON-FRI", zone = "Asia/Kolkata")
    @Transactional
    public void checkNearStops() {
        LocalDateTime startOfDay = LocalDate.now(IST).atStartOfDay();
        for (UserConfig config : userConfigRepository.findAll()) {
            if (!wantsAlerts(config)) continue;
            try {
                checkUser(config, startOfDay);
            } catch (Exception e) {
                log.warn("[NEAR-SL] check failed for userId={}: {}", config.getUser().getId(), e.getMessage());
            }
        }
    }

    private static boolean wantsAlerts(UserConfig config) {
        return !Boolean.FALSE.equals(config.getNearStopAlertsEnabled())
                && Boolean.TRUE.equals(config.getZerodhaConnected())
                && config.getTelegramBotToken() != null
                && config.getTelegramChatId() != null
                && !config.getTelegramChatId().isBlank();
    }

    private void checkUser(UserConfig config, LocalDateTime startOfDay) {
        Long userId = config.getUser().getId();
        List<Position> due = positionRepository.findByUserIdAndStatus(userId, PositionStatus.ACTIVE).stream()
                .filter(p -> p.getNearStopAlertedAt() == null || p.getNearStopAlertedAt().isBefore(startOfDay))
                .filter(p -> stopOf(p) != null)
                .toList();
        if (due.isEmpty()) return;

        Set<String> symbols = due.stream().map(Position::getSymbol).collect(Collectors.toSet());
        Map<String, BigDecimal> prices = livePriceService.getLivePrices(config, symbols);

        for (Position p : due) {
            BigDecimal ltp = prices.get(p.getSymbol());
            BigDecimal stop = stopOf(p);
            if (!isNearStop(ltp, stop)) continue;
            notificationService.notifyUser(userId, message(p, ltp, stop));
            p.setNearStopAlertedAt(LocalDateTime.now());
            positionRepository.save(p);
            log.info("[NEAR-SL] alerted pos={} symbol={} ltp={} stop={}", p.getId(), p.getSymbol(), ltp, stop);
        }
    }

    /** The stop the exit logic uses: the breakeven stop once set, otherwise the signal's stop loss. */
    static BigDecimal stopOf(Position p) {
        if (p.getBreakevenSl() != null) return p.getBreakevenSl();
        return p.getSignal() != null ? p.getSignal().getStopLoss() : null;
    }

    /** True when the price is above the stop but no more than {@link #NEAR_STOP_PCT}% away from it. */
    static boolean isNearStop(BigDecimal ltp, BigDecimal stop) {
        if (ltp == null || stop == null || ltp.signum() <= 0 || ltp.compareTo(stop) <= 0) return false;
        BigDecimal gapPct = ltp.subtract(stop).multiply(BigDecimal.valueOf(100))
                .divide(ltp, 4, RoundingMode.HALF_UP);
        return gapPct.compareTo(NEAR_STOP_PCT) <= 0;
    }

    private static String message(Position p, BigDecimal ltp, BigDecimal stop) {
        BigDecimal gapPct = ltp.subtract(stop).multiply(BigDecimal.valueOf(100))
                .divide(ltp, 2, RoundingMode.HALF_UP);
        return "Near stop: " + p.getSymbol()
                + "\nLTP " + ltp.setScale(2, RoundingMode.HALF_UP).toPlainString()
                + " is " + gapPct.toPlainString() + "% above the stop "
                + stop.setScale(2, RoundingMode.HALF_UP).toPlainString()
                + "\nQty " + p.getQuantity()
                + ", avg entry " + p.getAvgEntryPrice().setScale(2, RoundingMode.HALF_UP).toPlainString();
    }
}
