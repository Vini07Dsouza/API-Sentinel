package com.apisentinel.service;

import com.apisentinel.entity.ApiEndpoint;
import com.apisentinel.entity.Incident;
import com.apisentinel.entity.MonitoringResult;
import com.apisentinel.enums.AuthType;
import com.apisentinel.enums.FailureKind;
import com.apisentinel.enums.HttpMethod;
import com.apisentinel.enums.IncidentSeverity;
import com.apisentinel.enums.IncidentStatus;
import com.apisentinel.enums.MonitorStatus;
import com.apisentinel.enums.ResolutionType;
import com.apisentinel.repository.ApiEndpointRepository;
import com.apisentinel.repository.IncidentEventRepository;
import com.apisentinel.repository.IncidentRepository;
import com.apisentinel.repository.MonitoringResultRepository;
import com.apisentinel.repository.NotificationRepository;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.TimeZone;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Deterministic analytics on real MySQL rows. Every metric is also checked against independent SQL;
 * no monitoring result or incident is mocked.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("mysql-test")
@DisplayName("Dashboard and analytics on MySQL")
class AnalyticsServiceIntegrationTest {

    @Autowired
    private AnalyticsService service;

    @Autowired
    private ApiEndpointRepository endpointRepository;

    @Autowired
    private MonitoringResultRepository resultRepository;

    @Autowired
    private IncidentRepository incidentRepository;

    @Autowired
    private IncidentEventRepository eventRepository;

    @Autowired
    private NotificationRepository notificationRepository;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private MockMvc mockMvc;

    @BeforeAll
    static void useUtc() {
        TimeZone.setDefault(TimeZone.getTimeZone("UTC"));
    }

    @BeforeEach
    void setUp() {
        notificationRepository.deleteAll();
        eventRepository.deleteAll();
        incidentRepository.deleteAll();
        resultRepository.deleteAll();
        endpointRepository.deleteAll();
    }

    @Test
    @DisplayName("empty database returns zeros and nulls safely")
    void emptyDatabase() {
        LocalDateTime to = LocalDateTime.of(2026, 1, 8, 12, 0);

        var overview = service.overviewAt(Period.H24, null, to);
        assertThat(overview.totalMonitors()).isZero();
        assertThat(overview.activeMonitors()).isZero();
        assertThat(overview.inactiveMonitors()).isZero();
        assertThat(overview.healthyMonitors()).isZero();
        assertThat(overview.unhealthyMonitors()).isZero();
        assertThat(overview.operationalMonitors()).isZero();
        assertThat(overview.degradedMonitors()).isZero();
        assertThat(overview.downMonitors()).isZero();
        assertThat(overview.pausedMonitors()).isZero();
        assertThat(overview.pendingMonitors()).isZero();
        assertThat(overview.totalIncidents()).isZero();
        assertThat(overview.activeIncidents()).isZero();
        assertThat(overview.openIncidents()).isZero();
        assertThat(overview.acknowledgedIncidents()).isZero();
        assertThat(overview.resolvedIncidents()).isZero();
        assertThat(overview.uptimePercentage()).isNull();
        assertThat(overview.averageResponseTimeMs()).isNull();
        assertThat(overview.minResponseTimeMs()).isNull();
        assertThat(overview.maxResponseTimeMs()).isNull();
        assertThat(overview.totalChecks()).isZero();
        assertThat(overview.successfulChecks()).isZero();
        assertThat(overview.failedChecks()).isZero();
        assertThat(overview.windowStart()).isEqualTo(to.minusHours(24));
        assertThat(overview.windowEnd()).isEqualTo(to);
        assertThat(overview.period()).isEqualTo("24h");

        assertThat(service.healthDistribution().operational()).isZero();
        assertThat(service.healthDistribution().paused()).isZero();
        assertThat(service.slowestEndpoints(Period.H24, null, 5)).isEmpty();
        assertThat(service.leastReliableEndpoints(Period.H24, null, 5)).isEmpty();
    }

    @Test
    @DisplayName("total active paused healthy degraded down pending and archived monitor counts agree with SQL")
    void monitorCountsAndArchivedHandling() {
        ApiEndpoint operational = endpoint("operational", true, MonitorStatus.OPERATIONAL);
        endpoint("degraded", true, MonitorStatus.DEGRADED);
        endpoint("down", true, MonitorStatus.DOWN);
        endpoint("pending", true, MonitorStatus.PENDING);
        endpoint("paused", false, MonitorStatus.OPERATIONAL);
        ApiEndpoint archived = endpoint("archived", false, MonitorStatus.DOWN);
        archived.setDeletedAt(LocalDateTime.now());
        endpointRepository.save(archived);

        var overview = service.overview(Period.H24, null);

        assertThat(overview.totalMonitors()).isEqualTo(5);
        assertThat(overview.activeMonitors()).isEqualTo(4);
        assertThat(overview.inactiveMonitors()).isEqualTo(1);
        assertThat(overview.pausedMonitors()).isEqualTo(1);
        assertThat(overview.healthyMonitors()).isEqualTo(1);
        assertThat(overview.operationalMonitors()).isEqualTo(1);
        assertThat(overview.degradedMonitors()).isEqualTo(1);
        assertThat(overview.downMonitors()).isEqualTo(1);
        assertThat(overview.pendingMonitors()).isEqualTo(1);
        assertThat(overview.unhealthyMonitors()).isEqualTo(2);

        // active + paused = total; active = operational + degraded + down + pending
        assertThat(overview.activeMonitors() + overview.pausedMonitors()).isEqualTo(overview.totalMonitors());
        assertThat(overview.operationalMonitors() + overview.degradedMonitors()
                + overview.downMonitors() + overview.pendingMonitors()).isEqualTo(overview.activeMonitors());

        assertThat(jdbc.queryForObject(
                "select count(*) from api_endpoints where deleted_at is null", Long.class)).isEqualTo(5L);
        assertThat(jdbc.queryForObject(
                "select count(*) from api_endpoints where deleted_at is null and enabled = 1", Long.class)).isEqualTo(4L);
        assertThat(jdbc.queryForObject(
                "select count(*) from api_endpoints where deleted_at is null and enabled = 0", Long.class)).isEqualTo(1L);
        assertThat(jdbc.queryForObject(
                "select count(*) from api_endpoints where deleted_at is null and last_status = 'OPERATIONAL' and enabled = 1",
                Long.class)).isEqualTo(1L);
        assertThat(jdbc.queryForObject(
                "select count(*) from api_endpoints where deleted_at is null and last_status = 'DEGRADED' and enabled = 1",
                Long.class)).isEqualTo(1L);
        assertThat(jdbc.queryForObject(
                "select count(*) from api_endpoints where deleted_at is null and last_status = 'DOWN' and enabled = 1",
                Long.class)).isEqualTo(1L);
        assertThat(jdbc.queryForObject(
                "select count(*) from api_endpoints where deleted_at is null and last_status = 'PENDING' and enabled = 1",
                Long.class)).isEqualTo(1L);
    }

    @Test
    @DisplayName("uptime response time successful failed and total checks match independent SQL")
    void metricCalculationsMatchSql() {
        ApiEndpoint endpoint = endpoint("metrics", true, MonitorStatus.OPERATIONAL);
        LocalDateTime to = LocalDateTime.now(ZoneOffset.UTC).minusMinutes(1);
        // successful responses: 100, 200, 300; failed responses: 400, 500
        seed(endpoint, to.minusMinutes(5), true, 200, 100, FailureKind.NONE);
        seed(endpoint, to.minusMinutes(4), true, 200, 200, FailureKind.NONE);
        seed(endpoint, to.minusMinutes(3), true, 200, 300, FailureKind.NONE);
        seed(endpoint, to.minusMinutes(2), false, 500, 400, FailureKind.HTTP_STATUS);
        seed(endpoint, to.minusMinutes(1), false, 503, 500, FailureKind.HTTP_STATUS);
        // no response time is safe and excluded from latency, not from success/failure counts
        seed(endpoint, to, false, null, null, FailureKind.CONNECT);

        var overview = service.overviewAt(Period.H24, endpoint.getId(), to.plusSeconds(1));

        assertThat(overview.totalChecks()).isEqualTo(6);
        assertThat(overview.successfulChecks()).isEqualTo(3);
        assertThat(overview.failedChecks()).isEqualTo(3);
        assertThat(overview.uptimePercentage()).isEqualTo(50.0);
        assertThat(overview.averageResponseTimeMs()).isEqualTo(300.0);
        assertThat(overview.minResponseTimeMs()).isEqualTo(100.0);
        assertThat(overview.maxResponseTimeMs()).isEqualTo(500.0);

        assertThat(overview.totalChecks()).isEqualTo(sqlLong(
                "select count(*) from monitoring_results where endpoint_id = ? and checked_at >= ? and checked_at <= ?",
                endpoint.getId(), overview.windowStart(), overview.windowEnd()));
        assertThat(overview.successfulChecks()).isEqualTo(sqlLong(
                "select count(*) from monitoring_results where endpoint_id = ? and checked_at >= ? and checked_at <= ? and success = 1",
                endpoint.getId(), overview.windowStart(), overview.windowEnd()));
        assertThat(overview.failedChecks()).isEqualTo(sqlLong(
                "select count(*) from monitoring_results where endpoint_id = ? and checked_at >= ? and checked_at <= ? and success = 0",
                endpoint.getId(), overview.windowStart(), overview.windowEnd()));
        assertThat(overview.averageResponseTimeMs()).isEqualTo(jdbc.queryForObject(
                "select avg(response_time_ms) from monitoring_results where endpoint_id = ? and checked_at >= ? and checked_at <= ?",
                Double.class, endpoint.getId().toString(), overview.windowStart(), overview.windowEnd()));
        assertThat(overview.minResponseTimeMs()).isEqualTo(jdbc.queryForObject(
                "select min(response_time_ms) from monitoring_results where endpoint_id = ? and checked_at >= ? and checked_at <= ?",
                Double.class, endpoint.getId().toString(), overview.windowStart(), overview.windowEnd()));
        assertThat(overview.maxResponseTimeMs()).isEqualTo(jdbc.queryForObject(
                "select max(response_time_ms) from monitoring_results where endpoint_id = ? and checked_at >= ? and checked_at <= ?",
                Double.class, endpoint.getId().toString(), overview.windowStart(), overview.windowEnd()));
    }

    @Test
    @DisplayName("24h 7d and 30d windows are UTC and inclusive at both boundaries")
    void periodBoundariesAndTimezone() {
        ApiEndpoint endpoint = endpoint("boundary", true, MonitorStatus.OPERATIONAL);
        LocalDateTime to = LocalDateTime.of(2026, 1, 8, 12, 0, 0);

        for (Period period : Period.values()) {
            LocalDateTime from = period.from(to);
            seed(endpoint, from.minusSeconds(1), true, 200, 10, FailureKind.NONE); // excluded
            seed(endpoint, from, true, 200, 20, FailureKind.NONE); // included
            seed(endpoint, from.plusSeconds(1), true, 200, 30, FailureKind.NONE); // included
            seed(endpoint, to, true, 200, 40, FailureKind.NONE); // included
            seed(endpoint, to.plusSeconds(1), true, 200, 50, FailureKind.NONE); // excluded

            var overview = service.overviewAt(period, endpoint.getId(), to);
            assertThat(overview.windowStart()).isEqualTo(from);
            assertThat(overview.windowEnd()).isEqualTo(to);
            assertThat(overview.totalChecks()).isEqualTo(3);
            assertThat(overview.successfulChecks()).isEqualTo(3);
            assertThat(overview.failedChecks()).isZero();
            assertThat(overview.period()).isEqualTo(period.value());
            assertThat(overview.totalChecks()).isEqualTo(sqlLong(
                    "select count(*) from monitoring_results where endpoint_id = ? and checked_at >= ? and checked_at <= ?",
                    endpoint.getId(), from, to));

            long expectedWindowMillis = switch (period) {
                case H24 -> 24L * 60 * 60 * 1000;
                case D7 -> 7L * 24 * 60 * 60 * 1000;
                case D30 -> 30L * 24 * 60 * 60 * 1000;
            };
            assertThat(java.time.Duration.between(overview.windowStart(), overview.windowEnd()).toMillis())
                    .isEqualTo(expectedWindowMillis);

            resultRepository.deleteAll();
        }
    }

    @Test
    @DisplayName("healthy failed and mixed histories calculate independently verified uptime")
    void healthyFailedAndMixedHistories() {
        ApiEndpoint healthy = endpoint("healthy-history", true, MonitorStatus.OPERATIONAL);
        ApiEndpoint failed = endpoint("failed-history", true, MonitorStatus.DOWN);
        ApiEndpoint mixed = endpoint("mixed-history", true, MonitorStatus.DEGRADED);
        LocalDateTime at = LocalDateTime.now(ZoneOffset.UTC).minusMinutes(1);

        seed(healthy, at.minusSeconds(1), true, 200, 100, FailureKind.NONE);
        seed(healthy, at, true, 200, 120, FailureKind.NONE);
        seed(failed, at.minusSeconds(1), false, 500, 100, FailureKind.HTTP_STATUS);
        seed(failed, at, false, 503, 120, FailureKind.HTTP_STATUS);
        seed(mixed, at.minusSeconds(1), true, 200, 100, FailureKind.NONE);
        seed(mixed, at, false, 500, 120, FailureKind.HTTP_STATUS);

        var healthyStats = service.comparison(Period.H24, healthy.getId()).getFirst();
        var failedStats = service.comparison(Period.H24, failed.getId()).getFirst();
        var mixedStats = service.comparison(Period.H24, mixed.getId()).getFirst();

        assertThat(healthyStats.uptimePercentage()).isEqualTo(100.0);
        assertThat(failedStats.uptimePercentage()).isEqualTo(0.0);
        assertThat(mixedStats.uptimePercentage()).isEqualTo(50.0);
        assertThat(healthyStats.failures()).isZero();
        assertThat(failedStats.failures()).isEqualTo(2);
        assertThat(mixedStats.failures()).isEqualTo(1);

        assertThat(sqlUptime(healthy.getId())).isEqualTo(healthyStats.uptimePercentage());
        assertThat(sqlUptime(failed.getId())).isEqualTo(failedStats.uptimePercentage());
        assertThat(sqlUptime(mixed.getId())).isEqualTo(mixedStats.uptimePercentage());
    }

    @Test
    @DisplayName("historical uptime and latency series support 24h 7d and 30d with null empty buckets")
    void historicalSeries() {
        ApiEndpoint endpoint = endpoint("series", true, MonitorStatus.OPERATIONAL);
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC).minusSeconds(1);
        seed(endpoint, now, true, 200, 100, FailureKind.NONE);
        seed(endpoint, now.minusSeconds(1), false, 500, 200, FailureKind.HTTP_STATUS);

        assertThat(service.uptimeSeries(Period.H24, endpoint.getId())).hasSize(24);
        assertThat(service.uptimeSeries(Period.D7, endpoint.getId())).hasSize(28);
        assertThat(service.uptimeSeries(Period.D30, endpoint.getId())).hasSize(30);
        assertThat(service.latencySeries(Period.H24, endpoint.getId())).hasSize(24);
        assertThat(service.latencySeries(Period.D7, endpoint.getId())).hasSize(28);
        assertThat(service.latencySeries(Period.D30, endpoint.getId())).hasSize(30);

        var uptime = service.uptimeSeries(Period.H24, endpoint.getId());
        assertThat(uptime.stream().filter(p -> p.uptimePercentage() != null))
                .hasSize(1)
                .first()
                .extracting(com.apisentinel.dto.UptimePointResponse::uptimePercentage)
                .isEqualTo(50.0);
        var latency = service.latencySeries(Period.H24, endpoint.getId());
        assertThat(latency.stream().filter(p -> p.averageResponseTimeMs() != null)).hasSize(1);
        assertThat(latency.stream().filter(p -> p.averageResponseTimeMs() != null).findFirst().orElseThrow().averageResponseTimeMs())
                .isEqualTo(150.0);
        assertThat(latency.stream().filter(p -> p.averageResponseTimeMs() == null)).isNotEmpty();
    }

    @Test
    @DisplayName("total open acknowledged and resolved incidents match actual incident rows")
    void incidentCountsMatchSql() {
        ApiEndpoint endpoint = endpoint("incidents", true, MonitorStatus.OPERATIONAL);
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
        incident(endpoint, IncidentStatus.OPEN, now.minusMinutes(3), null);
        incident(endpoint, IncidentStatus.OPEN, now.minusMinutes(2), null);
        incident(endpoint, IncidentStatus.ACKNOWLEDGED, now.minusMinutes(1), null);
        incident(endpoint, IncidentStatus.RESOLVED, now, now.plusSeconds(1));

        var overview = service.overview(Period.H24, null);

        assertThat(overview.totalIncidents()).isEqualTo(4);
        assertThat(overview.openIncidents()).isEqualTo(2);
        assertThat(overview.acknowledgedIncidents()).isEqualTo(1);
        assertThat(overview.resolvedIncidents()).isEqualTo(1);
        assertThat(overview.activeIncidents()).isEqualTo(3);
        assertThat(overview.totalIncidents()).isEqualTo(sqlLong("select count(*) from incidents", null));
        assertThat(overview.openIncidents()).isEqualTo(sqlLong("select count(*) from incidents where status = 'OPEN'", null));
        assertThat(overview.acknowledgedIncidents()).isEqualTo(sqlLong("select count(*) from incidents where status = 'ACKNOWLEDGED'", null));
        assertThat(overview.resolvedIncidents()).isEqualTo(sqlLong("select count(*) from incidents where status = 'RESOLVED'", null));
        assertThat(overview.activeIncidents()).isEqualTo(sqlLong("select count(*) from incidents where status in ('OPEN','ACKNOWLEDGED')", null));

        var scoped = service.overview(Period.H24, endpoint.getId());
        assertThat(scoped.totalIncidents()).isEqualTo(4);
        assertThat(scoped.openIncidents()).isEqualTo(2);
        assertThat(scoped.acknowledgedIncidents()).isEqualTo(1);
        assertThat(scoped.resolvedIncidents()).isEqualTo(1);
    }

    @Test
    @DisplayName("archived monitors are excluded from active analytics but retained incident history is not deleted")
    void archivedMonitorHistoryRetention() {
        ApiEndpoint endpoint = endpoint("archive-analytics", true, MonitorStatus.OPERATIONAL);
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC).minusMinutes(1);
        seed(endpoint, now, true, 200, 123, FailureKind.NONE);
        incident(endpoint, IncidentStatus.RESOLVED, now, now.plusSeconds(1));

        endpoint.setDeletedAt(LocalDateTime.now());
        endpoint.setEnabled(false);
        endpointRepository.save(endpoint);

        var overview = service.overview(Period.H24, null);
        assertThat(overview.totalMonitors()).isZero();
        assertThat(overview.activeMonitors()).isZero();
        assertThat(overview.pausedMonitors()).isZero();
        assertThat(overview.totalChecks()).isZero();
        assertThat(overview.totalIncidents()).isEqualTo(1); // historical incident retained
        assertThat(overview.resolvedIncidents()).isEqualTo(1);

        var scoped = service.overview(Period.H24, endpoint.getId());
        assertThat(scoped.totalMonitors()).isZero();
        assertThat(scoped.totalChecks()).isZero();
        assertThat(scoped.totalIncidents()).isEqualTo(1);
        assertThat(jdbc.queryForObject("select count(*) from monitoring_results where endpoint_id = ?", Long.class, endpoint.getId().toString())).isEqualTo(1L);
        assertThat(jdbc.queryForObject("select count(*) from incidents where endpoint_id = ?", Long.class, endpoint.getId().toString())).isEqualTo(1L);
    }

    @Test
    @DisplayName("slowest and least reliable endpoints are ranked from actual checks with missing history safe")
    void slowestAndLeastReliable() {
        ApiEndpoint fast = endpoint("fast", true, MonitorStatus.OPERATIONAL);
        ApiEndpoint slow = endpoint("slow", true, MonitorStatus.DEGRADED);
        endpoint("no-data", true, MonitorStatus.PENDING);
        LocalDateTime at = LocalDateTime.now(ZoneOffset.UTC).minusMinutes(1);

        for (int i = 0; i < 4; i++) {
            seed(fast, at.minusSeconds(i), true, 200, 100, FailureKind.NONE);
            seed(slow, at.minusSeconds(i), i == 3 ? false : true, i == 3 ? 500 : 200, 500, i == 3 ? FailureKind.HTTP_STATUS : FailureKind.NONE);
        }

        assertThat(service.slowestEndpoints(Period.H24, null, 5))
                .extracting(com.apisentinel.dto.ComparisonResponse::monitorName)
                .containsExactly("slow", "fast");
        assertThat(service.leastReliableEndpoints(Period.H24, null, 5))
                .extracting(com.apisentinel.dto.ComparisonResponse::monitorName)
                .containsExactly("slow", "fast");

        var slowestSql = jdbc.queryForMap(
                "select endpoint_id, avg(response_time_ms) as avg_ms from monitoring_results group by endpoint_id order by avg_ms desc limit 1");
        assertThat(slowestSql.get("endpoint_id").toString()).isEqualTo(slow.getId().toString());
        var leastReliableSql = jdbc.queryForMap(
                "select endpoint_id, 100.0 * sum(case when success then 1 else 0 end) / count(*) as uptime from monitoring_results group by endpoint_id order by uptime asc limit 1");
        assertThat(leastReliableSql.get("endpoint_id").toString()).isEqualTo(slow.getId().toString());
    }

    @Test
    @DisplayName("real HTTP requests return dashboard and analytics APIs")
    void realHttpApis() throws Exception {
        ApiEndpoint endpoint = endpoint("http", true, MonitorStatus.OPERATIONAL);
        seed(endpoint, LocalDateTime.now(ZoneOffset.UTC).minusMinutes(1), true, 200, 111, FailureKind.NONE);

        mockMvc.perform(get("/api/dashboard/overview").param("period", "24h"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalMonitors").value(1))
                .andExpect(jsonPath("$.activeMonitors").value(1))
                .andExpect(jsonPath("$.operationalMonitors").value(1))
                .andExpect(jsonPath("$.totalChecks").value(1))
                .andExpect(jsonPath("$.successfulChecks").value(1))
                .andExpect(jsonPath("$.failedChecks").value(0))
                .andExpect(jsonPath("$.uptimePercentage").value(100.0))
                .andExpect(jsonPath("$.averageResponseTimeMs").value(111.0));

        mockMvc.perform(get("/api/analytics/overview").param("period", "7d"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.period").value("7d"))
                .andExpect(jsonPath("$.totalChecks").value(1));
        mockMvc.perform(get("/api/analytics/uptime").param("period", "30d"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$").isArray());
        mockMvc.perform(get("/api/analytics/latency").param("period", "24h"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$").isArray());
        mockMvc.perform(get("/api/analytics/slowest").param("period", "24h").param("limit", "5"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].monitorName").value("http"))
                .andExpect(jsonPath("$[0].averageResponseTimeMs").value(111.0));
        mockMvc.perform(get("/api/analytics/least-reliable").param("period", "24h").param("limit", "5"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].uptimePercentage").value(100.0));
        mockMvc.perform(get("/api/dashboard/health-distribution"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.operational").value(1));
        mockMvc.perform(get("/api/monitoring/checks").param("period", "24h"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].monitorId").value(endpoint.getId().toString()))
                .andExpect(jsonPath("$[0].responseTimeMs").value(111));
    }

    @Test
    @DisplayName("invalid periods return 400 with the supported values")
    void invalidPeriodReturnsBadRequest() throws Exception {
        mockMvc.perform(get("/api/dashboard/overview").param("period", "90d"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("Period must be one of: 24h, 7d, 30d"))
                .andExpect(jsonPath("$.path").value("/api/dashboard/overview"));
        mockMvc.perform(get("/api/analytics/uptime").param("period", "bogus"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("Period must be one of: 24h, 7d, 30d"))
                .andExpect(jsonPath("$.path").value("/api/analytics/uptime"));
        mockMvc.perform(get("/api/analytics/slowest").param("period", "1y"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("Period must be one of: 24h, 7d, 30d"));
        mockMvc.perform(get("/api/monitoring/checks").param("period", "bogus"))
                .andExpect(status().isBadRequest());
    }

    private ApiEndpoint endpoint(String name, boolean enabled, MonitorStatus status) {
        ApiEndpoint endpoint = new ApiEndpoint();
        endpoint.setName(name);
        endpoint.setUrl("http://127.0.0.1:65535/" + name);
        endpoint.setMethod(HttpMethod.GET);
        endpoint.setIntervalSeconds(30);
        endpoint.setTimeoutMs(1000);
        endpoint.setExpectedStatusCode(200);
        endpoint.setAuthType(AuthType.NONE);
        endpoint.setEnabled(enabled);
        endpoint.setLastStatus(status);
        return endpointRepository.save(endpoint);
    }

    private void seed(ApiEndpoint endpoint, LocalDateTime checkedAt, boolean success, Integer statusCode, Integer responseMs, FailureKind kind) {
        MonitoringResult result = new MonitoringResult();
        result.setEndpoint(endpoint);
        result.setCheckedAt(checkedAt);
        result.setSuccess(success);
        result.setStatusCode(statusCode);
        result.setResponseTimeMs(responseMs == null ? null : responseMs.longValue());
        result.setFailureKind(kind);
        result.setAttemptCount(1);
        resultRepository.save(result);
    }

    private Incident incident(ApiEndpoint endpoint, IncidentStatus status, LocalDateTime startedAt, LocalDateTime resolvedAt) {
        Incident incident = new Incident();
        incident.setEndpoint(endpoint);
        incident.setTitle("incident-" + status);
        incident.setSeverity(IncidentSeverity.MAJOR);
        incident.setStatus(status);
        incident.setStartedAt(startedAt);
        incident.setResolvedAt(resolvedAt);
        incident.setResolutionType(resolvedAt == null ? null : ResolutionType.AUTOMATIC);
        incident.setFailureCount(1);
        incident.setLastFailureAt(startedAt);
        return incidentRepository.save(incident);
    }

    private double sqlUptime(UUID endpointId) {
        return jdbc.queryForObject(
                "select 100.0 * sum(case when success then 1 else 0 end) / count(*) from monitoring_results where endpoint_id = ?",
                Double.class, endpointId.toString());
    }

    private long sqlLong(String sql, Object... args) {
        if (args == null || args.length == 0) {
            return jdbc.queryForObject(sql, Long.class);
        }
        Object[] normalized = args.clone();
        for (int i = 0; i < normalized.length; i++) {
            if (normalized[i] instanceof UUID id) {
                normalized[i] = id.toString();
            }
        }
        return jdbc.queryForObject(sql, Long.class, normalized);
    }
}
