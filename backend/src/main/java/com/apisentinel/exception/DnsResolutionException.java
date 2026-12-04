package com.apisentinel.exception;

/**
 * Raised when a hostname cannot be resolved. It remains an {@link SsrfBlockedException} for the
 * registration API, but the monitoring engine distinguishes it from a policy rejection so the
 * result is recorded as a DNS failure rather than an invalid URL.
 */
public class DnsResolutionException extends SsrfBlockedException {

    public DnsResolutionException(String message) {
        super(message);
    }

    public DnsResolutionException(String message, Throwable cause) {
        super(message);
        initCause(cause);
    }
}
