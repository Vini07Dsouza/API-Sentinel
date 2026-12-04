package com.apisentinel.service;

import com.apisentinel.client.CheckOutcome;
import com.apisentinel.client.MonitoringHttpClient;
import com.apisentinel.dto.CheckResultResponse;
import com.apisentinel.dto.PageResponse;
import com.apisentinel.entity.ApiEndpoint;
import com.apisentinel.entity.AppSettings;
import com.apisentinel.entity.MonitoringResult;
import com.apisentinel.repository.MonitoringResultRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class MonitoringService {

    private final ApiEndpointService endpointService;
    private final SettingsService settingsService;
    private final MonitoringHttpClient httpClient;
    private final MonitoringPersistenceService persistenceService;
    private final MonitoringResultRepository resultRepository;
    private final com.apisentinel.dto.DtoMapper mapper;

    /** User-triggered check. Bypasses an open circuit breaker so Check Now always makes a request. */
    public CheckResultResponse checkNow(UUID endpointId) {
        ApiEndpoint endpoint = endpointService.requireCheckable(endpointId);
        AppSettings settings = settingsService.getEntity();
        CheckOutcome outcome = httpClient.check(endpoint, true, settings.isFollowRedirects());
        return persistenceService.persist(endpointId, outcome);
    }

    /** Scheduled check. Respects the circuit breaker. */
    public CheckResultResponse runScheduledCheck(UUID endpointId) {
        ApiEndpoint endpoint = endpointService.requireCheckable(endpointId);
        AppSettings settings = settingsService.getEntity();
        CheckOutcome outcome = httpClient.check(endpoint, false, settings.isFollowRedirects());
        return persistenceService.persist(endpointId, outcome);
    }

    @Transactional(readOnly = true)
    public PageResponse<CheckResultResponse> history(UUID endpointId, Period period, int page, int size) {
        endpointService.requireAny(endpointId);
        LocalDateTime to = LocalDateTime.now();
        LocalDateTime from = period.from(to);
        Page<MonitoringResult> results = resultRepository.findByEndpointIdAndCheckedAtBetween(
                endpointId,
                from,
                to,
                PageRequest.of(Math.max(0, page), clampSize(size), Sort.by(Sort.Direction.ASC, "checkedAt"))
        );
        return PageResponse.from(results.map(mapper::toCheck));
    }

    @Transactional(readOnly = true)
    public PageResponse<CheckResultResponse> history(Period period, int page, int size, UUID monitorId) {
        LocalDateTime to = LocalDateTime.now();
        LocalDateTime from = period.from(to);
        Page<MonitoringResult> results = monitorId == null
                ? resultRepository.findByCheckedAtBetween(
                from, to, PageRequest.of(Math.max(0, page), clampSize(size), Sort.by(Sort.Direction.DESC, "checkedAt")))
                : resultRepository.findByEndpointIdAndCheckedAtBetween(
                monitorId, from, to,
                PageRequest.of(Math.max(0, page), clampSize(size), Sort.by(Sort.Direction.DESC, "checkedAt")));
        return PageResponse.from(results.map(mapper::toCheck));
    }

    /** Single bulk response for workspace dashboards; one database query, no per-monitor N+1. */
    @Transactional(readOnly = true)
    public List<CheckResultResponse> allChecks(Period period) {
        LocalDateTime to = LocalDateTime.now();
        LocalDateTime from = period.from(to);
        return resultRepository.findActiveByCheckedAtBetweenOrderByCheckedAtAsc(from, to).stream()
                .map(mapper::toCheck)
                .toList();
    }

    @Transactional(readOnly = true)
    public CheckResultResponse latest(UUID endpointId) {
        endpointService.requireAny(endpointId);
        return resultRepository.findTopByEndpointIdOrderByCheckedAtDesc(endpointId)
                .map(mapper::toCheck)
                .orElse(null);
    }

    private int clampSize(int size) {
        if (size < 1) return 50;
        return Math.min(size, 200);
    }
}
