package com.apisentinel.controller;

import com.apisentinel.dto.CheckResultResponse;
import com.apisentinel.dto.PageResponse;
import com.apisentinel.service.MonitoringService;
import com.apisentinel.service.Period;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping
@RequiredArgsConstructor
@Tag(name = "Monitoring", description = "Run checks and read monitoring history")
public class MonitoringController {

    private final MonitoringService service;

    @PostMapping({"/api/monitoring/{id}/check", "/api/monitors/{id}/check"})
    @Operation(summary = "Run a real HTTP check now")
    public CheckResultResponse check(@PathVariable UUID id) {
        return service.checkNow(id);
    }

    @GetMapping("/api/monitoring/{id}/history")
    @Operation(summary = "Paginated check history for one endpoint")
    public PageResponse<CheckResultResponse> history(
            @PathVariable UUID id,
            @RequestParam(defaultValue = "24h") String period,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "50") int size
    ) {
        return service.history(id, Period.from(period), page, size);
    }

    @GetMapping("/api/monitoring/history")
    @Operation(summary = "Paginated check history across endpoints")
    public PageResponse<CheckResultResponse> allHistory(
            @RequestParam(defaultValue = "24h") String period,
            @RequestParam(required = false) UUID monitorId,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "50") int size
    ) {
        return service.history(Period.from(period), page, size, monitorId);
    }

    /** Single non-paginated bulk history response for dashboard workspaces; one database query. */
    @GetMapping("/api/monitoring/checks")
    @Operation(summary = "All active-monitor checks in one response")
    public List<CheckResultResponse> allChecks(@RequestParam(defaultValue = "30d") String period) {
        return service.allChecks(Period.from(period));
    }

    @GetMapping("/api/monitoring/{id}/latest")
    @Operation(summary = "Latest stored check result for an endpoint")
    public ResponseEntity<CheckResultResponse> latest(@PathVariable UUID id) {
        CheckResultResponse latest = service.latest(id);
        return latest == null ? ResponseEntity.noContent().build() : ResponseEntity.ok(latest);
    }

    /** Compatibility route used by the existing frontend service layer. */
    @GetMapping("/api/monitors/{id}/checks")
    @Operation(summary = "Check history compatibility route")
    public PageResponse<CheckResultResponse> checks(
            @PathVariable UUID id,
            @RequestParam(defaultValue = "24h") String period
    ) {
        return service.history(id, Period.from(period), 0, 200);
    }
}
