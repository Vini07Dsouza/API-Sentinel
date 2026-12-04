package com.apisentinel.entity;

import com.apisentinel.enums.AuthType;
import com.apisentinel.enums.HttpMethod;
import com.apisentinel.enums.MonitorStatus;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.PrePersist;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.LocalDateTime;
import java.util.UUID;

@Entity
@Table(
        name = "api_endpoints",
        indexes = {
                @Index(name = "idx_endpoint_enabled_deleted", columnList = "enabled, deleted_at"),
                @Index(name = "idx_endpoint_last_checked", columnList = "last_checked_at"),
                @Index(name = "idx_endpoint_created", columnList = "created_at")
        }
)
@Getter
@Setter
@NoArgsConstructor
public class ApiEndpoint {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    @Column(name = "id", nullable = false, updatable = false, columnDefinition = "char(36)")
    private UUID id;

    @Column(name = "name", nullable = false, length = 120)
    private String name;

    @Column(name = "url", nullable = false, length = 2048)
    private String url;

    @Enumerated(EnumType.STRING)
    @Column(name = "http_method", nullable = false, length = 10)
    private HttpMethod method = HttpMethod.GET;

    @Column(name = "monitoring_interval_seconds", nullable = false)
    private Integer intervalSeconds = 60;

    @Column(name = "timeout_ms", nullable = false)
    private Integer timeoutMs = 10000;

    @Column(name = "expected_status_code", nullable = false)
    private Integer expectedStatusCode = 200;

    @Column(name = "description", length = 1000)
    private String description;

    @Column(name = "headers_json", columnDefinition = "TEXT")
    private String headersJson;

    @Enumerated(EnumType.STRING)
    @Column(name = "auth_type", nullable = false, length = 20)
    private AuthType authType = AuthType.NONE;

    @Column(name = "auth_username", length = 255)
    private String authUsername;

    /** Encrypted bearer token or basic-auth password. Never returned by the API. */
    @Column(name = "auth_secret", length = 4096)
    private String authSecret;

    @Column(name = "api_key_header", length = 255)
    private String apiKeyHeader;

    /** Encrypted API key value. Never returned by the API. */
    @Column(name = "api_key_value", length = 4096)
    private String apiKeyValue;

    @Column(name = "enabled", nullable = false)
    private boolean enabled = true;

    @Enumerated(EnumType.STRING)
    @Column(name = "last_status", nullable = false, length = 20)
    private MonitorStatus lastStatus = MonitorStatus.PENDING;

    @Column(name = "last_response_ms")
    private Long lastResponseMs;

    @Column(name = "last_status_code")
    private Integer lastStatusCode;

    @Column(name = "last_checked_at")
    private LocalDateTime lastCheckedAt;

    @Column(name = "last_error", length = 1000)
    private String lastError;

    @Column(name = "consecutive_failures", nullable = false)
    private int consecutiveFailures = 0;

    @Column(name = "created_at", nullable = false, updatable = false)
    private LocalDateTime createdAt;

    @Column(name = "updated_at", nullable = false)
    private LocalDateTime updatedAt;

    /** Soft delete marker. Monitoring history and incidents remain archived. */
    @Column(name = "deleted_at")
    private LocalDateTime deletedAt;

    @Version
    @Column(name = "version")
    private Long version;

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

    public boolean isDeleted() {
        return deletedAt != null;
    }
}
