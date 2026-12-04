package com.apisentinel.service;

import com.apisentinel.dto.ApiEndpointRequest;
import com.apisentinel.dto.ApiEndpointResponse;
import com.apisentinel.dto.CheckResultResponse;
import com.apisentinel.entity.AppSettings;
import com.apisentinel.entity.Incident;
import com.apisentinel.entity.Notification;
import com.apisentinel.enums.AuthType;
import com.apisentinel.enums.FailureKind;
import com.apisentinel.enums.HttpMethod;
import com.apisentinel.enums.IncidentEventType;
import com.apisentinel.enums.IncidentSeverity;
import com.apisentinel.enums.IncidentStatus;
import com.apisentinel.enums.NotificationKind;
import com.apisentinel.enums.ResolutionType;
import com.apisentinel.repository.AppSettingsRepository;
import com.apisentinel.repository.ApiEndpointRepository;
import com.apisentinel.repository.IncidentEventRepository;
import com.apisentinel.repository.IncidentRepository;
import com.apisentinel.repository.MonitoringResultRepository;
import com.apisentinel.repository.NotificationRepository;
import okhttp3.mockwebserver.MockResponse;
import okhttp3.mockwebserver.MockWebServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * End-to-end incident lifecycle tests on the real MySQL test database. Monitoring results are
 * produced by real {@code MockWebServer} HTTP checks through the production {@link MonitoringService}
 * and persisted in MySQL; no mock incidents are inserted.
 */
@SpringBootTest(properties = {
        "app.monitoring.scheduler-enabled=false",
        "app.monitoring.allow-private-networks=true",
        "app.monitoring.retry-max-attempts=1",
        "app.monitoring.retry-delay-ms=0",
        "app.monitoring.circuit-breaker-minimum-calls=100000",
        "app.monitoring.circuit-breaker-failure-rate-threshold=100"
})
@AutoConfigureMockMvc
@ActiveProfiles("mysql-test")
@DisplayName("Incident lifecycle on MySQL with real HTTP checks")
class IncidentLifecycleIntegrationTest {

    @Autowired
    private ApiEndpointService endpointService;

    @Autowired
    private MonitoringService monitoringService;

    @Autowired
    private MockMvc mockMvc;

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

    @Autowired
    private AppSettingsRepository settingsRepository;

    private MockWebServer server;

    @BeforeEach
    void setUp() throws IOException {
        clearDatabase();
        server = new MockWebServer();
        server.start();

        AppSettings settings = settingsRepository.findById(1L).orElseGet(() -> settingsRepository.save(new AppSettings()));
        settings.setConsecutiveFailures(2);
        settings.setOnIncidentOpened(true);
        settings.setOnIncidentResolved(true);
        settings.setOnDegraded(false);
        settingsRepository.save(settings);
    }

    @AfterEach
    void tearDown() throws IOException {
        server.shutdown();
    }

    @Test
    @DisplayName("repeated real failures create exactly one open incident with full details and timeline")
    void repeatedFailuresCreateOneIncident() {
        ApiEndpointResponse monitor = createMonitor("repeated-failure");
        enqueueFailure(500, 1);
        CheckResultResponse first = monitoringService.checkNow(monitor.id());

        assertThat(first.success()).isFalse();
        assertThat(first.failureKind()).isEqualTo(FailureKind.HTTP_STATUS);
        assertThat(resultRepository.count()).isEqualTo(1);
        assertThat(incidentRepository.count()).isZero();

        enqueueFailure(500, 2);
        monitoringService.checkNow(monitor.id());
        enqueueFailure(500, 1);
        monitoringService.checkNow(monitor.id());

        assertThat(resultRepository.count()).isEqualTo(3);
        assertThat(incidentRepository.countByEndpointId(monitor.id())).isEqualTo(1);

        Incident incident = openIncidentFor(monitor.id());
        assertThat(incident.getStatus()).isEqualTo(IncidentStatus.OPEN);
        assertThat(incident.getSeverity()).isEqualTo(IncidentSeverity.CRITICAL);
        assertThat(incident.getTitle()).isNotBlank();
        assertThat(incident.getDescription()).contains("Expected HTTP 200");
        assertThat(incident.getEndpoint().getName()).isEqualTo(monitor.name());
        assertThat(incident.getEndpoint().getId()).isEqualTo(monitor.id());
        assertThat(incident.getStartedAt()).isNotNull();
        assertThat(incident.getLastFailureAt()).isNotNull();
        assertThat(incident.getLastError()).contains("Expected HTTP 200");
        assertThat(incident.getFailureCount()).isEqualTo(2);
        assertThat(incident.getEvents().stream().map(com.apisentinel.entity.IncidentEvent::getType))
                .containsExactly(IncidentEventType.OPENED, IncidentEventType.FAILURE);
    }

    @Test
    @DisplayName("a real recovery resolves the open incident automatically")
    void recoveryResolvesIncidentAutomatically() {
        ApiEndpointResponse monitor = createMonitor("recovering");
        failMonitor(monitor.id(), 2);
        Incident opened = openIncidentFor(monitor.id());

        server.enqueue(new MockResponse().setResponseCode(200));
        CheckResultResponse recovered = monitoringService.checkNow(monitor.id());

        assertThat(recovered.success()).isTrue();
        assertThat(resultRepository.count()).isEqualTo(3);

        Incident resolved = incidentRepository.findDetailedById(opened.getId()).orElseThrow();
        assertThat(resolved.getStatus()).isEqualTo(IncidentStatus.RESOLVED);
        assertThat(resolved.getResolutionType()).isEqualTo(ResolutionType.AUTOMATIC);
        assertThat(resolved.getResolvedAt()).isNotNull();
        assertThat(resolved.getEvents().stream().map(com.apisentinel.entity.IncidentEvent::getType))
                .contains(IncidentEventType.RESOLVED);
        assertThat(notifications(NotificationKind.RECOVERY))
                .anySatisfy(n -> assertThat(n.getIncidentId()).isEqualTo(opened.getId()));
    }

    @Test
    @DisplayName("a later independent real failure period creates a new incident after recovery")
    void laterIndependentFailureCreatesNewIncident() {
        ApiEndpointResponse monitor = createMonitor("reopen");
        failMonitor(monitor.id(), 2);
        UUID firstId = openIncidentFor(monitor.id()).getId();

        server.enqueue(new MockResponse().setResponseCode(200));
        monitoringService.checkNow(monitor.id());

        failMonitor(monitor.id(), 2);

        List<Incident> incidents = incidentRepository.findAllDetailed().stream()
                .filter(i -> i.getEndpoint().getId().equals(monitor.id()))
                .toList();
        assertThat(incidents).hasSize(2);

        Incident latest = incidentRepository.findDetailedById(
                incidents.stream().filter(i -> !i.getId().equals(firstId)).findFirst().orElseThrow().getId()
        ).orElseThrow();
        assertThat(latest.getStatus()).isEqualTo(IncidentStatus.OPEN);
        assertThat(latest.getFailureCount()).isEqualTo(1);
        assertThat(incidentRepository.findDetailedById(firstId).orElseThrow().getStatus()).isEqualTo(IncidentStatus.RESOLVED);
        assertThat(incidentRepository.countByEndpointId(monitor.id())).isEqualTo(2);
    }

    @Test
    @DisplayName("acknowledgement is audited, retained, linked to a system notification, and idempotent")
    void acknowledgementHistoryIsRetained() throws Exception {
        ApiEndpointResponse monitor = createMonitor("ack");
        failMonitor(monitor.id(), 2);
        Incident incident = openIncidentFor(monitor.id());

        mockMvc.perform(patch("/api/incidents/" + incident.getId() + "/acknowledge"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("ACKNOWLEDGED"))
                .andExpect(jsonPath("$.acknowledgedAt").isNotEmpty());

        // Repeated acknowledgement does not add another event.
        mockMvc.perform(patch("/api/incidents/" + incident.getId() + "/acknowledge"))
                .andExpect(status().isOk());

        Incident reloaded = incidentRepository.findDetailedById(incident.getId()).orElseThrow();
        assertThat(reloaded.getStatus()).isEqualTo(IncidentStatus.ACKNOWLEDGED);
        assertThat(reloaded.getAcknowledgedAt()).isNotNull();
        assertThat(reloaded.getEvents().stream().map(com.apisentinel.entity.IncidentEvent::getType))
                .contains(IncidentEventType.ACKNOWLEDGED);
        assertThat(reloaded.getEvents().stream().filter(e -> e.getType() == IncidentEventType.ACKNOWLEDGED)).hasSize(1);
        assertThat(notifications(NotificationKind.SYSTEM))
                .anySatisfy(n -> assertThat(n.getIncidentId()).isEqualTo(incident.getId()));
    }

    @Test
    @DisplayName("manual resolution works, is audited, and emits an incident-linked recovery notification")
    void manualResolutionWorks() throws Exception {
        ApiEndpointResponse monitor = createMonitor("manual-resolution");
        failMonitor(monitor.id(), 2);
        Incident incident = openIncidentFor(monitor.id());

        mockMvc.perform(patch("/api/incidents/" + incident.getId() + "/resolve"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("RESOLVED"))
                .andExpect(jsonPath("$.resolutionType").value("MANUAL"))
                .andExpect(jsonPath("$.resolvedAt").isNotEmpty());

        Incident resolved = incidentRepository.findDetailedById(incident.getId()).orElseThrow();
        assertThat(resolved.getResolutionType()).isEqualTo(ResolutionType.MANUAL);
        assertThat(resolved.getEvents().stream().map(com.apisentinel.entity.IncidentEvent::getType))
                .contains(IncidentEventType.RESOLVED);
        assertThat(notifications(NotificationKind.RECOVERY))
                .anySatisfy(n -> {
                    assertThat(n.getIncidentId()).isEqualTo(incident.getId());
                    assertThat(n.getBody()).contains("resolved manually");
                });
    }

    @Test
    @DisplayName("notes and all timeline events persist and are returned by the detail API")
    void notesAndTimelinePersist() throws Exception {
        ApiEndpointResponse monitor = createMonitor("notes");
        failMonitor(monitor.id(), 2);
        Incident incident = openIncidentFor(monitor.id());
        String note = "Operator investigated the upstream 500 response.";

        mockMvc.perform(post("/api/incidents/" + incident.getId() + "/notes")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"message\":\"" + note + "\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.events[*].type").value(org.hamcrest.Matchers.hasItem("NOTE")));

        mockMvc.perform(get("/api/incidents/" + incident.getId()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(incident.getId().toString()))
                .andExpect(jsonPath("$.monitorId").value(monitor.id().toString()))
                .andExpect(jsonPath("$.events[*].type").value(org.hamcrest.Matchers.hasItem("NOTE")));

        Incident reloaded = incidentRepository.findDetailedById(incident.getId()).orElseThrow();
        assertThat(reloaded.getEvents().stream().map(com.apisentinel.entity.IncidentEvent::getMessage))
                .contains(note);
        assertThat(eventRepository.findByIncidentIdOrderByCreatedAtAscIdAsc(incident.getId()).stream()
                .map(com.apisentinel.entity.IncidentEvent::getType))
                .containsExactly(IncidentEventType.OPENED, IncidentEventType.NOTE);
    }

    @Test
    @DisplayName("notifications are generated for lifecycle events, can be read, and can be dismissed")
    void notificationsGeneratedReadAndDismissed() throws Exception {
        ApiEndpointResponse monitor = createMonitor("notifications");
        failMonitor(monitor.id(), 2);

        List<Notification> opened = notifications(NotificationKind.INCIDENT);
        assertThat(opened).hasSize(1);
        Notification notification = opened.getFirst();
        assertThat(notification.isRead()).isFalse();
        assertThat(notification.getIncidentId()).isNotNull();
        assertThat(notification.getEndpointId()).isEqualTo(monitor.id());

        mockMvc.perform(patch("/api/notifications/" + notification.getId() + "/read"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.read").value(true));

        assertThat(notificationRepository.findById(notification.getId()).orElseThrow().isRead()).isTrue();

        mockMvc.perform(delete("/api/notifications/" + notification.getId()))
                .andExpect(status().isNoContent());

        assertThat(notificationRepository.findById(notification.getId())).isEmpty();
    }

    @Test
    @DisplayName("archived monitors keep incident history and lifecycle API access")
    void archivedMonitorRetainsIncidentHistory() throws Exception {
        ApiEndpointResponse monitor = createMonitor("archive-retain");
        failMonitor(monitor.id(), 2);
        Incident incident = openIncidentFor(monitor.id());
        UUID incidentId = incident.getId();

        mockMvc.perform(delete("/api/endpoints/" + monitor.id()))
                .andExpect(status().isNoContent());

        assertThat(endpointRepository.findByIdAndDeletedAtIsNull(monitor.id())).isEmpty();
        assertThat(endpointRepository.findById(monitor.id())).isPresent();

        Incident retained = incidentRepository.findDetailedById(incidentId).orElseThrow();
        assertThat(retained.getStatus()).isEqualTo(IncidentStatus.RESOLVED);
        assertThat(retained.getEndpoint().isDeleted()).isTrue();
        assertThat(retained.getEvents().stream().map(com.apisentinel.entity.IncidentEvent::getType))
                .contains(IncidentEventType.RESOLVED);
        assertThat(incidentRepository.countByEndpointId(monitor.id())).isEqualTo(1);
        assertThat(resultRepository.count()).isPositive();

        mockMvc.perform(get("/api/incidents/" + incidentId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(incidentId.toString()))
                .andExpect(jsonPath("$.monitorId").value(monitor.id().toString()));
    }

    @Test
    @DisplayName("concurrent real failure processing cannot create duplicate incidents")
    void concurrentFailuresDoNotCreateDuplicates() throws Exception {
        AppSettings settings = settingsRepository.findById(1L).orElseThrow();
        settings.setConsecutiveFailures(1);
        settingsRepository.save(settings);

        ApiEndpointResponse monitor = createMonitor("concurrent-failure");
        int concurrency = 4;
        for (int i = 0; i < concurrency; i++) {
            server.enqueue(new MockResponse().setResponseCode(500));
        }

        ExecutorService pool = Executors.newFixedThreadPool(concurrency);
        List<Future<CheckResultResponse>> futures = new ArrayList<>();
        try {
            for (int i = 0; i < concurrency; i++) {
                futures.add(pool.submit(() -> monitoringService.checkNow(monitor.id())));
            }
            for (Future<CheckResultResponse> future : futures) {
                assertThat(future.get().success()).isFalse();
            }
        } finally {
            pool.shutdownNow();
        }

        assertThat(server.getRequestCount()).isEqualTo(concurrency);
        assertThat(resultRepository.count()).isEqualTo(concurrency);
        assertThat(incidentRepository.countByEndpointId(monitor.id())).isEqualTo(1);

        Incident incident = openIncidentFor(monitor.id());
        assertThat(incident.getFailureCount()).isEqualTo(concurrency);
        assertThat(incident.getEvents()).hasSize(concurrency);
        assertThat(notifications(NotificationKind.INCIDENT)).hasSize(1);
    }

    @Test
    @DisplayName("paged incident API filters, paginates, and preserves unpaged contract")
    void pagedIncidentApiFiltersAndPaginates() throws Exception {
        ApiEndpointResponse monitor = createMonitor("pagination");
        failMonitor(monitor.id(), 2);

        server.enqueue(new MockResponse().setResponseCode(200));
        monitoringService.checkNow(monitor.id());
        failMonitor(monitor.id(), 2);

        assertThat(incidentRepository.count()).isEqualTo(2);

        mockMvc.perform(get("/api/incidents/page")
                        .param("page", "0")
                        .param("size", "1")
                        .param("monitorId", monitor.id().toString()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content").isArray())
                .andExpect(jsonPath("$.content.length()").value(1))
                .andExpect(jsonPath("$.totalElements").value(2))
                .andExpect(jsonPath("$.totalPages").value(2))
                .andExpect(jsonPath("$.number").value(0))
                .andExpect(jsonPath("$.size").value(1));

        mockMvc.perform(get("/api/incidents/page")
                        .param("page", "0")
                        .param("size", "50")
                        .param("status", "RESOLVED"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(1))
                .andExpect(jsonPath("$.content[0].status").value("RESOLVED"));

        // Existing /api/incidents contract remains an array, not a PageResponse.
        mockMvc.perform(get("/api/incidents").param("monitorId", monitor.id().toString()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$").isArray())
                .andExpect(jsonPath("$.length()").value(2));
    }

    @Test
    @DisplayName("invalid incident filters return 400 error responses")
    void invalidIncidentFiltersReturnBadRequest() throws Exception {
        mockMvc.perform(get("/api/incidents").param("status", "BOGUS"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("Invalid value for parameter 'status'"))
                .andExpect(jsonPath("$.path").value("/api/incidents"));
        mockMvc.perform(get("/api/incidents/page").param("severity", "BOGUS"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("Invalid value for parameter 'severity'"));
        mockMvc.perform(get("/api/incidents").param("period", "90d"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("Period must be one of: 24h, 7d, 30d"));
        mockMvc.perform(get("/api/incidents").param("monitorId", "not-a-uuid"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("Invalid value for parameter 'monitorId'"));
    }

    private Incident openIncidentFor(UUID monitorId) {
        List<Incident> open = incidentRepository.findAllDetailed().stream()
                .filter(i -> i.getEndpoint().getId().equals(monitorId))
                .filter(i -> i.getStatus() == IncidentStatus.OPEN || i.getStatus() == IncidentStatus.ACKNOWLEDGED)
                .toList();
        assertThat(open).isNotEmpty();
        return open.getFirst();
    }

    private void failMonitor(UUID monitorId, int failures) {
        enqueueFailure(500, failures);
        for (int i = 0; i < failures; i++) {
            CheckResultResponse result = monitoringService.checkNow(monitorId);
            assertThat(result.success()).isFalse();
        }
    }

    private void enqueueFailure(int responseCode, int count) {
        for (int i = 0; i < count; i++) {
            server.enqueue(new MockResponse().setResponseCode(responseCode));
        }
    }

    private List<Notification> notifications(NotificationKind kind) {
        return notificationRepository.findAllByOrderByCreatedAtDesc().stream()
                .filter(n -> n.getKind() == kind)
                .toList();
    }

    private ApiEndpointResponse createMonitor(String name) {
        return endpointService.create(new ApiEndpointRequest(
                name,
                server.url("/" + name).toString(),
                HttpMethod.GET,
                30,
                1000,
                200,
                "incident lifecycle integration test",
                Map.of(),
                AuthType.NONE,
                null,
                null,
                null,
                null,
                null
        ));
    }

    private void clearDatabase() {
        notificationRepository.deleteAll();
        eventRepository.deleteAll();
        incidentRepository.deleteAll();
        resultRepository.deleteAll();
        endpointRepository.deleteAll();
    }

}
