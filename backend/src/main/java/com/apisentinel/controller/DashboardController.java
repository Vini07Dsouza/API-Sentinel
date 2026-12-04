package com.apisentinel.controller;

import com.apisentinel.dto.HealthDistributionResponse;
import com.apisentinel.dto.LatencyPointResponse;
import com.apisentinel.dto.OverviewResponse;
import com.apisentinel.dto.UptimePointResponse;
import com.apisentinel.service.DashboardService;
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
@RequestMapping("/api/dashboard")
@RequiredArgsConstructor
@Tag(name = "Dashboard", description = "Database-derived dashboard metrics")
public class DashboardController {

    private final DashboardService service;

    @GetMapping("/overview")
    @Operation(summary = "Dashboard overview metrics")
    public OverviewResponse overview(
            @RequestParam(defaultValue = "24h") String period,
            @RequestParam(required = false) UUID monitorId
    ) {
        return service.overview(Period.from(period), monitorId);
    }

    @GetMapping("/uptime")
    @Operation(summary = "Uptime time series")
    public List<UptimePointResponse> uptime(
            @RequestParam(defaultValue = "30d") String period,
            @RequestParam(required = false) UUID monitorId
    ) {
        return service.uptime(Period.from(period), monitorId);
    }

    @GetMapping("/response-times")
    @Operation(summary = "Response-time time series")
    public List<LatencyPointResponse> responseTimes(
            @RequestParam(defaultValue = "24h") String period,
            @RequestParam(required = false) UUID monitorId
    ) {
        return service.responseTimes(Period.from(period), monitorId);
    }

    @GetMapping("/health-distribution")
    @Operation(summary = "Current endpoint health distribution")
    public HealthDistributionResponse healthDistribution() {
        return service.healthDistribution();
    }
}
