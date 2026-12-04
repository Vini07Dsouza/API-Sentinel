package com.apisentinel.service;

import com.apisentinel.config.MonitoringProperties;
import com.apisentinel.entity.ApiEndpoint;
import com.apisentinel.repository.ApiEndpointRepository;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.RejectedExecutionException;

/**
 * Polls enabled endpoints every few seconds and dispatches due checks to a bounded async pool.
 * Interval changes, pause/resume, and new endpoints take effect on the next scheduler tick
 * because the due decision is made from the current database row.
 */
@Component
@ConditionalOnProperty(name = "app.monitoring.scheduler-enabled", havingValue = "true", matchIfMissing = true)
@Slf4j
public class MonitoringScheduler {

    private final ApiEndpointRepository endpointRepository;
    private final MonitoringService monitoringService;
    private final MonitoringProperties properties;
    private final ThreadPoolTaskExecutor executor;
    private final Set<UUID> inFlight = ConcurrentHashMap.newKeySet();

    public MonitoringScheduler(
            ApiEndpointRepository endpointRepository,
            MonitoringService monitoringService,
            MonitoringProperties properties,
            @Qualifier("monitoringExecutor") ThreadPoolTaskExecutor executor
    ) {
        this.endpointRepository = endpointRepository;
        this.monitoringService = monitoringService;
        this.properties = properties;
        this.executor = executor;
    }

    @Scheduled(fixedDelayString = "${app.monitoring.scheduler-delay-ms:5000}")
    public void dispatchDueChecks() {
        if (!properties.isSchedulerEnabled()) {
            return;
        }
        LocalDateTime now = LocalDateTime.now();
        for (ApiEndpoint endpoint : endpointRepository.findAllByDeletedAtIsNullAndEnabledTrue()) {
            if (!isDue(endpoint, now)) {
                continue;
            }
            UUID id = endpoint.getId();
            if (!inFlight.add(id)) {
                continue;
            }
            try {
                executor.execute(() -> {
                    try {
                        monitoringService.runScheduledCheck(id);
                    } catch (Exception ex) {
                        log.warn("Scheduled check failed for endpoint {}: {}", id, ex.getMessage(), ex);
                    } finally {
                        inFlight.remove(id);
                    }
                });
            } catch (RejectedExecutionException ex) {
                inFlight.remove(id);
                log.warn("Monitoring queue is full; endpoint {} will be retried on the next tick", id);
            } catch (RuntimeException ex) {
                inFlight.remove(id);
                log.error("Could not schedule endpoint {}; continuing with the remaining monitors", id, ex);
            }
        }
    }

    private boolean isDue(ApiEndpoint endpoint, LocalDateTime now) {
        if (endpoint.getLastCheckedAt() == null) {
            return true;
        }
        int interval = endpoint.getIntervalSeconds() == null ? 60 : endpoint.getIntervalSeconds();
        return !endpoint.getLastCheckedAt().plusSeconds(interval).isAfter(now);
    }
}
