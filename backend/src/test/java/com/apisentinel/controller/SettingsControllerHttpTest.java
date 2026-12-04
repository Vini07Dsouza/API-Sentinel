package com.apisentinel.controller;

import com.apisentinel.dto.ApiErrorResponse;
import com.apisentinel.dto.SettingsDto;
import com.apisentinel.repository.AppSettingsRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.test.context.ActiveProfiles;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Exercises the real settings REST controller over HTTP with embedded Tomcat and MySQL.
 * The settings table starts empty in every test, which is the risky first-save path.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("mysql-test")
@DisplayName("Settings HTTP API against MySQL")
class SettingsControllerHttpTest {

    private static final String BASE = "/api/settings";

    @LocalServerPort
    private int port;

    @Autowired
    private TestRestTemplate rest;

    @Autowired
    private AppSettingsRepository repository;

    @BeforeEach
    void emptySettingsTable() {
        repository.deleteAll();
    }

    @Test
    @DisplayName("GET on an empty table returns defaults without creating a row")
    void getDefaultsWithoutCreatingRow() {
        ResponseEntity<SettingsDto> response = rest.getForEntity(BASE, SettingsDto.class);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().account().name()).isEqualTo("API Sentinel Operator");
        assertThat(response.getBody().account().email()).isEqualTo("operator@api-sentinel.local");
        assertThat(response.getBody().account().timezone()).isEqualTo("UTC");
        assertThat(response.getBody().thresholds().latencyWarningMs()).isEqualTo(800);
        assertThat(response.getBody().thresholds().latencyCriticalMs()).isEqualTo(2500);
        assertThat(response.getBody().monitoring().defaultIntervalSeconds()).isEqualTo(60);
        assertThat(repository.count()).isZero();
    }

    @Test
    @DisplayName("first PUT creates exactly one row and GET returns the persisted values")
    void firstPutCreatesRowAndPersists() {
        SettingsDto request = request("Phase 10 Operator", "phase10@api-sentinel.test", 850, 2500);

        ResponseEntity<SettingsDto> saved = rest.exchange(
                BASE, HttpMethod.PUT, new HttpEntity<>(request), SettingsDto.class);

        assertThat(saved.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(saved.getBody()).isNotNull();
        assertThat(saved.getBody().account().name()).isEqualTo("Phase 10 Operator");
        assertThat(saved.getBody().account().email()).isEqualTo("phase10@api-sentinel.test");
        assertThat(saved.getBody().thresholds().uptimeTarget()).isEqualTo(99.9);
        assertThat(repository.count()).isEqualTo(1);

        ResponseEntity<SettingsDto> fetched = rest.getForEntity(BASE, SettingsDto.class);
        assertThat(fetched.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(fetched.getBody()).isNotNull();
        assertThat(fetched.getBody().account().company()).isEqualTo("QA");
        assertThat(fetched.getBody().thresholds().latencyWarningMs()).isEqualTo(850);
        assertThat(fetched.getBody().thresholds().consecutiveFailures()).isEqualTo(2);
    }

    @Test
    @DisplayName("PUT is idempotent and never creates a second settings row")
    void putIsIdempotent() {
        SettingsDto request = request("Phase 10 Operator", "phase10@api-sentinel.test", 850, 2500);

        assertThat(rest.exchange(BASE, HttpMethod.PUT, new HttpEntity<>(request), SettingsDto.class)
                .getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(rest.exchange(BASE, HttpMethod.PUT, new HttpEntity<>(request), SettingsDto.class)
                .getStatusCode()).isEqualTo(HttpStatus.OK);

        assertThat(repository.count()).isEqualTo(1);
    }

    @Test
    @DisplayName("bean validation returns 400 with field errors and persists nothing")
    void beanValidationErrors() {
        assertValidationFailure(request(" ", "phase10@api-sentinel.test", 850, 2500), "name");
        assertValidationFailure(request("Phase 10", "not-an-email", 850, 2500), "email");
        assertValidationFailure(request("Phase 10", "phase10@api-sentinel.test", 10, 2500), "latencyWarningMs");
        assertValidationFailure(request("Phase 10", "phase10@api-sentinel.test", 850, 70000), "latencyCriticalMs");
    }

    @Test
    @DisplayName("missing or malformed request bodies return 400")
    void malformedAndMissingBody() {
        ResponseEntity<ApiErrorResponse> missing = rest.exchange(
                BASE, HttpMethod.PUT, new HttpEntity<>(null), ApiErrorResponse.class);
        assertThat(missing.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(missing.getBody()).isNotNull();
        assertThat(missing.getBody().message()).isEqualTo("Request body is missing or malformed");
        assertThat(missing.getBody().path()).isEqualTo(BASE);
        assertThat(repository.count()).isZero();

        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        ResponseEntity<ApiErrorResponse> malformed = rest.exchange(
                BASE, HttpMethod.PUT, new HttpEntity<>("{", headers), ApiErrorResponse.class);
        assertThat(malformed.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(malformed.getBody()).isNotNull();
        assertThat(malformed.getBody().message()).isEqualTo("Request body is missing or malformed");
        assertThat(repository.count()).isZero();
    }

    @Test
    @DisplayName("missing nested objects return 400 validation errors")
    void missingNestedObjects() {
        SettingsDto request = new SettingsDto(null, notifications(false, false, "", false, ""),
                thresholds(850, 2500), monitoring());

        ResponseEntity<ApiErrorResponse> response = rest.exchange(
                BASE, HttpMethod.PUT, new HttpEntity<>(request), ApiErrorResponse.class);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().message()).isEqualTo("Validation failed");
        assertThat(response.getBody().errors()).isNotEmpty();
        assertThat(repository.count()).isZero();
    }

    @Test
    @DisplayName("cross-field settings validation returns 400 with a useful message")
    void serviceValidationErrors() {
        assertServiceFailure(
                request("Phase 10", "phase10@api-sentinel.test", 2500, 2500),
                "Critical latency threshold must be higher than the warning threshold");
        assertServiceFailure(
                new SettingsDto(account(), notifications(true, true, "http://example.com/hook", false, ""),
                        thresholds(850, 2500), monitoring()),
                "Slack webhook must start with https://hooks.slack.com/");
        assertServiceFailure(
                new SettingsDto(account(), notifications(false, false, "", true, "not-a-phone"),
                        thresholds(850, 2500), monitoring()),
                "A valid phone number is required when SMS notifications are enabled");
        assertThat(repository.count()).isZero();
    }

    private void assertValidationFailure(SettingsDto request, String expectedField) {
        ResponseEntity<ApiErrorResponse> response = rest.exchange(
                BASE, HttpMethod.PUT, new HttpEntity<>(request), ApiErrorResponse.class);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().message()).isEqualTo("Validation failed");
        assertThat(response.getBody().errors())
                .extracting(ApiErrorResponse.FieldErrorResponse::field)
                .anySatisfy(field -> assertThat(field).contains(expectedField));
        assertThat(repository.count()).isZero();
    }

    private void assertServiceFailure(SettingsDto request, String message) {
        ResponseEntity<ApiErrorResponse> response = rest.exchange(
                BASE, HttpMethod.PUT, new HttpEntity<>(request), ApiErrorResponse.class);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().message()).isEqualTo(message);
        assertThat(response.getBody().path()).isEqualTo(BASE);
    }

    private SettingsDto request(String name, String email, int warningMs, int criticalMs) {
        return new SettingsDto(
                new SettingsDto.Account(name, email, "QA", "UTC"),
                notifications(true, false, "", false, ""),
                thresholds(warningMs, criticalMs),
                monitoring()
        );
    }

    private SettingsDto.Account account() {
        return new SettingsDto.Account("Phase 10 Operator", "phase10@api-sentinel.test", "QA", "UTC");
    }

    private SettingsDto.Notifications notifications(
            boolean email, boolean slack, String slackWebhook, boolean sms, String phone) {
        return new SettingsDto.Notifications(email, slack, slackWebhook, sms, phone, true, true, true, false);
    }

    private SettingsDto.Thresholds thresholds(int warningMs, int criticalMs) {
        return new SettingsDto.Thresholds(warningMs, criticalMs, 2, 99.9);
    }

    private SettingsDto.Monitoring monitoring() {
        return new SettingsDto.Monitoring(60, 10000, true, "eu-west");
    }
}
