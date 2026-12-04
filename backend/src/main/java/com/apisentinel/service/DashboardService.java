package com.apisentinel.service;

import com.apisentinel.dto.HealthDistributionResponse;
import com.apisentinel.dto.LatencyPointResponse;
import com.apisentinel.dto.OverviewResponse;
import com.apisentinel.dto.UptimePointResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class DashboardService {

    private final AnalyticsService analyticsService;

    public OverviewResponse overview(Period period, UUID monitorId) {
        return analyticsService.overview(period, monitorId);
    }

    public List<UptimePointResponse> uptime(Period period, UUID monitorId) {
        return analyticsService.uptimeSeries(period, monitorId);
    }

    public List<LatencyPointResponse> responseTimes(Period period, UUID monitorId) {
        return analyticsService.latencySeries(period, monitorId);
    }

    public HealthDistributionResponse healthDistribution() {
        return analyticsService.healthDistribution();
    }
}
