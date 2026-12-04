package com.apisentinel.dto;

import com.apisentinel.enums.FailureKind;

import java.time.LocalDateTime;
import java.util.UUID;

public record CheckResultResponse(
        Long id,
        UUID monitorId,
        LocalDateTime checkedAt,
        Long responseTimeMs,
        Integer statusCode,
        boolean success,
        String errorMessage,
        FailureKind failureKind,
        int attemptCount
) {
}
