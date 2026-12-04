package com.apisentinel.dto;

import com.apisentinel.enums.AuthType;
import com.apisentinel.enums.HttpMethod;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.util.Map;

/**
 * Create/update payload. Secret fields are optional on update: an empty value keeps the stored secret.
 */
public record ApiEndpointRequest(
        @NotBlank(message = "Name is required")
        @Size(max = 120, message = "Name must be at most 120 characters")
        String name,

        @NotBlank(message = "URL is required")
        @Size(max = 2048, message = "URL is too long")
        String url,

        @NotNull(message = "HTTP method is required")
        HttpMethod method,

        @NotNull(message = "Monitoring interval is required")
        @Min(value = 30, message = "Monitoring interval must be at least 30 seconds")
        @Max(value = 86400, message = "Monitoring interval must be at most 24 hours")
        Integer intervalSeconds,

        @NotNull(message = "Timeout is required")
        @Min(value = 1000, message = "Timeout must be at least 1000 ms")
        @Max(value = 30000, message = "Timeout must be at most 30000 ms")
        Integer timeoutMs,

        @NotNull(message = "Expected status code is required")
        @Min(value = 100, message = "Expected status code must be between 100 and 599")
        @Max(value = 599, message = "Expected status code must be between 100 and 599")
        Integer expectedStatusCode,

        @Size(max = 1000, message = "Description must be at most 1000 characters")
        String description,

        Map<String, String> headers,

        AuthType authType,
        String authToken,
        String authUsername,
        String authPassword,
        String apiKeyHeader,
        String apiKeyValue
) {
}
