package com.apisentinel.service;

import com.apisentinel.dto.ApiEndpointRequest;
import com.apisentinel.dto.ApiEndpointResponse;
import com.apisentinel.entity.ApiEndpoint;
import com.apisentinel.entity.MonitoringResult;
import com.apisentinel.enums.AuthType;
import com.apisentinel.enums.FailureKind;
import com.apisentinel.enums.HttpMethod;
import com.apisentinel.exception.ConflictException;
import com.apisentinel.repository.ApiEndpointRepository;
import com.apisentinel.repository.MonitoringResultRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;

import java.time.LocalDateTime;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Proves the database-level uniqueness rule on a Flyway-migrated MySQL schema. The application
 * context runs with {@code ddl-auto=validate}, so every test also proves that Hibernate accepts the
 * migrated schema as its own.
 *
 * <p>This class is opt-in because it requires the migrated {@code api_sentinel_test} schema; run it
 * with {@code -Duniqueness.tests=true} after the migration tests.
 */
@EnabledIfSystemProperty(named = "uniqueness.tests", matches = "true")
@SpringBootTest(properties = {
        "app.monitoring.scheduler-enabled=false",
        "app.monitoring.allow-private-networks=true",
        "spring.flyway.enabled=true",
        "spring.flyway.baseline-on-migrate=true",
        "spring.flyway.baseline-version=0",
        "spring.jpa.hibernate.ddl-auto=validate"
})
@ActiveProfiles("mysql-test")
@DisplayName("Database-level monitor uniqueness on MySQL")
class MonitorUniquenessIntegrationTest {

    private static final String URL = "http://127.0.0.1:65535/uniqueness";

    @Autowired
    private ApiEndpointService service;

    @Autowired
    private ApiEndpointRepository endpointRepository;

    @Autowired
    private MonitoringResultRepository resultRepository;

    @Autowired
    private JdbcTemplate jdbc;

    @BeforeEach
    void clearDatabase() {
        jdbc.update("delete from notifications");
        jdbc.update("delete from incident_events");
        jdbc.update("delete from incidents");
        jdbc.update("delete from monitoring_results");
        jdbc.update("delete from api_endpoints");
        jdbc.update("delete from app_settings");
    }

    @Test
    @DisplayName("concurrent creates persist exactly one monitor and the loser gets a conflict")
    void concurrentCreatesPersistExactlyOneMonitor() throws Exception {
        ApiEndpointRequest request = request("race", URL, HttpMethod.GET);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        CountDownLatch start = new CountDownLatch(1);
        Callable<Object> create = () -> {
            start.await(10, TimeUnit.SECONDS);
            try {
                return service.create(request);
            } catch (ConflictException ex) {
                return ex;
            }
        };

        try {
            Future<Object> first = pool.submit(create);
            Future<Object> second = pool.submit(create);
            start.countDown();
            Object firstResult = first.get(30, TimeUnit.SECONDS);
            Object secondResult = second.get(30, TimeUnit.SECONDS);

            long persisted = Stream.of(firstResult, secondResult)
                    .filter(ApiEndpointResponse.class::isInstance)
                    .count();
            assertThat(persisted).isEqualTo(1);

            ConflictException conflict = (ConflictException) Stream.of(firstResult, secondResult)
                    .filter(ConflictException.class::isInstance)
                    .findFirst()
                    .orElseThrow();
            assertThat(conflict.getMessage()).contains("already exists");
        } finally {
            pool.shutdownNow();
        }

        assertThat(endpointRepository.count()).isEqualTo(1);
        assertThat(endpointRepository.existsByUrlAndMethodAndDeletedAtIsNull(URL, HttpMethod.GET))
                .isTrue();
    }

    @Test
    @DisplayName("archived monitors do not block creation and can be recreated repeatedly")
    void archivedMonitorsDoNotBlockRecreation() {
        ApiEndpointResponse first = service.create(request("first", URL, HttpMethod.GET));
        service.delete(first.id());

        ApiEndpointResponse second = service.create(request("second", URL, HttpMethod.GET));
        service.delete(second.id());

        ApiEndpointResponse third = service.create(request("third", URL, HttpMethod.GET));

        assertThat(endpointRepository.count()).isEqualTo(3);
        assertThat(endpointRepository.countByDeletedAtIsNull()).isEqualTo(1);
        assertThat(endpointRepository.findById(third.id()).orElseThrow().getDeletedAt()).isNull();
    }

    @Test
    @DisplayName("updating into another monitor's URL and method is rejected and leaves data intact")
    void updateCollisionIsRejected() {
        String otherUrl = "http://127.0.0.1:65535/uniqueness-other";
        ApiEndpointResponse first = service.create(request("first", URL, HttpMethod.GET));
        ApiEndpointResponse second = service.create(request("second", otherUrl, HttpMethod.GET));

        assertThatThrownBy(() -> service.update(second.id(), request("second", URL, HttpMethod.GET)))
                .isInstanceOf(ConflictException.class)
                .hasMessageContaining("already exists");

        ApiEndpoint reloaded = endpointRepository.findById(second.id()).orElseThrow();
        assertThat(reloaded.getUrl()).isEqualTo(otherUrl);
        assertThat(reloaded.getMethod()).isEqualTo(HttpMethod.GET);

        // Same URL with a different HTTP method is a distinct monitor.
        ApiEndpointResponse updated = service.update(second.id(), request("second", URL, HttpMethod.POST));
        assertThat(updated.url()).isEqualTo(URL);
        assertThat(updated.method()).isEqualTo(HttpMethod.POST);

        // A monitor may always be saved with its own URL and method.
        ApiEndpointResponse unchanged = service.update(first.id(), request("first-renamed", URL, HttpMethod.GET));
        assertThat(unchanged.name()).isEqualTo("first-renamed");
    }

    @Test
    @DisplayName("the database rejects direct duplicate active inserts but allows archived duplicates")
    void databaseConstraintRejectsDirectDuplicates() {
        service.create(request("database", URL, HttpMethod.GET));

        assertThatThrownBy(() -> insertDirectly("direct-duplicate", URL, "GET", false))
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> insertDirectly(
                "direct-case-duplicate", " HTTP://127.0.0.1:65535/UNIQUENESS ", "GET", false))
                .as("the generated hash normalizes case and surrounding whitespace")
                .isInstanceOf(DataIntegrityViolationException.class);

        insertDirectly("direct-archived", URL, "GET", true);
        insertDirectly("direct-post", URL, "POST", false);

        assertThat(endpointRepository.count()).isEqualTo(3);
        assertThat(endpointRepository.countByDeletedAtIsNull()).isEqualTo(2);
    }

    @Test
    @DisplayName("repeated monitoring results are legitimate and all persist")
    void repeatedMonitoringResultsAreAllowed() {
        ApiEndpointResponse created = service.create(request("results", URL, HttpMethod.GET));
        ApiEndpoint endpoint = endpointRepository.findById(created.id()).orElseThrow();
        LocalDateTime checkedAt = LocalDateTime.now();

        for (int i = 0; i < 12; i++) {
            MonitoringResult result = new MonitoringResult();
            result.setEndpoint(endpoint);
            result.setCheckedAt(checkedAt);
            result.setStatusCode(200);
            result.setResponseTimeMs(40L + i);
            result.setSuccess(i % 2 == 0);
            result.setFailureKind(FailureKind.NONE);
            result.setAttemptCount(1);
            resultRepository.saveAndFlush(result);
        }

        assertThat(resultRepository.count()).isEqualTo(12);
        assertThat(resultRepository.findByEndpointIdAndCheckedAtBetweenOrderByCheckedAtAsc(
                endpoint.getId(), checkedAt.minusMinutes(1), checkedAt.plusMinutes(1)))
                .hasSize(12);
    }

    private void insertDirectly(String label, String url, String method, boolean archived) {
        String sql = """
                insert into api_endpoints
                    (id, consecutive_failures, enabled, expected_status_code, monitoring_interval_seconds,
                     timeout_ms, created_at, updated_at, name, url, auth_type, http_method, last_status, deleted_at)
                values (?, 0, 1, 200, 60, 5000, now(6), now(6), ?, ?, 'NONE', ?, 'PENDING',
                        %s)
                """.formatted(archived ? "now(6)" : "null");
        jdbc.update(sql, java.util.UUID.randomUUID().toString(), "monitor-" + label, url, method);
    }

    private ApiEndpointRequest request(String name, String url, HttpMethod method) {
        return new ApiEndpointRequest(
                name, url, method, 60, 5000, 200,
                "uniqueness integration test",
                Map.of(),
                AuthType.NONE,
                null, null, null, null, null
        );
    }
}
