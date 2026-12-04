package com.apisentinel.exception;

public class SsrfBlockedException extends RuntimeException {
    public SsrfBlockedException(String message) {
        super(message);
    }
}
