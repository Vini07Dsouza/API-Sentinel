package com.apisentinel.client;

/**
 * Thrown for transport errors and retryable HTTP responses. Carries the outcome of the last
 * attempt so the monitoring service can persist exactly one final result after retries finish.
 */
public class RetryableCheckException extends RuntimeException {

    private final CheckOutcome outcome;

    public RetryableCheckException(CheckOutcome outcome) {
        super(outcome.errorMessage());
        this.outcome = outcome;
    }

    public CheckOutcome outcome() {
        return outcome;
    }
}
