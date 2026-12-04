package com.trading.instagram;

import jakarta.persistence.AttributeConverter;
import jakarta.persistence.Converter;

import java.math.BigDecimal;
import java.util.Arrays;
import java.util.List;
import java.util.stream.Collectors;

/** Stores a list of target levels as a comma-separated string, e.g. "978,1020.5". */
@Converter
public class TargetsConverter implements AttributeConverter<List<BigDecimal>, String> {

    @Override
    public String convertToDatabaseColumn(List<BigDecimal> targets) {
        if (targets == null || targets.isEmpty()) {
            return "";
        }
        return targets.stream().map(BigDecimal::toPlainString).collect(Collectors.joining(","));
    }

    @Override
    public List<BigDecimal> convertToEntityAttribute(String column) {
        if (column == null || column.isBlank()) {
            return List.of();
        }
        return Arrays.stream(column.split(","))
                .map(String::trim)
                .filter(s -> !s.isEmpty())
                .map(BigDecimal::new)
                .toList();
    }
}
