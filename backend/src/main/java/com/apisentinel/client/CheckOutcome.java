package com.apisentinel.client;

import com.apisentinel.enums.FailureKind;

import java.time.LocalDateTime;

public record CheckOutcome(
        boolean success,
        Integer statusCode,
        Long responseTimeMs,
        FailureKind failureKind,
        String errorMessage,
        int attemptCount,
        LocalDateTime checkedAt
) {
    public static CheckOutcome success(Integer statusCode, long responseTimeMs, int attempts) {
        return new CheckOutcome(true, statusCode, responseTimeMs, FailureKind.NONE, null, attempts, LocalDateTime.now());
    }

    public static CheckOutcome failure(
            Integer statusCode,
            Long responseTimeMs,
            FailureKind kind,
            String message,
            int attempts
    ) {
        return new CheckOutcome(false, statusCode, responseTimeMs, kind, message, attempts, LocalDateTime.now());
    }

    public CheckOutcome withAttempts(int attempts) {
        return new CheckOutcome(success, statusCode, responseTimeMs, failureKind, errorMessage, attempts, checkedAt);
    }
}
