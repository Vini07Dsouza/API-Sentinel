package com.apisentinel.controller;

import com.apisentinel.dto.IncidentNoteRequest;
import com.apisentinel.dto.IncidentResponse;
import com.apisentinel.dto.PageResponse;
import com.apisentinel.enums.IncidentSeverity;
import com.apisentinel.enums.IncidentStatus;
import com.apisentinel.service.IncidentService;
import com.apisentinel.service.Period;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/incidents")
@RequiredArgsConstructor
@Tag(name = "Incidents", description = "Incident history and lifecycle actions")
public class IncidentController {

    private final IncidentService service;

    @GetMapping
    @Operation(summary = "List and filter incidents")
    public List<IncidentResponse> list(
            @RequestParam(required = false) IncidentStatus status,
            @RequestParam(required = false) IncidentSeverity severity,
            @RequestParam(required = false) UUID monitorId,
            @RequestParam(required = false) String period
    ) {
        LocalDateTime from = period == null || period.isBlank() ? null : Period.from(period).from(LocalDateTime.now());
        return service.list(status, severity, monitorId, from);
    }

    @GetMapping("/page")
    @Operation(summary = "List and filter incidents with pagination")
    public PageResponse<IncidentResponse> page(
            @RequestParam(required = false) IncidentStatus status,
            @RequestParam(required = false) IncidentSeverity severity,
            @RequestParam(required = false) UUID monitorId,
            @RequestParam(required = false) String period,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "50") int size
    ) {
        LocalDateTime from = period == null || period.isBlank() ? null : Period.from(period).from(LocalDateTime.now());
        return service.listPage(status, severity, monitorId, from, page, size);
    }

    @GetMapping("/{id}")
    @Operation(summary = "Get incident details with timeline")
    public IncidentResponse get(@PathVariable UUID id) {
        return service.get(id);
    }

    @PatchMapping("/{id}/acknowledge")
    @Operation(summary = "Acknowledge an incident")
    public IncidentResponse acknowledge(@PathVariable UUID id) {
        return service.acknowledge(id);
    }

    @PatchMapping("/{id}/resolve")
    @Operation(summary = "Resolve an incident manually")
    public IncidentResponse resolve(@PathVariable UUID id) {
        return service.resolve(id);
    }

    @PostMapping("/{id}/notes")
    @Operation(summary = "Add a note to the incident timeline")
    public IncidentResponse addNote(@PathVariable UUID id, @Valid @RequestBody IncidentNoteRequest request) {
        return service.addNote(id, request.message());
    }
}
