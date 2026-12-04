package com.apisentinel.client;

import com.apisentinel.config.MonitoringProperties;
import com.apisentinel.entity.ApiEndpoint;
import com.apisentinel.enums.AuthType;
import com.apisentinel.enums.HttpMethod;
import com.apisentinel.security.SecretCipher;
import com.apisentinel.security.UrlSafetyValidator;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.resilience4j.circuitbreaker.CircuitBreakerConfig;
import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;
import io.github.resilience4j.retry.RetryConfig;
import io.github.resilience4j.retry.RetryRegistry;
import okhttp3.Credentials;
import okhttp3.OkHttpClient;
import okhttp3.mockwebserver.MockResponse;
import okhttp3.mockwebserver.MockWebServer;
import okhttp3.mockwebserver.RecordedRequest;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.time.Duration;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Verifies that configured HTTP method, headers, and authentication reach a real HTTP server.
 */
@DisplayName("Monitoring HTTP request construction")
class MonitoringHttpClientRequestTest {

    private MockWebServer server;
    private SecretCipher secretCipher;
    private ObjectMapper objectMapper;
    private MonitoringHttpClient client;

    @BeforeEach
    void setUp() throws IOException {
        server = new MockWebServer();
        server.start();

        MonitoringProperties properties = new MonitoringProperties();
        properties.setAllowPrivateNetworks(true);
        properties.setMaxRedirects(5);
        properties.setRetryMaxAttempts(2);
        properties.setRetryDelayMs(10);
        properties.setConnectTimeoutMs(1_000);

        UrlSafetyValidator urlSafetyValidator = new UrlSafetyValidator(properties);
        secretCipher = new SecretCipher("request-test-encryption-key");
        objectMapper = new ObjectMapper();

        RetryRegistry retryRegistry = RetryRegistry.of(RetryConfig.custom()
                .maxAttempts(2)
                .waitDuration(Duration.ofMillis(10))
                .retryExceptions(RetryableCheckException.class)
                .build());
        CircuitBreakerRegistry breakerRegistry = CircuitBreakerRegistry.of(
                CircuitBreakerConfig.custom()
                        .minimumNumberOfCalls(10)
                        .slidingWindowSize(10)
                        .build()
        );

        OkHttpClient httpClient = new OkHttpClient.Builder()
                .connectTimeout(1_000, TimeUnit.MILLISECONDS)
                .readTimeout(5_000, TimeUnit.MILLISECONDS)
                .writeTimeout(5_000, TimeUnit.MILLISECONDS)
                .followRedirects(false)
                .followSslRedirects(false)
                .retryOnConnectionFailure(false)
                .dns(urlSafetyValidator)
                .build();

        client = new MonitoringHttpClient(
                httpClient,
                urlSafetyValidator,
                secretCipher,
                retryRegistry,
                breakerRegistry,
                objectMapper,
                properties
        );
    }

    @AfterEach
    void tearDown() throws IOException {
        server.shutdown();
    }

    @Test
    @DisplayName("sends the configured method, custom headers, and bearer token")
    void sendsMethodHeadersAndBearerToken() throws Exception {
        server.enqueue(new MockResponse().setResponseCode(201).setBody("created"));
        ApiEndpoint endpoint = endpoint(HttpMethod.POST, 201);
        endpoint.setHeadersJson(objectMapper.writeValueAsString(Map.of(
                "X-Custom", "custom-value",
                "Accept", "application/json"
        )));
        endpoint.setAuthType(AuthType.BEARER);
        endpoint.setAuthSecret(secretCipher.encrypt("bearer-token"));

        CheckOutcome outcome = client.check(endpoint, true, true);

        assertThat(outcome.success()).isTrue();
        assertThat(outcome.statusCode()).isEqualTo(201);
        assertThat(outcome.attemptCount()).isEqualTo(1);

        RecordedRequest request = server.takeRequest(3, TimeUnit.SECONDS);
        assertThat(request).isNotNull();
        assertThat(request.getMethod()).isEqualTo("POST");
        assertThat(request.getPath()).isEqualTo("/submit");
        assertThat(request.getHeader("X-Custom")).isEqualTo("custom-value");
        assertThat(request.getHeader("Accept")).isEqualTo("application/json");
        assertThat(request.getHeader("Authorization")).isEqualTo("Bearer bearer-token");
        assertThat(request.getHeader("User-Agent")).startsWith("API-Sentinel/");
    }

    @Test
    @DisplayName("supports every configured HTTP method")
    void supportsEveryHttpMethod() throws Exception {
        for (HttpMethod method : HttpMethod.values()) {
            server.enqueue(new MockResponse().setResponseCode(200));
            ApiEndpoint endpoint = endpoint(method, 200);

            CheckOutcome outcome = client.check(endpoint, true, true);

            assertThat(outcome.success()).as("method %s: %s", method, outcome).isTrue();
            RecordedRequest request = server.takeRequest(3, TimeUnit.SECONDS);
            assertThat(request).isNotNull();
            assertThat(request.getMethod()).isEqualTo(method.name());
        }
        assertThat(server.getRequestCount()).isEqualTo(HttpMethod.values().length);
    }

    @Test
    @DisplayName("sends basic and API-key authentication headers")
    void sendsBasicAndApiKeyAuthentication() throws Exception {
        server.enqueue(new MockResponse().setResponseCode(200));
        ApiEndpoint basic = endpoint(HttpMethod.GET, 200);
        basic.setAuthType(AuthType.BASIC);
        basic.setAuthUsername("sentinel-user");
        basic.setAuthSecret(secretCipher.encrypt("super-secret"));

        assertThat(client.check(basic, true, true).success()).isTrue();
        RecordedRequest basicRequest = server.takeRequest(3, TimeUnit.SECONDS);
        assertThat(basicRequest).isNotNull();
        assertThat(basicRequest.getHeader("Authorization"))
                .isEqualTo(Credentials.basic("sentinel-user", "super-secret"));

        server.enqueue(new MockResponse().setResponseCode(200));
        ApiEndpoint apiKey = endpoint(HttpMethod.GET, 200);
        apiKey.setAuthType(AuthType.API_KEY);
        apiKey.setApiKeyHeader("X-API-Key");
        apiKey.setApiKeyValue(secretCipher.encrypt("key-value"));

        assertThat(client.check(apiKey, true, true).success()).isTrue();
        RecordedRequest keyRequest = server.takeRequest(3, TimeUnit.SECONDS);
        assertThat(keyRequest).isNotNull();
        assertThat(keyRequest.getHeader("X-API-Key")).isEqualTo("key-value");
        assertThat(keyRequest.getHeader("Authorization")).isNull();
    }

    private ApiEndpoint endpoint(HttpMethod method, int expectedStatus) {
        ApiEndpoint endpoint = new ApiEndpoint();
        endpoint.setId(UUID.randomUUID());
        endpoint.setName("request-construction");
        endpoint.setUrl(server.url("/submit").toString());
        endpoint.setMethod(method);
        endpoint.setIntervalSeconds(60);
        endpoint.setTimeoutMs(5_000);
        endpoint.setExpectedStatusCode(expectedStatus);
        endpoint.setAuthType(AuthType.NONE);
        endpoint.setEnabled(true);
        return endpoint;
    }
}
