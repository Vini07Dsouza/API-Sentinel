package com.apisentinel.service;

import com.apisentinel.dto.ApiEndpointRequest;
import com.apisentinel.dto.ApiEndpointResponse;
import com.apisentinel.dto.DtoMapper;
import com.apisentinel.entity.ApiEndpoint;
import com.apisentinel.enums.AuthType;
import com.apisentinel.enums.HttpMethod;
import com.apisentinel.exception.BadRequestException;
import com.apisentinel.exception.ConflictException;
import com.apisentinel.exception.ResourceNotFoundException;
import com.apisentinel.repository.ApiEndpointRepository;
import com.apisentinel.repository.MonitoringResultRepository;
import com.apisentinel.security.SecretCipher;
import com.apisentinel.security.UrlSafetyValidator;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class ApiEndpointService {

    private final ApiEndpointRepository repository;
    private final MonitoringResultRepository resultRepository;
    private final IncidentService incidentService;
    private final DtoMapper mapper;
    private final UrlSafetyValidator urlSafetyValidator;
    private final SecretCipher secretCipher;

    @Transactional(readOnly = true)
    public List<ApiEndpointResponse> list() {
        LocalDateTime from = LocalDateTime.now().minusDays(30);
        List<ApiEndpoint> endpoints = repository.findAllByDeletedAtIsNullOrderByCreatedAtDesc();
        Map<UUID, Uptime> uptimeByEndpoint = resultRepository.uptimeByEndpoint(from).stream()
                .collect(java.util.stream.Collectors.toMap(
                        row -> (UUID) row[0],
                        row -> new Uptime(((Number) row[1]).longValue(), ((Number) row[2]).longValue()),
                        (first, second) -> first
                ));
        return endpoints.stream()
                .map(endpoint -> mapper.toEndpoint(endpoint, uptimePercentage(uptimeByEndpoint.get(endpoint.getId()))))
                .toList();
    }

    @Transactional(readOnly = true)
    public ApiEndpointResponse get(UUID id) {
        ApiEndpoint endpoint = requireActive(id);
        return mapper.toEndpoint(endpoint, uptime(id, LocalDateTime.now().minusDays(30)));
    }

    @Transactional
    public ApiEndpointResponse create(ApiEndpointRequest request) {
        urlSafetyValidator.validate(request.url());
        assertNoDuplicate(request.url().trim(), request.method(), null);
        ApiEndpoint endpoint = new ApiEndpoint();
        apply(endpoint, request, null);
        endpoint.setLastStatus(com.apisentinel.enums.MonitorStatus.PENDING);
        endpoint.setEnabled(true);
        ApiEndpoint saved = saveActiveUnique(endpoint);
        return mapper.toEndpoint(saved, null);
    }

    @Transactional
    public ApiEndpointResponse update(UUID id, ApiEndpointRequest request) {
        ApiEndpoint endpoint = requireActive(id);
        urlSafetyValidator.validate(request.url());
        assertNoDuplicate(request.url().trim(), request.method(), id);
        apply(endpoint, request, endpoint);
        ApiEndpoint saved = saveActiveUnique(endpoint);
        return mapper.toEndpoint(saved, uptime(id, LocalDateTime.now().minusDays(30)));
    }

    @Transactional
    public ApiEndpointResponse toggle(UUID id) {
        ApiEndpoint endpoint = requireActive(id);
        endpoint.setEnabled(!endpoint.isEnabled());
        ApiEndpoint saved = repository.save(endpoint);
        return mapper.toEndpoint(saved, uptime(id, LocalDateTime.now().minusDays(30)));
    }

    @Transactional
    public ApiEndpointResponse setEnabled(UUID id, boolean enabled) {
        ApiEndpoint endpoint = requireActive(id);
        endpoint.setEnabled(enabled);
        ApiEndpoint saved = repository.save(endpoint);
        return mapper.toEndpoint(saved, uptime(id, LocalDateTime.now().minusDays(30)));
    }

    @Transactional
    public void delete(UUID id) {
        ApiEndpoint endpoint = requireActive(id);
        endpoint.setDeletedAt(LocalDateTime.now());
        endpoint.setEnabled(false);
        incidentService.resolveForArchivedEndpoint(endpoint);
        repository.save(endpoint);
    }

    @Transactional(readOnly = true)
    public ApiEndpoint requireActive(UUID id) {
        return repository.findByIdAndDeletedAtIsNull(id)
                .orElseThrow(() -> new ResourceNotFoundException("Endpoint not found"));
    }

    @Transactional(readOnly = true)
    public ApiEndpoint requireCheckable(UUID id) {
        return repository.findByIdAndDeletedAtIsNullAndEnabledTrue(id)
                .orElseThrow(() -> new ResourceNotFoundException("Endpoint not found or monitoring is disabled"));
    }

    @Transactional(readOnly = true)
    public List<ApiEndpoint> enabledEndpoints() {
        return repository.findAllByDeletedAtIsNullAndEnabledTrue();
    }

    @Transactional(readOnly = true)
    public ApiEndpoint requireAny(UUID id) {
        return repository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Endpoint not found"));
    }

    private void apply(ApiEndpoint endpoint, ApiEndpointRequest request, ApiEndpoint existing) {
        endpoint.setName(request.name().trim());
        endpoint.setUrl(request.url().trim());
        endpoint.setMethod(request.method());
        endpoint.setIntervalSeconds(request.intervalSeconds());
        endpoint.setTimeoutMs(request.timeoutMs());
        endpoint.setExpectedStatusCode(request.expectedStatusCode());
        endpoint.setDescription(request.description() == null ? null : request.description().trim());
        endpoint.setHeadersJson(mapper.writeHeaders(normalizeHeaders(request.headers())));
        applyAuth(endpoint, request, existing);
    }

    private void applyAuth(ApiEndpoint endpoint, ApiEndpointRequest request, ApiEndpoint existing) {
        // Capture the stored credentials before the auth type changes: a secret must only be
        // reused when the previous auth type matches the requested one.
        AuthType previousType = existing == null ? null : existing.getAuthType();
        String previousSecret = existing == null ? null : existing.getAuthSecret();
        String previousApiKeyValue = existing == null ? null : existing.getApiKeyValue();

        AuthType type = request.authType() != null
                ? request.authType()
                : (previousType == null ? AuthType.NONE : previousType);
        endpoint.setAuthType(type);

        if (type == AuthType.NONE) {
            endpoint.setAuthUsername(null);
            endpoint.setAuthSecret(null);
            endpoint.setApiKeyHeader(null);
            endpoint.setApiKeyValue(null);
            return;
        }

        if (type == AuthType.BEARER) {
            String token = blankToNull(request.authToken());
            if (token != null) {
                endpoint.setAuthSecret(secretCipher.encrypt(token));
            } else if (previousType == AuthType.BEARER && previousSecret != null) {
                endpoint.setAuthSecret(previousSecret);
            } else {
                throw new BadRequestException("A bearer token is required");
            }
            endpoint.setAuthUsername(null);
            endpoint.setApiKeyHeader(null);
            endpoint.setApiKeyValue(null);
            return;
        }

        if (type == AuthType.BASIC) {
            if (request.authUsername() == null || request.authUsername().isBlank()) {
                throw new BadRequestException("A username is required for basic authentication");
            }
            endpoint.setAuthUsername(request.authUsername().trim());
            String password = blankToNull(request.authPassword());
            if (password != null) {
                endpoint.setAuthSecret(secretCipher.encrypt(password));
            } else if (previousType == AuthType.BASIC) {
                endpoint.setAuthSecret(previousSecret);
            } else {
                endpoint.setAuthSecret(null);
            }
            endpoint.setApiKeyHeader(null);
            endpoint.setApiKeyValue(null);
            return;
        }

        if (type == AuthType.API_KEY) {
            if (request.apiKeyHeader() == null || request.apiKeyHeader().isBlank()) {
                throw new BadRequestException("An API key header name is required");
            }
            endpoint.setApiKeyHeader(request.apiKeyHeader().trim());
            String value = blankToNull(request.apiKeyValue());
            if (value != null) {
                endpoint.setApiKeyValue(secretCipher.encrypt(value));
            } else if (previousType == AuthType.API_KEY && previousApiKeyValue != null) {
                endpoint.setApiKeyValue(previousApiKeyValue);
            } else {
                throw new BadRequestException("An API key value is required");
            }
            endpoint.setAuthUsername(null);
            endpoint.setAuthSecret(null);
        }
    }

    /**
     * Rejects an active monitor with the same URL and HTTP method. Archived monitors do not
     * conflict, so a deleted monitor can be registered again. The database engine remains the
     * final integrity guard; this check produces a clear 409 instead of a generic conflict.
     */
    private void assertNoDuplicate(String url, HttpMethod method, UUID currentId) {
        boolean duplicate = currentId == null
                ? repository.existsByUrlAndMethodAndDeletedAtIsNull(url, method)
                : repository.existsByUrlAndMethodAndDeletedAtIsNullAndIdNot(url, method, currentId);
        if (duplicate) {
            throw new ConflictException("A monitor for this URL and HTTP method already exists");
        }
    }

    /**
     * Flushes the insert/update so a concurrent duplicate is rejected by the database unique
     * index inside this transaction, not at commit time. The application pre-check still gives
     * the normal friendly 409; this catches the race where two requests pass it simultaneously.
     */
    private ApiEndpoint saveActiveUnique(ApiEndpoint endpoint) {
        try {
            return repository.saveAndFlush(endpoint);
        } catch (DataIntegrityViolationException ex) {
            if (mentionsActiveUniqueIndex(ex)) {
                throw new ConflictException("A monitor for this URL and HTTP method already exists");
            }
            throw ex;
        }
    }

    private boolean mentionsActiveUniqueIndex(Throwable failure) {
        for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
            String message = cause.getMessage();
            if (message != null && message.contains("uq_active_endpoint_url_method")) {
                return true;
            }
        }
        return false;
    }

    private Map<String, String> normalizeHeaders(Map<String, String> headers) {
        if (headers == null || headers.isEmpty()) {
            return Map.of();
        }
        if (headers.size() > 50) {
            throw new BadRequestException("At most 50 request headers are allowed");
        }
        Map<String, String> normalized = new LinkedHashMap<>();
        for (Map.Entry<String, String> entry : headers.entrySet()) {
            String key = entry.getKey() == null ? null : entry.getKey().trim();
            if (key == null || key.isBlank()) {
                continue;
            }
            if (key.length() > 256) {
                throw new BadRequestException("Header names must be at most 256 characters");
            }
            String value = entry.getValue() == null ? "" : entry.getValue();
            if (value.length() > 4096) {
                throw new BadRequestException("Header values must be at most 4096 characters");
            }
            normalized.put(key, value);
        }
        return normalized;
    }

    private Double uptime(UUID endpointId, LocalDateTime from) {
        long total = resultRepository.countByEndpointIdAndCheckedAtGreaterThanEqual(endpointId, from);
        if (total == 0) {
            return null;
        }
        long success = resultRepository.countByEndpointIdAndCheckedAtGreaterThanEqualAndSuccessTrue(endpointId, from);
        return (double) success / total * 100.0;
    }

    private Double uptimePercentage(Uptime uptime) {
        if (uptime == null || uptime.total() == 0) {
            return null;
        }
        return (double) uptime.successful() / uptime.total() * 100.0;
    }

    private record Uptime(long total, long successful) {
    }

    private String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }
}
