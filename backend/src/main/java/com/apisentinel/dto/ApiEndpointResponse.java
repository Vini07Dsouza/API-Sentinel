package com.apisentinel.dto;

import com.apisentinel.enums.AuthType;
import com.apisentinel.enums.HttpMethod;
import com.apisentinel.enums.MonitorStatus;

import java.time.LocalDateTime;
import java.util.Map;
import java.util.UUID;

public record ApiEndpointResponse(
        UUID id,
        String name,
        String url,
        HttpMethod method,
        int intervalSeconds,
        int timeoutMs,
        int expectedStatusCode,
        String description,
        Map<String, String> headers,
        AuthType authType,
        String authUsername,
        String apiKeyHeader,
        boolean paused,
        boolean enabled,
        MonitorStatus status,
        Long lastResponseTimeMs,
        Integer lastStatusCode,
        Double uptimePercentage,
        LocalDateTime lastCheckedAt,
        String lastError,
        LocalDateTime createdAt,
        LocalDateTime updatedAt
) {
}
