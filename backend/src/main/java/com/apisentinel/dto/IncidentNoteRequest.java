package com.apisentinel.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record IncidentNoteRequest(
        @NotBlank(message = "Note message is required")
        @Size(max = 1000, message = "Note must be at most 1000 characters")
        String message
) {
}
