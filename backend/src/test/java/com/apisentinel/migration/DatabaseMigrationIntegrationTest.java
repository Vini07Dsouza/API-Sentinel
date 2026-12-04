package com.apisentinel.migration;

import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.output.MigrateResult;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.core.io.ClassPathResource;

import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Exercises the real Flyway migrations against the isolated MySQL test schema.
 *
 * <p>These tests are destructive by design (they drop and recreate the schema), so they only run
 * when {@code -Dmigration.tests=true} is passed. A hard guard refuses to touch any database whose
 * name is not exactly {@code api_sentinel_test}; the production {@code api_sentinel} schema is
 * never referenced.
 */
@EnabledIfSystemProperty(named = "migration.tests", matches = "true")
@DisplayName("Flyway migrations on the isolated MySQL schema")
class DatabaseMigrationIntegrationTest {

    private static final String EXPECTED_DATABASE = "api_sentinel_test";

    private static final String URL = System.getProperty(
            "migration.test.db.url",
            "jdbc:mysql://localhost:3306/api_sentinel_test"
                    + "?useSSL=false&allowPublicKeyRetrieval=true&serverTimezone=UTC&characterEncoding=utf8");
    private static final String USER = System.getProperty("migration.test.db.username", "root");
    private static final String PASSWORD = System.getProperty("migration.test.db.password", "");

    private static final Pattern DATABASE_NAME = Pattern.compile("^jdbc:mysql://[^/]+/([^?;]+)");

    private static boolean guardPassed;

    @BeforeAll
    static void guardIsolatedDatabase() throws SQLException {
        String configured = databaseName(URL);
        assertThat(configured)
                .as("migration tests may only run against the isolated %s schema", EXPECTED_DATABASE)
                .isEqualTo(EXPECTED_DATABASE);

        try (Connection connection = open();
             Statement statement = connection.createStatement();
             ResultSet result = statement.executeQuery("select database()")) {
            assertThat(result.next()).isTrue();
            assertThat(result.getString(1))
                    .as("connected schema must be %s", EXPECTED_DATABASE)
                    .isEqualTo(EXPECTED_DATABASE);
        }
        guardPassed = true;
    }

    @AfterAll
    static void leaveSchemaMigrated() {
        if (!guardPassed) {
            return;
        }
        guardedClean();
        flyway().migrate();
    }

    @Test
    @DisplayName("fresh schema migrates V1-V3 and creates every table and index")
    void freshSchemaMigratesToLatestVersion() throws SQLException {
        guardedClean();

        MigrateResult result = flyway().migrate();

        assertThat(result.migrationsExecuted).isEqualTo(3);
        assertThat(result.targetSchemaVersion).isEqualTo("3");
        assertThat(tableNames()).contains(
                "api_endpoints",
                "app_settings",
                "incidents",
                "incident_events",
                "monitoring_results",
                "notifications",
                "flyway_schema_history");
        assertThat(indexNames("api_endpoints"))
                .contains("uq_active_endpoint_url_method",
                        "idx_endpoint_enabled_deleted",
                        "idx_endpoint_last_checked",
                        "idx_endpoint_created");
        assertThat(columnNames("api_endpoints")).contains("active_url_method_hash");
        assertThat(migrationHistory())
                .containsExactly("1|SQL", "2|SQL", "3|SQL");
        assertThat(successfulMigrationCount()).isEqualTo(3);
    }

    @Test
    @DisplayName("running migrate again is a no-op")
    void secondMigrateIsNoOp() {
        guardedClean();
        flyway().migrate();

        MigrateResult second = flyway().migrate();

        assertThat(second.migrationsExecuted).isZero();
        assertThat(flyway().info().current().getVersion().toString()).isEqualTo("3");
        assertThat(successfulMigrationCount()).isEqualTo(3);
    }

    @Test
    @DisplayName("an existing Hibernate schema is baselined and adopted without losing data")
    void legacySchemaIsAdoptedWithoutDataLoss() throws SQLException {
        guardedClean();
        executeBaselineSchema();
        insertEndpoint("legacy-monitor", "http://127.0.0.1:65535/legacy", "GET", null);
        assertThat(tableCount("api_endpoints")).isEqualTo(1);
        assertThat(tableNames()).doesNotContain("flyway_schema_history");

        MigrateResult result = flyway().migrate();

        assertThat(result.targetSchemaVersion).isEqualTo("3");
        assertThat(tableCount("api_endpoints"))
                .as("baseline adoption must never delete existing rows")
                .isEqualTo(1);
        assertThat(columnNames("api_endpoints")).contains("active_url_method_hash");
        assertThat(indexNames("api_endpoints")).contains("uq_active_endpoint_url_method");
        assertThat(migrationHistory())
                .containsExactly("0|BASELINE", "1|SQL", "2|SQL", "3|SQL");

        // The migrated legacy schema is now protected by the database constraint.
        assertThatThrownBy(() -> insertEndpoint(
                "legacy-duplicate", "http://127.0.0.1:65535/legacy", "GET", null))
                .isInstanceOf(SQLException.class);
    }

    @Test
    @DisplayName("duplicate active data fails V3 without deletion and can be repaired and retried")
    void duplicateDataFailsV3AndCanBeRepaired() throws SQLException {
        guardedClean();
        Flyway toV2 = flyway("2");
        MigrateResult v2 = toV2.migrate();
        assertThat(v2.targetSchemaVersion).isEqualTo("2");
        assertThat(indexNames("api_endpoints")).doesNotContain("uq_active_endpoint_url_method");

        insertEndpoint("race-1", "http://127.0.0.1:65535/race", "GET", null);
        insertEndpoint("race-2", "http://127.0.0.1:65535/race", "GET", null);
        assertThat(tableCount("api_endpoints")).isEqualTo(2);

        Flyway latest = flyway();
        assertThatThrownBy(latest::migrate)
                .as("V3 must reject pre-existing duplicate active monitors")
                .hasStackTraceContaining("uq_active_endpoint_url_method");
        assertThat(indexNames("api_endpoints")).doesNotContain("uq_active_endpoint_url_method");
        assertThat(tableCount("api_endpoints"))
                .as("a failed migration must not delete or rewrite data")
                .isEqualTo(2);

        // Operator repairs the data (archives one duplicate), then retries.
        archive("race-2");
        latest.repair();
        MigrateResult retried = latest.migrate();

        assertThat(retried.targetSchemaVersion).isEqualTo("3");
        assertThat(indexNames("api_endpoints")).contains("uq_active_endpoint_url_method");
        assertThat(activeEndpointCount()).isEqualTo(1);
        assertThat(archivedEndpointCount()).isEqualTo(1);

        assertThatThrownBy(() -> insertEndpoint(
                "race-3", " HTTP://127.0.0.1:65535/RACE ", "GET", null))
                .as("URL matching is trimmed and case-insensitive on the generated hash")
                .isInstanceOf(SQLException.class);

        insertEndpoint("race-archived", "http://127.0.0.1:65535/race", "GET", LocalDateTime.now());
        insertEndpoint("race-post", "http://127.0.0.1:65535/race", "POST", null);
        assertThat(activeEndpointCount()).isEqualTo(2);
        assertThat(archivedEndpointCount()).isEqualTo(2);
    }

    @Test
    @DisplayName("monitoring results are never constrained and repeated checks persist")
    void monitoringResultsAllowRepeatedChecks() throws SQLException {
        guardedClean();
        flyway().migrate();
        insertEndpoint("results-monitor", "http://127.0.0.1:65535/results", "GET", null);

        for (int i = 0; i < 25; i++) {
            insertResult("results-monitor", LocalDateTime.now());
        }

        assertThat(tableCount("monitoring_results")).isEqualTo(25);
    }

    // ---------------------------------------------------------------------------------------------

    private static Flyway flyway() {
        return flyway(null);
    }

    private static Flyway flyway(String target) {
        var configuration = Flyway.configure()
                .dataSource(URL, USER, PASSWORD)
                .locations("classpath:db/migration")
                .cleanDisabled(false)
                .baselineOnMigrate(true)
                .baselineVersion("0")
                .validateOnMigrate(true);
        if (target != null) {
            configuration = configuration.target(target);
        }
        return configuration.load();
    }

    private static void guardedClean() {
        assertThat(databaseName(URL))
                .as("refusing to clean a database that is not %s", EXPECTED_DATABASE)
                .isEqualTo(EXPECTED_DATABASE);
        try (Connection connection = open();
             Statement statement = connection.createStatement();
             ResultSet result = statement.executeQuery("select database()")) {
            assertThat(result.next()).isTrue();
            assertThat(result.getString(1)).isEqualTo(EXPECTED_DATABASE);
        } catch (SQLException ex) {
            throw new IllegalStateException("Could not verify the isolated test schema", ex);
        }
        flyway().clean();
    }

    private static void executeBaselineSchema() {
        String sql;
        try {
            sql = new ClassPathResource("db/migration/V1__baseline_schema.sql")
                    .getContentAsString(StandardCharsets.UTF_8);
        } catch (Exception ex) {
            throw new IllegalStateException("Could not read the baseline migration", ex);
        }
        try (Connection connection = open(); Statement statement = connection.createStatement()) {
            for (String raw : stripComments(sql).split(";")) {
                if (!raw.isBlank()) {
                    statement.execute(raw);
                }
            }
        } catch (SQLException ex) {
            throw new IllegalStateException("Could not create the legacy schema", ex);
        }
    }

    private static String stripComments(String raw) {
        StringBuilder builder = new StringBuilder();
        for (String line : raw.split("\n")) {
            String trimmed = line.trim();
            if (!trimmed.startsWith("--")) {
                builder.append(line).append('\n');
            }
        }
        return builder.toString().trim();
    }

    private static Connection open() throws SQLException {
        return DriverManager.getConnection(URL, USER, PASSWORD);
    }

    private static String databaseName(String jdbcUrl) {
        Matcher matcher = DATABASE_NAME.matcher(jdbcUrl);
        assertThat(matcher.find()).as("JDBC URL must include a database name: %s", jdbcUrl).isTrue();
        return matcher.group(1);
    }

    private static void insertEndpoint(String id, String url, String method, LocalDateTime deletedAt)
            throws SQLException {
        String sql = """
                insert into api_endpoints
                    (id, consecutive_failures, enabled, expected_status_code, monitoring_interval_seconds,
                     timeout_ms, created_at, updated_at, name, url, auth_type, http_method, last_status, deleted_at)
                values (?, 0, 1, 200, 60, 5000, now(6), now(6), ?, ?, 'NONE', ?, 'PENDING', ?)
                """;
        try (Connection connection = open();
             var statement = connection.prepareStatement(sql)) {
            statement.setString(1, id);
            statement.setString(2, "monitor-" + id);
            statement.setString(3, url);
            statement.setString(4, method);
            if (deletedAt == null) {
                statement.setNull(5, java.sql.Types.TIMESTAMP);
            } else {
                statement.setObject(5, deletedAt);
            }
            statement.executeUpdate();
        }
    }

    private static void insertResult(String endpointId, LocalDateTime checkedAt) throws SQLException {
        String sql = """
                insert into monitoring_results
                    (endpoint_id, checked_at, created_at, attempt_count, success, failure_kind,
                     status_code, response_time_ms)
                values (?, ?, now(6), 1, 1, 'NONE', 200, 42)
                """;
        try (Connection connection = open();
             var statement = connection.prepareStatement(sql)) {
            statement.setString(1, endpointId);
            statement.setObject(2, checkedAt);
            statement.executeUpdate();
        }
    }

    private static void archive(String endpointId) throws SQLException {
        try (Connection connection = open();
             var statement = connection.prepareStatement(
                     "update api_endpoints set deleted_at = now(6), enabled = 0 where id = ?")) {
            statement.setString(1, endpointId);
            assertThat(statement.executeUpdate()).isEqualTo(1);
        }
    }

    private static Set<String> tableNames() {
        return queryStrings("select table_name from information_schema.tables where table_schema = database()");
    }

    private static Set<String> columnNames(String table) {
        return queryStrings(
                "select column_name from information_schema.columns where table_schema = database() and table_name = ?",
                table);
    }

    private static Set<String> indexNames(String table) {
        return queryStrings(
                "select distinct index_name from information_schema.statistics "
                        + "where table_schema = database() and table_name = ?",
                table);
    }

    private static List<String> migrationHistory() {
        return queryList(
                "select version, type from flyway_schema_history order by installed_rank");
    }

    private static long successfulMigrationCount() {
        return queryLong("select count(*) from flyway_schema_history where success = 1");
    }

    private static long tableCount(String table) {
        return queryLong("select count(*) from " + table);
    }

    private static long activeEndpointCount() {
        return queryLong("select count(*) from api_endpoints where deleted_at is null");
    }

    private static long archivedEndpointCount() {
        return queryLong("select count(*) from api_endpoints where deleted_at is not null");
    }

    private static Set<String> queryStrings(String sql, String... parameters) {
        return new TreeSet<>(queryList(sql, parameters));
    }

    private static List<String> queryList(String sql, String... parameters) {
        try (Connection connection = open();
             var statement = connection.prepareStatement(sql)) {
            for (int i = 0; i < parameters.length; i++) {
                statement.setString(i + 1, parameters[i]);
            }
            try (ResultSet result = statement.executeQuery()) {
                boolean pair = result.getMetaData().getColumnCount() >= 2;
                List<String> values = new ArrayList<>();
                while (result.next()) {
                    values.add(pair
                            ? result.getString(1) + "|" + nullSafe(result.getString(2))
                            : result.getString(1));
                }
                return values;
            }
        } catch (SQLException ex) {
            throw new IllegalStateException("Query failed: " + sql, ex);
        }
    }

    private static String nullSafe(String value) {
        return value == null ? "" : value;
    }

    private static long queryLong(String sql) {
        try (Connection connection = open();
             Statement statement = connection.createStatement();
             ResultSet result = statement.executeQuery(sql)) {
            assertThat(result.next()).isTrue();
            return result.getLong(1);
        } catch (SQLException ex) {
            throw new IllegalStateException("Query failed: " + sql, ex);
        }
    }
}
