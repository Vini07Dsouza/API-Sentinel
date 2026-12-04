package com.apisentinel.dto;

import com.apisentinel.enums.IncidentEventType;

import java.time.LocalDateTime;

public record IncidentEventResponse(
        LocalDateTime timestamp,
        IncidentEventType type,
        String message
) {
}
