package com.apisentinel.dto;

import com.apisentinel.enums.IncidentSeverity;
import com.apisentinel.enums.IncidentStatus;
import com.apisentinel.enums.ResolutionType;

import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

public record IncidentResponse(
        UUID id,
        UUID monitorId,
        String monitorName,
        String title,
        String description,
        IncidentSeverity severity,
        IncidentStatus status,
        LocalDateTime startedAt,
        LocalDateTime acknowledgedAt,
        LocalDateTime resolvedAt,
        ResolutionType resolutionType,
        int failureCount,
        LocalDateTime lastFailureAt,
        String lastError,
        List<IncidentEventResponse> events
) {
}
