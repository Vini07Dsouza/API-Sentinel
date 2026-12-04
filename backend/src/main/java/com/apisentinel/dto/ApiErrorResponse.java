package com.apisentinel.dto;

import java.time.LocalDateTime;
import java.util.List;

public record ApiErrorResponse(
        LocalDateTime timestamp,
        int status,
        String error,
        String message,
        String path,
        List<FieldErrorResponse> errors
) {
    public record FieldErrorResponse(String field, String message, String defaultMessage) {
    }
}
