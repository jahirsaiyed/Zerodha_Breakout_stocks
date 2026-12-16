package com.trading.instagram.dto;

import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.util.List;

public record DeleteTradesRequest(
        @NotEmpty(message = "select at least one Instagram trade")
        @Size(max = 200, message = "delete at most 200 trades at a time")
        List<@NotNull Long> ids
) {}
