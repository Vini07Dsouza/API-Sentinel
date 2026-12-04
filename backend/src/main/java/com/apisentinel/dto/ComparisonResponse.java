package com.apisentinel.dto;

import com.apisentinel.enums.MonitorStatus;

import java.util.UUID;

public record ComparisonResponse(
        UUID monitorId,
        String monitorName,
        MonitorStatus status,
        Double uptimePercentage,
        Double averageResponseTimeMs,
        Double minResponseTimeMs,
        Double maxResponseTimeMs,
        Double p95ResponseTimeMs,
        long failures,
        long checks
) {
}
