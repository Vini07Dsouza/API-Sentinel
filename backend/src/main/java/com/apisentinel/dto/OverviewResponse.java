package com.apisentinel.dto;

import java.time.LocalDateTime;

public record OverviewResponse(
        long totalMonitors,
        long activeMonitors,
        long inactiveMonitors,
        long healthyMonitors,
        long unhealthyMonitors,
        long operationalMonitors,
        long degradedMonitors,
        long downMonitors,
        long pausedMonitors,
        long pendingMonitors,
        long totalIncidents,
        long activeIncidents,
        long openIncidents,
        long acknowledgedIncidents,
        long resolvedIncidents,
        Double uptimePercentage,
        Double averageResponseTimeMs,
        Double minResponseTimeMs,
        Double maxResponseTimeMs,
        long totalChecks,
        long successfulChecks,
        long failedChecks,
        LocalDateTime windowStart,
        LocalDateTime windowEnd,
        String period
) {
}
