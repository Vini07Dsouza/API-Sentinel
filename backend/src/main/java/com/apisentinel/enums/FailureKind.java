package com.apisentinel.enums;

public enum FailureKind {
    NONE,
    TIMEOUT,
    CONNECT,
    DNS,
    TLS,
    HTTP_STATUS,
    CIRCUIT_OPEN,
    INVALID_URL,
    REDIRECT,
    UNKNOWN
}
