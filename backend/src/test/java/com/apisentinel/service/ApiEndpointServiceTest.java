package com.apisentinel.service;

import com.apisentinel.dto.ApiEndpointRequest;
import com.apisentinel.dto.ApiEndpointResponse;
import com.apisentinel.entity.ApiEndpoint;
import com.apisentinel.entity.Incident;
import com.apisentinel.entity.MonitoringResult;
import com.apisentinel.enums.AuthType;
import com.apisentinel.enums.FailureKind;
import com.apisentinel.enums.HttpMethod;
import com.apisentinel.enums.IncidentEventType;
import com.apisentinel.enums.IncidentSeverity;
import com.apisentinel.enums.IncidentStatus;
import com.apisentinel.enums.ResolutionType;
import com.apisentinel.exception.BadRequestException;
import com.apisentinel.exception.ConflictException;
import com.apisentinel.exception.ResourceNotFoundException;
import com.apisentinel.exception.SsrfBlockedException;
import com.apisentinel.repository.ApiEndpointRepository;
import com.apisentinel.repository.IncidentEventRepository;
import com.apisentinel.repository.IncidentRepository;
import com.apisentinel.repository.MonitoringResultRepository;
import com.apisentinel.repository.NotificationRepository;
import com.apisentinel.security.SecretCipher;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Service-level verification against real MySQL. Tests commit their work (no surrounding
 * transaction) so the service's own transaction boundaries are exercised, then the tables are
 * cleared before each test.
 */
@SpringBootTest
@ActiveProfiles("mysql-test")
@DisplayName("Monitor lifecycle on MySQL")
class ApiEndpointServiceTest {

    private static final String URL = "http://127.0.0.1:65535/health";

    @Autowired
    private ApiEndpointService service;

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
    private SecretCipher secretCipher;

    @BeforeEach
    void clearDatabase() {
        notificationRepository.deleteAll();
        eventRepository.deleteAll();
        incidentRepository.deleteAll();
        resultRepository.deleteAll();
        endpointRepository.deleteAll();
    }

    @Test
    @DisplayName("creates, lists, views, edits, pauses, resumes, and archives a monitor")
    void fullMonitorLifecycle() {
        ApiEndpointResponse created = service.create(request("lifecycle", URL, HttpMethod.GET, 60, 5000, 200));
        assertThat(created.id()).isNotNull();
        assertThat(created.name()).isEqualTo("lifecycle");
        assertThat(created.intervalSeconds()).isEqualTo(60);
        assertThat(created.timeoutMs()).isEqualTo(5000);
        assertThat(created.enabled()).isTrue();
        assertThat(created.paused()).isFalse();
        assertThat(created.status().name()).isEqualTo("PENDING");
        assertThat(created.createdAt()).isNotNull();
        assertThat(created.updatedAt()).isNotNull();

        assertThat(service.list()).extracting(ApiEndpointResponse::id).containsExactly(created.id());
        assertThat(service.get(created.id()).url()).isEqualTo(URL);
        assertThat(endpointRepository.findById(created.id())).isPresent();

        ApiEndpointResponse updated = service.update(created.id(),
                request("lifecycle edited", URL, HttpMethod.POST, 300, 12000, 201));
        assertThat(updated.name()).isEqualTo("lifecycle edited");
        assertThat(updated.method()).isEqualTo(HttpMethod.POST);
        assertThat(updated.intervalSeconds()).isEqualTo(300);
        assertThat(updated.timeoutMs()).isEqualTo(12000);
        assertThat(updated.expectedStatusCode()).isEqualTo(201);

        ApiEndpointResponse paused = service.setEnabled(created.id(), false);
        assertThat(paused.enabled()).isFalse();
        assertThat(paused.paused()).isTrue();
        assertThat(paused.status().name()).isEqualTo("PAUSED");

        ApiEndpointResponse resumed = service.toggle(created.id());
        assertThat(resumed.enabled()).isTrue();
        assertThat(resumed.paused()).isFalse();

        service.delete(created.id());
        assertThat(service.list()).isEmpty();
        assertThatThrownBy(() -> service.get(created.id())).isInstanceOf(ResourceNotFoundException.class);
        ApiEndpoint archived = endpointRepository.findById(created.id()).orElseThrow();
        assertThat(archived.getDeletedAt()).isNotNull();
        assertThat(archived.isEnabled()).isFalse();
    }

    @Test
    @DisplayName("persists interval, HTTP method, timeout, headers, and expected status")
    void persistsConfigurationFields() {
        ApiEndpointResponse created = service.create(new ApiEndpointRequest(
                "config",
                "http://127.0.0.1:65535/config",
                HttpMethod.PATCH,
                1800,
                25000,
                204,
                "configuration test",
                Map.of("X-Request-Id", "abc-123", "Accept", "application/json"),
                AuthType.NONE,
                null, null, null, null, null
        ));

        ApiEndpoint stored = endpointRepository.findById(created.id()).orElseThrow();
        assertThat(stored.getMethod()).isEqualTo(HttpMethod.PATCH);
        assertThat(stored.getIntervalSeconds()).isEqualTo(1800);
        assertThat(stored.getTimeoutMs()).isEqualTo(25000);
        assertThat(stored.getExpectedStatusCode()).isEqualTo(204);
        assertThat(stored.getDescription()).isEqualTo("configuration test");
        assertThat(stored.getHeadersJson()).contains("X-Request-Id").contains("abc-123");
    }

    @Test
    @DisplayName("encrypts basic credentials and keeps the stored secret when the password is blank")
    void basicSecretIsEncryptedAndPreserved() {
        ApiEndpointResponse created = service.create(new ApiEndpointRequest(
                "basic-auth",
                "http://127.0.0.1:65535/basic-auth",
                HttpMethod.GET, 60, 5000, 200, null, null,
                AuthType.BASIC, null, "sentinel-user", "super-secret", null, null
        ));

        ApiEndpoint stored = endpointRepository.findById(created.id()).orElseThrow();
        assertThat(stored.getAuthUsername()).isEqualTo("sentinel-user");
        assertThat(stored.getAuthSecret()).startsWith("enc:v1:");
        assertThat(stored.getAuthSecret()).doesNotContain("super-secret");
        assertThat(secretCipher.decrypt(stored.getAuthSecret())).isEqualTo("super-secret");

        ApiEndpointResponse updated = service.update(created.id(), new ApiEndpointRequest(
                "basic-auth",
                "http://127.0.0.1:65535/basic-auth",
                HttpMethod.GET, 60, 5000, 200, null, null,
                AuthType.BASIC, null, "renamed-user", "", null, null
        ));

        ApiEndpoint reloaded = endpointRepository.findById(updated.id()).orElseThrow();
        assertThat(reloaded.getAuthUsername()).isEqualTo("renamed-user");
        assertThat(secretCipher.decrypt(reloaded.getAuthSecret())).isEqualTo("super-secret");
    }

    @Test
    @DisplayName("never reuses a secret when the auth type changes")
    void authTypeSwitchDoesNotReusePreviousSecret() {
        ApiEndpointResponse created = service.create(new ApiEndpointRequest(
                "auth-switch",
                "http://127.0.0.1:65535/auth-switch",
                HttpMethod.GET, 60, 5000, 200, null, null,
                AuthType.BASIC, null, "sentinel-user", "basic-password", null, null
        ));

        assertThatThrownBy(() -> service.update(created.id(), new ApiEndpointRequest(
                "auth-switch",
                "http://127.0.0.1:65535/auth-switch",
                HttpMethod.GET, 60, 5000, 200, null, null,
                AuthType.BEARER, "", "sentinel-user", "", null, null
        ))).isInstanceOf(BadRequestException.class)
                .hasMessageContaining("bearer token");

        ApiEndpoint afterFailedSwitch = endpointRepository.findById(created.id()).orElseThrow();
        assertThat(afterFailedSwitch.getAuthType()).isEqualTo(AuthType.BASIC);
        assertThat(secretCipher.decrypt(afterFailedSwitch.getAuthSecret())).isEqualTo("basic-password");

        service.update(created.id(), new ApiEndpointRequest(
                "auth-switch",
                "http://127.0.0.1:65535/auth-switch",
                HttpMethod.GET, 60, 5000, 200, null, null,
                AuthType.BEARER, "bearer-token", null, null, null, null
        ));
        ApiEndpoint bearer = endpointRepository.findById(created.id()).orElseThrow();
        assertThat(bearer.getAuthType()).isEqualTo(AuthType.BEARER);
        assertThat(bearer.getAuthUsername()).isNull();
        assertThat(secretCipher.decrypt(bearer.getAuthSecret())).isEqualTo("bearer-token");

        assertThatThrownBy(() -> service.update(created.id(), new ApiEndpointRequest(
                "auth-switch",
                "http://127.0.0.1:65535/auth-switch",
                HttpMethod.GET, 60, 5000, 200, null, null,
                AuthType.API_KEY, null, null, null, "X-API-Key", ""
        ))).isInstanceOf(BadRequestException.class)
                .hasMessageContaining("API key value");

        ApiEndpoint afterFailedKeySwitch = endpointRepository.findById(created.id()).orElseThrow();
        assertThat(afterFailedKeySwitch.getAuthType()).isEqualTo(AuthType.BEARER);
        assertThat(secretCipher.decrypt(afterFailedKeySwitch.getAuthSecret())).isEqualTo("bearer-token");
    }

    @Test
    @DisplayName("rejects duplicate URL and method but allows another method or an archived monitor")
    void duplicateGuard() {
        ApiEndpointResponse getMonitor = service.create(
                request("duplicate-get", URL, HttpMethod.GET, 60, 5000, 200));

        assertThatThrownBy(() -> service.create(
                request("duplicate-get-again", URL, HttpMethod.GET, 60, 5000, 200)))
                .isInstanceOf(ConflictException.class)
                .hasMessageContaining("already exists");

        ApiEndpointResponse postMonitor = service.create(
                request("same-url-post", URL, HttpMethod.POST, 60, 5000, 200));
        assertThat(postMonitor.id()).isNotNull();

        assertThatThrownBy(() -> service.update(postMonitor.id(),
                request("post-to-get", URL, HttpMethod.GET, 60, 5000, 200)))
                .isInstanceOf(ConflictException.class);

        assertThatThrownBy(() -> service.update(getMonitor.id(),
                request("get-to-post", URL, HttpMethod.POST, 60, 5000, 200)))
                .isInstanceOf(ConflictException.class);

        service.delete(getMonitor.id());
        ApiEndpointResponse recreated = service.create(
                request("recreated-after-archive", URL, HttpMethod.GET, 60, 5000, 200));
        assertThat(recreated.id()).isNotNull();
    }

    @ParameterizedTest(name = "rejects {0}")
    @ValueSource(strings = {
            "http://localhost/health",
            "https://metadata.google.internal/computeMetadata/v1/",
            "http://169.254.169.254/latest/meta-data/",
            "file:///C:/Windows/win.ini",
            "ftp://127.0.0.1/file",
            "http://user:password@127.0.0.1/health",
            "not-a-url"
    })
    @DisplayName("blocks SSRF and unsupported URL schemes")
    void blocksUnsafeUrls(String unsafeUrl) {
        assertThatThrownBy(() -> service.create(
                request("unsafe", unsafeUrl, HttpMethod.GET, 60, 5000, 200)))
                .isInstanceOf(SsrfBlockedException.class);
        assertThat(endpointRepository.count()).isZero();
    }

    @Test
    @DisplayName("rejects an unresolved host instead of storing it")
    void rejectsUnresolvableHost() {
        String url = "http://does-not-exist.invalid/health";
        assertThatThrownBy(() -> service.create(request("unresolved", url, HttpMethod.GET, 60, 5000, 200)))
                .isInstanceOf(SsrfBlockedException.class)
                .hasMessageContaining("could not be resolved");
        assertThat(endpointRepository.count()).isZero();
    }

    @Test
    @DisplayName("archiving keeps monitoring history readable and resolves open incidents")
    void archivePreservesMonitoringHistory() {
        ApiEndpointResponse created = service.create(
                request("archive-history", "http://127.0.0.1:65535/archive-history", HttpMethod.GET, 60, 5000, 200));

        LocalDateTime base = LocalDateTime.now().withNano(0).minusMinutes(5);
        ApiEndpoint endpoint = endpointRepository.findById(created.id()).orElseThrow();
        MonitoringResult ok = result(endpoint, base, true, 200);
        MonitoringResult failed = result(endpoint, base.plusMinutes(1), false, 503);
        resultRepository.saveAllAndFlush(List.of(ok, failed));

        Incident incident = new Incident();
        incident.setEndpoint(endpoint);
        incident.setTitle("open incident");
        incident.setSeverity(IncidentSeverity.MAJOR);
        incident.setStatus(IncidentStatus.OPEN);
        incident.setStartedAt(base.plusMinutes(1));
        incident.addEvent(IncidentEventType.OPENED, "opened");
        incidentRepository.saveAndFlush(incident);

        assertThat(monitoringService.history(created.id(), Period.H24, 0, 50).content()).hasSize(2);

        service.delete(created.id());

        assertThat(service.list()).isEmpty();
        assertThatThrownBy(() -> service.get(created.id())).isInstanceOf(ResourceNotFoundException.class);
        assertThat(resultRepository.count()).isEqualTo(2);
        assertThat(monitoringService.history(created.id(), Period.H24, 0, 50).content()).hasSize(2);
        assertThat(monitoringService.latest(created.id())).isNotNull();

        Incident resolved = incidentRepository.findById(incident.getId()).orElseThrow();
        assertThat(resolved.getStatus()).isEqualTo(IncidentStatus.RESOLVED);
        assertThat(resolved.getResolutionType()).isEqualTo(ResolutionType.MANUAL);
        assertThat(resolved.getResolvedAt()).isNotNull();
        assertThat(eventRepository.findByIncidentIdOrderByCreatedAtAscIdAsc(incident.getId()))
                .extracting(event -> event.getType())
                .containsExactly(IncidentEventType.OPENED, IncidentEventType.RESOLVED);
    }

    private ApiEndpointRequest request(
            String name,
            String url,
            HttpMethod method,
            int intervalSeconds,
            int timeoutMs,
            int expectedStatus
    ) {
        return new ApiEndpointRequest(
                name, url, method, intervalSeconds, timeoutMs, expectedStatus,
                "integration test monitor",
                Map.of("X-Test", "true"),
                AuthType.NONE,
                null, null, null, null, null
        );
    }

    private MonitoringResult result(
            ApiEndpoint endpoint,
            LocalDateTime checkedAt,
            boolean success,
            int statusCode
    ) {
        MonitoringResult result = new MonitoringResult();
        result.setEndpoint(endpoint);
        result.setCheckedAt(checkedAt);
        result.setSuccess(success);
        result.setStatusCode(statusCode);
        result.setFailureKind(success ? FailureKind.NONE : FailureKind.HTTP_STATUS);
        result.setResponseTimeMs(90L);
        result.setAttemptCount(1);
        return result;
    }
}
