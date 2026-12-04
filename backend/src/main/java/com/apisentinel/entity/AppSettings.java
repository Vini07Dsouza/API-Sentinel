package com.apisentinel.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.LocalDateTime;

/**
 * Single-row workspace settings. Monitoring defaults and alert thresholds are used by the
 * monitoring engine, so they are persisted server-side rather than in the browser.
 */
@Entity
@Table(name = "app_settings")
@Getter
@Setter
@NoArgsConstructor
public class AppSettings {

    @Id
    @Column(name = "id", nullable = false)
    private Long id = 1L;

    @Column(name = "account_name", nullable = false, length = 120)
    private String accountName = "API Sentinel Operator";

    @Column(name = "account_email", nullable = false, length = 255)
    private String accountEmail = "operator@api-sentinel.local";

    @Column(name = "account_company", nullable = false, length = 120)
    private String accountCompany = "";

    @Column(name = "account_timezone", nullable = false, length = 64)
    private String accountTimezone = "UTC";

    @Column(name = "notify_email", nullable = false)
    private boolean notifyEmail = true;

    @Column(name = "notify_slack", nullable = false)
    private boolean notifySlack = false;

    @Column(name = "slack_webhook", nullable = false, length = 512)
    private String slackWebhook = "";

    @Column(name = "notify_sms", nullable = false)
    private boolean notifySms = false;

    @Column(name = "phone", nullable = false, length = 32)
    private String phone = "";

    @Column(name = "on_incident_opened", nullable = false)
    private boolean onIncidentOpened = true;

    @Column(name = "on_incident_resolved", nullable = false)
    private boolean onIncidentResolved = true;

    @Column(name = "on_degraded", nullable = false)
    private boolean onDegraded = true;

    @Column(name = "weekly_report", nullable = false)
    private boolean weeklyReport = false;

    @Column(name = "latency_warning_ms", nullable = false)
    private int latencyWarningMs = 800;

    @Column(name = "latency_critical_ms", nullable = false)
    private int latencyCriticalMs = 2500;

    @Column(name = "consecutive_failures", nullable = false)
    private int consecutiveFailures = 1;

    @Column(name = "uptime_target", nullable = false)
    private double uptimeTarget = 99.5;

    @Column(name = "default_interval_seconds", nullable = false)
    private int defaultIntervalSeconds = 60;

    @Column(name = "default_timeout_ms", nullable = false)
    private int defaultTimeoutMs = 10000;

    @Column(name = "follow_redirects", nullable = false)
    private boolean followRedirects = true;

    @Column(name = "region", nullable = false, length = 32)
    private String region = "eu-west";

    @Column(name = "created_at", nullable = false, updatable = false)
    private LocalDateTime createdAt;

    @Column(name = "updated_at", nullable = false)
    private LocalDateTime updatedAt;

    @PrePersist
    void onCreate() {
        LocalDateTime now = LocalDateTime.now();
        if (createdAt == null) {
            createdAt = now;
        }
        updatedAt = now;
    }

    @PreUpdate
    void onUpdate() {
        updatedAt = LocalDateTime.now();
    }
}
