package com.trading.instagram;

import com.trading.signals.StopLossBasis;
import com.trading.signals.dto.CreateSignalRequest;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.math.BigDecimal;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class InstagramSignalMapperTest {

    private static InstagramTrade.InstagramTradeBuilder fortis() {
        return InstagramTrade.builder()
                .id(7L).symbol("FORTIS").timeframe("D").chartDate("2026-12-03")
                .entryLevel(new BigDecimal("839.00")).stopLoss(new BigDecimal("801.00"))
                .stopLossNote("DCB")
                .targets(List.of(new BigDecimal("900.00"), new BigDecimal("978.00")))
                .postShortcode("ABC").imageIndex(2)
                .postUrl("https://www.instagram.com/p/ABC/");
    }

    @Test
    @DisplayName("toCreateRequest uses the final (highest) target and lists every target in notes")
    void toCreateRequest_usesFinalTarget() {
        CreateSignalRequest req = InstagramSignalMapper.toCreateRequest(fortis().build());

        assertThat(req.symbol()).isEqualTo("FORTIS");
        assertThat(req.entryPrice()).isEqualByComparingTo("839");
        assertThat(req.stopLoss()).isEqualByComparingTo("801");
        assertThat(req.target()).isEqualByComparingTo("978");
        assertThat(req.closingBasis()).isEqualTo(StopLossBasis.DAILY);
        assertThat(req.notes())
                .contains("Instagram 2026-12-03 (D)")
                .contains("Targets: 900.00 / 978.00")
                .contains("Stop: DCB")
                .contains("https://www.instagram.com/p/ABC/");
    }

    @Test
    @DisplayName("toCreateRequest rejects a setup without a target")
    void toCreateRequest_noTarget_throws() {
        InstagramTrade t = fortis().targets(List.of()).build();
        assertThatThrownBy(() -> InstagramSignalMapper.toCreateRequest(t))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("no target");
    }

    @Test
    @DisplayName("toCreateRequest rejects a setup without a stop or entry")
    void toCreateRequest_missingLevels_throws() {
        assertThatThrownBy(() -> InstagramSignalMapper.toCreateRequest(fortis().stopLoss(null).build()))
                .hasMessageContaining("no stop loss");
        assertThatThrownBy(() -> InstagramSignalMapper.toCreateRequest(fortis().entryLevel(null).build()))
                .hasMessageContaining("no entry level");
    }

    @ParameterizedTest(name = "note={0} timeframe={1} -> {2}")
    @CsvSource(nullValues = "null", value = {
            "DCB,    W,     DAILY",   // stop note wins over timeframe
            "WCB,    D,     WEEKLY",
            "HCB,    D,     HOURLY",
            "null,   W,     WEEKLY",
            "null,   1W,    WEEKLY",
            "null,   M,     WEEKLY",
            "null,   1H,    HOURLY",
            "null,   4h,    HOURLY",
            "null,   15m,   HOURLY",
            "null,   D,     DAILY",
            "null,   null,  DAILY",
            "close,  2D,    DAILY",
    })
    void closingBasis(String note, String timeframe, StopLossBasis expected) {
        assertThat(InstagramSignalMapper.closingBasis(note, timeframe)).isEqualTo(expected);
    }

    @Test
    void sourceRef_identifiesPostImageAndSymbol() {
        assertThat(InstagramSignalMapper.sourceRef(fortis().build())).isEqualTo("IG:ABC#2:FORTIS");
    }
}
