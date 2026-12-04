package com.apisentinel.service;

import com.apisentinel.dto.AvailabilityResponse;
import com.apisentinel.dto.ComparisonResponse;
import com.apisentinel.dto.FailureDistributionResponse;
import com.apisentinel.dto.HealthDistributionResponse;
import com.apisentinel.dto.LatencyPointResponse;
import com.apisentinel.dto.OverviewResponse;
import com.apisentinel.dto.UptimePointResponse;
import com.apisentinel.entity.ApiEndpoint;
import com.apisentinel.entity.Incident;
import com.apisentinel.entity.MonitoringResult;
import com.apisentinel.enums.MonitorStatus;
import com.apisentinel.repository.ApiEndpointRepository;
import com.apisentinel.repository.IncidentRepository;
import com.apisentinel.repository.MonitoringResultRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
public class AnalyticsService {

    private final MonitoringResultRepository resultRepository;
    private final IncidentRepository incidentRepository;
    private final ApiEndpointRepository endpointRepository;

    @Transactional(readOnly = true)
    public OverviewResponse overview(Period period, UUID monitorId) {
        return overviewAt(period, monitorId, LocalDateTime.now());
    }

    @Transactional(readOnly = true)
    OverviewResponse overviewAt(Period period, UUID monitorId, LocalDateTime to) {
        LocalDateTime from = period.from(to);
        List<MonitoringResult> results = loadResults(monitorId, from, to);
        List<ApiEndpoint> endpoints = endpoints(monitorId);

        long totalMonitors = endpoints.size();
        long paused = endpoints.stream().filter(endpoint -> !endpoint.isEnabled() || endpoint.isDeleted()).count();
        long active = totalMonitors - paused;
        long operational = 0;
        long degraded = 0;
        long down = 0;
        long pending = 0;
        for (ApiEndpoint endpoint : endpoints) {
            if (!endpoint.isEnabled() || endpoint.isDeleted()) {
                continue;
            }
            MonitorStatus status = endpoint.getLastStatus() == null ? MonitorStatus.PENDING : endpoint.getLastStatus();
            switch (status) {
                case OPERATIONAL -> operational++;
                case DEGRADED -> degraded++;
                case DOWN -> down++;
                case PAUSED -> { /* paused is derived from enabled=false, not last_status */ }
                default -> pending++;
            }
        }

        long totalChecks = results.size();
        long successful = results.stream().filter(MonitoringResult::isSuccess).count();
        long failed = totalChecks - successful;
        List<Long> responseTimes = results.stream()
                .map(MonitoringResult::getResponseTimeMs)
                .filter(java.util.Objects::nonNull)
                .toList();

        long totalIncidents = monitorId == null
                ? incidentRepository.count()
                : incidentRepository.countByEndpointId(monitorId);
        long openIncidents = monitorId == null
                ? incidentRepository.countByStatus(com.apisentinel.enums.IncidentStatus.OPEN)
                : incidentRepository.countByEndpointIdAndStatus(monitorId, com.apisentinel.enums.IncidentStatus.OPEN);
        long acknowledgedIncidents = monitorId == null
                ? incidentRepository.countByStatus(com.apisentinel.enums.IncidentStatus.ACKNOWLEDGED)
                : incidentRepository.countByEndpointIdAndStatus(monitorId, com.apisentinel.enums.IncidentStatus.ACKNOWLEDGED);
        long resolvedIncidents = monitorId == null
                ? incidentRepository.countByStatus(com.apisentinel.enums.IncidentStatus.RESOLVED)
                : incidentRepository.countByEndpointIdAndStatus(monitorId, com.apisentinel.enums.IncidentStatus.RESOLVED);
        long activeIncidents = openIncidents + acknowledgedIncidents;

        return new OverviewResponse(
                totalMonitors,
                active,
                paused,
                operational,
                degraded + down,
                operational,
                degraded,
                down,
                paused,
                pending,
                totalIncidents,
                activeIncidents,
                openIncidents,
                acknowledgedIncidents,
                resolvedIncidents,
                percentage(successful, totalChecks),
                average(responseTimes),
                responseTimes.stream().min(Long::compareTo).map(Long::doubleValue).orElse(null),
                responseTimes.stream().max(Long::compareTo).map(Long::doubleValue).orElse(null),
                totalChecks,
                successful,
                failed,
                from,
                to,
                period.value()
        );
    }

    @Transactional(readOnly = true)
    public List<UptimePointResponse> uptimeSeries(Period period, UUID monitorId) {
        LocalDateTime to = LocalDateTime.now();
        LocalDateTime from = period.from(to);
        List<MonitoringResult> results = loadResults(monitorId, from, to);
        long bucketMs = period.bucket().toMillis();
        int bucketCount = bucketCount(period, from, to);
        long[] totals = new long[bucketCount];
        long[] successes = new long[bucketCount];
        for (MonitoringResult result : results) {
            int index = bucketIndex(result.getCheckedAt(), from, bucketMs, bucketCount);
            totals[index]++;
            if (result.isSuccess()) {
                successes[index]++;
            }
        }
        List<UptimePointResponse> points = new ArrayList<>(bucketCount);
        for (int i = 0; i < bucketCount; i++) {
            points.add(new UptimePointResponse(
                    from.plus(Duration.ofMillis(bucketMs * i)),
                    percentage(successes[i], totals[i])
            ));
        }
        return points;
    }

    @Transactional(readOnly = true)
    public List<LatencyPointResponse> latencySeries(Period period, UUID monitorId) {
        LocalDateTime to = LocalDateTime.now();
        LocalDateTime from = period.from(to);
        List<MonitoringResult> results = loadResults(monitorId, from, to);
        long bucketMs = period.bucket().toMillis();
        int bucketCount = bucketCount(period, from, to);
        Map<Integer, List<Long>> values = new HashMap<>();
        for (MonitoringResult result : results) {
            if (result.getResponseTimeMs() != null) {
                int index = bucketIndex(result.getCheckedAt(), from, bucketMs, bucketCount);
                values.computeIfAbsent(index, key -> new ArrayList<>()).add(result.getResponseTimeMs());
            }
        }
        List<LatencyPointResponse> points = new ArrayList<>(bucketCount);
        for (int i = 0; i < bucketCount; i++) {
            List<Long> bucket = values.getOrDefault(i, List.of());
            points.add(new LatencyPointResponse(
                    from.plus(Duration.ofMillis(bucketMs * i)),
                    average(bucket),
                    bucket.stream().min(Long::compareTo).map(Long::doubleValue).orElse(null),
                    bucket.stream().max(Long::compareTo).map(Long::doubleValue).orElse(null)
            ));
        }
        return points;
    }

    @Transactional(readOnly = true)
    public AvailabilityResponse availability(Period period, UUID monitorId) {
        LocalDateTime to = LocalDateTime.now();
        LocalDateTime from = period.from(to);
        List<MonitoringResult> results = loadResults(monitorId, from, to);
        long total = results.size();
        long successful = results.stream().filter(MonitoringResult::isSuccess).count();
        long failed = total - successful;
        List<Incident> overlapping = monitorId == null
                ? incidentRepository.findOverlapping(from, to)
                : incidentRepository.findOverlappingForEndpoint(monitorId, from, to);
        long downtime = overlapping.stream().mapToLong(incident -> overlapMillis(incident, from, to)).sum();
        return new AvailabilityResponse(
                percentage(successful, total),
                downtime,
                total,
                successful,
                failed,
                percentage(successful, total),
                percentage(failed, total),
                from,
                to,
                period.value()
        );
    }

    @Transactional(readOnly = true)
    public HealthDistributionResponse healthDistribution() {
        List<ApiEndpoint> endpoints = endpointRepository.findAllByDeletedAtIsNullOrderByCreatedAtDesc();
        long operational = 0;
        long degraded = 0;
        long down = 0;
        long paused = 0;
        long pending = 0;
        for (ApiEndpoint endpoint : endpoints) {
            if (!endpoint.isEnabled() || endpoint.isDeleted()) {
                paused++;
                continue;
            }
            MonitorStatus status = endpoint.getLastStatus() == null ? MonitorStatus.PENDING : endpoint.getLastStatus();
            switch (status) {
                case OPERATIONAL -> operational++;
                case DEGRADED -> degraded++;
                case DOWN -> down++;
                case PAUSED -> { /* paused is derived from enabled=false, not last_status */ }
                default -> pending++;
            }
        }
        return new HealthDistributionResponse(operational, degraded, down, paused, pending);
    }

    @Transactional(readOnly = true)
    public List<FailureDistributionResponse> failureDistribution(Period period, UUID monitorId) {
        LocalDateTime to = LocalDateTime.now();
        LocalDateTime from = period.from(to);
        if (monitorId != null && endpointRepository.findByIdAndDeletedAtIsNull(monitorId).isEmpty()) {
            return List.of();
        }
        List<Object[]> rows = monitorId == null
                ? resultRepository.countFailuresByStatusCode(from, to)
                : resultRepository.countFailuresByStatusCodeForEndpoint(monitorId, from, to);
        return rows.stream()
                .map(row -> new FailureDistributionResponse(
                        row[0] == null ? String.valueOf(row[1]) : String.valueOf(row[0]),
                        ((Number) row[2]).longValue()
                ))
                .toList();
    }

    @Transactional(readOnly = true)
    public List<ComparisonResponse> comparison(Period period, UUID monitorId) {
        LocalDateTime to = LocalDateTime.now();
        LocalDateTime from = period.from(to);
        List<ApiEndpoint> endpoints = endpoints(monitorId);
        List<MonitoringResult> results = loadResults(monitorId, from, to);
        Map<UUID, List<MonitoringResult>> byEndpoint = results.stream()
                .collect(Collectors.groupingBy(result -> result.getEndpoint().getId()));

        return endpoints.stream()
                .map(endpoint -> {
                    List<MonitoringResult> endpointResults = byEndpoint.getOrDefault(endpoint.getId(), List.of());
                    long checks = endpointResults.size();
                    long failures = endpointResults.stream().filter(result -> !result.isSuccess()).count();
                    List<Long> responseTimes = endpointResults.stream()
                            .map(MonitoringResult::getResponseTimeMs)
                            .filter(java.util.Objects::nonNull)
                            .sorted()
                            .toList();
                    LatencyStats stats = latencyStats(responseTimes);
                    MonitorStatus status = !endpoint.isEnabled()
                            ? MonitorStatus.PAUSED
                            : (endpoint.getLastStatus() == null ? MonitorStatus.PENDING : endpoint.getLastStatus());
                    return new ComparisonResponse(
                            endpoint.getId(),
                            endpoint.getName(),
                            status,
                            percentage(checks - failures, checks),
                            stats.average(),
                            stats.min(),
                            stats.max(),
                            stats.p95(),
                            failures,
                            checks
                    );
                })
                .toList();
    }

    @Transactional(readOnly = true)
    public List<ComparisonResponse> slowestEndpoints(Period period, UUID monitorId, int limit) {
        return comparison(period, monitorId).stream()
                .filter(endpoint -> endpoint.averageResponseTimeMs() != null)
                .sorted(Comparator.comparing(ComparisonResponse::averageResponseTimeMs).reversed())
                .limit(clampLimit(limit))
                .toList();
    }

    @Transactional(readOnly = true)
    public List<ComparisonResponse> leastReliableEndpoints(Period period, UUID monitorId, int limit) {
        return comparison(period, monitorId).stream()
                .filter(endpoint -> endpoint.checks() > 0)
                .sorted(Comparator.comparing(ComparisonResponse::uptimePercentage)
                        .thenComparing(Comparator.comparing(ComparisonResponse::failures).reversed()))
                .limit(clampLimit(limit))
                .toList();
    }

    private int clampLimit(int limit) {
        if (limit < 1) return 5;
        return Math.min(limit, 100);
    }

    private List<ApiEndpoint> endpoints(UUID monitorId) {
        if (monitorId == null) {
            return endpointRepository.findAllByDeletedAtIsNullOrderByCreatedAtDesc();
        }
        return endpointRepository.findByIdAndDeletedAtIsNull(monitorId)
                .map(List::of)
                .orElseGet(List::of);
    }

    private List<MonitoringResult> loadResults(UUID monitorId, LocalDateTime from, LocalDateTime to) {
        if (monitorId == null) {
            return resultRepository.findActiveByCheckedAtBetweenOrderByCheckedAtAsc(from, to);
        }
        if (endpointRepository.findByIdAndDeletedAtIsNull(monitorId).isEmpty()) {
            return List.of();
        }
        return resultRepository.findByEndpointIdAndCheckedAtBetweenOrderByCheckedAtAsc(monitorId, from, to);
    }

    private int bucketCount(Period period, LocalDateTime from, LocalDateTime to) {
        long windowMs = Duration.between(from, to).toMillis();
        long bucketMs = period.bucket().toMillis();
        return Math.max(1, (int) Math.ceil((double) windowMs / bucketMs));
    }

    private int bucketIndex(LocalDateTime checkedAt, LocalDateTime from, long bucketMs, int bucketCount) {
        long offset = Duration.between(from, checkedAt).toMillis();
        int index = (int) Math.max(0, offset / bucketMs);
        return Math.min(index, bucketCount - 1);
    }

    private Double percentage(long numerator, long denominator) {
        if (denominator == 0) {
            return null;
        }
        return (double) numerator / denominator * 100.0;
    }

    private Double average(List<Long> values) {
        if (values == null || values.isEmpty()) {
            return null;
        }
        return values.stream().mapToLong(Long::longValue).average().orElse(0);
    }

    private long overlapMillis(Incident incident, LocalDateTime from, LocalDateTime to) {
        LocalDateTime start = incident.getStartedAt().isBefore(from) ? from : incident.getStartedAt();
        LocalDateTime end = incident.getResolvedAt() == null || incident.getResolvedAt().isAfter(to)
                ? to
                : incident.getResolvedAt();
        long millis = Duration.between(start, end).toMillis();
        return Math.max(0, millis);
    }

    private LatencyStats latencyStats(List<Long> sortedValues) {
        if (sortedValues.isEmpty()) {
            return new LatencyStats(null, null, null, null);
        }
        long sum = sortedValues.stream().mapToLong(Long::longValue).sum();
        int p95Index = Math.min(sortedValues.size() - 1, (int) Math.ceil(sortedValues.size() * 0.95) - 1);
        return new LatencyStats(
                (double) sum / sortedValues.size(),
                sortedValues.get(0).doubleValue(),
                sortedValues.get(sortedValues.size() - 1).doubleValue(),
                sortedValues.get(p95Index).doubleValue()
        );
    }

    private record LatencyStats(Double average, Double min, Double max, Double p95) {
    }
}
