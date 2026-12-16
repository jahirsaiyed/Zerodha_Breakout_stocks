package com.trading.portfolio;

import com.trading.portfolio.jobs.RecordedJob;
import com.trading.notifications.NotificationService;
import com.trading.portfolio.dto.LivePositionResponse;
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
 * IST-zoned daily jobs:
 * <ul>
 *   <li>06:15 — Bulk-expire all Zerodha tokens (they reset at 6 AM IST)</li>
 *   <li>08:00 — Telegram re-login reminder for users without a valid Zerodha token</li>
 *   <li>15:45 — Per-user daily P&amp;L summary via Telegram</li>
 * </ul>
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class DailyScheduler {

    private static final ZoneId IST = ZoneId.of("Asia/Kolkata");

    /** Caps the per-position lines in the Telegram summary to stay under Telegram's 4096-char message limit. */
    private static final int MAX_LISTED_POSITIONS = 25;

    private static final List<PositionStatus> CLOSED_STATUSES = List.of(
            PositionStatus.CLOSED_TARGET,
            PositionStatus.CLOSED_SL,
            PositionStatus.CLOSED_MANUAL
    );

    private final UserConfigRepository userConfigRepository;
    private final PositionRepository   positionRepository;
    private final NotificationService  notificationService;
    private final LivePriceService     livePriceService;
    private final com.trading.zerodha.quickconnect.ZerodhaQuickConnectService quickConnect;
    private final com.trading.autopilot.AutopilotStatusReport autopilotStatus;

    // ── 6:15 AM IST — Bulk-expire Zerodha tokens ─────────────────────────────

    @RecordedJob("token-expiry")
    @Scheduled(cron = "0 15 6 * * MON-FRI", zone = "Asia/Kolkata")
    @Transactional
    public void expireAllTokens() {
        List<UserConfig> connected = userConfigRepository.findByZerodhaConnectedTrue();
        log.info("[AUTH] token expiry START — {} connected user(s)", connected.size());
        for (UserConfig config : connected) {
            config.setZerodhaAccessToken(null);
            config.setZerodhaConnected(false);
        }
        userConfigRepository.saveAll(connected);
        log.info("[AUTH] token expiry DONE — {} token(s) expired", connected.size());
    }

    // ── 8:00 AM IST — Zerodha re-login reminder ──────────────────────────────

    @RecordedJob("relogin-reminder")
    @Scheduled(cron = "0 0 8 * * MON-FRI", zone = "Asia/Kolkata")
    @Transactional(readOnly = true)
    public void sendReloginReminders() {
        remindDisconnected(false);
    }

    /** 09:00 and 09:10: a last nudge, with a fresh link, for anyone still not connected before the open. */
    @RecordedJob("relogin-follow-up")
    @Scheduled(cron = "0 0 9 * * MON-FRI", zone = "Asia/Kolkata")
    @Scheduled(cron = "0 10 9 * * MON-FRI", zone = "Asia/Kolkata")
    @Transactional(readOnly = true)
    public void sendReloginFollowUps() {
        remindDisconnected(true);
    }

    private void remindDisconnected(boolean followUp) {
        List<UserConfig> configs = userConfigRepository.findAll();
        log.info("[NOTIFY] re-login {} START — {} user(s) to check", followUp ? "follow-up" : "reminder", configs.size());
        int reminded = 0;

        for (UserConfig config : configs) {
            boolean needsReconnect = !Boolean.TRUE.equals(config.getZerodhaConnected())
                    || config.getZerodhaAccessToken() == null;
            boolean hasTelegram = config.getTelegramBotToken() != null
                    && config.getTelegramChatId() != null
                    && !config.getTelegramChatId().isBlank();
            if (needsReconnect && hasTelegram) {
                notificationService.notifyUser(config.getUser().getId(),
                        reloginMessage(config.getUser().getId(), followUp),
                        "Connect Zerodha for today's trading — your one-tap link is in Telegram.");
                reminded++;
            }
        }

        log.info("[NOTIFY] re-login {} DONE — reminded {} user(s)", followUp ? "follow-up" : "reminder", reminded);
    }

    private String reloginMessage(Long userId, boolean followUp) {
        String opening = followUp
                ? "Zerodha still isn't connected — autopilot can't trade at 09:15 until you connect."
                : "Good morning! Connect Zerodha to start today's trading.";
        try {
            return opening + "\nTap to connect (shows your TOTP code, then opens Kite login):\n"
                    + quickConnect.issueLink(userId)
                    + "\nThe link works once, within 30 minutes.";
        } catch (RuntimeException e) {
            log.warn("[NOTIFY] user={} quick-connect link failed: {} — sending the plain reminder", userId, e.getMessage());
            return opening + " Open the app → Settings → Connect Zerodha.";
        }
    }

    // ── 3:45 PM IST — Daily P&L summary ─────────────────────────────────────

    @RecordedJob("daily-summary")
    @Scheduled(cron = "0 45 15 * * MON-FRI", zone = "Asia/Kolkata")
    @Transactional(readOnly = true)
    public void sendDailySummary() {
        LocalDateTime startOfDay = LocalDate.now(IST).atStartOfDay();

        List<UserConfig> configs = userConfigRepository.findAll();
        log.info("[NOTIFY] daily P&L summary START — {} user(s)", configs.size());
        List<com.trading.autopilot.AutopilotStatusReport.JobHealth> health = jobHealthOrEmpty();
        for (UserConfig config : configs) {
            try {
                buildAndSendSummary(config, startOfDay, health);
            } catch (Exception e) {
                log.warn("[NOTIFY] daily summary failed for userId={}: {}", config.getUser().getId(), e.getMessage());
            }
        }
        log.info("[NOTIFY] daily P&L summary DONE");
    }

    private List<com.trading.autopilot.AutopilotStatusReport.JobHealth> jobHealthOrEmpty() {
        try {
            return autopilotStatus.todaysJobHealth();
        } catch (RuntimeException e) {
            log.warn("[NOTIFY] autopilot job health unavailable: {}", e.getMessage());
            return List.of();
        }
    }

    private void buildAndSendSummary(UserConfig config, LocalDateTime startOfDay,
                                     List<com.trading.autopilot.AutopilotStatusReport.JobHealth> health) {
        Long userId = config.getUser().getId();

        List<Position> activePositions = positionRepository.findByUserIdAndStatus(userId, PositionStatus.ACTIVE);
        long pending = positionRepository.countByUserIdAndStatusIn(userId, List.of(PositionStatus.PENDING_ENTRY));

        List<Position> closedToday = positionRepository
                .findByUserIdAndStatusInAndClosedAtAfter(userId, CLOSED_STATUSES, startOfDay);

        BigDecimal todayPnl = closedToday.stream()
                .map(p -> p.getRealisedPnl() != null ? p.getRealisedPnl() : BigDecimal.ZERO)
                .reduce(BigDecimal.ZERO, BigDecimal::add);

        int wins   = (int) closedToday.stream().filter(p -> p.getStatus() == PositionStatus.CLOSED_TARGET).count();
        int losses = (int) closedToday.stream().filter(p -> p.getStatus() == PositionStatus.CLOSED_SL).count();

        StringBuilder msg = new StringBuilder();
        msg.append("Daily Summary\n");
        msg.append("─────────────────\n");
        msg.append("Active positions: ").append(activePositions.size()).append("\n");
        msg.append("Pending entry:    ").append(pending).append("\n");
        msg.append("\n");

        appendOpenPositions(msg, config, activePositions);

        if (closedToday.isEmpty()) {
            msg.append("No trades closed today.");
        } else {
            msg.append("Closed today: ").append(closedToday.size())
               .append(" trade(s)  ").append(wins).append("W / ").append(losses).append("L\n");
            msg.append("Today P&L: ").append(signed(todayPnl));
            msg.append("\n\nTrades closed today:");
            for (Position p : closedToday) {
                String outcome = switch (p.getStatus()) {
                    case CLOSED_TARGET -> "Target";
                    case CLOSED_SL     -> "SL hit";
                    default            -> "Manual";
                };
                msg.append("\n  ").append(p.getSymbol())
                   .append("  ").append(outcome)
                   .append("  ₹").append(signed(p.getRealisedPnl()));
            }
        }

        if (!health.isEmpty()) {
            try {
                msg.append("\n\n").append(autopilotStatus.block(config, health));
            } catch (RuntimeException e) {
                log.warn("[NOTIFY] autopilot block failed for userId={}: {}", userId, e.getMessage());
            }
        }

        notificationService.notifyUser(userId, msg.toString());
    }

    /**
     * Appends an "Open Positions" section listing each ACTIVE position's live LTP and
     * unrealised P&L, plus a total. LTPs come from the user's connected broker (holdings +
     * day positions); a position shows "—" instead of a price/P&L when unavailable
     * (Zerodha disconnected, token expired, etc.) rather than failing the whole summary.
     */
    private void appendOpenPositions(StringBuilder msg, UserConfig config, List<Position> activePositions) {
        if (activePositions.isEmpty()) return;

        Set<String> symbols = activePositions.stream().map(Position::getSymbol).collect(Collectors.toSet());
        Map<String, BigDecimal> prices = livePriceService.getLivePrices(config, symbols);

        List<LivePositionResponse> live = activePositions.stream()
                .map(p -> LivePositionResponse.of(p, prices.get(p.getSymbol())))
                .toList();

        BigDecimal totalUnrealised = BigDecimal.ZERO;
        int missingPriceCount = 0;

        msg.append("Open Positions:\n");
        for (int i = 0; i < live.size(); i++) {
            LivePositionResponse lp = live.get(i);
            if (lp.unrealisedPnl() != null) {
                totalUnrealised = totalUnrealised.add(lp.unrealisedPnl());
            } else {
                missingPriceCount++;
            }
            if (i < MAX_LISTED_POSITIONS) {
                msg.append("  ").append(lp.symbol())
                   .append("  qty=").append(lp.quantity())
                   .append("  entry=").append(fmt(lp.avgEntryPrice()))
                   .append("  ltp=").append(fmt(lp.ltp()))
                   .append("  P&L=").append(signed(lp.unrealisedPnl()))
                   .append("\n");
            }
        }
        if (live.size() > MAX_LISTED_POSITIONS) {
            msg.append("  ...and ").append(live.size() - MAX_LISTED_POSITIONS).append(" more\n");
        }

        msg.append("Total unrealised P&L: ").append(signed(totalUnrealised));
        if (missingPriceCount > 0) {
            msg.append("  (").append(missingPriceCount).append(" position(s) priced unavailable)");
        }
        msg.append("\n\n");
    }

    private static String fmt(BigDecimal value) {
        return value == null ? "—" : value.setScale(2, RoundingMode.HALF_UP).toPlainString();
    }

    private static String signed(BigDecimal value) {
        if (value == null) return "—";
        String sign = value.compareTo(BigDecimal.ZERO) >= 0 ? "+" : "";
        return sign + value.setScale(2, RoundingMode.HALF_UP).toPlainString();
    }
}
