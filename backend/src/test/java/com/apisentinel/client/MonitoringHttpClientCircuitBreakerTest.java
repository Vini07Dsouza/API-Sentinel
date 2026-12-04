package com.apisentinel.client;

import com.apisentinel.config.MonitoringProperties;
import com.apisentinel.entity.ApiEndpoint;
import com.apisentinel.enums.AuthType;
import com.apisentinel.enums.FailureKind;
import com.apisentinel.enums.HttpMethod;
import com.apisentinel.security.SecretCipher;
import com.apisentinel.security.UrlSafetyValidator;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerConfig;
import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;
import io.github.resilience4j.retry.RetryConfig;
import io.github.resilience4j.retry.RetryRegistry;
import okhttp3.OkHttpClient;
import okhttp3.mockwebserver.MockResponse;
import okhttp3.mockwebserver.MockWebServer;
import okhttp3.mockwebserver.SocketPolicy;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.time.Duration;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Verifies that one logical check (including all internal retries) records exactly one
 * circuit-breaker outcome, and that failures are classified correctly.
 */
class MonitoringHttpClientCircuitBreakerTest {

    private MockWebServer server;
    private MonitoringProperties properties;
    private UrlSafetyValidator urlSafetyValidator;
    private RetryRegistry retryRegistry;
    private CircuitBreakerRegistry circuitBreakerRegistry;
    private SecretCipher secretCipher;
    private MonitoringHttpClient client;
    private ApiEndpoint endpoint;

    @BeforeEach
    void setUp() throws IOException {
        server = new MockWebServer();
        server.start();

        properties = new MonitoringProperties();
        properties.setAllowPrivateNetworks(true);
        properties.setMaxRedirects(5);
        properties.setRetryMaxAttempts(3);
        properties.setRetryDelayMs(1);
        properties.setConnectTimeoutMs(1_000);
        properties.setCircuitBreakerFailureRateThreshold(50f);
        properties.setCircuitBreakerMinimumCalls(10);
        properties.setCircuitBreakerWaitOpenMs(60_000);
        properties.setCircuitBreakerSlidingWindowSize(10);
        properties.setCircuitBreakerPermittedHalfOpenCalls(1);

        urlSafetyValidator = new UrlSafetyValidator(properties);
        secretCipher = new SecretCipher("test-only-encryption-key");
        retryRegistry = RetryRegistry.of(RetryConfig.custom()
                .maxAttempts(3)
                .waitDuration(Duration.ofMillis(1))
                .retryExceptions(RetryableCheckException.class)
                .build());
        circuitBreakerRegistry = CircuitBreakerRegistry.of(defaultCircuitBreakerConfig());
        client = newClient(secretCipher, circuitBreakerRegistry);
        endpoint = endpoint(server.url("/health").toString());
    }

    @AfterEach
    void tearDown() throws IOException {
        server.shutdown();
    }

    @Test
    void closedCircuitBreakerRecordsOneSuccessPerLogicalCheck() {
        server.enqueue(new MockResponse().setResponseCode(200).setBody("ok"));
        CircuitBreaker breaker = breaker();
        AtomicInteger successes = new AtomicInteger();
        AtomicInteger errors = new AtomicInteger();
        subscribe(breaker, successes, errors, new AtomicInteger());

        CheckOutcome outcome = client.check(endpoint, false, true);

        assertTrue(outcome.success());
        assertEquals(200, outcome.statusCode());
        assertEquals(1, outcome.attemptCount());
        assertEquals(1, successes.get());
        assertEquals(0, errors.get());
        assertEquals(CircuitBreaker.State.CLOSED, breaker.getState());
        assertEquals(1, server.getRequestCount());
    }

    @Test
    void openCircuitBreakerRejectsWithoutHttpRequestAndRecordsOneFailure() {
        useCircuitBreakerConfig(openProneConfig());
        server.enqueue(new MockResponse().setResponseCode(500));
        server.enqueue(new MockResponse().setResponseCode(500));
        server.enqueue(new MockResponse().setResponseCode(500));

        CircuitBreaker breaker = breaker();
        AtomicInteger successes = new AtomicInteger();
        AtomicInteger errors = new AtomicInteger();
        AtomicInteger rejected = new AtomicInteger();
        subscribe(breaker, successes, errors, rejected);

        CheckOutcome first = client.check(endpoint, false, true);

        assertFalse(first.success());
        assertEquals(FailureKind.HTTP_STATUS, first.failureKind());
        assertEquals(500, first.statusCode());
        assertEquals(3, first.attemptCount());
        assertEquals(3, server.getRequestCount());
        // Three HTTP attempts are one logical check, so exactly one breaker failure is recorded.
        assertEquals(1, errors.get());
        assertEquals(0, successes.get());
        assertEquals(CircuitBreaker.State.OPEN, breaker.getState());

        CheckOutcome second = client.check(endpoint, false, true);

        assertFalse(second.success());
        assertEquals(FailureKind.CIRCUIT_OPEN, second.failureKind());
        assertEquals(0, second.attemptCount());
        assertEquals(3, server.getRequestCount());
        assertEquals(1, errors.get());
        assertEquals(0, successes.get());
        assertEquals(1, rejected.get());
    }

    @Test
    void halfOpenCircuitBreakerRecordsOneSuccessAndCloses() {
        useCircuitBreakerConfig(openProneConfig());
        server.enqueue(new MockResponse().setResponseCode(500));
        server.enqueue(new MockResponse().setResponseCode(500));
        server.enqueue(new MockResponse().setResponseCode(500));
        client.check(endpoint, false, true);

        CircuitBreaker breaker = breaker();
        assertEquals(CircuitBreaker.State.OPEN, breaker.getState());
        breaker.transitionToHalfOpenState();
        assertEquals(CircuitBreaker.State.HALF_OPEN, breaker.getState());

        AtomicInteger successes = new AtomicInteger();
        AtomicInteger errors = new AtomicInteger();
        AtomicInteger rejected = new AtomicInteger();
        subscribe(breaker, successes, errors, rejected);

        server.enqueue(new MockResponse().setResponseCode(200));
        CheckOutcome outcome = client.check(endpoint, false, true);

        assertTrue(outcome.success());
        assertEquals(1, outcome.attemptCount());
        assertEquals(4, server.getRequestCount());
        assertEquals(1, successes.get());
        assertEquals(0, errors.get());
        assertEquals(0, rejected.get());
        assertEquals(CircuitBreaker.State.CLOSED, breaker.getState());
    }

    @Test
    void nonRetryableHttpFailureIsNotRetriedButCountsAsBreakerFailure() {
        useCircuitBreakerConfig(openProneConfig());
        server.enqueue(new MockResponse().setResponseCode(404));

        CircuitBreaker breaker = breaker();
        AtomicInteger errors = new AtomicInteger();
        subscribe(breaker, new AtomicInteger(), errors, new AtomicInteger());

        CheckOutcome outcome = client.check(endpoint, false, true);

        assertFalse(outcome.success());
        assertEquals(FailureKind.HTTP_STATUS, outcome.failureKind());
        assertEquals(404, outcome.statusCode());
        assertEquals(1, outcome.attemptCount());
        assertEquals(1, server.getRequestCount());
        assertEquals(1, errors.get());
        assertEquals(CircuitBreaker.State.OPEN, breaker.getState());

        CheckOutcome rejected = client.check(endpoint, false, true);
        assertFalse(rejected.success());
        assertEquals(FailureKind.CIRCUIT_OPEN, rejected.failureKind());
        assertEquals(0, rejected.attemptCount());
        assertEquals(1, server.getRequestCount());
    }

    @Test
    void halfOpenAllowsConfiguredNumberOfProbesBeforeClosing() {
        useCircuitBreakerConfig(halfOpenTwoProbesConfig());
        for (int check = 0; check < 2; check++) {
            server.enqueue(new MockResponse().setResponseCode(500));
            server.enqueue(new MockResponse().setResponseCode(500));
            server.enqueue(new MockResponse().setResponseCode(500));
            client.check(endpoint, false, true);
        }

        CircuitBreaker breaker = breaker();
        assertEquals(CircuitBreaker.State.OPEN, breaker.getState());
        breaker.transitionToHalfOpenState();
        assertEquals(CircuitBreaker.State.HALF_OPEN, breaker.getState());

        server.enqueue(new MockResponse().setResponseCode(200));
        CheckOutcome firstProbe = client.check(endpoint, false, true);
        assertTrue(firstProbe.success());
        assertEquals(CircuitBreaker.State.HALF_OPEN, breaker.getState());
        assertEquals(7, server.getRequestCount());

        server.enqueue(new MockResponse().setResponseCode(200));
        CheckOutcome secondProbe = client.check(endpoint, false, true);
        assertTrue(secondProbe.success());
        assertEquals(CircuitBreaker.State.CLOSED, breaker.getState());
        assertEquals(8, server.getRequestCount());
    }

    @Test
    void failedHalfOpenProbeReopensCircuit() {
        useCircuitBreakerConfig(openProneConfig());
        server.enqueue(new MockResponse().setResponseCode(500));
        server.enqueue(new MockResponse().setResponseCode(500));
        server.enqueue(new MockResponse().setResponseCode(500));
        client.check(endpoint, false, true);

        CircuitBreaker breaker = breaker();
        breaker.transitionToHalfOpenState();
        assertEquals(CircuitBreaker.State.HALF_OPEN, breaker.getState());

        server.enqueue(new MockResponse().setResponseCode(500));
        server.enqueue(new MockResponse().setResponseCode(500));
        server.enqueue(new MockResponse().setResponseCode(500));
        CheckOutcome probe = client.check(endpoint, false, true);

        assertFalse(probe.success());
        assertEquals(FailureKind.HTTP_STATUS, probe.failureKind());
        assertEquals(3, probe.attemptCount());
        assertEquals(CircuitBreaker.State.OPEN, breaker.getState());
        assertEquals(6, server.getRequestCount());
    }

    @Test
    void openCircuitAutomaticallyTransitionsToHalfOpenAfterWaitDuration() throws InterruptedException {
        useCircuitBreakerConfig(shortAutomaticConfig());
        server.enqueue(new MockResponse().setResponseCode(500));
        server.enqueue(new MockResponse().setResponseCode(500));
        server.enqueue(new MockResponse().setResponseCode(500));
        client.check(endpoint, false, true);

        CircuitBreaker breaker = breaker();
        assertEquals(CircuitBreaker.State.OPEN, breaker.getState());

        long deadline = System.currentTimeMillis() + 3_000;
        while (breaker.getState() != CircuitBreaker.State.HALF_OPEN && System.currentTimeMillis() < deadline) {
            Thread.sleep(20);
        }
        assertEquals(CircuitBreaker.State.HALF_OPEN, breaker.getState());
        assertEquals(3, server.getRequestCount());

        server.enqueue(new MockResponse().setResponseCode(200));
        CheckOutcome probe = client.check(endpoint, false, true);
        assertTrue(probe.success());
        assertEquals(CircuitBreaker.State.CLOSED, breaker.getState());
        assertEquals(4, server.getRequestCount());
    }

    @Test
    void classifiesNonRetryableHttpFailureWithoutRetry() {
        server.enqueue(new MockResponse().setResponseCode(404));

        CheckOutcome outcome = client.check(endpoint, false, true);

        assertFalse(outcome.success());
        assertEquals(FailureKind.HTTP_STATUS, outcome.failureKind());
        assertEquals(404, outcome.statusCode());
        assertEquals(1, outcome.attemptCount());
        assertEquals(1, server.getRequestCount());
    }

    @Test
    void classifiesTimeout() {
        endpoint.setTimeoutMs(300);
        server.enqueue(new MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE));
        server.enqueue(new MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE));
        server.enqueue(new MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE));

        CheckOutcome outcome = client.check(endpoint, false, true);

        assertFalse(outcome.success());
        assertEquals(FailureKind.TIMEOUT, outcome.failureKind());
        assertEquals(3, outcome.attemptCount());
    }

    @Test
    void classifiesConnectionFailure() throws IOException {
        int closedPort;
        try (ServerSocket socket = new ServerSocket(0)) {
            closedPort = socket.getLocalPort();
        }
        endpoint.setUrl("http://127.0.0.1:" + closedPort + "/health");

        CheckOutcome outcome = client.check(endpoint, false, true);

        assertFalse(outcome.success());
        assertEquals(FailureKind.CONNECT, outcome.failureKind());
        assertEquals(3, outcome.attemptCount());
    }

    @Test
    void classifiesDnsResolutionFailure() {
        endpoint.setUrl("http://does-not-exist.invalid/health");

        CheckOutcome outcome = client.check(endpoint, false, true);

        assertFalse(outcome.success());
        assertEquals(FailureKind.DNS, outcome.failureKind());
        assertEquals(3, outcome.attemptCount());
        assertEquals(0, server.getRequestCount());
    }

    @Test
    void classifiesTlsHandshakeFailure() throws Exception {
        try (ServerSocket tlsTrap = new ServerSocket(0, 10, InetAddress.getByName("127.0.0.1"))) {
            Thread acceptor = new Thread(() -> {
                for (int i = 0; i < 3; i++) {
                    try (Socket socket = tlsTrap.accept()) {
                        socket.getInputStream().read(new byte[1]);
                    } catch (IOException ignored) {
                        // The client aborts the handshake; the trap only needs to accept it.
                    }
                }
            }, "tls-handshake-trap");
            acceptor.setDaemon(true);
            acceptor.start();

            endpoint.setUrl("https://127.0.0.1:" + tlsTrap.getLocalPort() + "/health");

            CheckOutcome outcome = client.check(endpoint, false, true);
            acceptor.join(5_000);

            assertFalse(outcome.success());
            assertEquals(FailureKind.TLS, outcome.failureKind());
            assertEquals(3, outcome.attemptCount());
            assertEquals(0, server.getRequestCount());
        }
    }

    @Test
    void classifiesUnexpectedException() {
        SecretCipher failingCipher = new SecretCipher("test-only-encryption-key") {
            @Override
            public String decrypt(String stored) {
                throw new IllegalStateException("credential store unavailable");
            }
        };
        MonitoringHttpClient failingClient = newClient(failingCipher, circuitBreakerRegistry);
        endpoint.setAuthType(AuthType.BEARER);
        endpoint.setAuthSecret("encrypted-token");

        CheckOutcome outcome = failingClient.check(endpoint, false, true);

        assertFalse(outcome.success());
        assertEquals(FailureKind.UNKNOWN, outcome.failureKind());
        assertEquals(3, outcome.attemptCount());
        assertEquals(0, server.getRequestCount());
    }

    private void subscribe(
            CircuitBreaker breaker,
            AtomicInteger successes,
            AtomicInteger errors,
            AtomicInteger rejected
    ) {
        breaker.getEventPublisher()
                .onSuccess(event -> successes.incrementAndGet())
                .onError(event -> errors.incrementAndGet())
                .onCallNotPermitted(event -> rejected.incrementAndGet());
    }

    private CircuitBreaker breaker() {
        return circuitBreakerRegistry.circuitBreaker("endpoint-" + endpoint.getId());
    }

    private void useCircuitBreakerConfig(CircuitBreakerConfig config) {
        circuitBreakerRegistry = CircuitBreakerRegistry.of(config);
        client = newClient(secretCipher, circuitBreakerRegistry);
    }

    private MonitoringHttpClient newClient(SecretCipher cipher, CircuitBreakerRegistry registry) {
        OkHttpClient httpClient = new OkHttpClient.Builder()
                .connectTimeout(1_000, TimeUnit.MILLISECONDS)
                .readTimeout(5_000, TimeUnit.MILLISECONDS)
                .writeTimeout(5_000, TimeUnit.MILLISECONDS)
                .followRedirects(false)
                .followSslRedirects(false)
                .retryOnConnectionFailure(false)
                .dns(urlSafetyValidator)
                .build();
        return new MonitoringHttpClient(
                httpClient,
                urlSafetyValidator,
                cipher,
                retryRegistry,
                registry,
                new ObjectMapper(),
                properties
        );
    }

    private CircuitBreakerConfig defaultCircuitBreakerConfig() {
        return CircuitBreakerConfig.custom()
                .failureRateThreshold(50f)
                .minimumNumberOfCalls(10)
                .waitDurationInOpenState(Duration.ofSeconds(60))
                .slidingWindowSize(10)
                .permittedNumberOfCallsInHalfOpenState(1)
                .automaticTransitionFromOpenToHalfOpenEnabled(false)
                .build();
    }

    private CircuitBreakerConfig openProneConfig() {
        return CircuitBreakerConfig.custom()
                .failureRateThreshold(50f)
                .minimumNumberOfCalls(1)
                .waitDurationInOpenState(Duration.ofSeconds(60))
                .slidingWindowSize(2)
                .permittedNumberOfCallsInHalfOpenState(1)
                .automaticTransitionFromOpenToHalfOpenEnabled(false)
                .build();
    }

    private CircuitBreakerConfig halfOpenTwoProbesConfig() {
        return CircuitBreakerConfig.custom()
                .failureRateThreshold(50f)
                .minimumNumberOfCalls(2)
                .waitDurationInOpenState(Duration.ofSeconds(60))
                .slidingWindowSize(2)
                .permittedNumberOfCallsInHalfOpenState(2)
                .automaticTransitionFromOpenToHalfOpenEnabled(false)
                .build();
    }

    private CircuitBreakerConfig shortAutomaticConfig() {
        return CircuitBreakerConfig.custom()
                .failureRateThreshold(50f)
                .minimumNumberOfCalls(1)
                .waitDurationInOpenState(Duration.ofMillis(150))
                .slidingWindowSize(2)
                .permittedNumberOfCallsInHalfOpenState(1)
                .automaticTransitionFromOpenToHalfOpenEnabled(true)
                .build();
    }

    private ApiEndpoint endpoint(String url) {
        ApiEndpoint value = new ApiEndpoint();
        value.setId(UUID.randomUUID());
        value.setName("Circuit breaker test endpoint");
        value.setUrl(url);
        value.setMethod(HttpMethod.GET);
        value.setIntervalSeconds(60);
        value.setTimeoutMs(2_000);
        value.setExpectedStatusCode(200);
        value.setAuthType(AuthType.NONE);
        value.setEnabled(true);
        return value;
    }
}
