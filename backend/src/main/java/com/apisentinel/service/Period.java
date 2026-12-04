package com.apisentinel.service;

import com.apisentinel.exception.BadRequestException;

import java.time.Duration;
import java.time.LocalDateTime;

public enum Period {
    H24("24h", Duration.ofHours(24), Duration.ofHours(1)),
    D7("7d", Duration.ofDays(7), Duration.ofHours(6)),
    D30("30d", Duration.ofDays(30), Duration.ofDays(1));

    private final String value;
    private final Duration window;
    private final Duration bucket;

    Period(String value, Duration window, Duration bucket) {
        this.value = value;
        this.window = window;
        this.bucket = bucket;
    }

    public String value() {
        return value;
    }

    public Duration window() {
        return window;
    }

    public Duration bucket() {
        return bucket;
    }

    public LocalDateTime from(LocalDateTime now) {
        return now.minus(window);
    }

    public static Period from(String raw) {
        if (raw == null || raw.isBlank()) {
            return H24;
        }
        for (Period period : values()) {
            if (period.value.equalsIgnoreCase(raw.trim())) {
                return period;
            }
        }
        throw new BadRequestException("Period must be one of: 24h, 7d, 30d");
    }
}
