package com.apisentinel.service;

import com.apisentinel.config.MonitoringProperties;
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
import okhttp3.mockwebserver.MockResponse;
import okhttp3.mockwebserver.MockWebServer;
import okhttp3.mockwebserver.RecordedRequest;
import okhttp3.mockwebserver.SocketPolicy;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;
import org.springframework.test.context.ActiveProfiles;

import java.io.IOException;
import java.net.ServerSocket;
import java.time.LocalDateTime;
import java.util.Map;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.fail;

/**
 * Verifies the scheduler dispatch loop against a real HTTP server and real MySQL. The scheduler
 * bean is disabled by the shared test profile, so the production scheduler class is constructed
 * directly and its dispatch method is exercised deterministically.
 */
@SpringBootTest
@ActiveProfiles("mysql-test")
@DisplayName("Scheduled monitoring engine on MySQL")
class MonitoringSchedulerTest {

    private static final long RESULT_TIMEOUT_MS = 15_000;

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
    @Qualifier("monitoringExecutor")
    private ThreadPoolTaskExecutor executor;

    private MockWebServer server;
    private MonitoringScheduler scheduler;

    @BeforeEach
    void setUp() throws IOException, InterruptedException {
        awaitIdle();
        clearDatabase();

        server = new MockWebServer();
        server.start();

        MonitoringProperties schedulerProperties = new MonitoringProperties();
        schedulerProperties.setSchedulerEnabled(true);
        scheduler = new MonitoringScheduler(endpointRepository, monitoringService, schedulerProperties, executor);
    }

    @AfterEach
    void tearDown() throws IOException, InterruptedException {
        awaitIdle();
        server.shutdown();
    }

    @Test
    @DisplayName("a scheduled tick makes one real HTTP request and stores one result")
    void scheduledTickExecutesAndPersists() throws InterruptedException {
        server.enqueue(new MockResponse()
                .setResponseCode(200)
                .setHeader("Content-Type", "text/plain")
                .setBody("healthy"));

        ApiEndpointResponse monitor = create("scheduled", "/scheduled", HttpMethod.GET, 30, 2000, 200);

        scheduler.dispatchDueChecks();
        awaitResults(1);
        awaitIdle();

        MonitoringResult result = resultRepository.findAll().get(0);
        assertThat(result.getEndpoint().getId()).isEqualTo(monitor.id());
        assertThat(result.isSuccess()).isTrue();
        assertThat(result.getStatusCode()).isEqualTo(200);
        assertThat(result.getResponseTimeMs()).isNotNull().isGreaterThanOrEqualTo(0);
        assertThat(result.getFailureKind()).isEqualTo(FailureKind.NONE);
        assertThat(result.getErrorMessage()).isNull();
        assertThat(result.getAttemptCount()).isEqualTo(1);
        assertThat(result.getCheckedAt()).isNotNull();
        assertThat(result.getCreatedAt()).isNotNull();

        RecordedRequest request = server.takeRequest(3, TimeUnit.SECONDS);
        assertThat(request).isNotNull();
        assertThat(request.getMethod()).isEqualTo("GET");
        assertThat(request.getPath()).isEqualTo("/scheduled");
        assertThat(request.getHeader("User-Agent")).startsWith("API-Sentinel/");
        assertThat(server.getRequestCount()).isEqualTo(1);

        ApiEndpoint stored = endpointRepository.findById(monitor.id()).orElseThrow();
        assertThat(stored.getLastStatus()).isEqualTo(MonitorStatus.OPERATIONAL);
        assertThat(stored.getLastCheckedAt()).isNotNull();
        assertThat(stored.getLastStatusCode()).isEqualTo(200);
        assertThat(stored.getLastResponseMs()).isNotNull();
        assertThat(stored.getLastError()).isNull();

        assertThat(monitoringService.history(monitor.id(), Period.H24, 0, 50).content())
                .singleElement()
                .satisfies(history -> {
                    assertThat(history.success()).isTrue();
                    assertThat(history.statusCode()).isEqualTo(200);
                });
    }

    @Test
    @DisplayName("interval changes decide whether a monitor is due")
    void intervalChangesTakeEffect() throws InterruptedException {
        server.enqueue(new MockResponse().setResponseCode(200));
        server.enqueue(new MockResponse().setResponseCode(200));

        ApiEndpointResponse monitor = create("interval", "/interval", HttpMethod.GET, 30, 2000, 200);
        scheduler.dispatchDueChecks();
        awaitResults(1);
        awaitIdle();
        assertThat(server.getRequestCount()).isEqualTo(1);

        // Move the last check back so both a 30s and a 300s interval are plausible.
        ApiEndpoint stored = endpointRepository.findById(monitor.id()).orElseThrow();
        stored.setLastCheckedAt(LocalDateTime.now().minusSeconds(60));
        endpointRepository.saveAndFlush(stored);

        endpointService.update(monitor.id(), request("interval", url("/interval"), HttpMethod.GET, 300, 2000, 200));
        scheduler.dispatchDueChecks();
        awaitIdle();
        assertThat(resultRepository.count()).isEqualTo(1);
        assertThat(server.getRequestCount()).isEqualTo(1);

        endpointService.update(monitor.id(), request("interval", url("/interval"), HttpMethod.GET, 30, 2000, 200));
        scheduler.dispatchDueChecks();
        awaitResults(2);
        awaitIdle();
        assertThat(server.getRequestCount()).isEqualTo(2);
    }

    @Test
    @DisplayName("paused and archived monitors are not scheduled")
    void pausedAndArchivedMonitorsAreSkipped() throws InterruptedException {
        server.enqueue(new MockResponse().setResponseCode(200));

        ApiEndpointResponse monitor = create("pause", "/pause", HttpMethod.GET, 30, 2000, 200);

        endpointService.setEnabled(monitor.id(), false);
        scheduler.dispatchDueChecks();
        awaitIdle();
        assertThat(resultRepository.count()).isZero();
        assertThat(server.getRequestCount()).isZero();

        endpointService.setEnabled(monitor.id(), true);
        scheduler.dispatchDueChecks();
        awaitResults(1);
        awaitIdle();
        assertThat(server.getRequestCount()).isEqualTo(1);

        endpointService.delete(monitor.id());
        ApiEndpoint archived = endpointRepository.findById(monitor.id()).orElseThrow();
        archived.setLastCheckedAt(LocalDateTime.now().minusSeconds(60));
        endpointRepository.saveAndFlush(archived);

        scheduler.dispatchDueChecks();
        awaitIdle();
        assertThat(resultRepository.count()).isEqualTo(1);
        assertThat(server.getRequestCount()).isEqualTo(1);
    }

    @Test
    @DisplayName("concurrent scheduler ticks do not overlap checks for the same monitor")
    void concurrentTicksDoNotOverlap() throws InterruptedException {
        server.enqueue(new MockResponse()
                .setResponseCode(200)
                .setBodyDelay(1, TimeUnit.SECONDS)
                .setBody("slow"));
        server.enqueue(new MockResponse()
                .setResponseCode(200)
                .setBodyDelay(1, TimeUnit.SECONDS)
                .setBody("duplicate"));

        create("overlap", "/overlap", HttpMethod.GET, 30, 5000, 200);

        scheduler.dispatchDueChecks();
        awaitRequestCount(1);
        scheduler.dispatchDueChecks();
        scheduler.dispatchDueChecks();

        awaitResults(1);
        awaitIdle();
        assertThat(resultRepository.count()).isEqualTo(1);
        assertThat(server.getRequestCount()).isEqualTo(1);
    }

    @Test
    @DisplayName("one failing monitor does not block checks for other monitors")
    void failingMonitorDoesNotStopOthers() throws Exception {
        int closedPort = closedPort();
        create("failing", "http://127.0.0.1:" + closedPort + "/down", HttpMethod.GET, 30, 1000, 200);
        server.enqueue(new MockResponse().setResponseCode(200).setBody("healthy"));
        create("healthy", "/healthy", HttpMethod.GET, 30, 2000, 200);

        scheduler.dispatchDueChecks();
        awaitResults(2);
        awaitIdle();

        assertThat(resultRepository.count()).isEqualTo(2);
        assertThat(server.getRequestCount()).isEqualTo(1);

        MonitoringResult failed = resultRepository.findAll().stream()
                .filter(result -> !result.isSuccess())
                .findFirst()
                .orElseThrow();
        assertThat(failed.getFailureKind()).isEqualTo(FailureKind.CONNECT);
        assertThat(failed.getErrorMessage()).isNotBlank();
        assertThat(failed.getAttemptCount()).isEqualTo(2);
        assertThat(failed.getCheckedAt()).isNotNull();

        MonitoringResult healthy = resultRepository.findAll().stream()
                .filter(MonitoringResult::isSuccess)
                .findFirst()
                .orElseThrow();
        assertThat(healthy.getStatusCode()).isEqualTo(200);
        assertThat(healthy.getFailureKind()).isEqualTo(FailureKind.NONE);
    }

    @Test
    @DisplayName("retries produce exactly one result carrying the final attempt count")
    void retriesPersistOneResult() throws InterruptedException {
        server.enqueue(new MockResponse().setResponseCode(500));
        server.enqueue(new MockResponse().setResponseCode(200));

        create("retry", "/retry", HttpMethod.GET, 30, 2000, 200);

        scheduler.dispatchDueChecks();
        awaitResults(1);
        awaitIdle();

        assertThat(resultRepository.count()).isEqualTo(1);
        assertThat(server.getRequestCount()).isEqualTo(2);

        MonitoringResult result = resultRepository.findAll().get(0);
        assertThat(result.isSuccess()).isTrue();
        assertThat(result.getStatusCode()).isEqualTo(200);
        assertThat(result.getAttemptCount()).isEqualTo(2);
        assertThat(result.getFailureKind()).isEqualTo(FailureKind.NONE);
        assertThat(result.getErrorMessage()).isNull();
    }

    @Test
    @DisplayName("timeouts are classified and stored once after retries")
    void timeoutIsPersistedOnce() throws InterruptedException {
        server.enqueue(new MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE));
        server.enqueue(new MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE));

        create("timeout", "/timeout", HttpMethod.GET, 30, 1000, 200);

        scheduler.dispatchDueChecks();
        awaitResults(1);
        awaitIdle();

        assertThat(resultRepository.count()).isEqualTo(1);
        MonitoringResult result = resultRepository.findAll().get(0);
        assertThat(result.isSuccess()).isFalse();
        assertThat(result.getFailureKind()).isEqualTo(FailureKind.TIMEOUT);
        assertThat(result.getStatusCode()).isNull();
        assertThat(result.getAttemptCount()).isEqualTo(2);
        assertThat(result.getErrorMessage()).contains("timed out");
        assertThat(result.getResponseTimeMs()).isGreaterThanOrEqualTo(900);
    }

    @Test
    @DisplayName("manual Check Now runs immediately without waiting for the interval")
    void manualCheckRunsIndependentlyOfScheduler() throws InterruptedException {
        server.enqueue(new MockResponse().setResponseCode(202));

        ApiEndpointResponse monitor = create("manual", "/manual", HttpMethod.GET, 3600, 2000, 202);

        CheckResultResponse result = monitoringService.checkNow(monitor.id());
        assertThat(result.success()).isTrue();
        assertThat(result.statusCode()).isEqualTo(202);
        assertThat(result.attemptCount()).isEqualTo(1);
        assertThat(result.checkedAt()).isNotNull();
        assertThat(resultRepository.count()).isEqualTo(1);
        assertThat(server.getRequestCount()).isEqualTo(1);

        // A scheduler tick must not immediately repeat a check that is not due.
        scheduler.dispatchDueChecks();
        awaitIdle();
        assertThat(resultRepository.count()).isEqualTo(1);
        assertThat(server.getRequestCount()).isEqualTo(1);
    }

    @Test
    @DisplayName("a successful check clears a previous failure state")
    void successfulCheckRecoversMonitor() throws InterruptedException {
        server.enqueue(new MockResponse().setResponseCode(500));
        server.enqueue(new MockResponse().setResponseCode(500));
        server.enqueue(new MockResponse().setResponseCode(200));

        ApiEndpointResponse monitor = create("recovery", "/recovery", HttpMethod.GET, 30, 2000, 200);

        scheduler.dispatchDueChecks();
        awaitResults(1);
        awaitIdle();

        ApiEndpoint failed = endpointRepository.findById(monitor.id()).orElseThrow();
        assertThat(failed.getLastStatus()).isEqualTo(MonitorStatus.DOWN);
        assertThat(failed.getConsecutiveFailures()).isEqualTo(1);

        failed.setLastCheckedAt(LocalDateTime.now().minusSeconds(60));
        endpointRepository.saveAndFlush(failed);

        scheduler.dispatchDueChecks();
        awaitResults(2);
        awaitIdle();

        ApiEndpoint recovered = endpointRepository.findById(monitor.id()).orElseThrow();
        assertThat(recovered.getLastStatus()).isEqualTo(MonitorStatus.OPERATIONAL);
        assertThat(recovered.getConsecutiveFailures()).isZero();
        assertThat(recovered.getLastStatusCode()).isEqualTo(200);
        assertThat(resultRepository.count()).isEqualTo(2);
    }

    private ApiEndpointResponse create(
            String name,
            String path,
            HttpMethod method,
            int interval,
            int timeout,
            int expectedStatus
    ) {
        return endpointService.create(request(name, url(path), method, interval, timeout, expectedStatus));
    }

    private ApiEndpointRequest request(
            String name,
            String url,
            HttpMethod method,
            int interval,
            int timeout,
            int expectedStatus
    ) {
        return new ApiEndpointRequest(
                name, url, method, interval, timeout, expectedStatus,
                "scheduler integration test",
                Map.of("X-Test", "scheduler"),
                AuthType.NONE,
                null, null, null, null, null
        );
    }

    private String url(String path) {
        return server.url(path).toString();
    }

    private int closedPort() throws IOException {
        try (ServerSocket socket = new ServerSocket(0)) {
            return socket.getLocalPort();
        }
    }

    private void clearDatabase() {
        notificationRepository.deleteAll();
        eventRepository.deleteAll();
        incidentRepository.deleteAll();
        resultRepository.deleteAll();
        endpointRepository.deleteAll();
    }

    private void awaitResults(long expected) throws InterruptedException {
        long deadline = System.currentTimeMillis() + RESULT_TIMEOUT_MS;
        while (System.currentTimeMillis() < deadline) {
            if (resultRepository.count() >= expected) {
                return;
            }
            Thread.sleep(25);
        }
        fail("Timed out waiting for " + expected + " monitoring result(s); found "
                + resultRepository.count() + " with " + server.getRequestCount() + " HTTP request(s)");
    }

    private void awaitRequestCount(int expected) throws InterruptedException {
        long deadline = System.currentTimeMillis() + RESULT_TIMEOUT_MS;
        while (System.currentTimeMillis() < deadline) {
            if (server.getRequestCount() >= expected) {
                return;
            }
            Thread.sleep(10);
        }
        fail("Timed out waiting for " + expected + " HTTP request(s); found " + server.getRequestCount());
    }

    private void awaitIdle() throws InterruptedException {
        long deadline = System.currentTimeMillis() + 10_000;
        while (System.currentTimeMillis() < deadline) {
            if (executor.getActiveCount() == 0 && executor.getThreadPoolExecutor().getQueue().isEmpty()) {
                Thread.sleep(50);
                if (executor.getActiveCount() == 0 && executor.getThreadPoolExecutor().getQueue().isEmpty()) {
                    return;
                }
            }
            Thread.sleep(25);
        }
        fail("Monitoring executor did not become idle");
    }
}
