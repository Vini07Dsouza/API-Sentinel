package com.apisentinel.controller;

import com.apisentinel.dto.SettingsDto;
import com.apisentinel.service.SettingsService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/settings")
@RequiredArgsConstructor
@Tag(name = "Settings", description = "Workspace monitoring and alert settings")
public class SettingsController {

    private final SettingsService service;

    @GetMapping
    @Operation(summary = "Get workspace settings")
    public SettingsDto get() {
        return service.get();
    }

    @PutMapping
    @Operation(summary = "Update workspace settings")
    public SettingsDto update(@Valid @RequestBody SettingsDto request) {
        return service.update(request);
    }
}
