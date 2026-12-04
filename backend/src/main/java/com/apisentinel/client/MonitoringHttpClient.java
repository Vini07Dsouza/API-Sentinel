package com.apisentinel.client;

import com.apisentinel.config.MonitoringProperties;
import com.apisentinel.entity.ApiEndpoint;
import com.apisentinel.enums.AuthType;
import com.apisentinel.enums.FailureKind;
import com.apisentinel.enums.HttpMethod;
import com.apisentinel.exception.DnsResolutionException;
import com.apisentinel.security.SecretCipher;
import com.apisentinel.security.UrlSafetyValidator;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.resilience4j.circuitbreaker.CallNotPermittedException;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;
import io.github.resilience4j.retry.Retry;
import io.github.resilience4j.retry.RetryRegistry;
import lombok.extern.slf4j.Slf4j;
import okhttp3.Credentials;
import okhttp3.HttpUrl;
import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;
import okhttp3.ResponseBody;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.io.InterruptedIOException;
import java.net.URI;
import java.net.UnknownHostException;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

@Component
@Slf4j
public class MonitoringHttpClient {

    private static final MediaType EMPTY_BODY = MediaType.get("application/octet-stream");
    private static final Set<String> RESTRICTED_HEADERS = Set.of(
            "host", "content-length", "connection", "transfer-encoding", "upgrade",
            "proxy-authorization", "proxy-connection", "te", "trailer"
    );

    private final OkHttpClient client;
    private final UrlSafetyValidator urlSafetyValidator;
    private final SecretCipher secretCipher;
    private final RetryRegistry retryRegistry;
    private final CircuitBreakerRegistry circuitBreakerRegistry;
    private final ObjectMapper objectMapper;
    private final MonitoringProperties properties;

    public MonitoringHttpClient(
            OkHttpClient client,
            UrlSafetyValidator urlSafetyValidator,
            SecretCipher secretCipher,
            RetryRegistry retryRegistry,
            CircuitBreakerRegistry circuitBreakerRegistry,
            ObjectMapper objectMapper,
            MonitoringProperties properties
    ) {
        this.client = client;
        this.urlSafetyValidator = urlSafetyValidator;
        this.secretCipher = secretCipher;
        this.retryRegistry = retryRegistry;
        this.circuitBreakerRegistry = circuitBreakerRegistry;
        this.objectMapper = objectMapper;
        this.properties = properties;
    }

    /**
     * Runs one logical check. The circuit breaker decorates the whole retry execution, so a
     * check that makes several internal attempts still records exactly one circuit-breaker
     * outcome. Both retryable and non-retryable failures leave the supplier as exceptions so the
     * breaker counts a failed check; only retryable ones are retried. Manual checks
     * ({@code forceRequest}) deliberately bypass the breaker so an operator can always make a
     * real request, even while the breaker is open.
     */
    public CheckOutcome check(ApiEndpoint endpoint, boolean forceRequest, boolean followRedirects) {
        CircuitBreaker circuitBreaker = circuitBreakerRegistry.circuitBreaker("endpoint-" + endpoint.getId());
        final int[] attempts = {0};
        Supplier<CheckOutcome> checkSupplier = () -> executeWithRetries(endpoint, followRedirects, attempts);

        try {
            if (forceRequest) {
                return checkSupplier.get();
            }
            // Resilience4j records exactly one success or failure for this call, after the
            // retry supplier has finished. No manual onSuccess/onError calls are needed.
            return circuitBreaker.executeSupplier(checkSupplier);
        } catch (CallNotPermittedException ex) {
            return CheckOutcome.failure(
                    null,
                    null,
                    FailureKind.CIRCUIT_OPEN,
                    "Circuit breaker is open; check skipped until the recovery window elapses",
                    0
            );
        } catch (NonRetryableCheckException ex) {
            return ex.outcome();
        } catch (RetryableCheckException ex) {
            return ex.outcome();
        } catch (Exception ex) {
            return CheckOutcome.failure(
                    null,
                    null,
                    classify(ex),
                    safeMessage(ex),
                    Math.max(1, attempts[0])
            );
        }
    }

    private CheckOutcome executeWithRetries(
            ApiEndpoint endpoint,
            boolean followRedirects,
            int[] attempts
    ) {
        Retry retry = retryRegistry.retry("endpoint-" + endpoint.getId());
        return Retry.decorateSupplier(retry, () -> {
            attempts[0]++;
            try {
                return executeAttempt(endpoint, attempts[0], followRedirects);
            } catch (NonRetryableCheckException ex) {
                throw ex;
            } catch (RetryableCheckException ex) {
                throw ex;
            } catch (Exception ex) {
                // Errors raised outside the HTTP attempt (for example credential decryption)
                // are still one check outcome and are retried like any other transient failure.
                throw new RetryableCheckException(CheckOutcome.failure(
                        null,
                        null,
                        classify(ex),
                        safeMessage(ex),
                        attempts[0]
                ));
            }
        }).get();
    }

    private CheckOutcome executeAttempt(ApiEndpoint endpoint, int attempt, boolean followRedirects) throws IOException {
        long started = System.nanoTime();
        URI current;
        try {
            current = urlSafetyValidator.validate(endpoint.getUrl());
        } catch (DnsResolutionException ex) {
            throw new RetryableCheckException(CheckOutcome.failure(
                    null, elapsedMs(started), FailureKind.DNS, safeMessage(ex), attempt));
        } catch (RuntimeException ex) {
            throw new NonRetryableCheckException(CheckOutcome.failure(
                    null, elapsedMs(started), FailureKind.INVALID_URL, safeMessage(ex), attempt));
        }

        HttpMethod method = endpoint.getMethod();
        int redirects = 0;
        while (true) {
            Request request = buildRequest(current, endpoint, method);
            okhttp3.Call call = client.newCall(request);
            call.timeout().timeout(endpoint.getTimeoutMs(), TimeUnit.MILLISECONDS);
            try (Response response = call.execute()) {
                int code = response.code();
                long elapsed = elapsedMs(started);
                if (isRedirect(code)) {
                    if (!followRedirects) {
                        throw new NonRetryableCheckException(CheckOutcome.failure(code, elapsed, FailureKind.REDIRECT,
                                "Redirect received but redirect following is disabled in settings", attempt));
                    }
                    if (redirects >= properties.getMaxRedirects()) {
                        throw new NonRetryableCheckException(CheckOutcome.failure(code, elapsed, FailureKind.REDIRECT,
                                "Too many redirects", attempt));
                    }
                    String location = response.header("Location");
                    try {
                        current = urlSafetyValidator.validateRedirect(current, location);
                    } catch (RuntimeException ex) {
                        throw new NonRetryableCheckException(CheckOutcome.failure(code, elapsed, FailureKind.REDIRECT,
                                "Redirect blocked: " + safeMessage(ex), attempt));
                    }
                    redirects++;
                    method = redirectedMethod(method, code);
                    continue;
                }

                consumeBody(response);
                if (code == endpoint.getExpectedStatusCode()) {
                    return CheckOutcome.success(code, elapsed, attempt);
                }
                FailureKind kind = FailureKind.HTTP_STATUS;
                String message = "Expected HTTP " + endpoint.getExpectedStatusCode() + " but received " + code;
                CheckOutcome outcome = CheckOutcome.failure(code, elapsed, kind, message, attempt);
                if (code >= 500) {
                    throw new RetryableCheckException(outcome);
                }
                // Non-retryable status mismatches still count as breaker failures, but the retry
                // configuration only retries RetryableCheckException.
                throw new NonRetryableCheckException(outcome);
            } catch (InterruptedIOException ex) {
                throw new RetryableCheckException(CheckOutcome.failure(
                        null, elapsedMs(started), FailureKind.TIMEOUT, "Request timed out", attempt));
            } catch (UnknownHostException ex) {
                throw new RetryableCheckException(CheckOutcome.failure(
                        null, elapsedMs(started), FailureKind.DNS, "DNS lookup failed", attempt));
            } catch (javax.net.ssl.SSLException ex) {
                throw new RetryableCheckException(CheckOutcome.failure(
                        null, elapsedMs(started), FailureKind.TLS, "TLS handshake failed", attempt));
            } catch (IOException ex) {
                throw new RetryableCheckException(CheckOutcome.failure(
                        null, elapsedMs(started), FailureKind.CONNECT, safeMessage(ex), attempt));
            }
        }
    }

    private Request buildRequest(URI uri, ApiEndpoint endpoint, HttpMethod method) {
        HttpUrl url = HttpUrl.get(uri.toString());
        Request.Builder builder = new Request.Builder()
                .url(url)
                .header("User-Agent", "API-Sentinel/1.0")
                .header("Accept", "*/*");

        Map<String, String> headers = parseHeaders(endpoint.getHeadersJson());
        headers.forEach((key, value) -> {
            if (key != null && !key.isBlank() && !RESTRICTED_HEADERS.contains(key.toLowerCase(Locale.ROOT))) {
                builder.header(key.trim(), value == null ? "" : value);
            }
        });

        applyAuth(builder, endpoint);

        RequestBody body = null;
        if (method == HttpMethod.POST || method == HttpMethod.PUT || method == HttpMethod.PATCH) {
            body = RequestBody.create(new byte[0], EMPTY_BODY);
        }
        builder.method(method.name(), body);
        return builder.build();
    }

    private void applyAuth(Request.Builder builder, ApiEndpoint endpoint) {
        if (endpoint.getAuthType() == null || endpoint.getAuthType() == AuthType.NONE) {
            return;
        }
        String secret = secretCipher.decrypt(endpoint.getAuthSecret());
        if (endpoint.getAuthType() == AuthType.BEARER && secret != null && !secret.isBlank()) {
            builder.header("Authorization", "Bearer " + secret);
        } else if (endpoint.getAuthType() == AuthType.BASIC && endpoint.getAuthUsername() != null) {
            builder.header("Authorization", Credentials.basic(endpoint.getAuthUsername(), secret == null ? "" : secret));
        } else if (endpoint.getAuthType() == AuthType.API_KEY
                && endpoint.getApiKeyHeader() != null && endpoint.getApiKeyValue() != null) {
            String apiKey = secretCipher.decrypt(endpoint.getApiKeyValue());
            if (apiKey != null && !apiKey.isBlank()) {
                builder.header(endpoint.getApiKeyHeader(), apiKey);
            }
        }
    }

    private Map<String, String> parseHeaders(String json) {
        if (json == null || json.isBlank()) {
            return Map.of();
        }
        try {
            return objectMapper.readValue(json, new TypeReference<>() {
            });
        } catch (Exception ex) {
            log.warn("Ignoring malformed stored headers: {}", ex.getMessage());
            return Map.of();
        }
    }

    private boolean isRedirect(int code) {
        return code == 301 || code == 302 || code == 303 || code == 307 || code == 308;
    }

    private HttpMethod redirectedMethod(HttpMethod original, int code) {
        if (code == 307 || code == 308) {
            return original;
        }
        if (original == HttpMethod.HEAD) {
            return HttpMethod.HEAD;
        }
        return HttpMethod.GET;
    }

    private void consumeBody(Response response) {
        ResponseBody body = response.body();
        if (body != null) {
            try {
                body.source().skip(1024);
            } catch (IOException ignored) {
                // Response metadata is all we need; a partial body read must not fail the check.
            }
        }
    }

    private FailureKind classify(Exception ex) {
        if (ex instanceof InterruptedIOException) return FailureKind.TIMEOUT;
        if (ex instanceof UnknownHostException) return FailureKind.DNS;
        if (ex instanceof javax.net.ssl.SSLException) return FailureKind.TLS;
        if (ex instanceof IOException) return FailureKind.CONNECT;
        return FailureKind.UNKNOWN;
    }

    private long elapsedMs(long startedNanos) {
        return Math.max(0, TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startedNanos));
    }

    private String safeMessage(Throwable ex) {
        String message = ex.getMessage();
        if (message == null || message.isBlank()) {
            return ex.getClass().getSimpleName();
        }
        return message.length() > 500 ? message.substring(0, 500) : message;
    }
}
