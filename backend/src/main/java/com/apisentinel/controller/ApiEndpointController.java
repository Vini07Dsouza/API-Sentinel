package com.apisentinel.controller;

import com.apisentinel.dto.ApiEndpointRequest;
import com.apisentinel.dto.ApiEndpointResponse;
import com.apisentinel.service.ApiEndpointService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.net.URI;
import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping({"/api/endpoints", "/api/monitors"})
@RequiredArgsConstructor
@Tag(name = "Endpoints", description = "Register and manage monitored API endpoints")
public class ApiEndpointController {

    private final ApiEndpointService service;

    @GetMapping
    @Operation(summary = "List registered endpoints")
    public List<ApiEndpointResponse> list() {
        return service.list();
    }

    @GetMapping("/{id}")
    @Operation(summary = "Get an endpoint")
    public ApiEndpointResponse get(@PathVariable UUID id) {
        return service.get(id);
    }

    @PostMapping
    @Operation(summary = "Register an endpoint")
    public ResponseEntity<ApiEndpointResponse> create(@Valid @RequestBody ApiEndpointRequest request) {
        ApiEndpointResponse created = service.create(request);
        return ResponseEntity.created(URI.create("/api/endpoints/" + created.id())).body(created);
    }

    @PutMapping("/{id}")
    @Operation(summary = "Update an endpoint configuration")
    public ApiEndpointResponse update(@PathVariable UUID id, @Valid @RequestBody ApiEndpointRequest request) {
        return service.update(id, request);
    }

    @DeleteMapping("/{id}")
    @Operation(summary = "Soft-delete an endpoint, preserving monitoring history")
    public ResponseEntity<Void> delete(@PathVariable UUID id) {
        service.delete(id);
        return ResponseEntity.noContent().build();
    }

    @PatchMapping("/{id}/toggle")
    @Operation(summary = "Enable or disable monitoring")
    public ApiEndpointResponse toggle(@PathVariable UUID id) {
        return service.toggle(id);
    }

    @PostMapping("/{id}/pause")
    @Operation(summary = "Pause monitoring (compatibility alias)")
    public ApiEndpointResponse pause(@PathVariable UUID id) {
        return service.setEnabled(id, false);
    }

    @PostMapping("/{id}/resume")
    @Operation(summary = "Resume monitoring (compatibility alias)")
    public ApiEndpointResponse resume(@PathVariable UUID id) {
        return service.setEnabled(id, true);
    }
}
