package com.apisentinel.dto;

import java.time.LocalDateTime;

public record LatencyPointResponse(
        LocalDateTime timestamp,
        Double averageResponseTimeMs,
        Double minResponseTimeMs,
        Double maxResponseTimeMs
) {
}
