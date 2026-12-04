package com.apisentinel.controller;

import com.apisentinel.dto.ApiEndpointRequest;
import com.apisentinel.dto.ApiEndpointResponse;
import com.apisentinel.dto.ApiErrorResponse;
import com.apisentinel.dto.CheckResultResponse;
import com.apisentinel.dto.PageResponse;
import com.apisentinel.enums.AuthType;
import com.apisentinel.enums.HttpMethod;
import com.apisentinel.repository.ApiEndpointRepository;
import com.apisentinel.repository.IncidentEventRepository;
import com.apisentinel.repository.IncidentRepository;
import com.apisentinel.repository.MonitoringResultRepository;
import com.apisentinel.repository.NotificationRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.test.context.ActiveProfiles;

import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Exercises the HTTP surface with a real embedded Tomcat and the real MySQL test database.
 * No service or repository is mocked.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("mysql-test")
@DisplayName("Monitor HTTP API against MySQL")
class ApiEndpointControllerHttpTest {

    private static final String BASE = "/api/monitors";

    @LocalServerPort
    private int port;

    @Autowired
    private TestRestTemplate rest;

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
    @DisplayName("create, list, view, edit, pause, resume, and delete over HTTP")
    void fullHttpLifecycle() {
        ApiEndpointRequest create = request("http-lifecycle", url("http-lifecycle"), HttpMethod.GET, 60, 5000, 200);

        ResponseEntity<ApiEndpointResponse> created = rest.postForEntity(BASE, create, ApiEndpointResponse.class);
        assertThat(created.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        assertThat(created.getBody()).isNotNull();
        UUID id = created.getBody().id();
        assertThat(created.getHeaders().getLocation()).isNotNull();
        assertThat(created.getHeaders().getLocation().getPath()).isEqualTo("/api/endpoints/" + id);
        assertThat(created.getBody().enabled()).isTrue();
        assertThat(created.getBody().paused()).isFalse();

        ResponseEntity<ApiEndpointResponse> fetched = rest.getForEntity(BASE + "/" + id, ApiEndpointResponse.class);
        assertThat(fetched.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(fetched.getBody()).isNotNull();
        assertThat(fetched.getBody().url()).isEqualTo(url("http-lifecycle"));

        ResponseEntity<ApiEndpointResponse[]> list = rest.getForEntity(BASE, ApiEndpointResponse[].class);
        assertThat(list.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(list.getBody()).extracting(ApiEndpointResponse::id).containsExactly(id);

        ApiEndpointRequest edit = request("http-lifecycle-edited", url("http-lifecycle"), HttpMethod.PUT, 600, 20000, 202);
        ResponseEntity<ApiEndpointResponse> updated = rest.exchange(
                BASE + "/" + id, org.springframework.http.HttpMethod.PUT, new HttpEntity<>(edit), ApiEndpointResponse.class);
        assertThat(updated.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(updated.getBody()).isNotNull();
        assertThat(updated.getBody().name()).isEqualTo("http-lifecycle-edited");
        assertThat(updated.getBody().method()).isEqualTo(HttpMethod.PUT);
        assertThat(updated.getBody().intervalSeconds()).isEqualTo(600);
        assertThat(updated.getBody().timeoutMs()).isEqualTo(20000);
        assertThat(updated.getBody().expectedStatusCode()).isEqualTo(202);

        ResponseEntity<ApiEndpointResponse> paused = rest.postForEntity(
                BASE + "/" + id + "/pause", null, ApiEndpointResponse.class);
        assertThat(paused.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(paused.getBody()).isNotNull();
        assertThat(paused.getBody().enabled()).isFalse();
        assertThat(paused.getBody().paused()).isTrue();

        ResponseEntity<ApiEndpointResponse> resumed = rest.postForEntity(
                BASE + "/" + id + "/resume", null, ApiEndpointResponse.class);
        assertThat(resumed.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(resumed.getBody()).isNotNull();
        assertThat(resumed.getBody().enabled()).isTrue();

        ResponseEntity<Void> deleted = rest.exchange(
                BASE + "/" + id, org.springframework.http.HttpMethod.DELETE, null, Void.class);
        assertThat(deleted.getStatusCode()).isEqualTo(HttpStatus.NO_CONTENT);
        assertThat(rest.getForEntity(BASE + "/" + id, ApiErrorResponse.class).getStatusCode())
                .isEqualTo(HttpStatus.NOT_FOUND);
    }

    @Test
    @DisplayName("returns 400 with field errors for invalid monitor payloads")
    void validationErrors() {
        assertValidationFailure(
                request("", url("invalid-name"), HttpMethod.GET, 60, 5000, 200), "name");
        assertValidationFailure(
                request("invalid-interval", url("invalid-interval"), HttpMethod.GET, 10, 5000, 200), "intervalSeconds");
        assertValidationFailure(
                request("invalid-timeout", url("invalid-timeout"), HttpMethod.GET, 60, 999, 200), "timeoutMs");
        assertValidationFailure(
                request("invalid-timeout-max", url("invalid-timeout-max"), HttpMethod.GET, 60, 30001, 200), "timeoutMs");
        assertValidationFailure(
                request("invalid-status", url("invalid-status"), HttpMethod.GET, 60, 5000, 700), "expectedStatusCode");
        assertValidationFailure(
                request("invalid-url", "not-a-url", HttpMethod.GET, 60, 5000, 200), null);
    }

    @Test
    @DisplayName("returns 409 for an active duplicate and allows a different method")
    void duplicateConflictOverHttp() {
        ApiEndpointRequest get = request("duplicate", url("duplicate"), HttpMethod.GET, 60, 5000, 200);
        assertThat(rest.postForEntity(BASE, get, ApiEndpointResponse.class).getStatusCode())
                .isEqualTo(HttpStatus.CREATED);

        ResponseEntity<ApiErrorResponse> conflict = rest.postForEntity(BASE, get, ApiErrorResponse.class);
        assertThat(conflict.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(conflict.getBody()).isNotNull();
        assertThat(conflict.getBody().message()).contains("already exists");

        ResponseEntity<ApiEndpointResponse> post = rest.postForEntity(
                BASE,
                request("duplicate-post", url("duplicate"), HttpMethod.POST, 60, 5000, 200),
                ApiEndpointResponse.class
        );
        assertThat(post.getStatusCode()).isEqualTo(HttpStatus.CREATED);
    }

    @Test
    @DisplayName("returns 400 for SSRF-blocked URLs")
    void ssrfBlockedOverHttp() {
        ResponseEntity<ApiErrorResponse> response = rest.postForEntity(
                BASE,
                request("ssrf", "http://169.254.169.254/latest/meta-data/", HttpMethod.GET, 60, 5000, 200),
                ApiErrorResponse.class
        );
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().message()).contains("metadata");
        assertThat(endpointRepository.count()).isZero();
    }

    @Test
    @DisplayName("archiving keeps the monitor history endpoint available")
    void archiveKeepsHistoryOverHttp() {
        ResponseEntity<ApiEndpointResponse> created = rest.postForEntity(
                BASE,
                request("archive-http", url("archive-http"), HttpMethod.GET, 60, 1000, 200),
                ApiEndpointResponse.class
        );
        assertThat(created.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        UUID id = created.getBody().id();

        ResponseEntity<CheckResultResponse> check = rest.postForEntity(
                BASE + "/" + id + "/check", null, CheckResultResponse.class);
        assertThat(check.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(check.getBody()).isNotNull();
        assertThat(check.getBody().success()).isFalse();

        ResponseEntity<PageResponse> historyBefore = rest.getForEntity(
                BASE + "/" + id + "/checks?period=24h", PageResponse.class);
        assertThat(historyBefore.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(historyBefore.getBody()).isNotNull();
        assertThat(historyBefore.getBody().totalElements()).isGreaterThanOrEqualTo(1);

        assertThat(rest.exchange(BASE + "/" + id, org.springframework.http.HttpMethod.DELETE, null, Void.class).getStatusCode())
                .isEqualTo(HttpStatus.NO_CONTENT);
        assertThat(rest.getForEntity(BASE + "/" + id, ApiErrorResponse.class).getStatusCode())
                .isEqualTo(HttpStatus.NOT_FOUND);

        ResponseEntity<PageResponse> historyAfter = rest.getForEntity(
                BASE + "/" + id + "/checks?period=24h", PageResponse.class);
        assertThat(historyAfter.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(historyAfter.getBody()).isNotNull();
        assertThat(historyAfter.getBody().totalElements()).isEqualTo(historyBefore.getBody().totalElements());
        assertThat(resultRepository.count()).isEqualTo(historyBefore.getBody().totalElements());
    }

    @Test
    @DisplayName("returns 404 for an unknown monitor and 400 for an invalid id")
    void notFoundAndTypeMismatch() {
        ResponseEntity<ApiErrorResponse> missing = rest.getForEntity(
                BASE + "/" + UUID.randomUUID(), ApiErrorResponse.class);
        assertThat(missing.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);

        ResponseEntity<ApiErrorResponse> invalidId = rest.getForEntity(
                BASE + "/not-a-uuid", ApiErrorResponse.class);
        assertThat(invalidId.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
    }

    private void assertValidationFailure(ApiEndpointRequest request, String expectedField) {
        ResponseEntity<ApiErrorResponse> response = rest.postForEntity(BASE, request, ApiErrorResponse.class);
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(response.getBody()).isNotNull();
        if (expectedField == null) {
            return;
        }
        assertThat(response.getBody().message()).isEqualTo("Validation failed");
        assertThat(response.getBody().errors())
                .extracting(ApiErrorResponse.FieldErrorResponse::field)
                .contains(expectedField);
    }

    private String url(String suffix) {
        return "http://127.0.0.1:65535/" + suffix;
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
                "http controller test",
                Map.of("X-Test", "true"),
                AuthType.NONE,
                null, null, null, null, null
        );
    }
}
