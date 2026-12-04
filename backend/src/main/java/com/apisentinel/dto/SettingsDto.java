package com.apisentinel.dto;

import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

public record SettingsDto(
        @NotNull @Valid Account account,
        @NotNull @Valid Notifications notifications,
        @NotNull @Valid Thresholds thresholds,
        @NotNull @Valid Monitoring monitoring
) {
    public record Account(
            @NotBlank @Size(max = 120) String name,
            @NotBlank @Email @Size(max = 255) String email,
            @Size(max = 120) String company,
            @NotBlank @Size(max = 64) String timezone
    ) {
    }

    public record Notifications(
            boolean email,
            boolean slack,
            @Size(max = 512) String slackWebhook,
            boolean sms,
            @Size(max = 32) String phone,
            boolean onIncidentOpened,
            boolean onIncidentResolved,
            boolean onDegraded,
            boolean weeklyReport
    ) {
    }

    public record Thresholds(
            @Min(50) @Max(30000) int latencyWarningMs,
            @Min(100) @Max(60000) int latencyCriticalMs,
            @Min(1) @Max(10) int consecutiveFailures,
            @DecimalMin("90.0") @DecimalMax("100.0") double uptimeTarget
    ) {
    }

    public record Monitoring(
            @Min(30) @Max(86400) int defaultIntervalSeconds,
            @Min(1000) @Max(30000) int defaultTimeoutMs,
            boolean followRedirects,
            @NotBlank @Size(max = 32) String region
    ) {
    }
}
