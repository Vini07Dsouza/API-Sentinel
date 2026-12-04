package com.apisentinel.client;

/**
 * Thrown for a final check failure that must not be retried, such as an unexpected non-5xx HTTP
 * status, a blocked redirect, or an invalid URL. The exception still propagates through the
 * circuit breaker so the failed logical check is counted, then {@code MonitoringHttpClient}
 * converts it back into the {@link CheckOutcome} that is persisted exactly once.
 */
public class NonRetryableCheckException extends RuntimeException {

    private final CheckOutcome outcome;

    public NonRetryableCheckException(CheckOutcome outcome) {
        super(outcome.errorMessage());
        this.outcome = outcome;
    }

    public CheckOutcome outcome() {
        return outcome;
    }
}
