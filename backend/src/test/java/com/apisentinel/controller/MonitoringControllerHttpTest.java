package com.apisentinel.controller;

import com.apisentinel.dto.ApiEndpointRequest;
import com.apisentinel.dto.ApiEndpointResponse;
import com.apisentinel.dto.ApiErrorResponse;
import com.apisentinel.dto.CheckResultResponse;
import com.apisentinel.dto.PageResponse;
import com.apisentinel.entity.ApiEndpoint;
import com.apisentinel.entity.MonitoringResult;
import com.apisentinel.enums.AuthType;
import com.apisentinel.enums.FailureKind;
import com.apisentinel.enums.HttpMethod;
import com.apisentinel.repository.ApiEndpointRepository;
import com.apisentinel.repository.IncidentEventRepository;
import com.apisentinel.repository.IncidentRepository;
import com.apisentinel.repository.MonitoringResultRepository;
import com.apisentinel.repository.NotificationRepository;
import com.apisentinel.service.ApiEndpointService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.test.context.ActiveProfiles;

import java.time.LocalDateTime;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Covers remaining monitoring HTTP paths that were not exercised before: latest-check no-content,
 * period filtering/pagination, archived monitors in bulk responses, paused checks, and invalid
 * period error responses.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("mysql-test")
@DisplayName("Monitoring HTTP API against MySQL")
class MonitoringControllerHttpTest {

    private static final String MONITORS = "/api/monitors";
    private static final String MONITORING = "/api/monitoring";

    private static final ParameterizedTypeReference<PageResponse<CheckResultResponse>> PAGE =
            new ParameterizedTypeReference<>() {
            };

    @Autowired
    private TestRestTemplate rest;

    @Autowired
    private ApiEndpointService endpointService;

    @Autowired
    private ApiEndpointRepository endpointRepository;

    @Autowired
    private MonitoringResultRepository resultRepository;

    @Autowired
    private IncidentRepository incidentRepository;

    @Autowired
    private IncidentEventRepository eventRepository;

    @Autowired
    private NotificationRepository notificationRepository;

    @BeforeEach
    void clearDatabase() {
        notificationRepository.deleteAll();
        eventRepository.deleteAll();
        incidentRepository.deleteAll();
        resultRepository.deleteAll();
        endpointRepository.deleteAll();
    }

    @Test
    @DisplayName("latest returns 204 without checks and 404 for an unknown monitor")
    void latestReturnsNoContentOrNotFound() {
        ApiEndpointResponse monitor = createMonitor("latest-empty");

        ResponseEntity<CheckResultResponse> empty = rest.getForEntity(
                MONITORING + "/" + monitor.id() + "/latest", CheckResultResponse.class);
        assertThat(empty.getStatusCode()).isEqualTo(HttpStatus.NO_CONTENT);
        assertThat(empty.getBody()).isNull();

        ResponseEntity<ApiErrorResponse> missing = rest.getForEntity(
                MONITORING + "/" + UUID.randomUUID() + "/latest", ApiErrorResponse.class);
        assertThat(missing.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(missing.getBody()).isNotNull();
        assertThat(missing.getBody().message()).isEqualTo("Endpoint not found");
        assertThat(missing.getBody().path()).startsWith(MONITORING + "/");
    }

    @Test
    @DisplayName("history filters by period and returns PageResponse metadata")
    void historyFiltersByPeriod() {
        ApiEndpointResponse monitor = createMonitor("history-period");
        seed(monitor, LocalDateTime.now().minusHours(1), true, 180L);
        seed(monitor, LocalDateTime.now().minusDays(10), false, 900L);

        PageResponse<CheckResultResponse> last24h = history(
                MONITORING + "/" + monitor.id() + "/history?period=24h");
        assertThat(last24h.totalElements()).isEqualTo(1);
        assertThat(last24h.number()).isZero();
        assertThat(last24h.content()).singleElement()
                .satisfies(result -> assertThat(result.success()).isTrue());

        PageResponse<CheckResultResponse> last30d = history(
                MONITORING + "/" + monitor.id() + "/history?period=30d");
        assertThat(last30d.totalElements()).isEqualTo(2);
        assertThat(last30d.content()).extracting(CheckResultResponse::success)
                .containsExactly(false, true);

        PageResponse<CheckResultResponse> all = history(MONITORING + "/history?period=30d");
        assertThat(all.totalElements()).isEqualTo(2);

        PageResponse<CheckResultResponse> compatibility = history(
                MONITORS + "/" + monitor.id() + "/checks?period=30d");
        assertThat(compatibility.totalElements()).isEqualTo(2);

        ResponseEntity<CheckResultResponse[]> bulk = rest.getForEntity(
                MONITORING + "/checks?period=30d", CheckResultResponse[].class);
        assertThat(bulk.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(bulk.getBody()).hasSize(2);
    }

    @Test
    @DisplayName("negative pages and oversized page sizes are clamped")
    void pageAndSizeAreClamped() {
        ApiEndpointResponse monitor = createMonitor("history-clamp");
        seed(monitor, LocalDateTime.now().minusMinutes(30), true, 120L);
        seed(monitor, LocalDateTime.now().minusMinutes(20), true, 130L);

        PageResponse<CheckResultResponse> clamped = history(
                MONITORING + "/" + monitor.id() + "/history?period=24h&page=-5&size=5000");
        assertThat(clamped.number()).isZero();
        assertThat(clamped.size()).isEqualTo(200);
        assertThat(clamped.totalElements()).isEqualTo(2);
    }

    @Test
    @DisplayName("invalid periods return 400 with the supported values")
    void invalidPeriodReturnsBadRequest() {
        ApiEndpointResponse monitor = createMonitor("history-invalid-period");

        assertInvalidPeriod(MONITORING + "/" + monitor.id() + "/history?period=90d");
        assertInvalidPeriod(MONITORING + "/history?period=1y");
        assertInvalidPeriod(MONITORING + "/checks?period=week");
        assertInvalidPeriod(MONITORS + "/" + monitor.id() + "/checks?period=bogus");
    }

    @Test
    @DisplayName("archived monitors keep history but are excluded from bulk checks")
    void archivedMonitorsKeepHistoryButLeaveBulkChecks() {
        ApiEndpointResponse active = createMonitor("bulk-active");
        ApiEndpointResponse archived = createMonitor("bulk-archived");
        seed(active, LocalDateTime.now().minusMinutes(5), true, 100L);
        seed(archived, LocalDateTime.now().minusMinutes(4), true, 110L);
        endpointService.delete(archived.id());

        ResponseEntity<CheckResultResponse[]> bulk = rest.getForEntity(
                MONITORING + "/checks?period=24h", CheckResultResponse[].class);
        assertThat(bulk.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(bulk.getBody()).singleElement()
                .satisfies(result -> assertThat(result.monitorId()).isEqualTo(active.id()));

        PageResponse<CheckResultResponse> archivedHistory = history(
                MONITORING + "/" + archived.id() + "/history?period=24h");
        assertThat(archivedHistory.totalElements()).isEqualTo(1);
    }

    @Test
    @DisplayName("check now rejects paused and unknown monitors")
    void checkNowRejectsPausedAndUnknownMonitors() {
        ApiEndpointResponse paused = createMonitor("paused-check");
        endpointService.setEnabled(paused.id(), false);

        ResponseEntity<ApiErrorResponse> pausedResponse = rest.postForEntity(
                MONITORS + "/" + paused.id() + "/check", null, ApiErrorResponse.class);
        assertThat(pausedResponse.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(pausedResponse.getBody()).isNotNull();
        assertThat(pausedResponse.getBody().message())
                .isEqualTo("Endpoint not found or monitoring is disabled");

        ResponseEntity<ApiErrorResponse> missing = rest.postForEntity(
                MONITORING + "/" + UUID.randomUUID() + "/check", null, ApiErrorResponse.class);
        assertThat(missing.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(missing.getBody()).isNotNull();
        assertThat(missing.getBody().message())
                .isEqualTo("Endpoint not found or monitoring is disabled");
    }

    @Test
    @DisplayName("history for an unknown monitor returns 404")
    void historyForUnknownMonitorReturnsNotFound() {
        ResponseEntity<ApiErrorResponse> response = rest.getForEntity(
                MONITORING + "/" + UUID.randomUUID() + "/history?period=24h", ApiErrorResponse.class);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().message()).isEqualTo("Endpoint not found");
    }

    private void assertInvalidPeriod(String path) {
        ResponseEntity<ApiErrorResponse> response = rest.getForEntity(path, ApiErrorResponse.class);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().message())
                .isEqualTo("Period must be one of: 24h, 7d, 30d");
        assertThat(response.getBody().path()).isEqualTo(path.substring(0, path.indexOf('?')));
    }

    private PageResponse<CheckResultResponse> history(String path) {
        ResponseEntity<PageResponse<CheckResultResponse>> response =
                rest.exchange(path, org.springframework.http.HttpMethod.GET, null, PAGE);
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getBody()).isNotNull();
        return response.getBody();
    }

    private void seed(ApiEndpointResponse monitor, LocalDateTime checkedAt, boolean success, long responseMs) {
        ApiEndpoint endpoint = endpointRepository.findById(monitor.id()).orElseThrow();
        MonitoringResult result = new MonitoringResult();
        result.setEndpoint(endpoint);
        result.setCheckedAt(checkedAt);
        result.setStatusCode(success ? 200 : 500);
        result.setResponseTimeMs(responseMs);
        result.setSuccess(success);
        result.setFailureKind(success ? FailureKind.NONE : FailureKind.HTTP_STATUS);
        result.setAttemptCount(1);
        resultRepository.saveAndFlush(result);
    }

    private ApiEndpointResponse createMonitor(String name) {
        return endpointService.create(new ApiEndpointRequest(
                name,
                "http://127.0.0.1:65535/" + name,
                HttpMethod.GET,
                60,
                1000,
                200,
                "monitoring controller test",
                Map.of(),
                AuthType.NONE,
                null, null, null, null, null
        ));
    }
}
