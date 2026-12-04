package com.apisentinel.service;

import com.apisentinel.client.CheckOutcome;
import com.apisentinel.dto.CheckResultResponse;
import com.apisentinel.dto.DtoMapper;
import com.apisentinel.entity.ApiEndpoint;
import com.apisentinel.entity.AppSettings;
import com.apisentinel.entity.MonitoringResult;
import com.apisentinel.enums.FailureKind;
import com.apisentinel.enums.MonitorStatus;
import com.apisentinel.exception.ResourceNotFoundException;
import com.apisentinel.repository.ApiEndpointRepository;
import com.apisentinel.repository.MonitoringResultRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.UUID;

@Service
@RequiredArgsConstructor
public class MonitoringPersistenceService {

    private final ApiEndpointRepository endpointRepository;
    private final MonitoringResultRepository resultRepository;
    private final IncidentService incidentService;
    private final NotificationService notificationService;
    private final SettingsService settingsService;
    private final DtoMapper mapper;

    /**
     * Persists exactly one monitoring result per logical check, including checks where the
     * Resilience4j retry layer made several internal attempts. This method is transactional and
     * locks the endpoint row so overlapping manual/scheduled checks cannot create duplicate
     * incidents.
     */
    @Transactional
    public CheckResultResponse persist(UUID endpointId, CheckOutcome outcome) {
        ApiEndpoint endpoint = endpointRepository.findByIdForUpdate(endpointId)
                .orElseThrow(() -> new ResourceNotFoundException("Endpoint not found"));
        if (endpoint.isDeleted()) {
            throw new ResourceNotFoundException("Endpoint has been archived");
        }
        AppSettings settings = settingsService.getEntity();

        MonitoringResult result = new MonitoringResult();
        result.setEndpoint(endpoint);
        result.setCheckedAt(outcome.checkedAt());
        result.setResponseTimeMs(outcome.responseTimeMs());
        result.setStatusCode(outcome.statusCode());
        result.setSuccess(outcome.success());
        result.setFailureKind(outcome.failureKind() == null ? FailureKind.NONE : outcome.failureKind());
        result.setErrorMessage(outcome.errorMessage());
        result.setAttemptCount(Math.max(0, outcome.attemptCount()));
        MonitoringResult saved = resultRepository.save(result);

        MonitorStatus previousStatus = endpoint.getLastStatus();
        endpoint.setLastCheckedAt(outcome.checkedAt());
        endpoint.setLastResponseMs(outcome.responseTimeMs());
        endpoint.setLastStatusCode(outcome.statusCode());
        endpoint.setLastError(outcome.errorMessage());

        if (outcome.success()) {
            endpoint.setConsecutiveFailures(0);
            boolean degraded = outcome.responseTimeMs() != null
                    && outcome.responseTimeMs() > settings.getLatencyWarningMs();
            endpoint.setLastStatus(degraded ? MonitorStatus.DEGRADED : MonitorStatus.OPERATIONAL);
            incidentService.handleSuccess(endpoint, saved);
            if (degraded && previousStatus != MonitorStatus.DEGRADED) {
                notificationService.degraded(endpoint, outcome.responseTimeMs(), settings.getLatencyWarningMs());
            }
        } else {
            endpoint.setConsecutiveFailures(endpoint.getConsecutiveFailures() + 1);
            endpoint.setLastStatus(MonitorStatus.DOWN);
            incidentService.handleFailure(endpoint, saved, settings);
        }

        endpointRepository.save(endpoint);
        return mapper.toCheck(saved);
    }
}
