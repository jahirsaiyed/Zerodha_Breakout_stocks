package com.trading.users;

import jakarta.persistence.*;
import lombok.*;
import org.hibernate.annotations.UpdateTimestamp;
import java.math.BigDecimal;
import java.time.LocalDateTime;

@Entity
@Table(name = "user_configs")
@Data @NoArgsConstructor @AllArgsConstructor @Builder
public class UserConfig {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @OneToOne @JoinColumn(name = "user_id", nullable = false, unique = true)
    private User user;

    @Builder.Default
    @Column(name = "max_positions", nullable = false) private Integer maxPositions = 5;

    @Builder.Default
    @Enumerated(EnumType.STRING)
    @Column(name = "position_sizing_method", nullable = false)
    private PositionSizingMethod positionSizingMethod = PositionSizingMethod.FIXED;

    @Builder.Default
    @Column(name = "position_sizing_value", nullable = false)
    private BigDecimal positionSizingValue = new BigDecimal("10000");

    @Builder.Default
    @Column(name = "order_expiry_days", nullable = false) private Integer orderExpiryDays = 5;

    @Builder.Default
    @Column(name = "margin_usage_percent", nullable = false)
    private BigDecimal marginUsagePercent = new BigDecimal("100");

    @Column(name = "margin_usage_fixed_limit")
    private BigDecimal marginUsageFixedLimit;
    @Column(name = "zerodha_access_token") private String zerodhaAccessToken; // stored encrypted
    @Column(name = "zerodha_totp_secret") private String zerodhaTotpSecret;   // stored encrypted
    /** Zerodha client id this user connected; see ZerodhaAuthService#complete. */
    @Column(name = "zerodha_user_id", length = 32) private String zerodhaUserId;
    @Column(name = "telegram_chat_id") private String telegramChatId;
    @Column(name = "telegram_bot_token", length = 2000) private String telegramBotToken;
    @Column(name = "telegram_bot_username") private String telegramBotUsername;
    @Column(name = "telegram_bot_name") private String telegramBotName;
    @Builder.Default
    @Column(name = "trading_paused", nullable = false) private Boolean tradingPaused = false;

    @Builder.Default
    @Column(name = "sync_paused", nullable = false) private Boolean syncPaused = false;

    @Builder.Default
    @Column(name = "zerodha_connected", nullable = false) private Boolean zerodhaConnected = false;

    @Builder.Default
    @Column(name = "partial_profit_booking_enabled", nullable = false) private Boolean partialProfitBookingEnabled = true;

    @Builder.Default
    @Column(name = "partial_profit_booking_percent", nullable = false)
    private BigDecimal partialProfitBookingPercent = new BigDecimal("50");

    @Builder.Default
    @Column(name = "auto_trade_instagram", nullable = false) private Boolean autoTradeInstagram = true;

    @Builder.Default
    @Column(name = "near_stop_alerts_enabled", nullable = false) private Boolean nearStopAlertsEnabled = true;

    @Builder.Default
    @Column(name = "auto_add_instagram_signals", nullable = false) private Boolean autoAddInstagramSignals = false;

    @UpdateTimestamp
    @Column(name = "updated_at", nullable = false) private LocalDateTime updatedAt;
}
