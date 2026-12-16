package com.trading.portfolio;

import com.trading.portfolio.jobs.RecordedJob;
import com.trading.common.MarketHours;
import com.trading.signals.StopLossBasis;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;


/**
 * Drives the portfolio engine on a schedule.
 *
 * <ul>
 *   <li>Core loop — every 15 min during market hours</li>
 *   <li>Fill check — every 5 min during market hours</li>
 *   <li>GTT reconcile — every 30 min during market hours, then missing target GTTs are re-placed</li>
 *   <li>Closing-basis stop-loss checks — hourly at :16, daily/weekly at 15:25, close check at 15:32</li>
 *   <li>Stop-loss exits — every 5 min during market hours, until each sell is confirmed</li>
 *   <li>Unmanaged detection — once per day at market open</li>
 * </ul>
 *
 * All crons are in IST (Asia/Kolkata) to align with NSE market hours (09:15–15:30).
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class PortfolioScheduler {

    /** Shared with the daily summary's Autopilot block, which compares recorded runs with these. */
    public static final String CORE_LOOP_CRON = "0 0/15 9-15 * * MON-FRI";
    public static final String FILL_CHECK_CRON = "0 0/5 9-15 * * MON-FRI";
    public static final String SL_HOURLY_CRON = "0 16 10-15 * * MON-FRI";
    public static final String SL_DAILY_CRON = "0 25 15 * * MON-FRI";
    public static final String SL_WEEKLY_CRON = "0 25 15 * * MON-FRI"; // runs only on the week's last trading day
    public static final String SL_CLOSE_CRON = "0 32 15 * * MON-FRI";

    private final PortfolioEngine engine;
    private final StopLossExitService slExits;
    private final TargetGttRepair targetRepair;
    private final MarketHours marketHours;

    /**
     * Place new entry orders — every 15 min, 09:15–15:30 IST, Mon–Fri.
     * The cron starts at :00 (a {@code 15/15} minute field would only fire at :15/:30/:45,
     * leaving a 30-minute gap every hour); ticks outside market hours are skipped.
     */
    @RecordedJob("core-loop")
    @Scheduled(cron = CORE_LOOP_CRON, zone = "Asia/Kolkata")
    public void runCoreLoop() {
        if (!marketHours.isOpenNow()) return;
        log.debug("Scheduler: runCoreLoop triggered");
        engine.runCoreLoop();
    }

    /**
     * Check order fills — every 5 min, 09:15–15:30 IST, Mon–Fri.
     * Same reasoning as {@link #runCoreLoop()}: {@code 15/5} would leave a 20-minute gap every hour.
     */
    @RecordedJob("fill-check")
    @Scheduled(cron = FILL_CHECK_CRON, zone = "Asia/Kolkata")
    public void checkOrderFills() {
        if (!marketHours.isOpenNow()) return;
        log.debug("Scheduler: checkOrderFills triggered");
        engine.checkOrderFills();
    }

    /**
     * EOD fill check — runs once at 15:35 IST Mon–Fri.
     * Catches DAY-validity limit orders that Zerodha auto-cancelled at market close (15:30)
     * but may not have been detected during the last market-hours fill-check run.
     */
    @RecordedJob("fill-check-eod")
    @Scheduled(cron = "0 35 15 * * MON-FRI", zone = "Asia/Kolkata")
    public void checkOrderFillsEod() {
        log.debug("Scheduler: checkOrderFillsEod triggered");
        engine.checkOrderFills();
    }

    /** Reconcile GTT exits — every 30 min, 09:00–16:00 IST, Mon–Fri */
    @RecordedJob("gtt-reconcile")
    @Scheduled(cron = "0 0/30 9-16 * * MON-FRI", zone = "Asia/Kolkata")
    public void reconcileGttExits() {
        log.debug("Scheduler: reconcileGttExits triggered");
        engine.reconcileGttExits();
        targetRepair.repairMissingTargets();
    }

    /** Detect unmanaged positions — once at 09:20 IST, Mon–Fri */
    @RecordedJob("unmanaged-scan")
    @Scheduled(cron = "0 20 9 * * MON-FRI", zone = "Asia/Kolkata")
    public void detectUnmanagedPositions() {
        log.debug("Scheduler: detectUnmanagedPositions triggered");
        engine.detectUnmanagedPositions();
    }

    /**
     * Closing-basis SL check — HOURLY: one minute after each NSE hourly candle closes
     * (candles run 09:15–10:15, 10:15–11:15 …, so the checks fire 10:16–15:16 IST). Skipped on holidays.
     */
    @RecordedJob("sl-hourly")
    @Scheduled(cron = SL_HOURLY_CRON, zone = "Asia/Kolkata")
    public void checkHourlyStopLoss() {
        if (!marketHours.isTradingDayNow()) return;
        log.debug("Scheduler: checkHourlyStopLoss triggered");
        slExits.checkBasis(StopLossBasis.HOURLY);
    }

    /**
     * Closing-basis SL check — DAILY: 15:25 IST, while the market is still open, so a breached
     * position is sold the same day; the LTP five minutes before the close stands in for the close.
     * Skipped on holidays (there is no new candle).
     */
    @RecordedJob("sl-daily")
    @Scheduled(cron = SL_DAILY_CRON, zone = "Asia/Kolkata")
    public void checkDailyStopLoss() {
        if (!marketHours.isTradingDayNow()) return;
        log.debug("Scheduler: checkDailyStopLoss triggered");
        slExits.checkBasis(StopLossBasis.DAILY);
    }

    /**
     * Closing-basis SL check — WEEKLY: 15:25 IST on the week's last trading day (Friday, or earlier when
     * Friday is a holiday), same reasoning as the daily check.
     */
    @RecordedJob("sl-weekly")
    @Scheduled(cron = SL_WEEKLY_CRON, zone = "Asia/Kolkata")
    public void checkWeeklyStopLoss() {
        if (!MarketHours.isLastTradingDayOfWeek(marketHours.now().toLocalDate())) return;
        log.debug("Scheduler: checkWeeklyStopLoss triggered");
        slExits.checkBasis(StopLossBasis.WEEKLY);
    }

    /**
     * Closing-basis SL check on the actual close — 15:32 IST, after the market shuts: a daily (and on the
     * week's last trading day, weekly) position that closed below its stop but wasn't caught at 15:25 is
     * marked SL due and sold from 09:15 the next trading day. Skipped on holidays.
     */
    @RecordedJob("sl-close")
    @Scheduled(cron = SL_CLOSE_CRON, zone = "Asia/Kolkata")
    public void checkClosingStopLoss() {
        if (!marketHours.isTradingDayNow()) return;
        log.debug("Scheduler: checkClosingStopLoss triggered");
        slExits.checkBasis(StopLossBasis.DAILY);
        if (MarketHours.isLastTradingDayOfWeek(marketHours.now().toLocalDate())) {
            slExits.checkBasis(StopLossBasis.WEEKLY);
        }
    }
    /**
     * Stop-loss exits — every 5 min while the market is open: places, follows, re-prices and retries
     * the sell of each SL-due position until Zerodha confirms it. The 09:15 tick sells breaches found
     * after the previous close.
     */
    @RecordedJob("sl-exits")
    @Scheduled(cron = FILL_CHECK_CRON, zone = "Asia/Kolkata")
    public void processStopLossExits() {
        if (!marketHours.isOpenNow()) return;
        log.debug("Scheduler: processStopLossExits triggered");
        slExits.processDueExits();
    }
}
