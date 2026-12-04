package com.apisentinel.dto;

import com.apisentinel.enums.NotificationKind;

import java.time.LocalDateTime;
import java.util.UUID;

public record NotificationResponse(
        UUID id,
        NotificationKind kind,
        String title,
        String body,
        UUID incidentId,
        UUID endpointId,
        boolean read,
        LocalDateTime createdAt
) {
}
