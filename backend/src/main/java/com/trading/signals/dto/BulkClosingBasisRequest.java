package com.trading.signals.dto;

import com.trading.signals.StopLossBasis;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.util.List;

public record BulkClosingBasisRequest(
        @NotEmpty(message = "select at least one signal")
        @Size(max = BulkLimits.MAX_SIGNALS, message = "select at most " + BulkLimits.MAX_SIGNALS + " signals at a time")
        List<@NotNull Long> ids,

        @NotNull(message = "closingBasis is required")
        StopLossBasis closingBasis
) {}
