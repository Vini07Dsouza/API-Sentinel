package com.apisentinel.dto;

import java.time.LocalDateTime;

public record UptimePointResponse(
        LocalDateTime timestamp,
        Double uptimePercentage
) {
}
