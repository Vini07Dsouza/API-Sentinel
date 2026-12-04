package com.apisentinel.dto;

import java.time.LocalDateTime;

public record AvailabilityResponse(
        Double uptimePercentage,
        long downtimeDurationMs,
        long totalChecks,
        long successfulChecks,
        long failedChecks,
        Double successRate,
        Double failureRate,
        LocalDateTime windowStart,
        LocalDateTime windowEnd,
        String period
) {
}
