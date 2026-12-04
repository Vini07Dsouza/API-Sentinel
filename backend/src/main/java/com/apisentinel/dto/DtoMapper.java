package com.apisentinel.dto;

import com.apisentinel.entity.ApiEndpoint;
import com.apisentinel.entity.Incident;
import com.apisentinel.entity.IncidentEvent;
import com.apisentinel.entity.MonitoringResult;
import com.apisentinel.entity.Notification;
import com.apisentinel.enums.MonitorStatus;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@Component
@RequiredArgsConstructor
public class DtoMapper {

    private final ObjectMapper objectMapper;

    public ApiEndpointResponse toEndpoint(ApiEndpoint endpoint, Double uptimePercentage) {
        MonitorStatus status = !endpoint.isEnabled()
                ? MonitorStatus.PAUSED
                : (endpoint.getLastStatus() == null ? MonitorStatus.PENDING : endpoint.getLastStatus());
        return new ApiEndpointResponse(
                endpoint.getId(),
                endpoint.getName(),
                endpoint.getUrl(),
                endpoint.getMethod(),
                endpoint.getIntervalSeconds(),
                endpoint.getTimeoutMs(),
                endpoint.getExpectedStatusCode(),
                endpoint.getDescription(),
                readHeaders(endpoint.getHeadersJson()),
                endpoint.getAuthType(),
                endpoint.getAuthUsername(),
                endpoint.getApiKeyHeader(),
                !endpoint.isEnabled(),
                endpoint.isEnabled(),
                status,
                endpoint.getLastResponseMs(),
                endpoint.getLastStatusCode(),
                uptimePercentage,
                endpoint.getLastCheckedAt(),
                endpoint.getLastError(),
                endpoint.getCreatedAt(),
                endpoint.getUpdatedAt()
        );
    }

    public CheckResultResponse toCheck(MonitoringResult result) {
        return new CheckResultResponse(
                result.getId(),
                result.getEndpoint().getId(),
                result.getCheckedAt(),
                result.getResponseTimeMs(),
                result.getStatusCode(),
                result.isSuccess(),
                result.getErrorMessage(),
                result.getFailureKind(),
                result.getAttemptCount()
        );
    }

    public IncidentResponse toIncident(Incident incident) {
        List<IncidentEventResponse> events = incident.getEvents().stream()
                .map(this::toIncidentEvent)
                .toList();
        return new IncidentResponse(
                incident.getId(),
                incident.getEndpoint().getId(),
                incident.getEndpoint().getName(),
                incident.getTitle(),
                incident.getDescription(),
                incident.getSeverity(),
                incident.getStatus(),
                incident.getStartedAt(),
                incident.getAcknowledgedAt(),
                incident.getResolvedAt(),
                incident.getResolutionType(),
                incident.getFailureCount(),
                incident.getLastFailureAt(),
                incident.getLastError(),
                events
        );
    }

    public IncidentEventResponse toIncidentEvent(IncidentEvent event) {
        return new IncidentEventResponse(event.getCreatedAt(), event.getType(), event.getMessage());
    }

    public NotificationResponse toNotification(Notification notification) {
        return new NotificationResponse(
                notification.getId(),
                notification.getKind(),
                notification.getTitle(),
                notification.getBody(),
                notification.getIncidentId(),
                notification.getEndpointId(),
                notification.isRead(),
                notification.getCreatedAt()
        );
    }

    public Map<String, String> readHeaders(String json) {
        if (json == null || json.isBlank()) {
            return Map.of();
        }
        try {
            Map<String, String> values = objectMapper.readValue(json, new TypeReference<>() {
            });
            return values == null ? Map.of() : new LinkedHashMap<>(values);
        } catch (Exception ex) {
            return Map.of();
        }
    }

    public String writeHeaders(Map<String, String> headers) {
        if (headers == null || headers.isEmpty()) {
            return null;
        }
        try {
            return objectMapper.writeValueAsString(headers);
        } catch (Exception ex) {
            throw new IllegalArgumentException("Headers could not be serialized", ex);
        }
    }
}
