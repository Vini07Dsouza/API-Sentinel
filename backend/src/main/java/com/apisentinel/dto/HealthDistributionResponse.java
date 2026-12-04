package com.apisentinel.dto;

public record HealthDistributionResponse(
        long operational,
        long degraded,
        long down,
        long paused,
        long pending
) {
}
