package com.apisentinel.config;

import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;

@Getter
@Setter
@ConfigurationProperties(prefix = "app.monitoring")
public class MonitoringProperties {

    private boolean schedulerEnabled = true;
    private long schedulerDelayMs = 5000;
    private int maxConcurrentChecks = 8;
    private int queueCapacity = 200;
    private boolean allowPrivateNetworks = false;
    private int maxRedirects = 5;
    private int connectTimeoutMs = 5000;
    private int retryMaxAttempts = 3;
    private long retryDelayMs = 500;
    private float circuitBreakerFailureRateThreshold = 50f;
    private int circuitBreakerMinimumCalls = 5;
    private long circuitBreakerWaitOpenMs = 30000;
    private int circuitBreakerSlidingWindowSize = 10;
    private int circuitBreakerPermittedHalfOpenCalls = 2;
}
