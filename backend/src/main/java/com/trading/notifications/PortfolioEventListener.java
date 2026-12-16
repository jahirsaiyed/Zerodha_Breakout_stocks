package com.trading.notifications;

import com.trading.portfolio.events.*;
import com.trading.signals.PositionStatus;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.math.RoundingMode;

/**
 * Listens to portfolio domain events and dispatches Telegram notifications.
 *
 * Each handler runs {@link Async asynchronously} so a slow or failed Telegram
 * API call never blocks the portfolio engine scheduler.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class PortfolioEventListener {

    private final NotificationService notifications;

    @Async
    @EventListener
    public void onOrderPlaced(OrderPlacedEvent event) {
        notifications.notifyForPosition(event.positionId(), orderPlacedMessage(event));
    }

    @Async
    @EventListener
    public void onOrderFilled(OrderFilledEvent event) {
        String msg = "Order filled\n"
                + "Symbol: " + event.symbol() + "\n"
                + "Qty: " + event.filledQty() + "\n"
                + "Avg price: " + format(event.avgPrice())
                + (event.gttId() != null ? "\nGTT placed: " + event.gttId() : "");
        notifications.notifyForPosition(event.positionId(), msg);
    }

    @Async
    @EventListener
    public void onOrderCancelled(OrderCancelledEvent event) {
        String msg = "Order cancelled\n"
                + "Symbol: " + event.symbol() + "\n"
                + "Reason: " + event.reason();
        notifications.notifyForPosition(event.positionId(), msg);
    }

    @Async
    @EventListener
    public void onOrderExpired(OrderExpiredEvent event) {
        String msg = "Order expired (no fill)\n"
                + "Symbol: " + event.symbol() + "\n"
                + "Order: " + event.zerodhaOrderId();
        notifications.notifyForPosition(event.positionId(), msg);
    }

    @Async
    @EventListener
    public void onPositionClosed(PositionClosedEvent event) {
        String header = switch (event.closeStatus()) {
            case CLOSED_TARGET -> "Target hit";
            case CLOSED_SL     -> "Stop loss hit";
            case CLOSED_MANUAL -> "Manual exit";
            default            -> "Position closed (" + event.closeStatus() + ")";
        };
        StringBuilder msg = new StringBuilder(header)
                .append("\nSymbol: ").append(event.symbol());
        if (event.realisedPnl() != null) {
            BigDecimal pnl = event.realisedPnl().setScale(2, RoundingMode.HALF_UP);
            msg.append("\nP&L: ").append(pnl.compareTo(BigDecimal.ZERO) >= 0 ? "+" : "").append(pnl);
        }
        notifications.notifyForPosition(event.positionId(), msg.toString());
    }

    @Async
    @EventListener
    public void onTargetPartialExit(TargetPartialExitEvent event) {
        String msg = "Target reached — 50% sold\n"
                + "Symbol: " + event.symbol() + "\n"
                + "Sold: " + event.soldQty() + " shares @ ₹" + format(event.fillPrice()) + "\n"
                + "Remaining: " + event.remainingQty() + " shares\n"
                + "New SL (breakeven): ₹" + format(event.breakevenSl());
        notifications.notifyForPosition(event.positionId(), msg);
    }

    @Async
    @EventListener
    public void onOrderLookupFailed(OrderLookupFailedEvent event) {
        String msg = "Action needed: can't verify order status\n"
                + "Symbol: " + event.symbol() + "\n"
                + "Order: " + event.zerodhaOrderId() + "\n"
                + "Zerodha no longer has a record of this order (too old to query). "
                + "Please check your Zerodha order book / holdings and reconcile manually.";
        notifications.notifyForPosition(event.positionId(), msg);
    }

    @Async
    @EventListener
    public void onExitAlert(ExitAlertEvent event) {
        notifications.notifyForPosition(event.positionId(), "⚠ " + event.symbol() + "\n" + event.message());
    }

    @Async
    @EventListener
    public void onStopLossCheckSkipped(StopLossCheckSkippedEvent event) {
        String msg = "⚠ " + capitalize(event.basis().name().toLowerCase()) + " stop-loss check skipped\n"
                + event.positions() + " position(s) weren't checked because " + event.reason() + ".\n"
                + "Check them against their stops in Kite.";
        notifications.notifyUser(event.userId(), msg);
    }

    private static String capitalize(String s) {
        return s.isEmpty() ? s : Character.toUpperCase(s.charAt(0)) + s.substring(1);
    }

    @Async
    @EventListener
    public void onUnmanagedPosition(UnmanagedPositionEvent event) {
        String msg = "Alert: unmanaged position detected\n"
                + "Symbol: " + event.symbol() + "\n"
                + "Qty: " + event.quantity() + "\n"
                + "LTP: " + format(event.lastPrice()) + "\n"
                + "Keeping it outside the app? Reply /ignore " + event.symbol() + " to stop these alerts.";
        notifications.notifyUser(event.userId(), msg);
    }

    private static String format(BigDecimal value) {
        return value == null ? "N/A" : value.setScale(2, RoundingMode.HALF_UP).toPlainString();
    }

    static String orderPlacedMessage(OrderPlacedEvent e) {
        StringBuilder sb = new StringBuilder("Order placed: ").append(e.symbol()).append('\n')
                .append("Qty ").append(e.quantity()).append(" @ limit ₹").append(plain(e.limitPrice()));
        if (e.limitPrice() != null) {
            sb.append(" (≈ ₹").append(plain(e.limitPrice().multiply(java.math.BigDecimal.valueOf(e.quantity()))
                    .setScale(0, java.math.RoundingMode.HALF_UP))).append(')');
        }
        return sb.append('\n')
                .append("SL ₹").append(plain(e.stopLoss()))
                .append(" · Target ₹").append(plain(e.target()))
                .append(" · Source: ").append(sourceLabel(e.source())).append('\n')
                .append("Order: ").append(e.zerodhaOrderId()).append('\n')
                .append("Reply /cancel ").append(e.positionId()).append(" to cancel it while it's unfilled.")
                .toString();
    }

    private static String plain(java.math.BigDecimal v) {
        return v == null ? "–" : v.stripTrailingZeros().toPlainString();
    }

    private static String sourceLabel(com.trading.signals.SignalSource source) {
        if (source == null) return "Manual";
        return switch (source) {
            case GOOGLE_SHEET -> "Sheet";
            case INSTAGRAM -> "Instagram";
            case MANUAL -> "Manual";
        };
    }
}
