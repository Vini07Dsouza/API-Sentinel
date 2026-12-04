package com.apisentinel.service;

import com.apisentinel.dto.DtoMapper;
import com.apisentinel.dto.IncidentResponse;
import com.apisentinel.dto.PageResponse;
import com.apisentinel.entity.ApiEndpoint;
import com.apisentinel.entity.AppSettings;
import com.apisentinel.entity.Incident;
import com.apisentinel.entity.MonitoringResult;
import com.apisentinel.enums.FailureKind;
import com.apisentinel.enums.IncidentEventType;
import com.apisentinel.enums.IncidentSeverity;
import com.apisentinel.enums.IncidentStatus;
import com.apisentinel.enums.ResolutionType;
import com.apisentinel.exception.ConflictException;
import com.apisentinel.exception.ResourceNotFoundException;
import com.apisentinel.repository.IncidentRepository;
import jakarta.persistence.criteria.Predicate;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class IncidentService {

    private static final List<IncidentStatus> OPEN_STATUSES = List.of(IncidentStatus.OPEN, IncidentStatus.ACKNOWLEDGED);

    private final IncidentRepository repository;
    private final NotificationService notificationService;
    private final DtoMapper mapper;

    @Transactional(readOnly = true)
    public List<IncidentResponse> list(
            IncidentStatus status,
            IncidentSeverity severity,
            UUID monitorId,
            LocalDateTime from
    ) {
        List<Incident> incidents;
        if (status == null && severity == null && monitorId == null && from == null) {
            incidents = repository.findAllDetailed();
        } else {
            incidents = repository.findAll(
                    incidentSpecification(status, severity, monitorId, from),
                    Sort.by(Sort.Direction.DESC, "startedAt").and(Sort.by(Sort.Direction.DESC, "id"))
            );
        }
        return incidents.stream().map(mapper::toIncident).toList();
    }

    @Transactional(readOnly = true)
    public PageResponse<IncidentResponse> listPage(
            IncidentStatus status,
            IncidentSeverity severity,
            UUID monitorId,
            LocalDateTime from,
            int page,
            int size
    ) {
        PageRequest pageRequest = PageRequest.of(
                Math.max(0, page),
                clampSize(size),
                Sort.by(Sort.Direction.DESC, "startedAt").and(Sort.by(Sort.Direction.DESC, "id"))
        );
        Page<Incident> incidents = repository.findAll(
                incidentSpecification(status, severity, monitorId, from),
                pageRequest
        );
        return PageResponse.from(incidents.map(mapper::toIncident));
    }

    private Specification<Incident> incidentSpecification(
            IncidentStatus status,
            IncidentSeverity severity,
            UUID monitorId,
            LocalDateTime from
    ) {
        return (root, query, cb) -> {
            List<Predicate> predicates = new ArrayList<>();
            if (status != null) {
                predicates.add(cb.equal(root.get("status"), status));
            }
            if (severity != null) {
                predicates.add(cb.equal(root.get("severity"), severity));
            }
            if (monitorId != null) {
                predicates.add(cb.equal(root.get("endpoint").get("id"), monitorId));
            }
            if (from != null) {
                predicates.add(cb.greaterThanOrEqualTo(root.get("startedAt"), from));
            }
            return cb.and(predicates.toArray(Predicate[]::new));
        };
    }

    private int clampSize(int size) {
        if (size < 1) return 50;
        return Math.min(size, 200);
    }

    @Transactional(readOnly = true)
    public IncidentResponse get(UUID id) {
        return mapper.toIncident(repository.findDetailedById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Incident not found")));
    }

    @Transactional
    public IncidentResponse acknowledge(UUID id) {
        Incident incident = repository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Incident not found"));
        if (incident.getStatus() == IncidentStatus.RESOLVED) {
            throw new ConflictException("A resolved incident cannot be acknowledged");
        }
        boolean changed = incident.getStatus() != IncidentStatus.ACKNOWLEDGED;
        if (changed) {
            incident.setStatus(IncidentStatus.ACKNOWLEDGED);
            incident.setAcknowledgedAt(LocalDateTime.now());
            incident.addEvent(IncidentEventType.ACKNOWLEDGED, "Incident acknowledged by an operator.");
        }
        Incident saved = repository.save(incident);
        if (changed) {
            notificationService.incidentAcknowledged(saved);
        }
        return mapper.toIncident(saved);
    }

    @Transactional
    public IncidentResponse resolve(UUID id) {
        Incident incident = repository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Incident not found"));
        if (incident.getStatus() == IncidentStatus.RESOLVED) {
            return mapper.toIncident(incident);
        }
        incident.setStatus(IncidentStatus.RESOLVED);
        incident.setResolvedAt(LocalDateTime.now());
        incident.setResolutionType(ResolutionType.MANUAL);
        incident.addEvent(IncidentEventType.RESOLVED, "Incident resolved manually by an operator.");
        Incident saved = repository.save(incident);
        notificationService.incidentResolved(saved);
        return mapper.toIncident(saved);
    }

    @Transactional
    public IncidentResponse addNote(UUID id, String message) {
        Incident incident = repository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Incident not found"));
        incident.addEvent(IncidentEventType.NOTE, message.trim());
        return mapper.toIncident(repository.save(incident));
    }

    /** Called from the monitoring persistence transaction after a failed check. */
    @Transactional
    public Incident handleFailure(ApiEndpoint endpoint, MonitoringResult result, AppSettings settings) {
        Incident existing = repository
                .findFirstByEndpointIdAndStatusInOrderByStartedAtDesc(endpoint.getId(), OPEN_STATUSES)
                .orElse(null);
        String error = errorText(result);
        if (existing == null) {
            if (endpoint.getConsecutiveFailures() < Math.max(1, settings.getConsecutiveFailures())) {
                return null;
            }
            Incident incident = new Incident();
            incident.setEndpoint(endpoint);
            incident.setTitle(endpoint.getName() + " is failing health checks");
            incident.setDescription("Expected HTTP " + endpoint.getExpectedStatusCode() + " from "
                    + endpoint.getMethod() + " " + endpoint.getUrl() + ". Last error: " + error);
            incident.setSeverity(severityFor(result));
            incident.setStatus(IncidentStatus.OPEN);
            incident.setStartedAt(result.getCheckedAt());
            incident.setFailureCount(1);
            incident.setLastFailureAt(result.getCheckedAt());
            incident.setLastError(error);
            incident.addEvent(IncidentEventType.OPENED, "Monitoring detected a failure: " + error);
            Incident saved = repository.save(incident);
            notificationService.incidentOpened(saved);
            return saved;
        }

        existing.setFailureCount(existing.getFailureCount() + 1);
        existing.setLastFailureAt(result.getCheckedAt());
        existing.setLastError(error);
        existing.setDescription("Expected HTTP " + endpoint.getExpectedStatusCode() + " from "
                + endpoint.getMethod() + " " + endpoint.getUrl() + ". Last error: " + error);
        IncidentSeverity newSeverity = severityFor(result);
        if (severityRank(newSeverity) < severityRank(existing.getSeverity())) {
            existing.setSeverity(newSeverity);
        }
        existing.addEvent(
                IncidentEventType.FAILURE,
                "Failure #" + existing.getFailureCount() + ": " + error
        );
        return repository.save(existing);
    }

    /** Called after a successful check. Resolves an open incident and records recovery. */
    @Transactional
    public Incident handleSuccess(ApiEndpoint endpoint, MonitoringResult result) {
        Incident existing = repository
                .findFirstByEndpointIdAndStatusInOrderByStartedAtDesc(endpoint.getId(), OPEN_STATUSES)
                .orElse(null);
        if (existing == null) {
            return null;
        }
        existing.setStatus(IncidentStatus.RESOLVED);
        existing.setResolvedAt(result.getCheckedAt());
        existing.setResolutionType(ResolutionType.AUTOMATIC);
        existing.addEvent(IncidentEventType.RESOLVED,
                "Endpoint recovered. HTTP " + result.getStatusCode() + " in " + result.getResponseTimeMs() + " ms.");
        Incident saved = repository.save(existing);
        notificationService.incidentResolved(saved);
        return saved;
    }

    @Transactional
    public void resolveForArchivedEndpoint(ApiEndpoint endpoint) {
        List<Incident> open = repository.findByEndpointIdAndStatusInOrderByStartedAtDesc(endpoint.getId(), OPEN_STATUSES);
        LocalDateTime now = LocalDateTime.now();
        for (Incident incident : open) {
            incident.setStatus(IncidentStatus.RESOLVED);
            incident.setResolvedAt(now);
            incident.setResolutionType(ResolutionType.MANUAL);
            incident.addEvent(IncidentEventType.RESOLVED, "Endpoint was archived; incident closed automatically.");
            Incident saved = repository.save(incident);
            notificationService.incidentArchived(saved);
        }
    }

    @Transactional(readOnly = true)
    public long countActive() {
        return repository.countByStatusNot(IncidentStatus.RESOLVED);
    }

    private String errorText(MonitoringResult result) {
        String error = result.getErrorMessage();
        if (error == null || error.isBlank()) {
            if (result.getStatusCode() != null) {
                return "HTTP " + result.getStatusCode();
            }
            return result.getFailureKind().name();
        }
        return error.length() > 1000 ? error.substring(0, 1000) : error;
    }

    private IncidentSeverity severityFor(MonitoringResult result) {
        FailureKind kind = result.getFailureKind();
        if (kind == FailureKind.TIMEOUT || kind == FailureKind.DNS || kind == FailureKind.CONNECT
                || kind == FailureKind.TLS || kind == FailureKind.CIRCUIT_OPEN) {
            return IncidentSeverity.CRITICAL;
        }
        if (result.getStatusCode() != null && result.getStatusCode() >= 500) {
            return IncidentSeverity.CRITICAL;
        }
        return IncidentSeverity.MAJOR;
    }

    private int severityRank(IncidentSeverity severity) {
        return switch (severity) {
            case CRITICAL -> 0;
            case MAJOR -> 1;
            case MINOR -> 2;
        };
    }
}
