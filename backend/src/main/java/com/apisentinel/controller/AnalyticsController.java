package com.apisentinel.controller;

import com.apisentinel.dto.AvailabilityResponse;
import com.apisentinel.dto.ComparisonResponse;
import com.apisentinel.dto.FailureDistributionResponse;
import com.apisentinel.dto.LatencyPointResponse;
import com.apisentinel.dto.OverviewResponse;
import com.apisentinel.dto.UptimePointResponse;
import com.apisentinel.service.AnalyticsService;
import com.apisentinel.service.Period;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/analytics")
@RequiredArgsConstructor
@Tag(name = "Analytics", description = "Historical uptime, latency, and availability analytics")
public class AnalyticsController {

    private final AnalyticsService service;

    @GetMapping("/overview")
    @Operation(summary = "Overview metrics for the selected window")
    public OverviewResponse overview(
            @RequestParam(defaultValue = "24h") String period,
            @RequestParam(required = false) UUID monitorId
    ) {
        return service.overview(Period.from(period), monitorId);
    }

    @GetMapping("/uptime")
    @Operation(summary = "Uptime series")
    public List<UptimePointResponse> uptime(
            @RequestParam(defaultValue = "7d") String period,
            @RequestParam(required = false) UUID monitorId
    ) {
        return service.uptimeSeries(Period.from(period), monitorId);
    }

    @GetMapping({"/response-time", "/latency"})
    @Operation(summary = "Response-time series")
    public List<LatencyPointResponse> responseTime(
            @RequestParam(defaultValue = "7d") String period,
            @RequestParam(required = false) UUID monitorId
    ) {
        return service.latencySeries(Period.from(period), monitorId);
    }

    @GetMapping("/availability")
    @Operation(summary = "Uptime, downtime, success and failure rates")
    public AvailabilityResponse availability(
            @RequestParam(defaultValue = "7d") String period,
            @RequestParam(required = false) UUID monitorId
    ) {
        return service.availability(Period.from(period), monitorId);
    }

    @GetMapping("/comparison")
    @Operation(summary = "Per-endpoint comparison metrics")
    public List<ComparisonResponse> comparison(
            @RequestParam(defaultValue = "7d") String period,
            @RequestParam(required = false) UUID monitorId
    ) {
        return service.comparison(Period.from(period), monitorId);
    }

    @GetMapping("/slowest")
    @Operation(summary = "Endpoints with the highest average response time")
    public List<ComparisonResponse> slowest(
            @RequestParam(defaultValue = "7d") String period,
            @RequestParam(required = false) UUID monitorId,
            @RequestParam(defaultValue = "5") int limit
    ) {
        return service.slowestEndpoints(Period.from(period), monitorId, limit);
    }

    @GetMapping("/least-reliable")
    @Operation(summary = "Endpoints with the lowest uptime in the selected window")
    public List<ComparisonResponse> leastReliable(
            @RequestParam(defaultValue = "7d") String period,
            @RequestParam(required = false) UUID monitorId,
            @RequestParam(defaultValue = "5") int limit
    ) {
        return service.leastReliableEndpoints(Period.from(period), monitorId, limit);
    }

    @GetMapping("/failures")
    @Operation(summary = "Failed checks grouped by HTTP status")
    public List<FailureDistributionResponse> failures(
            @RequestParam(defaultValue = "7d") String period,
            @RequestParam(required = false) UUID monitorId
    ) {
        return service.failureDistribution(Period.from(period), monitorId);
    }
}
