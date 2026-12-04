package com.apisentinel.persistence;

import com.apisentinel.entity.ApiEndpoint;
import com.apisentinel.entity.Incident;
import com.apisentinel.entity.IncidentEvent;
import com.apisentinel.entity.MonitoringResult;
import com.apisentinel.enums.AuthType;
import com.apisentinel.enums.FailureKind;
import com.apisentinel.enums.HttpMethod;
import com.apisentinel.enums.IncidentEventType;
import com.apisentinel.enums.IncidentSeverity;
import com.apisentinel.enums.IncidentStatus;
import com.apisentinel.enums.MonitorStatus;
import com.apisentinel.repository.ApiEndpointRepository;
import com.apisentinel.repository.IncidentEventRepository;
import com.apisentinel.repository.IncidentRepository;
import com.apisentinel.repository.MonitoringResultRepository;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Exercises the repositories against real MySQL. Each test runs in a transaction that is rolled
 * back, so the database state after the suite is unchanged.
 */
@SpringBootTest
@ActiveProfiles("mysql-test")
@Transactional
@DisplayName("Repository persistence on MySQL")
class RepositoryPersistenceTest {

    @Autowired
    private ApiEndpointRepository endpointRepository;

    @Autowired
    private MonitoringResultRepository resultRepository;

    @Autowired
    private IncidentRepository incidentRepository;

    @Autowired
    private IncidentEventRepository eventRepository;

    @Autowired
    private EntityManager entityManager;

    @Test
    @DisplayName("saves, retrieves, updates, and deletes an endpoint")
    void endpointCrudRoundTrip() {
        ApiEndpoint endpoint = newEndpoint("repository-crud", "http://127.0.0.1:65535/repository-crud", HttpMethod.GET);
        endpoint.setDescription("initial description");
        endpoint.setHeadersJson("{\"X-Test\":\"one\"}");
        endpoint.setAuthType(AuthType.NONE);
        endpoint.setLastStatus(MonitorStatus.PENDING);

        ApiEndpoint saved = endpointRepository.saveAndFlush(endpoint);
        assertThat(saved.getId()).isNotNull();
        assertThat(saved.getCreatedAt()).isNotNull();
        assertThat(saved.getUpdatedAt()).isNotNull();

        entityManager.clear();
        ApiEndpoint reloaded = endpointRepository.findById(saved.getId()).orElseThrow();
        assertThat(reloaded.getName()).isEqualTo("repository-crud");
        assertThat(reloaded.getUrl()).isEqualTo("http://127.0.0.1:65535/repository-crud");
        assertThat(reloaded.getMethod()).isEqualTo(HttpMethod.GET);
        assertThat(reloaded.getIntervalSeconds()).isEqualTo(60);
        assertThat(reloaded.getTimeoutMs()).isEqualTo(5000);
        assertThat(reloaded.getDescription()).isEqualTo("initial description");
        assertThat(reloaded.getHeadersJson()).isEqualTo("{\"X-Test\":\"one\"}");
        assertThat(reloaded.getDeletedAt()).isNull();

        reloaded.setName("repository-crud-updated");
        reloaded.setIntervalSeconds(300);
        reloaded.setMethod(HttpMethod.POST);
        endpointRepository.saveAndFlush(reloaded);

        entityManager.clear();
        ApiEndpoint updated = endpointRepository.findById(saved.getId()).orElseThrow();
        assertThat(updated.getName()).isEqualTo("repository-crud-updated");
        assertThat(updated.getIntervalSeconds()).isEqualTo(300);
        assertThat(updated.getMethod()).isEqualTo(HttpMethod.POST);

        endpointRepository.delete(updated);
        endpointRepository.flush();
        entityManager.clear();
        assertThat(endpointRepository.findById(saved.getId())).isEmpty();
    }

    @Test
    @DisplayName("soft delete hides the endpoint but preserves results, incidents, and events")
    void archivePreservesHistory() {
        ApiEndpoint endpoint = endpointRepository.saveAndFlush(
                newEndpoint("archive-history", "http://127.0.0.1:65535/archive-history", HttpMethod.GET)
        );

        LocalDateTime now = LocalDateTime.now().withNano(0);
        MonitoringResult success = result(endpoint, now.minusMinutes(2), true, 200, FailureKind.NONE);
        MonitoringResult failure = result(endpoint, now.minusMinutes(1), false, 503, FailureKind.HTTP_STATUS);
        resultRepository.saveAllAndFlush(List.of(success, failure));

        Incident incident = new Incident();
        incident.setEndpoint(endpoint);
        incident.setTitle("archive history incident");
        incident.setSeverity(IncidentSeverity.MAJOR);
        incident.setStatus(IncidentStatus.OPEN);
        incident.setStartedAt(now.minusMinutes(1));
        incident.addEvent(IncidentEventType.OPENED, "Monitoring detected a failure");
        incidentRepository.saveAndFlush(incident);

        endpoint.setDeletedAt(now);
        endpoint.setEnabled(false);
        endpointRepository.saveAndFlush(endpoint);
        entityManager.clear();

        assertThat(endpointRepository.findByIdAndDeletedAtIsNull(endpoint.getId())).isEmpty();
        assertThat(endpointRepository.findByIdAndDeletedAtIsNullAndEnabledTrue(endpoint.getId())).isEmpty();
        assertThat(endpointRepository.findAllByDeletedAtIsNullOrderByCreatedAtDesc()).isEmpty();
        assertThat(endpointRepository.findById(endpoint.getId())).isPresent();

        assertThat(resultRepository.count()).isEqualTo(2);
        assertThat(resultRepository.countByEndpointIdAndCheckedAtGreaterThanEqual(endpoint.getId(), now.minusDays(1)))
                .isEqualTo(2);
        assertThat(resultRepository.countByEndpointIdAndCheckedAtGreaterThanEqualAndSuccessTrue(
                endpoint.getId(), now.minusDays(1))).isEqualTo(1);
        assertThat(resultRepository.findByEndpointIdAndCheckedAtBetweenOrderByCheckedAtAsc(
                endpoint.getId(), now.minusDays(1), now.plusMinutes(1))).hasSize(2);

        assertThat(incidentRepository.countByEndpointId(endpoint.getId())).isEqualTo(1);
        Incident archivedIncident = incidentRepository.findAllDetailed().getFirst();
        assertThat(archivedIncident.getEndpoint().getId()).isEqualTo(endpoint.getId());
        assertThat(eventRepository.findByIncidentIdOrderByCreatedAtAscIdAsc(incident.getId())).hasSize(1);
    }

    @Test
    @DisplayName("persists incident events through the cascade and rewires the endpoint relationship")
    void incidentEventsCascadeAndResolveEndpoint() {
        ApiEndpoint endpoint = endpointRepository.saveAndFlush(
                newEndpoint("incident-relation", "http://127.0.0.1:65535/incident-relation", HttpMethod.GET)
        );

        Incident incident = new Incident();
        incident.setEndpoint(endpoint);
        incident.setTitle("relation incident");
        incident.setDescription("exercise the JPA relationship");
        incident.setSeverity(IncidentSeverity.CRITICAL);
        incident.setStatus(IncidentStatus.OPEN);
        incident.setStartedAt(LocalDateTime.now().withNano(0));
        incident.addEvent(IncidentEventType.OPENED, "opened");
        incident.addEvent(IncidentEventType.FAILURE, "failure");

        Incident saved = incidentRepository.saveAndFlush(incident);
        entityManager.clear();

        Incident reloaded = incidentRepository.findDetailedById(saved.getId()).orElseThrow();
        assertThat(reloaded.getEndpoint().getId()).isEqualTo(endpoint.getId());
        assertThat(reloaded.getEvents()).hasSize(2);
        assertThat(reloaded.getEvents()).extracting(IncidentEvent::getType)
                .containsExactly(IncidentEventType.OPENED, IncidentEventType.FAILURE);

        incidentRepository.delete(reloaded);
        incidentRepository.flush();
        entityManager.clear();

        assertThat(incidentRepository.findById(saved.getId())).isEmpty();
        assertThat(eventRepository.count()).isZero();
    }

    @Test
    @DisplayName("returns monitoring history in chronological order with the latest result")
    void monitoringHistoryQueries() {
        ApiEndpoint endpoint = endpointRepository.saveAndFlush(
                newEndpoint("history-queries", "http://127.0.0.1:65535/history-queries", HttpMethod.GET)
        );

        LocalDateTime base = LocalDateTime.now().withNano(0).minusMinutes(10);
        MonitoringResult first = result(endpoint, base, true, 200, FailureKind.NONE);
        MonitoringResult second = result(endpoint, base.plusMinutes(1), false, 500, FailureKind.HTTP_STATUS);
        MonitoringResult third = result(endpoint, base.plusMinutes(2), true, 204, FailureKind.NONE);
        resultRepository.saveAllAndFlush(List.of(second, third, first));

        List<MonitoringResult> history = resultRepository.findByEndpointIdAndCheckedAtBetweenOrderByCheckedAtAsc(
                endpoint.getId(), base.minusMinutes(1), base.plusMinutes(3));
        assertThat(history).extracting(MonitoringResult::getCheckedAt)
                .containsExactly(base, base.plusMinutes(1), base.plusMinutes(2));
        assertThat(history).extracting(MonitoringResult::getStatusCode)
                .containsExactly(200, 500, 204);

        assertThat(resultRepository.findTopByEndpointIdOrderByCheckedAtDesc(endpoint.getId()))
                .get()
                .extracting(MonitoringResult::getId)
                .isEqualTo(third.getId());
        assertThat(resultRepository.countInWindow(base.minusMinutes(1), base.plusMinutes(3))).isEqualTo(3);
        assertThat(resultRepository.countSuccessfulInWindow(base.minusMinutes(1), base.plusMinutes(3))).isEqualTo(2);

        resultRepository.deleteById(first.getId());
        resultRepository.flush();
        entityManager.clear();
        assertThat(resultRepository.countByEndpointIdAndCheckedAtGreaterThanEqual(
                endpoint.getId(), base.minusMinutes(1))).isEqualTo(2);
    }

    private ApiEndpoint newEndpoint(String name, String url, HttpMethod method) {
        ApiEndpoint endpoint = new ApiEndpoint();
        endpoint.setName(name);
        endpoint.setUrl(url);
        endpoint.setMethod(method);
        endpoint.setIntervalSeconds(60);
        endpoint.setTimeoutMs(5000);
        endpoint.setExpectedStatusCode(200);
        endpoint.setAuthType(AuthType.NONE);
        endpoint.setEnabled(true);
        endpoint.setLastStatus(MonitorStatus.PENDING);
        return endpoint;
    }

    private MonitoringResult result(
            ApiEndpoint endpoint,
            LocalDateTime checkedAt,
            boolean success,
            int statusCode,
            FailureKind failureKind
    ) {
        MonitoringResult result = new MonitoringResult();
        result.setEndpoint(endpoint);
        result.setCheckedAt(checkedAt);
        result.setSuccess(success);
        result.setStatusCode(statusCode);
        result.setFailureKind(failureKind);
        result.setResponseTimeMs(120L);
        result.setAttemptCount(1);
        if (!success) {
            result.setErrorMessage("HTTP " + statusCode);
        }
        return result;
    }
}
