package com.apisentinel.service;

import com.apisentinel.dto.ApiEndpointRequest;
import com.apisentinel.dto.ApiEndpointResponse;
import com.apisentinel.dto.CheckResultResponse;
import com.apisentinel.entity.ApiEndpoint;
import com.apisentinel.entity.MonitoringResult;
import com.apisentinel.enums.AuthType;
import com.apisentinel.enums.FailureKind;
import com.apisentinel.enums.HttpMethod;
import com.apisentinel.enums.MonitorStatus;
import com.apisentinel.repository.ApiEndpointRepository;
import com.apisentinel.repository.IncidentEventRepository;
import com.apisentinel.repository.IncidentRepository;
import com.apisentinel.repository.MonitoringResultRepository;
import com.apisentinel.repository.NotificationRepository;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerConfig;
import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;
import io.github.resilience4j.retry.RetryRegistry;
import okhttp3.mockwebserver.MockResponse;
import okhttp3.mockwebserver.MockWebServer;
import okhttp3.mockwebserver.SocketPolicy;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.hamcrest.Matchers;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

import java.io.IOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Verifies Resilience4j retry/circuit-breaker behaviour together with real HTTP requests and real
 * MySQL rows. The scheduler bean is disabled by the shared test profile, so checks are dispatched
 * through the production monitoring service directly; scheduler timing is covered separately.
 */
@SpringBootTest(properties = {
        "app.monitoring.retry-max-attempts=2",
        "app.monitoring.retry-delay-ms=10",
        "app.monitoring.circuit-breaker-failure-rate-threshold=50",
        "app.monitoring.circuit-breaker-minimum-calls=2",
        "app.monitoring.circuit-breaker-sliding-window-size=2",
        "app.monitoring.circuit-breaker-permitted-half-open-calls=2",
        "app.monitoring.circuit-breaker-wait-open-ms=60000",
        "management.endpoints.web.exposure.include=health,info,metrics,circuitbreakers,circuitbreakerevents,retries,retryevents"
})
@AutoConfigureMockMvc
@ActiveProfiles("mysql-test")
@DisplayName("Resilience4j fault tolerance on MySQL")
class MonitoringResilienceIntegrationTest {

    @Autowired
    private ApiEndpointService endpointService;

    @Autowired
    private MonitoringService monitoringService;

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
    private CircuitBreakerRegistry circuitBreakerRegistry;

    @Autowired
    private RetryRegistry retryRegistry;

    @Autowired
    private MockMvc mockMvc;

    private MockWebServer server;

    @BeforeEach
    void setUp() throws IOException {
        clearDatabase();
        circuitBreakerRegistry.getAllCircuitBreakers().forEach(cb -> circuitBreakerRegistry.remove(cb.getName()));
        retryRegistry.getAllRetries().forEach(retry -> retryRegistry.remove(retry.getName()));
        server = new MockWebServer();
        server.start();
    }

    @AfterEach
    void tearDown() throws IOException {
        server.shutdown();
    }

    @Test
    @DisplayName("temporary connection failures retry twice and persist one result")
    void connectionFailureRetriesAndPersistsOneRow() throws IOException {
        int closedPort;
        try (ServerSocket socket = new ServerSocket(0)) {
            closedPort = socket.getLocalPort();
        }
        ApiEndpointResponse monitor = endpointService.create(request(
                "resilience-connect", "http://127.0.0.1:" + closedPort + "/down", 200));

        CheckResultResponse outcome = monitoringService.runScheduledCheck(monitor.id());

        assertThat(outcome.success()).isFalse();
        assertThat(outcome.failureKind()).isEqualTo(FailureKind.CONNECT);
        assertThat(outcome.attemptCount()).isEqualTo(2);
        assertThat(outcome.errorMessage()).isNotBlank();
        assertThat(resultRepository.count()).isEqualTo(1);
        assertThat(resultRepository.findAll().get(0).getFailureKind()).isEqualTo(FailureKind.CONNECT);
        assertThat(resultRepository.findAll().get(0).getAttemptCount()).isEqualTo(2);
    }

    @Test
    @DisplayName("timeouts retry twice and persist one TIMEOUT result")
    void timeoutRetriesAndPersistsOneRow() {
        server.enqueue(new MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE));
        server.enqueue(new MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE));
        ApiEndpointResponse monitor = create("resilience-timeout", "/timeout", 200);

        CheckResultResponse outcome = monitoringService.runScheduledCheck(monitor.id());

        assertThat(outcome.success()).isFalse();
        assertThat(outcome.failureKind()).isEqualTo(FailureKind.TIMEOUT);
        assertThat(outcome.attemptCount()).isEqualTo(2);
        assertThat(outcome.errorMessage()).contains("timed out");
        assertThat(server.getRequestCount()).isEqualTo(2);
        assertThat(resultRepository.count()).isEqualTo(1);
        assertThat(resultRepository.findAll().get(0).getFailureKind()).isEqualTo(FailureKind.TIMEOUT);
        assertThat(resultRepository.findAll().get(0).getAttemptCount()).isEqualTo(2);
    }

    @Test
    @DisplayName("HTTP status mismatches are not retried but still count as breaker failures")
    void nonRetryableStatusIsNotRetriedAndCountsTowardBreaker() {
        server.enqueue(new MockResponse().setResponseCode(404));
        server.enqueue(new MockResponse().setResponseCode(404));
        ApiEndpointResponse monitor = create("resilience-status", "/status", 200);

        CheckResultResponse first = monitoringService.runScheduledCheck(monitor.id());
        assertThat(first.success()).isFalse();
        assertThat(first.failureKind()).isEqualTo(FailureKind.HTTP_STATUS);
        assertThat(first.statusCode()).isEqualTo(404);
        assertThat(first.attemptCount()).isEqualTo(1);
        assertThat(server.getRequestCount()).isEqualTo(1);
        assertThat(breaker(monitor.id()).getState()).isEqualTo(CircuitBreaker.State.CLOSED);

        CheckResultResponse second = monitoringService.runScheduledCheck(monitor.id());
        assertThat(second.attemptCount()).isEqualTo(1);
        assertThat(server.getRequestCount()).isEqualTo(2);
        assertThat(breaker(monitor.id()).getState()).isEqualTo(CircuitBreaker.State.OPEN);

        assertThat(resultRepository.count()).isEqualTo(2);
        assertThat(resultRepository.findAll()).allSatisfy(result -> {
            assertThat(result.getFailureKind()).isEqualTo(FailureKind.HTTP_STATUS);
            assertThat(result.getAttemptCount()).isEqualTo(1);
        });
    }

    @Test
    @DisplayName("an OPEN breaker prevents scheduled HTTP requests and persists CIRCUIT_OPEN")
    void openBreakerSkipsScheduledHttpRequestButPersistsCircuitOpen() {
        enqueueFailures(2, 2);
        ApiEndpointResponse monitor = create("resilience-open", "/open", 200);
        monitoringService.runScheduledCheck(monitor.id());
        monitoringService.runScheduledCheck(monitor.id());
        assertThat(breaker(monitor.id()).getState()).isEqualTo(CircuitBreaker.State.OPEN);
        int requestsWhileClosed = server.getRequestCount();
        backdate(monitor.id());

        CheckResultResponse skipped = monitoringService.runScheduledCheck(monitor.id());

        assertThat(skipped.success()).isFalse();
        assertThat(skipped.failureKind()).isEqualTo(FailureKind.CIRCUIT_OPEN);
        assertThat(skipped.attemptCount()).isZero();
        assertThat(skipped.statusCode()).isNull();
        assertThat(server.getRequestCount()).isEqualTo(requestsWhileClosed);
        assertThat(resultRepository.count()).isEqualTo(3);
        assertThat(resultRepository.findAll().get(2).getFailureKind()).isEqualTo(FailureKind.CIRCUIT_OPEN);
        assertThat(resultRepository.findAll().get(2).getAttemptCount()).isZero();
    }

    @Test
    @DisplayName("HALF_OPEN permits two probes; two successful probes close the breaker")
    void halfOpenProbesCloseBreaker() {
        enqueueFailures(2, 2);
        ApiEndpointResponse monitor = create("resilience-half-open", "/half-open", 200);
        monitoringService.runScheduledCheck(monitor.id());
        monitoringService.runScheduledCheck(monitor.id());
        CircuitBreaker breaker = breaker(monitor.id());
        assertThat(breaker.getState()).isEqualTo(CircuitBreaker.State.OPEN);
        breaker.transitionToHalfOpenState();
        assertThat(breaker.getState()).isEqualTo(CircuitBreaker.State.HALF_OPEN);

        server.enqueue(new MockResponse().setResponseCode(200));
        backdate(monitor.id());
        CheckResultResponse firstProbe = monitoringService.runScheduledCheck(monitor.id());
        assertThat(firstProbe.success()).isTrue();
        assertThat(breaker.getState()).isEqualTo(CircuitBreaker.State.HALF_OPEN);

        server.enqueue(new MockResponse().setResponseCode(200));
        backdate(monitor.id());
        CheckResultResponse secondProbe = monitoringService.runScheduledCheck(monitor.id());
        assertThat(secondProbe.success()).isTrue();
        assertThat(breaker.getState()).isEqualTo(CircuitBreaker.State.CLOSED);

        assertThat(server.getRequestCount()).isEqualTo(6);
        assertThat(resultRepository.count()).isEqualTo(4);
        assertThat(resultRepository.findAll()).extracting(MonitoringResult::isSuccess)
                .containsExactly(false, false, true, true);
    }

    @Test
    @DisplayName("a failed HALF_OPEN probe reopens the breaker")
    void failedHalfOpenProbeReopensBreaker() {
        ApiEndpointResponse monitor = create("resilience-reopen", "/reopen", 200);
        CircuitBreakerConfig config = CircuitBreakerConfig.custom()
                .failureRateThreshold(50f)
                .minimumNumberOfCalls(1)
                .waitDurationInOpenState(Duration.ofSeconds(60))
                .slidingWindowSize(2)
                .permittedNumberOfCallsInHalfOpenState(1)
                .automaticTransitionFromOpenToHalfOpenEnabled(false)
                .build();
        CircuitBreaker breaker = circuitBreakerRegistry.circuitBreaker("endpoint-" + monitor.id(), config);

        enqueueFailures(1, 2);
        monitoringService.runScheduledCheck(monitor.id());
        assertThat(breaker.getState()).isEqualTo(CircuitBreaker.State.OPEN);
        breaker.transitionToHalfOpenState();

        enqueueFailures(1, 2);
        CheckResultResponse failedProbe = monitoringService.runScheduledCheck(monitor.id());

        assertThat(failedProbe.success()).isFalse();
        assertThat(failedProbe.failureKind()).isEqualTo(FailureKind.HTTP_STATUS);
        assertThat(breaker.getState()).isEqualTo(CircuitBreaker.State.OPEN);
        assertThat(server.getRequestCount()).isEqualTo(4);
        assertThat(resultRepository.count()).isEqualTo(2);
    }

    @Test
    @DisplayName("manual Check Now makes a real request while the breaker is OPEN")
    void manualCheckBypassesOpenBreaker() {
        enqueueFailures(2, 2);
        ApiEndpointResponse monitor = create("resilience-manual", "/manual", 200);
        monitoringService.runScheduledCheck(monitor.id());
        monitoringService.runScheduledCheck(monitor.id());
        CircuitBreaker breaker = breaker(monitor.id());
        assertThat(breaker.getState()).isEqualTo(CircuitBreaker.State.OPEN);
        int requestsBefore = server.getRequestCount();

        server.enqueue(new MockResponse().setResponseCode(200));
        CheckResultResponse manual = monitoringService.checkNow(monitor.id());

        assertThat(manual.success()).isTrue();
        assertThat(manual.statusCode()).isEqualTo(200);
        assertThat(manual.attemptCount()).isEqualTo(1);
        assertThat(server.getRequestCount()).isEqualTo(requestsBefore + 1);
        assertThat(breaker.getState()).isEqualTo(CircuitBreaker.State.OPEN);
        assertThat(resultRepository.count()).isEqualTo(3);
        assertThat(resultRepository.findAll().get(2).isSuccess()).isTrue();
    }

    @Test
    @DisplayName("breakers are isolated per monitor and a failing monitor does not affect a healthy one")
    void breakerIsolationPerMonitor() {
        ApiEndpointResponse failing = endpointService.create(request(
                "resilience-isolated-down", server.url("/isolated-down").toString(), 200));
        ApiEndpointResponse healthy = endpointService.create(request(
                "resilience-isolated-healthy", server.url("/isolated-healthy").toString(), 200));

        enqueueFailures(2, 2);
        monitoringService.runScheduledCheck(failing.id());
        monitoringService.runScheduledCheck(failing.id());
        server.enqueue(new MockResponse().setResponseCode(200));
        CheckResultResponse healthyResult = monitoringService.runScheduledCheck(healthy.id());

        assertThat(breaker(failing.id()).getState()).isEqualTo(CircuitBreaker.State.OPEN);
        assertThat(breaker(healthy.id()).getState()).isEqualTo(CircuitBreaker.State.CLOSED);
        assertThat(breaker(failing.id()).getName()).isNotEqualTo(breaker(healthy.id()).getName());
        assertThat(healthyResult.success()).isTrue();
        assertThat(server.getRequestCount()).isEqualTo(5);
        assertThat(resultRepository.count()).isEqualTo(3);
        assertThat(endpointRepository.findById(healthy.id()).orElseThrow().getLastStatus())
                .isEqualTo(MonitorStatus.OPERATIONAL);
        assertThat(endpointRepository.findById(failing.id()).orElseThrow().getLastStatus())
                .isEqualTo(MonitorStatus.DOWN);
    }

    @Test
    @DisplayName("concurrent checks persist one row each without duplication")
    void concurrentChecksPersistOneResultEach() throws Exception {
        for (int i = 0; i < 4; i++) {
            server.enqueue(new MockResponse().setResponseCode(200));
        }
        ApiEndpointResponse monitor = create("resilience-concurrent", "/concurrent", 200);
        ExecutorService pool = Executors.newFixedThreadPool(4);
        try {
            List<Future<CheckResultResponse>> futures = new ArrayList<>();
            for (int i = 0; i < 4; i++) {
                futures.add(pool.submit(() -> monitoringService.checkNow(monitor.id())));
            }
            for (Future<CheckResultResponse> future : futures) {
                assertThat(future.get().success()).isTrue();
            }
        } finally {
            pool.shutdownNow();
        }

        assertThat(server.getRequestCount()).isEqualTo(4);
        assertThat(resultRepository.count()).isEqualTo(4);
        assertThat(resultRepository.findAll()).allSatisfy(result -> {
            assertThat(result.isSuccess()).isTrue();
            assertThat(result.getAttemptCount()).isEqualTo(1);
        });
    }

    @Test
    @DisplayName("DNS and TLS failures are persisted with accurate failure kinds")
    void dnsAndTlsFailuresArePersistedWithAccurateKinds() throws Exception {
        // Endpoint creation intentionally rejects unresolvable hosts, so create a valid monitor
        // first and then simulate DNS failing later, as it would after a provider outage.
        ApiEndpointResponse dns = create("resilience-dns", "/dns", 200);
        ApiEndpoint dnsEndpoint = endpointRepository.findById(dns.id()).orElseThrow();
        dnsEndpoint.setUrl("http://does-not-exist.invalid/dns");
        endpointRepository.saveAndFlush(dnsEndpoint);

        ServerSocket tlsTrap = new ServerSocket(0, 10, InetAddress.getByName("127.0.0.1"));
        Thread tlsAcceptor = new Thread(() -> {
            for (int i = 0; i < 2; i++) {
                try (Socket socket = tlsTrap.accept()) {
                    socket.getInputStream().read(new byte[1]);
                } catch (IOException ignored) {
                    // The client aborts the handshake; the trap only needs to accept it.
                }
            }
        }, "integration-tls-handshake-trap");
        tlsAcceptor.setDaemon(true);
        tlsAcceptor.start();
        ApiEndpointResponse tls = endpointService.create(request(
                "resilience-tls", "https://127.0.0.1:" + tlsTrap.getLocalPort() + "/tls", 200));

        try {
            CheckResultResponse dnsResult = monitoringService.runScheduledCheck(dns.id());
            CheckResultResponse tlsResult = monitoringService.runScheduledCheck(tls.id());
            tlsAcceptor.join(5_000);

            assertThat(dnsResult.failureKind()).isEqualTo(FailureKind.DNS);
            assertThat(dnsResult.attemptCount()).isEqualTo(2);
            assertThat(tlsResult.failureKind()).isEqualTo(FailureKind.TLS);
            assertThat(tlsResult.attemptCount()).isEqualTo(2);
            assertThat(resultRepository.count()).isEqualTo(2);
            assertThat(resultRepository.findAll()).extracting(MonitoringResult::getFailureKind)
                    .containsExactlyInAnyOrder(FailureKind.DNS, FailureKind.TLS);
        } finally {
            tlsTrap.close();
        }
    }

    @Test
    @DisplayName("Actuator exposes breaker state, retry state and event history")
    void actuatorExposesBreakerAndRetryObservability() throws Exception {
        enqueueFailures(2, 2);
        ApiEndpointResponse monitor = create("resilience-actuator", "/actuator", 200);
        CheckResultResponse failed = monitoringService.runScheduledCheck(monitor.id());
        monitoringService.runScheduledCheck(monitor.id());
        String breakerName = "endpoint-" + monitor.id();

        assertThat(failed.attemptCount()).isEqualTo(2);
        assertThat(breaker(monitor.id()).getState()).isEqualTo(CircuitBreaker.State.OPEN);

        mockMvc.perform(get("/actuator"))
                .andExpect(status().isOk())
                .andExpect(content().string(Matchers.allOf(
                        Matchers.containsString("circuitbreakers"),
                        Matchers.containsString("retries"))));

        mockMvc.perform(get("/actuator/circuitbreakers"))
                .andExpect(status().isOk())
                .andExpect(content().string(Matchers.allOf(
                        Matchers.containsString(breakerName),
                        Matchers.containsString("OPEN"),
                        Matchers.containsString("failureRate"),
                        Matchers.containsString("failedCalls"))));

        mockMvc.perform(get("/actuator/retries"))
                .andExpect(status().isOk())
                .andExpect(content().string(Matchers.containsString(breakerName)));

        String breakerEvents = mockMvc.perform(get("/actuator/circuitbreakerevents"))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        assertThat(breakerEvents).contains(breakerName).doesNotContain("\"circuitBreakerEvents\":[]");

        String retryEvents = mockMvc.perform(get("/actuator/retryevents"))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        assertThat(retryEvents).contains(breakerName).doesNotContain("\"retryEvents\":[]");

        mockMvc.perform(get("/actuator/metrics"))
                .andExpect(status().isOk());
    }

    private ApiEndpointResponse create(String name, String path, int expectedStatus) {
        return endpointService.create(request(name, server.url(path).toString(), expectedStatus));
    }

    private ApiEndpointRequest request(String name, String url, int expectedStatus) {
        return new ApiEndpointRequest(
                name, url, HttpMethod.GET, 30, 2000, expectedStatus,
                "resilience integration test", Map.of(), AuthType.NONE,
                null, null, null, null, null
        );
    }

    private CircuitBreaker breaker(UUID endpointId) {
        return circuitBreakerRegistry.circuitBreaker("endpoint-" + endpointId);
    }

    private void enqueueFailures(int checks, int attemptsPerCheck) {
        for (int i = 0; i < checks * attemptsPerCheck; i++) {
            server.enqueue(new MockResponse().setResponseCode(500));
        }
    }

    private void backdate(UUID endpointId) {
        ApiEndpoint stored = endpointRepository.findById(endpointId).orElseThrow();
        stored.setLastCheckedAt(LocalDateTime.now().minusSeconds(60));
        endpointRepository.saveAndFlush(stored);
    }

    private void clearDatabase() {
        notificationRepository.deleteAll();
        eventRepository.deleteAll();
        incidentRepository.deleteAll();
        resultRepository.deleteAll();
        endpointRepository.deleteAll();
    }
}
