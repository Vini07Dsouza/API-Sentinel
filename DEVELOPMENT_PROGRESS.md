# Development Progress — API Sentinel

**Assessment date:** 2026-12-03  
**Last updated:** 2026-12-03 (Workstream 10 migrations, uniqueness, controller hardening, and full verification round)  
**Scope:** Backend source and configuration, MySQL connectivity, entities/repositories, REST APIs, monitoring engine, scheduling, Resilience4j, incidents, dashboard/analytics, frontend integration, Flyway migrations, database uniqueness, tests, build, and runtime.  
**Rule applied:** A workstream is marked `COMPLETED` only when the implementation exists **and** its relevant tests/runtime behaviour have been verified. Source files alone are not treated as completion.  
**Application code changes:** Phase 4 fixed four verified defects and added scheduler/request tests; user Phase 5 added non-retryable failure propagation, per-instance Resilience4j event consumers, and 11 MySQL-backed resilience integration tests; user Phase 6 added pessimistic incident locking, a paginated incident endpoint, acknowledgement/manual-resolution/manual-recovery/archive lifecycle notifications, and 10 MySQL-backed incident lifecycle integration tests; user Phase 7 added accurate database-driven dashboard/analytics metrics, explicit slowest/least-reliable endpoints, archived/paused handling, UTC window definitions, no-N+1 monitor uptime loading, and 10 MySQL-backed analytics integration tests; user Phase 8 completed the API-backed frontend integration (UTC mapping, real analytics hooks, monitor detail, incident/settings fields), added frontend mapper/routing tests, and fixed the first-save `409` on an empty `app_settings` table; Workstream 10 added Flyway V1–V3 migrations, a generated-hash unique index for active monitors, duplicate-race translation, settings/monitoring/notification HTTP tests, analytics/incident invalid-filter tests, and lint formatting cleanup. The exact file list is in §8.

> The repository does not contain a canonical ten-phase plan. This report uses the ten workstreams from the assessment request as the phase list. The user's Phase 4 scope includes both "real HTTP monitoring" and "scheduled monitoring"; therefore workstreams 4 and 5 are closed. The user's Phase 5 resilience scope is tracked as workstream 6 below and is also closed in this round. User Phase 6 is tracked as workstream 7 below and is also closed in this round. User Phase 7 is tracked as workstream 8 below and is also closed in this round. User Phase 8 is tracked as workstream 9 below and is also closed in this round. Workstream 10 hardening is closed in this round.

## 1. Executive summary

- **Verified completed workstreams:** **10 of 10**
- **Overall completion:** **100%** (10 ÷ 10)
- **Status mix:** 10 `COMPLETED`, 0 `IN PROGRESS`, 0 `BLOCKED`, 0 `NOT STARTED`

Phase 4 is complete on real evidence:

1. **Real HTTP engine** — configured methods, headers, auth and timeouts reach an actual server; DNS, connection, timeout, TLS, redirect, HTTP-status and circuit-open failures are classified and persisted with actionable messages. No mock results exist in production code.
2. **Scheduler** — one-second-tick runtime run proved interval-based dispatch, pause/resume, interval changes, archive suppression, in-flight non-overlap, and isolation of a failing monitor. The scheduler uses the real `@Scheduled` timer in the runtime demonstration; deterministic integration tests call the production `dispatchDueChecks()` directly.
3. **Single-row persistence** — retries produce one `MonitoringResult` per logical check. Runtime evidence: 9 healthy logical checks → 9 controlled-server requests → 9 result rows; 1 HTTP-status failure → 1 request → 1 result row.
4. **Tests** — the Phase 4 round ended with **85 tests, 0 failures, 0 errors, 0 skipped**, including 9 scheduler integration tests, 16 client tests (13 breaker/classification + 3 request-construction), 11 MySQL-backed resilience integration tests, 10 MySQL-backed incident lifecycle integration tests, 10 MySQL-backed analytics integration tests, and 1 MySQL-backed settings regression test. The final Workstream 10 suite is **116 tests, 0 failures, 0 errors, 10 skipped** (the two opt-in schema classes).
5. **Defects fixed** — runtime DNS failures were persisted as `INVALID_URL`; circuit-open results incorrectly recorded 1 attempt; concurrent fresh-database checks raced to insert the single `app_settings` row; a per-endpoint submission failure could abort the rest of a scheduler tick; the first settings save on an empty database returned `409` because the caller's transaction snapshot predated the row created in a nested transaction (fixed in user Phase 8).

User Phase 5 (document workstream 6) is now complete on real evidence:

- **Retry fault tolerance** — temporary connection failures and timeouts retried twice and persisted one row per logical check with `attemptCount=2`; the controlled server logged four HTTP attempts for two failed 500 checks.
- **Breaker lifecycle** — real runtime transitions `CLOSED → OPEN → HALF_OPEN → CLOSED` were observed; failed half-open probes reopened the breaker; OPEN scheduled checks made zero HTTP requests and persisted `CIRCUIT_OPEN` with `attemptCount=0`.
- **Non-retryable accounting** — HTTP 404 rows recorded `attemptCount=1` and two controlled-server attempts across two checks, while the breaker still reached `OPEN` and reported `NonRetryableCheckException` in its event history.
- **Manual and per-monitor isolation** — Check Now while OPEN made one real request and left the breaker OPEN; separate `endpoint-<monitorId>` breakers/retries stayed independent.
- **Observability** — dynamically created breakers/retries now receive per-instance event consumers, so `/actuator/circuitbreakerevents` and `/actuator/retryevents` contain state-transition and retry history instead of empty arrays.

User Phase 8 (document workstream 9) is now complete on real browser and API evidence:

- **Browser E2E** — installed Chrome 158 (CDP, no Playwright/Puppeteer) exercised the packaged backend and isolated MySQL through the Vite dev server at desktop 1440×900 and mobile 390×844. **59 screenshots** plus per-step API/DB assertions are in `C:\Users\dsouz\AppData\Local\Temp\opencode\phase8-evidence\results.json`.
- **Workflows** — monitor list/filter/search/create/detail/edit/pause/resume/Check Now/history/archive/SSRF error; incident list/filter/detail/acknowledge/note/resolve/timeline/navigation; notification list/unread/read/read-all/dismiss/navigation/error-recovery; settings defaults/validation/save/persist/thresholds/error-recovery; dashboard and analytics with real 24h/7d/30d APIs.
- **States** — loading, empty (including a fully truncated database), inline/server error, backend-down workspace error and Retry recovery were verified; `GET /api/settings` was confirmed not to create a row.
- **Defect fixed** — first `PUT /api/settings` on an empty database returned `409`; the singleton row is now created and read in a fresh transaction when a transaction is already active. A MySQL regression test covers it, and the packaged jar was rebuilt.
- **Gates** — `npx tsc --noEmit` passes; `npm test` passes 3 files / 16 tests; `npm run build` succeeds; backend suite passes 85/85 in this round. Lint was cleaned in Workstream 10 to exit 0 with 0 errors and 10 pre-existing warnings.

Workstream 10 is complete on real evidence:

- **Flyway migrations** — `flyway-core`/`flyway-mysql` 10.20.1 are configured in `backend/pom.xml`; `application.properties` defaults to `ddl-auto=validate`, enables Flyway with baseline-on-migrate at version `0`, and disables `clean`. `V1__baseline_schema.sql` adopts an existing Hibernate schema without data changes, `V2__add_active_monitor_unique_hash.sql` adds a stored generated `BINARY(32)` hash, and `V3__enforce_active_monitor_uniqueness.sql` adds `uq_active_endpoint_url_method`.
- **Database uniqueness** — one active monitor per normalized URL + HTTP method is enforced by MySQL; archived monitors hash to `NULL` and never conflict; repeated `monitoring_results` remain unrestricted. The service keeps the friendly `409` pre-check and translates the unique-index race into the same `ConflictException`.
- **Migration tests** — 5/5 gated tests prove fresh V1–V3 migration, no-op re-run, legacy-schema baseline adoption with data preservation, duplicate-data V3 failure followed by repair/retry, and unrestricted repeated results.
- **Uniqueness tests** — 5/5 gated tests prove concurrent-create single persistence with one `409`, archived re-creation, update collisions, direct database rejection, normalization (trim/case), and repeated results; the context runs with Hibernate `validate` against the migrated schema.
- **Controller hardening** — 7 settings HTTP tests, 7 monitoring HTTP tests, 5 notification HTTP tests, and invalid-period/invalid-filter HTTP cases in the analytics and incident suites; full backend suite is **116 tests, 0 failures, 0 errors, 10 skipped** (the two gated classes).
- **Runtime** — the packaged jar started against the Flyway-migrated `api_sentinel_test` with `JPA_DDL_AUTO=validate`; health was `UP`, settings GET/PUT returned 200, create returned 201, duplicate returned 409, a different method returned 201, archive returned 204, and recreation returned 201.
- **Browser regression** — a focused Phase 10 smoke passed settings defaults/save on an empty table, create, duplicate form `409`, archive, recreate, dashboard, analytics, incidents, and notifications on the migrated schema with no console errors or exceptions; 9 screenshots are in `phase10-evidence\screenshots`.
- **Gates** — `npx tsc --noEmit` exit 0; `npm test -- --run` 3 files / 16 tests; `npm run build` exit 0; `npm run lint` exit 0 with **0 errors and 10 pre-existing warnings** after approved formatting autofix. Post-format tsc/tests/build were re-run and pass. The packaged jar runtime flow is unchanged. No production `api_sentinel` schema was mounted or written; only `api_sentinel_test` was used.

## 2. Status summary

| # | Phase | Status | Verification outcome |
|---|---|---|---|
| 1 | Backend foundation and configuration | **COMPLETED** | Builds, starts on port 8080, `/actuator/health` = `UP`; Maven tests compile the full context. |
| 2 | MySQL database, entity model, and repositories | **COMPLETED** | Six tables, PKs, FKs, named indexes, and entity columns verified on MySQL; repository CRUD, cascade, soft-delete, and history-retention tests pass. |
| 3 | Monitor management REST API | **COMPLETED** | Create/list/view/edit/pause/resume/archive, interval/method/timeout, validation, duplicate `409`, SSRF blocking, real HTTP requests, and restart persistence verified. |
| 4 | Real-time monitoring engine (HTTP + scheduling) | **COMPLETED** | Backend tests pass in the current round; real scheduled and manual checks, all failure classes, retry single-row persistence, and the full create → MySQL → check → request → persist → history flow demonstrated against a logged local HTTP server. |
| 5 | Scheduled monitoring | **COMPLETED** (covered by Phase 4) | Real `@Scheduled` ticks, interval changes, pause/resume, archive suppression, concurrency non-overlap, and failing-monitor isolation verified. Incident de-duplication is verified in workstream 7. |
| 6 | Resilience4j retry and circuit breaker (user Phase 5) | **COMPLETED** | 13 client breaker/classification tests and 11 MySQL-backed resilience integration tests pass. Runtime proved retries, CLOSED → OPEN → HALF_OPEN → CLOSED, failed-probe reopen, OPEN rejection with zero HTTP attempts, non-retryable breaker accounting, manual bypass, per-monitor isolation, and populated actuator event history. |
| 7 | Incident management (user Phase 6) | **COMPLETED** | 10 MySQL-backed tests + packaged-jar runtime scenario proved threshold creation, exact-once deduplication under concurrency, automatic recovery, later independent failure, acknowledgement, manual resolution, notes/timeline, lifecycle notifications/read/dismiss, archive retention, filtering/pagination, and MySQL persistence. |
| 8 | Dashboard and analytics (user Phase 7) | **COMPLETED** | 10 MySQL-backed tests + packaged-jar runtime scenario proved accurate total/active/paused/healthy/degraded/down monitors, 24h/7d/30d UTC windows, uptime, avg/min/max response time, success/failure counts, historical series, total/open/acknowledged/resolved incidents, slowest/least-reliable endpoints, archived handling, empty data, no N+1, and independent SQL agreement. |
| 9 | Frontend integration (user Phase 8) | **COMPLETED** | Full Chrome E2E against the packaged backend + MySQL: monitor CRUD/pause/resume/Check Now/history/archive/validation, incident filters/acknowledge/notes/resolve/navigation, notification read/read-all/dismiss/navigation/error recovery, settings defaults/save/persist/thresholds/error recovery, real 24h/7d/30d dashboard/analytics APIs, responsive 390×844 layouts, and empty-database states. tsc, 16 tests, build, and 85 backend tests pass. |
| 10 | Tests, build, and runtime verification | **COMPLETED** | Flyway V1–V3 migrate fresh and legacy schemas (5/5 gated tests); a database unique index enforces one active monitor per normalized URL + method (5/5 gated tests incl. concurrency); settings/monitoring/notification HTTP hardening and invalid-filter tests pass; full backend suite **116 tests, 0 failures, 0 errors, 10 skipped**; frontend tsc/16 tests/build pass; `npm run lint` exit 0 with 0 errors and 10 pre-existing warnings; packaged-jar Flyway runtime and Phase 10 browser smoke pass on the migrated schema. |

## 3. Verification evidence

| Check | Command | Result |
|---|---|---|
| Development schema inspection (read-only) | `mysql -u root -D api_sentinel -e "SHOW TABLES; SELECT COUNT(*) ..."` | **PASS** — exactly six tables; post-Phase-4 recheck still shows all six tables with zero rows. The production database was never recreated, erased, or written to. |
| Dedicated test database | `CREATE DATABASE IF NOT EXISTS api_sentinel_test ...` | **PASS** — separate `api_sentinel_test` database used for all automated and manual writes. Reset before the runtime demo. |
| Backend clean test | `mvn test` with `TEST_DB_URL=...api_sentinel_test` | **PASS** — **116 tests, 0 failures, 0 errors, 10 skipped**. The 10 skipped tests are the two opt-in classes that require the migrated schema (`DatabaseMigrationIntegrationTest`, `MonitorUniquenessIntegrationTest`). Per-class reports are in `backend/target/surefire-reports`. |
| Flyway migration integration tests | `mvn test "-Dtest=DatabaseMigrationIntegrationTest" "-Dmigration.tests=true"` | **PASS** — 5/5 against the isolated `api_sentinel_test` schema with a hard database-name guard: fresh V1–V3 migration (3 executed, target 3, all tables/indexes), no-op re-run (0 executed), legacy baseline adoption (`0|BASELINE`, `1|SQL`, `2|SQL`, `3|SQL`) with existing data preserved, duplicate active data rejected at V3 without deletion then repaired/retried successfully, and repeated `monitoring_results` unrestricted. Log: `C:\Users\dsouz\AppData\Local\Temp\opencode\phase10-migration-tests.log`. |
| Database uniqueness integration tests | `mvn test "-Dtest=MonitorUniquenessIntegrationTest" "-Duniqueness.tests=true"` | **PASS** — 5/5 against the Flyway-migrated schema with Hibernate `validate`: concurrent creates persist exactly one monitor and the loser gets `409`; archived monitors never block recreation; update collisions are rejected without data loss; direct inserts are rejected by `uq_active_endpoint_url_method` including trimmed/case-normalized URLs; a different method and archived duplicates are allowed; 12 repeated monitoring results all persist. Log: `C:\Users\dsouz\AppData\Local\Temp\opencode\phase10-uniqueness-tests.log`. |
| Settings controller HTTP tests | `SettingsControllerHttpTest` (embedded Tomcat + MySQL) | **PASS** — 7 tests: defaults/no-row GET, first PUT creates one row, persistence, idempotent update, bean-validation `400`, malformed/missing `400`, nested nulls, and service-validation `400`. |
| Monitoring controller HTTP tests | `MonitoringControllerHttpTest` (embedded Tomcat + MySQL) | **PASS** — 7 tests: latest `204`/`404`, period filtering and PageResponse metadata, compatibility routes, page/size clamping, invalid periods `400`, archived bulk filtering with retained history, paused/unknown check `404`, and unknown history `404`. |
| Notification controller HTTP tests | `NotificationControllerHttpTest` (embedded Tomcat + MySQL) | **PASS** — 5 tests: empty list, mark-read persistence/`404`/invalid UUID `400`, read-all `204`, delete/`404`, and persisted fields/unread state. |
| Invalid period/filter HTTP regression | `AnalyticsServiceIntegrationTest` + `IncidentLifecycleIntegrationTest` | **PASS** — dashboard/analytics/monitoring invalid periods return `400` with `Period must be one of: 24h, 7d, 30d` and the correct path; incident invalid `status`, `severity`, `period`, and `monitorId` return `400` with parameter-specific messages. |
| Packaged-jar Flyway runtime | Packaged jar with `DB_URL=...api_sentinel_test`, `JPA_DDL_AUTO=validate`, `FLYWAY_ENABLED=true`, scheduler disabled, `ALLOW_PRIVATE_NETWORKS=true` | **PASS** — `/actuator/health` = `UP`; Flyway V1–V3 applied; settings GET returned defaults and PUT returned 200 with persisted values; create `201`, duplicate `409`, different method `201`, archive `204`, recreate `201`; evidence in `C:\Users\dsouz\AppData\Local\Temp\opencode\phase10-evidence\runtime-flow.json`. |
| Migrated schema inspection | `mysql -u root api_sentinel_test -e "..."` | **PASS** — `flyway_schema_history` contains only `V1`, `V2`, `V3` all successful; `api_endpoints.active_url_method_hash` is `binary(32)` `STORED GENERATED`; `uq_active_endpoint_url_method` is a unique BTREE index; final isolated state has 2 endpoint rows for the smoke URL (1 archived, 1 active) and 1 settings row. Evidence: `phase10-evidence\final-db-state.txt`. |
| Client tests | `mvn "-Dtest=MonitoringHttpClientCircuitBreakerTest,MonitoringHttpClientRequestTest" test` | **PASS** — 16/16: 13 breaker/classification tests (5xx retry, circuit states, DNS/TLS/timeout/connection, non-retryable status) and 3 request-construction tests (every configured HTTP method, custom headers, bearer/basic/API-key auth, redirects). |
| Scheduler integration tests | `mvn "-Dtest=MonitoringSchedulerTest" test` | **PASS** — 9/9 against MySQL and real `MockWebServer` endpoints: due-check execution/persistence, interval changes, pause/resume/archive, concurrent-tick non-overlap, failing-monitor isolation, retry single-row persistence, timeout persistence, manual independence, recovery. |
| Resilience integration tests | `mvn "-Dtest=MonitoringResilienceIntegrationTest" test` | **PASS** — 11/11 against MySQL: temporary-failure retry with one row, non-retryable HTTP 404 counted by the breaker, OPEN scheduled skip, HALF_OPEN probes/recovery/reopen, manual bypass, per-monitor isolation, concurrency, DNS/TLS classification, and non-empty actuator event history. |
| Incident lifecycle integration tests | `mvn "-Dtest=IncidentLifecycleIntegrationTest" test` | **PASS** — 10/10 against MySQL with real `MockWebServer` HTTP checks and MockMvc APIs: threshold creation, one open incident, automatic recovery, later independent failure, acknowledgement history, manual resolution, notes/timeline, notification generated/read/dismissed, archive retention, pagination/filtering, unpaged contract, and 4-way concurrent failure deduplication. |
| Packaged-jar incident runtime | `node phase6-runtime.cjs` (verification-only controlled server) | **PASS** — packaged jar `target/api-sentinel-backend-1.0.0.jar` (66,101,953 bytes), `api_sentinel_test`, `JPA_DDL_AUTO=update`, scheduler disabled for controlled checks, real HTTP 200/500 responses, `-Duser.timezone=UTC`; `failure=null`, all 10 `checks` true. Full API + SQL output: `C:\Users\dsouz\AppData\Local\Temp\opencode\phase6-runtime-evidence.json`. |
| Analytics integration tests | `mvn "-Dtest=AnalyticsServiceIntegrationTest" test` | **PASS** — 10/10 against MySQL with deterministic known timestamps/status codes/response times, real HTTP APIs, independent SQL comparisons, empty DB, healthy/failed/mixed histories, 24h/7d/30d inclusive boundaries, UTC, incident rows, archived/paused monitors, slowest/least-reliable ranking, and no N+1 loading. |
| Settings first-save regression test | `SettingsServiceIntegrationTest` (MySQL test profile) | **PASS** — 1/1: deletes the singleton row, performs the first `update()` on an empty database, verifies the persisted account/company/threshold values, and restores the prior row. |
| Packaged-jar analytics runtime | `node phase7-runtime.cjs` (packaged jar + `api_sentinel_test` + known SQL seed) | **PASS** - jar `target/api-sentinel-backend-1.0.0.jar` (66,105,453 bytes), MySQL 8.4.9, `-Duser.timezone=UTC`, `JPA_DDL_AUTO=update`, scheduler disabled, real API 200s; `failure=null`, all 6 `checks` true; `overviewMatchesIndependentSql=true` and `bulkCheckHistoryOneRequestNoNPlusOne=true`. Full API + SQL output: `C:\Users\dsouz\AppData\Local\Temp\opencode\phase7-runtime-evidence.json`. |
| Schema verification | `SchemaVerificationTest` against `api_sentinel_test` | **PASS** — Hibernate-generated schema has all six tables, 6 primary keys, 3 declared foreign keys, and all 12 named indexes with the declared column order. |
| Repository persistence | `RepositoryPersistenceTest` against `api_sentinel_test` | **PASS** — 4 tests: endpoint CRUD round-trip; soft delete hides the endpoint but retains history; incident-event cascade delete; ordered history/latest/count queries. |
| Service monitor lifecycle | `ApiEndpointServiceTest` against `api_sentinel_test` | **PASS** — 14 tests (including 7 parameterised SSRF cases). |
| HTTP controller suite | `ApiEndpointControllerHttpTest` with real embedded Tomcat and MySQL | **PASS** — 6 tests: full lifecycle, validation, duplicate `409`, SSRF `400`, archive history, missing `404`/bad UUID `400`. |
| Backend package | `mvn -q -DskipTests package` | **PASS** — `BUILD SUCCESS`; final executable `target/api-sentinel-backend-1.0.0.jar` (**66,856,776 bytes**, SHA-256 `9D96B1C62CB7E689A6EEBD5AA520C4892866F6B3484C28D68EE1367F9AC1BB22`), rebuilt from final Workstream 10 sources after the full test run. |
| Controlled HTTP endpoint | `node phase4-http-server.js 9099 phase4-requests.log` | **PASS** — local Node server logged method, path, headers and timestamp for every real request; used only for verification, not shipped in the app. |
| Phase 4 runtime backend | Packaged jar with `DB_URL=...api_sentinel_test`, `JPA_DDL_AUTO=update`, `MONITORING_SCHEDULER_ENABLED=true`, `MONITORING_SCHEDULER_DELAY_MS=1000`, `ALLOW_PRIVATE_NETWORKS=true`, `MONITORING_RETRY_ATTEMPTS=2`, `MONITORING_RETRY_DELAY_MS=100`, `APP_ENCRYPTION_KEY=phase4-runtime-demo-key` | **PASS** — `/actuator/health` = `UP`; no scheduler or monitoring errors in the application log. |
| Phase 5 controlled HTTP endpoint | `node phase5-server.js` with mode/counter control routes on port 8099 | **PASS** — real paths returned 200, 500, 404, slow responses and refused connections; `Connection: close` prevented stale keep-alive sockets from affecting HALF_OPEN probes. The server is verification-only and is not shipped in the app. |
| Phase 5 runtime backend | Packaged jar with `DB_URL=...api_sentinel_test`, `JPA_DDL_AUTO=update`, `MONITORING_SCHEDULER_ENABLED=true`, `MONITORING_SCHEDULER_DELAY_MS=1000`, `ALLOW_PRIVATE_NETWORKS=true`, retries `2`/`100ms`, breaker failure rate `50`, minimum calls `2`, open wait `10000ms`, window `2`, half-open calls `2`, `APP_ENCRYPTION_KEY=phase5-runtime-only-key`, JVM `-Duser.timezone=UTC` | **PASS** — `/actuator/health` = `UP`; real one-second scheduler ran throughout; no monitoring errors in the application log. |
| Runtime retry and CLOSED → OPEN | Two scheduled checks against `/resilience-fail` returning HTTP 500 | **PASS** — result ids 29 and 30: `HTTP_STATUS`, `attemptCount=2`, four controlled-server HTTP attempts; breaker `failureRate=100.0%`, `bufferedCalls=2`, `failedCalls=2`, `state=OPEN`. |
| Runtime OPEN rejection | Next due scheduled check while the breaker was OPEN | **PASS** — result id 31: `CIRCUIT_OPEN`, `attemptCount=0`, no status code or response time, message `Circuit breaker is open; check skipped until the recovery window elapses`; `OPEN_HTTP_ATTEMPTS=0`. |
| Runtime HALF_OPEN recovery | Waited for the open window, then sent two successful probes against `/resilience-recover/ok` | **PASS** — result ids 34 and 35: success, `attemptCount=1`; first probe observed while breaker was `HALF_OPEN`; final breaker `CLOSED`; `RECOVER_HTTP_ATTEMPTS=6`; events include `OPEN_TO_HALF_OPEN`, two `SUCCESS` and `HALF_OPEN_TO_CLOSED`. |
| Runtime failed probes reopen | Two failed HALF_OPEN probes against `/resilience-reopen` | **PASS** — result ids 38 and 39: `HTTP_STATUS`, `attemptCount=2`; first probe observed while breaker was `HALF_OPEN`; final breaker `OPEN`; `REOPEN_HTTP_ATTEMPTS=8`; event `HALF_OPEN_TO_OPEN`. |
| Runtime manual Check Now while OPEN | `POST /api/monitoring/{id}/check` for the OPEN manual monitor | **PASS** — result id 42: success, `attemptCount=1`; `MANUAL_HTTP_ATTEMPTS=1`; breaker remained `OPEN` after the manual request. |
| Runtime failure classification | Slow endpoint and refused-connection endpoint | **PASS** — result id 43: `TIMEOUT`, `attemptCount=2`, `responseTimeMs=1006`; result id 44: `CONNECT`, `attemptCount=2`, `errorMessage="Failed to connect to /127.0.0.1:8123"`. |
| Runtime non-retryable HTTP status | Two scheduled checks against `/resilience-notfound` returning HTTP 404 with expected 200 | **PASS** — result ids 45 and 46: `HTTP_STATUS`, `attemptCount=1`; `NON_RETRYABLE_HTTP_ATTEMPTS=2`; breaker `bufferedCalls=2`, `failedCalls=2`, `state=OPEN`; events use `NonRetryableCheckException`. |
| Actuator observability | `GET /actuator`, `/actuator/circuitbreakers`, `/actuator/circuitbreakerevents`, `/actuator/retries`, `/actuator/retryevents`, `/actuator/metrics` | **PASS** — root links include all six Resilience4j endpoints; breaker and retry state/event bodies captured with non-empty history; `/actuator/metrics` captured but does not list Resilience4j metric names. |
| Create monitor → MySQL | `POST /api/monitors` with `url=http://127.0.0.1:9099/phase4/health`, `GET`, interval `30`, timeout `3000`, expected `200`, header `X-Phase4-Demo: runtime-demo` | **PASS** — API returned monitor `5d1ca02d-c43e-488c-a701-f24684a058bc`; `api_sentinel_test.api_endpoints` contained the row with `monitoring_interval_seconds=30`, `http_method=GET`, `enabled=1`, `deleted_at=NULL`. |
| Scheduled check → real HTTP request | Waited for the real `@Scheduled` tick after creation | **PASS** — first check fired at 19:19:27.332 local (~0.4 s after creation); controlled server logged `GET /phase4/health` with `User-Agent: API-Sentinel/1.0` and `X-Phase4-Demo: runtime-demo`. |
| Persist result | `SELECT ... FROM api_sentinel_test.monitoring_results WHERE endpoint_id = ...` | **PASS** — row id 1: `checked_at=2026-11-30 13:49:27.332550` (UTC), `response_time_ms=99`, `status_code=200`, `success=1`, `failure_kind=NONE`, `error_message=NULL`, `attempt_count=1`. |
| Retrieve history through API | `GET /api/monitors/{id}/checks?period=24h` and `GET /api/monitoring/{id}/latest` | **PASS** — compatibility history initially returned `totalElements=1`; final history returned `totalElements=9` with the same values stored in MySQL; canonical latest route returned the newest result. |
| One row per logical check | Compared controlled-server request log with MySQL result rows | **PASS** — healthy monitor: 9 paths `/phase4/health` requested and 9 result rows; HTTP-status failure monitor: 1 request and 1 result row. Some rows show `attempt_count=2` after a transport retry on a stale pooled connection, but no retry created a second row. |
| Manual Check Now | `POST /api/monitors/{id}/check` while interval was 30 s | **PASS** — returned a fresh `200` result, increased server requests by exactly 1 and result rows by exactly 1 immediately; the scheduler did not repeat it before the interval elapsed. |
| Interval changes at runtime | `PUT` interval `300`, backdate `last_checked_at` 60 s, wait 4 ticks; then `PUT` interval `30` | **PASS** — `300 s`: zero requests/results; `30 s`: check ran on the next tick. |
| Pause/resume at runtime | `POST /pause`, backdate `last_checked_at` 5 min, wait 4 ticks; `POST /resume` | **PASS** — paused: zero requests/results; resumed: new result on the next tick. |
| Archive suppression at runtime | `DELETE /api/monitors/{failureId}`, backdate `last_checked_at` 5 min, wait 4 ticks | **PASS** — `deleted_at` set, `enabled=0`; no additional result; history row retained and still readable. |
| Failure classification at runtime | Monitor expecting `201` against a server returning `200` | **PASS** — one result with `failure_kind=HTTP_STATUS`, `status_code=200`, `error_message="Expected HTTP 201 but received 200"`, `success=0`; monitor status `DOWN`; healthy monitor continued checking. |
| Duplicate URL + method guard at runtime | Re-post the same URL + `GET` | **PASS** — `409 Conflict`; a distinct path was used for the failure monitor. |
| Archive retention | `DELETE /api/monitors/{id}`, then GET monitor/history and query MySQL | **PASS** — active monitor `404`/`GET` by id `404`, history retained; DB shows `deleted_at` set and results retained. |
| Restart persistence | Stop JVM, restart the packaged jar against `api_sentinel_test`, GET monitor/history | **PASS** — monitor and history returned after a genuine JVM restart (verified in Phase 3 round and still green). |
| Frontend type check | `npx tsc --noEmit` | **PASS** — exit 0, no output. |
| Frontend tests | `npm test -- --run` | **PASS** — 3 test files, **16 tests** (mapper/contract plus routing tests), 0 failures. |
| Frontend production build | `npm run build` | **PASS** — client built in 7.73 s, SSR in 2.66 s, Nitro output generated; exit 0. |
| Frontend lint | `npx eslint . --fix`, then `npm run lint` | **PASS** — after the approved formatting autofix, lint exits 0 with **0 errors and 10 pre-existing `react-refresh/only-export-components` warnings** (non-failing). Formatting changed ~39 frontend files only; no logic or UI changes. |
| Frontend post-format gates | `npx tsc --noEmit`, `npm test -- --run`, `npm run build` after lint autofix | **PASS** — tsc exit 0; 3 files / 16 tests; client + SSR + Nitro build exit 0. |
| Phase 10 browser smoke | CDP script `phase10-smoke.cjs` against the packaged jar + migrated `api_sentinel_test` + Vite on 5173 | **PASS** — settings defaults with 0 rows then save/persist exactly one row; create `201`; duplicate form `409` with no extra row; archive `204`; recreate `201`; dashboard/analytics/incidents/notifications render with no 5xx API calls, no console errors, and no uncaught exceptions. Final Flyway history `1:1,2:1,3:1`; 9 screenshots in `phase10-evidence\screenshots`; full result: `phase10-evidence\browser-results.json`. |
| Phase 8 settings browser E2E | CDP script `phase8-settings.cjs` + `phase8-settings-fail.cjs` + `phase8-settings-recover.cjs` | **PASS** — empty-DB defaults with 0 rows; client validation makes no PUT; first save on empty DB returns 200 and creates exactly one row; reload persistence; thresholds saved (`99.9`/`850`); backend-down inline alert + toast; workspace Retry recovery; successful save after recovery; fixture restored. Screenshots 10–17. |
| Phase 8 monitors browser E2E | CDP script `phase8-monitors.cjs` + `phase8-monitors-rest.cjs` | **PASS** — real status/latency/uptime rows; Down filter; search; create validation; create `https://example.com/?phase8=created`; detail URL/interval/empty history; real Check Now persisted (1 result row, status/latency/status-code updated); 7d history + latency requests; edit; pause (`enabled=0`, DTO `PAUSED`); resume; archive (`DELETE 204`, `deleted_at` set, `enabled=0`, row removed); private-URL POST `400` inline error with no row. Screenshots 20–32. |
| Phase 8 incidents browser E2E | CDP script `phase8-incidents.cjs` | **PASS** — Active (2)/Resolved (1) counts; resolved + severity filters; detail uses `failureCount=24`, `lastError`, timeline; acknowledge persisted `ACKNOWLEDGED`; note persisted as `NOTE` timeline event; resolve persisted `RESOLVED` with note retained; affected-API navigation; counts update to Active (1)/Resolved (2). Screenshots 40–46. |
| Phase 8 notifications browser E2E | CDP script `phase8-notifications.cjs` + fail/recover | **PASS** — 7 rendered / 6 unread; unread filter; mark-read `PATCH`; incident navigation marks read; mark-all read; unread empty state; dismiss deletes one row; backend-down error + Retry recovery. Screenshots 50–58. |
| Phase 8 dashboard browser E2E | CDP script `phase8-dashboard.cjs` | **PASS** — 30d overview matches `/api/analytics/overview`; 24h/7d switches refetch overview/uptime/latency with the selected period; bulk checks request; response-time and uptime charts render from real series. Screenshots 60–62. |
| Phase 8 analytics browser E2E | CDP script `phase8-dashboard.cjs` | **PASS** — default 7d loads overview/uptime/latency/comparison/failures; 24h and 30d refetch all five; 4-row comparison table; endpoint filter scopes overview/comparison and hides unrelated endpoints. Screenshots 63–66. |
| Phase 8 responsive E2E | CDP script `phase8-responsive.cjs` at 390×844 | **PASS** — dashboard, monitors, incidents, notifications, settings, analytics have no page-level horizontal overflow; mobile sidebar trigger present; sheet opens. Screenshots 70–76. |
| Phase 8 empty-database E2E | CDP script `phase8-empty.cjs` after truncating all six test tables | **PASS** — analytics overview 0/0/0, uptime/latency buckets with null values, empty comparison/failures; `GET /api/settings` returns defaults and leaves 0 rows; dashboard “No monitors yet”; monitors 0; incidents 0/0; notifications empty; settings defaults with 0 rows; analytics “No data yet”; no console errors or exceptions. Screenshots 80–85. |
| Phase 8 final DB state | `SELECT COUNT(*)` on `api_sentinel_test` | **PASS** — endpoints 0, results 0, incidents 0, events 0, notifications 0, settings 0. The isolated MySQL datadir never mounted a production `api_sentinel` schema. |

> `mvn` is not on the default PATH in this environment. This round used `C:\Users\dsouz\AppData\Local\Temp\opencode\maven\apache-maven-3.9.9\bin\mvn.cmd`; PowerShell also requires quoting test selectors, e.g. `mvn "-Dtest=MonitoringSchedulerTest" test`.
>
> Automated tests use `create-drop` in the dedicated test databases for the normal suite; the opt-in Flyway migration tests and uniqueness tests instead migrate `api_sentinel_test` and run Hibernate with `validate`. Manual/runtime runs now use the Flyway-migrated schema with `JPA_DDL_AUTO=validate`. The development `api_sentinel` database was never written to. Phase 5 verification data remains documented; Phase 6 resets `api_sentinel_test`, captures runtime DB evidence in `phase6-runtime-evidence.json`, and verifies no production schema writes. `/actuator/metrics` was captured but does not list Resilience4j metric names; breaker/retry state and history are exposed by the dedicated actuator endpoints. Phase 5 evidence is in `phase5-runtime-evidence.txt`, `phase5-full-test.log`, `phase5-resilience-test.log` and `phase5-package.log`; Phase 6 evidence is in `phase6-runtime-evidence.json` and Java log `phase6-java.log`; Phase 7 uses an isolated temporary MySQL 8.4 datadir containing only `api_sentinel_test`, with API/SQL evidence in `phase7-runtime-evidence.json` and Java log `phase7-java.log`. User Phase 8 used the same isolated datadir plus a separate backend test database; browser/API/DB evidence and 59 screenshots are in `C:\Users\dsouz\AppData\Local\Temp\opencode\phase8-evidence` (`results.json`). Workstream 10 evidence is in `C:\Users\dsouz\AppData\Local\Temp\opencode\phase10-evidence` (`runtime-flow.json`, `browser-results.json`, `final-db-state.txt`, 9 screenshots), with test logs `phase10-migration-tests.log` and `phase10-uniqueness-tests.log`. The Vite dev server used `VITE_API_BASE_URL=http://127.0.0.1:8080` and was pinned to port 5173 with `--strictPort`; production `api_sentinel` was not mounted or written to.

## 4. Phase-by-phase assessment

### Phase 1 — Backend foundation and configuration

**Status: COMPLETED**

**Completed / verified**
- Spring Boot 3.4.5 Maven project targeting Java 21.
- Dependencies configured for Web MVC, JPA, Validation, Actuator, MySQL, Resilience4j, Springdoc/OpenAPI, OkHttp, Lombok, H2, and MockWebServer.
- `application.properties` defines MySQL, JPA, CORS, scheduler/concurrency, retry/circuit-breaker, encryption, Actuator, and OpenAPI settings.
- Application entry point, CORS configuration, OpenAPI configuration, global exception handler, and monitoring properties are present.
- Bean collision fixed by renaming the `OkHttpClient` bean method to `monitoringOkHttpClient`; `spring.main.allow-bean-definition-overriding` was not enabled.
- Lombok fixed for JDK 23 with explicit `annotationProcessorPaths`.
- `mvn clean test` → `BUILD SUCCESS` (64 tests in the Phase 1 verification round; current total is 74).
- `mvn spring-boot:run` → Tomcat on 8080, started in 12.998 s.
- `/actuator/health` → `UP`.

**Remaining / recommended**
- None for this phase.

**Evidence**
- Commands and results are in §3.

---

### Phase 2 — MySQL database, entity model, and repositories

**Status: COMPLETED**

**Completed / verified**
- Every JPA entity and repository was inspected: `ApiEndpoint`, `MonitoringResult`, `Incident`, `IncidentEvent`, `Notification`, `AppSettings`, and their six Spring Data repositories.
- Live schema inspection of the existing `api_sentinel` database (read-only) confirmed exactly six tables, their primary keys, three declared foreign keys, and all named indexes.
- A dedicated `api_sentinel_test` database was created for verification. Hibernate ran with `create-drop` only there and `update` for manual runtime checks.
- `SchemaVerificationTest` asserted the Hibernate-generated MySQL schema: all six tables, every entity column, all primary keys, the three declared foreign keys, the absence of notification foreign keys, and all 12 named indexes with their declared column order.
- A real persistence defect was found and fixed: Hibernate bound UUIDs as binary while the schema stores `char(36)`, so every endpoint insert failed. `hibernate.type.preferred_uuid_jdbc_type=CHAR` now matches the schema.
- The development `api_sentinel` database still has all six tables and zero rows after the full round (rechecked after Phase 4).

**Remaining / recommended**
- No remaining Phase 2 gap. Migration/versioning was a production hardening item and is now implemented in Workstream 10 (Flyway V1–V3, `ddl-auto=validate`).
- The automated normal test profile intentionally uses `create-drop` against a dedicated test database. Do not point it at `api_sentinel`; the gated migration/uniqueness tests use the isolated `api_sentinel_test` schema.

**Evidence**
- Commands and results are in §3.

---

### Phase 3 — Monitor management REST API

**Status: COMPLETED**

**Completed / verified**
- Database-backed create, list, view, edit, pause, resume, and archive work through `/api/monitors` (with the `/api/endpoints` compatibility alias).
- Monitoring interval (30–86400 s), HTTP method (GET/POST/PUT/PATCH/DELETE/HEAD/OPTIONS), timeout (1000–30000 ms), expected status (100–599), description, and headers persist and reload correctly.
- `UrlSafetyValidator` blocks localhost, metadata endpoints, private/local addresses unless explicitly enabled, embedded credentials, non-HTTP schemes, and unresolvable hosts.
- Duplicate active URL + HTTP method requests return `409 Conflict`; the same URL with a different method is allowed, and an archived monitor can be re-created.
- Auth updates capture the previous auth type and secret before mutation; BASIC credentials are encrypted at rest and preserved when the password is left blank.
- `ApiEndpointServiceTest` (14 tests) and `ApiEndpointControllerHttpTest` (6 tests) pass against MySQL.
- Manual `curl` requests verified create `201`, list/get `200`, edit `200`, pause/resume `200`, archive `204`, duplicate `409`, SSRF/validation `400`, unknown `404`, and invalid UUID `400`.
- A real check against the running backend succeeded and persisted one result. After a genuine JVM restart, the edited monitor and history were still returned by the API.

**Remaining / recommended**
- The duplicate guard is now backed by the database unique index `uq_active_endpoint_url_method` (Workstream 10); concurrent creates persist one monitor and the loser receives `409`.
- Controller coverage for incidents, notifications, settings, dashboard, and analytics is complete (Workstream 10 adds settings/monitoring/notification HTTP tests plus invalid-filter cases).
- Auth-secret behavior is covered at service and client level; HTTP-level auth round-trips are not yet part of the controller suite.

**Evidence**
- Commands and results are in §3.

---

### Phase 4 — Real-time monitoring engine (HTTP + scheduling)

**Status: COMPLETED**

**Inspection before modification**
The existing engine was read before any change: `MonitoringScheduler`, `MonitoringService`, `MonitoringPersistenceService`, `MonitoringHttpClient`, `CheckOutcome`, `RetryableCheckException`, `MonitoringConfig`, `MonitoringProperties`, `MonitoringController`, `MonitoringResult`, `ApiEndpointService`, `ApiEndpointRepository`, `ApiEndpoint`, `UrlSafetyValidator`, `SecretCipher`, `FailureKind`, `GlobalExceptionHandler`, and runtime/test properties. The existing architecture was kept; only verified defects were fixed.

**Implementation details**
- Scheduled checks are driven by `MonitoringScheduler.dispatchDueChecks()` (`@Scheduled(fixedDelayString="${app.monitoring.scheduler-delay-ms:5000}")`). Due state is calculated from the current DB row: `lastCheckedAt == null` or `lastCheckedAt + intervalSeconds <= now`. Disabled/archived monitors are excluded by `findAllByDeletedAtIsNullAndEnabledTrue()`.
- A `ConcurrentHashMap` in-flight set prevents overlapping dispatch for the same monitor; a bounded `monitoringExecutor` limits concurrency. Queue rejection and any per-endpoint submission exception are logged and the loop continues to other monitors.
- `MonitoringService.checkNow()` performs an immediate real request and bypasses the circuit breaker; `runScheduledCheck()` respects it. Both call the same HTTP client and persistence service.
- `MonitoringHttpClient` builds the configured method, filtered custom headers, User-Agent, and bearer/basic/API-key auth, with per-check OkHttp timeout. It revalidates the URL and each redirect hop through `UrlSafetyValidator`; no private-network bypass was introduced.
- Retry decorates the attempt supplier; the circuit breaker decorates the whole logical check. Exactly one `CheckOutcome` is returned to persistence after retries, producing exactly one `MonitoringResult` row with status code, response time, timestamp, success flag, failure kind, error message, and attempt count.
- Failure classification: DNS (`DnsResolutionException` / `UnknownHostException`), connection (`IOException`), timeout (`InterruptedIOException`), TLS (`SSLException`), unexpected HTTP status (`HTTP_STATUS`), circuit open (`CIRCUIT_OPEN`, 0 attempts), redirect, invalid URL, and unknown.
- Circuit-open outcomes now persist `attempt_count=0` because no HTTP attempt was made.

**Defects found and fixed**
1. Runtime DNS failures were caught as generic SSRF rejections and persisted as `INVALID_URL`. `DnsResolutionException` now extends `SsrfBlockedException`, so registration still rejects unresolvable hosts with `400`, while monitoring records `FailureKind.DNS`.
2. Circuit-open results recorded `attempt_count=1` via `Math.max(1, ...)`; persistence now preserves `0`.
3. On a fresh database, two concurrent checks raced to insert the single `app_settings` row (`Duplicate entry '1'`). `SettingsService.getEntity()` now synchronizes local creation, uses `REQUIRES_NEW` for the insert, and re-reads after a unique-key violation.
4. A runtime exception while submitting one endpoint could abort the remaining scheduler loop; submission failures are now caught, logged, and isolated per endpoint.

**Automated tests**
- `MonitoringHttpClientRequestTest` (new, 3 tests): configured method, custom headers, bearer/basic/API-key auth, all 7 HTTP methods against a real local HTTP server.
- `MonitoringHttpClientCircuitBreakerTest` (extended to 13 tests by the Phase 5 round): DNS/TLS classification plus retry, timeout, connection, circuit-breaker, status, non-retryable failure and redirect coverage.
- `MonitoringSchedulerTest` (new, 9 tests): scheduled execution/persistence, interval changes, pause/resume/archive, concurrent dispatch non-overlap, failing-monitor isolation, retry single-row persistence, timeout persistence, manual independence, failure recovery.
- Full suite in that Phase 4 round: `mvn clean test` → **64 tests, 0 failures, 0 errors, 0 skipped**; current total is **74**.

**Runtime demonstration — complete required flow**
1. **Create monitor** — `POST /api/monitors` created `5d1ca02d-c43e-488c-a701-f24684a058bc` for `http://127.0.0.1:9099/phase4/health` (GET, 30 s interval, 3000 ms timeout, expected 200, `X-Phase4-Demo: runtime-demo`).
2. **Save in MySQL** — `api_sentinel_test.api_endpoints` contained the row with `http_method=GET`, `monitoring_interval_seconds=30`, `enabled=1`, `deleted_at=NULL`.
3. **Scheduled check** — the real `@Scheduled` 1-second tick dispatched a check at 19:19:27.332 local, ~0.4 s after creation.
4. **Actual HTTP request** — the controlled Node server logged `{"method":"GET","url":"/phase4/health","userAgent":"API-Sentinel/1.0","customHeader":"runtime-demo"}` at `13:49:27.311Z`.
5. **Persist result** — `monitoring_results` row id 1: status `200`, `response_time_ms=99`, `success=1`, `failure_kind=NONE`, `attempt_count=1`, checked at `13:49:27.332550` UTC.
6. **Retrieve history through API** — `GET /api/monitors/{id}/checks?period=24h` returned `totalElements=1` immediately and `totalElements=9` at the end of the run, matching the 9 rows and 9 logged requests.

Additional runtime controls: manual `Check Now` added exactly one result immediately; interval `300` suppressed a due check while interval `30` ran it; paused and archived monitors were skipped even when backdated 5 minutes; a successful resume produced a check on the next tick; a wrong-expected-status monitor was persisted as `HTTP_STATUS`/`DOWN` without stopping the healthy monitor.

**Production safety**
- No mock monitoring results exist in production code; MockWebServer is used only in tests.
- SSRF validation remains at registration and on every connection/redirect; private-network access was enabled only for the controlled runtime demo.
- Retries never produced duplicate result rows. No exceptions were silently swallowed; scheduler failures are logged and checks persist failure details.
- `api_sentinel` (production/development schema) was inspected read-only and rechecked after the run: all six tables still have zero rows. All writes used `api_sentinel_test`.
- No frontend files were changed; styling and functionality are preserved.

**Outstanding issues**
- None within the stated Phase 4 scope.
- `attempt_count` can be 2 for a logical check when OkHttp retries a stale pooled connection before the server logs a request; exactly one result row is still persisted. This is expected transport-retry accounting, not duplicate persistence.
- Runtime breaker behaviour is now verified in workstream 6; incident lifecycle, analytics, non-monitor controller coverage, and browser E2E were subsequently verified in workstreams 7–9; Workstream 10 hardening is now complete as well.

**Evidence**
- Commands and results are in §3; the final API history JSON was also captured to `phase4-final-evidence.txt` in the temporary verification folder.

---

### Phase 5 — Scheduled monitoring

**Status: COMPLETED (covered by Phase 4)**

**Completed / verified**
- `MonitoringScheduler` is enabled by default and ran with a 1-second delay in the runtime demo; the real `@Scheduled` tick made real HTTP requests.
- Due-check logic, in-flight deduplication, bounded executor, and queue-rejection handling are covered by 9 MySQL-backed tests.
- Interval changes, pause/resume, archive suppression, concurrent dispatch non-overlap, and failing-monitor isolation were verified both in tests and at runtime.
- Scheduler delay and pool/queue sizes are configurable via `MonitoringProperties`.

**Remaining / recommended**
- Exact-once incident creation for repeated scheduled failures is tracked with the broader incident lifecycle in Phase 7, not inside the scheduling workstream.

**Evidence**
- Commands and results are in §3 and §4 Phase 4.

---

### Phase 6 (user Phase 5) — Resilience4j retry and circuit breaker

**Status: COMPLETED**

**Implementation / defects fixed**
- `MonitoringConfig` creates `RetryRegistry` and `CircuitBreakerRegistry` from `MonitoringProperties`. Every dynamically created `endpoint-<monitorId>` instance now receives a per-instance Resilience4j event consumer, which fixed empty actuator event endpoints.
- `Retry` retries only `RetryableCheckException`. Non-5xx status mismatches, invalid URLs and blocked redirects are carried through the breaker as `NonRetryableCheckException`, so they count as failed logical checks without making extra HTTP attempts.
- The circuit breaker decorates the whole retry supplier; one logical check produces exactly one breaker record. Manual `checkNow()` deliberately bypasses the breaker; scheduled `runScheduledCheck()` respects it.
- OPEN scheduled checks persist `CIRCUIT_OPEN` with `attemptCount=0` and an explanatory error message; other failures persist the real attempt count and failure kind.
- `application.properties` exposes `health,info,metrics,circuitbreakers,circuitbreakerevents,retries,retryevents` through Actuator.

**Automated tests**
- `MonitoringHttpClientCircuitBreakerTest`: 13 tests covering retryable and non-retryable exceptions, circuit-open rejection, closed/half-open states, configured probe count, failed-probe reopen, automatic OPEN → HALF_OPEN transition, and DNS/TLS/timeout/connection/status classification.
- `MonitoringResilienceIntegrationTest`: 11 MySQL-backed tests covering retry with one row, non-retryable status accounting, OPEN rejection with zero HTTP requests, HALF_OPEN recovery and reopen, manual bypass, per-monitor isolation, concurrent checks, DNS/TLS classification, and non-empty actuator event history.
- Full clean suite in that Phase 5 round: `mvn clean test` → **64 tests, 0 failures, 0 errors, 0 skipped**; current total is **74**.

**Runtime evidence (packaged jar, `api_sentinel_test`, 2026-11-30)**

| Behaviour | Evidence |
|---|---|
| Healthy/concurrent checks | Result ids 27/28: success, `attemptCount=1`, identical `checkedAt=2026-11-30T15:57:57.502161`; counters `/resilience-healthy=1`, `/resilience-concurrent=1`. |
| Retry + OPEN | Result ids 29/30: `HTTP_STATUS`, `attemptCount=2`; `FAIL_HTTP_ATTEMPTS=4`; breaker `failureRate=100.0%`, `bufferedCalls=2`, `failedCalls=2`, `state=OPEN`. |
| OPEN blocks scheduled checks | Result id 31: `CIRCUIT_OPEN`, `attemptCount=0`; `OPEN_HTTP_ATTEMPTS=0`. |
| HALF_OPEN recovery | Result ids 34/35: success, `attemptCount=1`; first probe state `HALF_OPEN`; final state `CLOSED`; `RECOVER_HTTP_ATTEMPTS=6`; events `OPEN_TO_HALF_OPEN`, `SUCCESS`, `HALF_OPEN_TO_CLOSED`. |
| Failed probes reopen | Result ids 38/39: `HTTP_STATUS`, `attemptCount=2`; `REOPEN_FINAL_STATE=OPEN`; `REOPEN_HTTP_ATTEMPTS=8`; event `HALF_OPEN_TO_OPEN`. |
| Manual bypass | Result id 42: success, `attemptCount=1`; `MANUAL_HTTP_ATTEMPTS=1`; breaker stayed `OPEN`. |
| Classification | Result id 43: `TIMEOUT`, `attemptCount=2`, `responseTimeMs=1006`; result id 44: `CONNECT`, `attemptCount=2`. |
| Non-retryable status | Result ids 45/46: 404, `attemptCount=1`; `NON_RETRYABLE_HTTP_ATTEMPTS=2`; breaker `OPEN`, `failedCalls=2`; events show `NonRetryableCheckException`. |
| Actuator | Root links include `circuitbreakerevents`, `circuitbreakers`, `metrics`, `retries`, `retryevents`; breaker/retry/event bodies captured. `/actuator/metrics` was captured but lists standard metrics only. |

**Production safety**
- No mock monitoring results exist in production code; all runtime checks were real HTTP requests to the controlled Node server.
- SSRF validation was not weakened: registration and every connection/redirect still use `UrlSafetyValidator`; private-network access was enabled only for the controlled runtime demo.
- `api_sentinel` was not written to; it still has zero rows in `api_endpoints`, `monitoring_results` and `incidents`. All writes used `api_sentinel_test`.
- No frontend files were changed.

**Remaining / recommended**
- `/actuator/metrics` does not expose Resilience4j metric names; use `/actuator/circuitbreakers`, `/actuator/retries` and their event endpoints, or add a separate metrics binder if numeric time-series metrics are required later.

---

### Phase 7 — Incident management (user Phase 6)

**Status: COMPLETED**

**Inspection before modification**
- Existing `Incident`, `IncidentEvent`, `IncidentRepository`, `IncidentEventRepository`, `IncidentService`, `NotificationService`, `NotificationRepository`, `IncidentController`, `NotificationController`, DTOs/mapper, `AppSettings`, frontend `src/services/incidents.ts`, `src/services/notifications.ts`, and monitoring persistence paths were read before changes.

**Implementation / verified behavior**
- Incident and incident-event entities persist status, severity, title, description, monitor reference, started/acknowledged/resolved timestamps, resolution type, failure count, last failure time, last error, timeline, version, and audit fields in MySQL. No mock incident data exists in production.
- `MonitoringPersistenceService.persist()` already locks the endpoint row (`findByIdForUpdate`) and persists one real `MonitoringResult` per logical check; incident handling runs in the same transaction.
- `IncidentRepository` now applies `@Lock(PESSIMISTIC_WRITE)` to open-incident lookup for `handleFailure`, `handleSuccess`, and `resolveForArchivedEndpoint`; combined with endpoint locking this prevents duplicate open incidents under concurrent failure processing. No schema/migration change was needed.
- Configured `AppSettings.consecutiveFailures` controls creation; `monitor + failure period` is represented by one `OPEN`/`ACKNOWLEDGED` incident; open incidents are reused; severity escalates to critical; successful recovery closes with `AUTOMATIC`; later independent failure after resolution opens a new incident.
- `PATCH /api/incidents/{id}/acknowledge` moves `OPEN`/`ACKNOWLEDGED` to `ACKNOWLEDGED`, records `ACKNOWLEDGED`, emits linked `SYSTEM` notification, and is idempotent; acknowledgement history is retained.
- `PATCH /api/incidents/{id}/resolve` moves open incident to `RESOLVED` with `MANUAL`, records `RESOLVED`, emits incident-linked `RECOVERY`, and is idempotent for already resolved incidents.
- `POST /api/incidents/{id}/notes` persists a `NOTE` timeline event; `GET /api/incidents/{id}` returns full ordered timeline; note and lifecycle events survive reload.
- `GET /api/incidents` unchanged array contract with status/severity/monitorId/period filters; new `GET /api/incidents/page` returns `PageResponse` (`content`, `totalElements`, `totalPages`, `number`, `size`) with `page`, `size`, status, severity, monitorId, period filters; stable sort `startedAt DESC, id DESC`; size clamped 1–200, default 50; existing `GET /api/notifications` and `GET /api/incidents/{id}` contracts unchanged.
- Notifications reuse `NotificationKind` (`INCIDENT`, `RECOVERY`, `SYSTEM`), preserve `onIncidentOpened`/`onIncidentResolved`, and store incident/endpoint links. Opened emits `INCIDENT`; automatic recovery emits `RECOVERY`; manual resolution emits incident-linked `RECOVERY`; acknowledgement emits linked `SYSTEM`; archive closure emits linked `SYSTEM`. `PATCH /api/notifications/{id}/read`, `POST /api/notifications/read-all`, and `DELETE /api/notifications/{id}` remain; read/dismiss verified.
- Monitor archival remains soft-delete; open incidents close with `MANUAL` + `RESOLVED`; incidents, events, results, monitor row, and notifications are retained; `GET /api/incidents/{id}` and filters still retrieve history; no frontend redesign.

**Automated tests**
- `backend/src/test/java/com/apisentinel/service/IncidentLifecycleIntegrationTest.java`: **10 tests**, MySQL `api_sentinel_test`, real `MockWebServer` HTTP 200/500 checks, production `MonitoringService.checkNow`, MockMvc APIs, and repository/notification assertions.
- Full clean backend suite: `mvn -q clean test` → **74 tests, 0 failures, 0 errors, 0 skipped** (previous 64 + 10).
- Packaged jar: `mvn -q -DskipTests package` → `backend/target/api-sentinel-backend-1.0.0.jar`, **66,101,953 bytes**.

**Runtime evidence (packaged jar, `api_sentinel_test`, 2026-11-30; `failure=null`)**
- `GET /actuator/health` → `200 {"status":"UP","groups":["liveness","readiness"]}`.
- `PUT /api/settings` threshold `consecutiveFailures=2`, `onIncidentOpened=true`, `onIncidentResolved=true`, `onDegraded=false`.
- Repeated-failure monitor `phase6-repeat` (`b57a39c4-5ebb-4d6b-9a87-b0759f88d5d2`): first HTTP 500 check no incident; second check `200` result id 3 `HTTP_STATUS`, `success=false`, `attemptCount=1`; created incident `3f875542-5ad4-424c-81a9-a8f436c3a2c0`, `status=OPEN`, `severity=CRITICAL`, `failureCount=1`, `lastError="Expected HTTP 200 but received 500"`, event `OPENED`; third failure one incident `failureCount=2`, event `FAILURE`; recovery `POST /api/monitors/{id}/check` → `200` result id 4 `success=true`, `failureKind=NONE`, `attemptCount=1`, incident `RESOLVED`, `resolutionType=AUTOMATIC`, `resolvedAt=2026-11-30T16:23:01.497332`, event `RESOLVED`, `RECOVERY` notification; later two independent HTTP 500 checks created new incident `31501c29-e3cf-4726-b367-cebca961eed1`, `OPEN`, `failureCount=1`.
- Notes + ack + manual + notifications monitor `phase6-actions` (`8bb84254-a012-4165-8202-6ae7be9d819c`), incident `4d2b18fc-bfa6-48fa-8d17-bd604c75e366`: `POST /api/incidents/{id}/notes` `200` adds `NOTE "Phase 6 runtime note: investigated real controlled HTTP 500 responses."`; `PATCH /api/incidents/{id}/acknowledge` `200` `status=ACKNOWLEDGED`, `acknowledgedAt=2026-11-30T16:23:01.715960`, event `ACKNOWLEDGED`; `GET /api/notifications` `200` includes `INCIDENT`, `SYSTEM`, `RECOVERY`, correct links; `PATCH /api/notifications/{id}/read` `200` `read=true`; `DELETE /api/notifications/{id}` `204`; `PATCH /api/incidents/{id}/resolve` `200` `status=RESOLVED`, `resolutionType=MANUAL`, `resolvedAt=2026-11-30T16:23:01.794544`, event `RESOLVED`, `RECOVERY` `body="phase6-actions. Incident resolved manually."`.
- Archive monitor `phase6-archive` (`6f8a3459-547c-467e-a64c-0388c6b99df8`), incident `e248a790-ffa6-448d-b0b4-8d9555a508cc`: `DELETE /api/endpoints/{id}` `204`; endpoint `deleted_at=2026-11-30 16:23:01.904987`, `enabled=0`, not in active list; incident `RESOLVED`/`MANUAL`, `OPENED` + `RESOLVED`, `GET /api/incidents/{id}` `200`, DB row retained.
- Concurrency monitor `phase6-concurrent` (`44fcef39-4e74-4ccc-9ef9-c25b256ae61e`), 4 simultaneous real `POST /api/monitors/{id}/check` requests with HTTP 500: 4 controlled requests, 4 real result rows ids 11–14, `GET /api/incidents?monitorId=...` one incident `ceb7b260-f8fb-4aab-abbe-da44aa618ac7`, `failureCount=4`, 4 timeline events; MySQL `4 result_rows, 1 incident_row, summed_failure_count=4`.
- Pagination `GET /api/incidents/page?page=0&size=1&monitorId=44fcef39-...` `200` `totalElements=1,totalPages=1,number=0,size=1`; global page `totalElements=5,totalPages=5`; `status=OPEN&monitorId=...` `totalElements=1`; `GET /api/incidents` remains array. 
- MySQL `api_sentinel_test` final evidence: `incidents OPEN=2 RESOLVED=3`; repeat incident `CRITICAL/RESOLVED/AUTOMATIC/failureCount=2`; action incident `RESOLVED/MANUAL`, `acknowledged_at`, `resolved_at`, version=2; action events `OPENED,NOTE,ACKNOWLEDGED,RESOLVED`; archived `RESOLVED/MANUAL`; concurrency `4/1/4`; notifications `INCIDENT=4 RECOVERY=2 SYSTEM=2`; `notifications` links preserved. Full output in `phase6-runtime-evidence.json`.
- Production `api_sentinel` read-only verification after runtime: `api_endpoints=0`, `monitoring_results=0`, `incidents=0`, `incident_events=0`, `notifications=0`, `app_settings=0`. Runtime Java backend/controlled Node server stopped; no Phase 6 processes remain. Runtime DB output is retained in `phase6-runtime-evidence.json`; the subsequent final automated `mvn clean test` uses `create-drop` on `api_sentinel_test` and may leave that test schema empty.
- No schema migration, no production DB write, no mock incident in production, no frontend change in user Phase 6, Phase 1-5 behavior preserved.

**Outstanding issues**
- None within user Phase 6 scope.
- Existing pre-existing observations outside Phase 6: `PUT /api/settings` on a completely empty DB returned `409` when `app_settings` was not seeded (fixed and regression-tested in user Phase 8); Phase 6 runtime seeded test settings and did not alter production; lint was later cleaned in Workstream 10; schema migration tooling and remaining analytics/frontend E2E were completed in workstreams 8–10.

---

### Phase 8 — Dashboard and analytics (user Phase 7)

**Status: COMPLETED**

**Inspection before modification**
- Existing dashboard and analytics controllers, `DashboardService`, `AnalyticsService`, `Period`, DTOs, `DtoMapper`, `MonitoringResultRepository`, `IncidentRepository`, `ApiEndpointRepository`, frontend `analyticsService`, mapper, hooks, dashboard route, analytics route, `TimeSeriesChart`/`UptimeChart`/`ResponseTimeChart`, and empty-state handling were read before changes.

**Implementation / verified behavior**
- No dashboard metric is hardcoded; every metric is derived from persisted `api_endpoints`, `monitoring_results`, and `incidents`; no mock/fabricated uptime; empty data returns zeros/null safely.
- Total/active/paused/healthy/degraded/down monitors: `totalMonitors`, `activeMonitors`, `inactiveMonitors`, `healthyMonitors`, `unhealthyMonitors`, `operationalMonitors`, `degradedMonitors`, `downMonitors`, `pausedMonitors`, `pendingMonitors`. `active + paused = total`; `operational + degraded + down + pending = active`; paused uses `enabled=false`; healthy=operational; unhealthy=degraded+down. Existing `/api/dashboard/health-distribution` preserved.
- Archived monitors (`deleted_at != null`, `enabled=false`) are excluded from active monitor counts, monitoring metrics, health, per-endpoint rankings, and active downtime; historical rows are not deleted; total incident history is retained; explicit `monitorId` for an archived monitor safely returns zero active monitors/checks.
- Overall uptime = `100 * successfulChecks / totalChecks`, null when no checks; no fabricated percentage. Failed checks include failures with no response time; response-time average/min/max use non-null `response_time_ms` and exclude nulls safely. `totalChecks`, `successfulChecks`, `failedChecks` always sum correctly.
- Clearly defined UTC `[windowStart, windowEnd]` inclusive bounds. `Period` supports `24h`, `7d`, `30d`; `windowStart=windowEnd-period`; `windowEnd=LocalDateTime.now(UTC)` with application `user.timezone=UTC`, MySQL `hibernate.jdbc.time_zone=UTC`, and `serverTimezone=UTC`; invalid periods return 400. No timezone-independent string comparisons.
- Historical series: `GET /api/dashboard/uptime`, `GET /api/dashboard/response-times`, `GET /api/analytics/uptime`, `GET /api/analytics/latency`, `GET /api/analytics/response-time`; 24h→24 one-hour buckets, 7d→28 six-hour buckets, 30d→30 one-day buckets; empty buckets return null metrics; result at `windowStart`, inside, and `windowEnd` assigned correctly; archived excluded.
- Incident totals from real rows: `totalIncidents`, `activeIncidents`, `openIncidents`, `acknowledgedIncidents`, `resolvedIncidents`; `activeIncidents=open+acknowledged`; `total=open+acknowledged+resolved`; optional `monitorId` scopes counts; `OPEN`, `ACKNOWLEDGED`, `RESOLVED` statuses preserved; incident period filters are not applied because incident status counts are current/historical totals and monitoring period filters the check window.
- Slowest endpoint: `GET /api/analytics/slowest?period=&monitorId=&limit=`, sorted average response time descending, endpoints with no response time excluded, default limit 5, clamped 1–100. Least reliable: `GET /api/analytics/least-reliable?period=&monitorId=&limit=`, checks>0 only, uptime ascending then failures descending, no-data endpoints excluded. Existing `GET /api/analytics/comparison` retained with uptime/min/avg/max/p95/failures/checks. `p95` uses existing `ceil(n*0.95)-1` convention; `null` when no response time.
- Availability and failure distribution preserved. Null HTTP status codes are labeled by `failureKind`, not mislabeled “Timeout”. Existing `FailureKind`, `MonitorStatus`, `IncidentStatus`, `ResolutionType`, DTO field names, and frontend styles/layout/animations are preserved; no frontend redesign.
- Efficient queries/no N+1: `AnalyticsService` uses one result query + one endpoint query + constant-count incident counts, groups in memory; `ApiEndpointService.list` now loads all active endpoints once plus one grouped 30-day uptime query instead of per-endpoint queries; DB indexes `idx_result_endpoint_checked`, `idx_result_checked`, `idx_incident_endpoint_status`, `idx_incident_status`, `idx_endpoint_enabled_deleted`, `idx_endpoint_last_checked` support queries; no schema/migration change. Remaining p95 in-memory processing is documented but not N+1.

**Automated tests**
- `backend/src/test/java/com/apisentinel/service/AnalyticsServiceIntegrationTest.java`: **10 tests**, MySQL `api_sentinel_test`, no mocks, deterministic known `checkedAt`, `success`, `statusCode`, `responseTimeMs`, `failureKind`, real HTTP MockMvc APIs, independent SQL comparisons, empty DB, healthy/failed/mixed, known totals, boundaries/timezone, series, incidents, archived/paused, slowest/least-reliable, empty states, no N+1.
- Full clean backend suite at that round: `mvn -q clean test` → **84 tests, 0 failures, 0 errors, 0 skipped** (previous 74 + 10); user Phase 8 later superseded this with 85 tests, and Workstream 10 with 116 tests (10 opt-in skipped).
- Frontend typecheck/build/tests: `npx tsc --noEmit` PASS; `npm test` 2 files/5 tests PASS; `npm run build` PASS; no styling/color/layout/animation changes. Data fetching changed only to one bulk check-history request instead of per-monitor N+1. The lint baseline was later cleaned in Workstream 10 (exit 0, 0 errors, 10 warnings).

**Independent runtime calculation + packaged-jar verification**
- `C:\Users\dsouz\AppData\Local\Temp\opencode\phase7-runtime.cjs`; packaged jar `backend/target/api-sentinel-backend-1.0.0.jar` (66,105,453 bytes), `api_sentinel_test`, MySQL 8.4.9, `JPA_DDL_AUTO=update`, scheduler disabled, `-Duser.timezone=UTC`, `ALLOW_PRIVATE_NETWORKS=true`.
- Known SQL seed: 3 non-archived monitors (1 active operational + 1 paused + 1 archived excluded) + known 24h results + 3 incidents. Result in window `100/200/300/400` response times; success `1,1,0,0`; `CHECKED_AT` known offsets `1m/2m/3m/4m`, plus `25h` excluded and archived-result excluded.
- `GET /api/dashboard/overview?period=24h` → `200`: `totalMonitors=2`, `activeMonitors=1`, `inactiveMonitors=1`, `healthyMonitors=1`, `unhealthyMonitors=0`, `operationalMonitors=1`, `degradedMonitors=0`, `downMonitors=0`, `pausedMonitors=1`, `pendingMonitors=0`, `totalIncidents=3`, `activeIncidents=2`, `openIncidents=1`, `acknowledgedIncidents=1`, `resolvedIncidents=1`, `uptimePercentage=50`, `averageResponseTimeMs=250`, `minResponseTimeMs=100`, `maxResponseTimeMs=400`, `totalChecks=4`, `successfulChecks=2`, `failedChecks=2`, `period=24h`, inclusive `windowStart/End`.
- `GET /api/analytics/uptime?period=24h&monitorId=...` → 200, 24 points; `GET /api/analytics/latency?period=24h&monitorId=...` → 200, 24 points; `GET /api/analytics/uptime?period=7d` → 28; `GET /api/analytics/uptime?period=30d` → 30. Last bucket contains `uptimePercentage=50`, `averageResponseTimeMs=250`, `minResponseTimeMs=100`, `maxResponseTimeMs=400`; empty buckets null.
- `GET /api/analytics/slowest?period=24h&limit=5` → 200, one endpoint `phase7-active`, `uptimePercentage=50`, `averageResponseTimeMs=250`, `min=100`, `max=400`, `p95=400`, `failures=2`, `checks=4`. `GET /api/analytics/least-reliable?period=24h&limit=5` → same ordering. `GET /api/dashboard/health-distribution` → `operational=1,degraded=0,down=0,paused=1,pending=0`. `GET /api/dashboard/overview?period=24h&monitorId=<archived>` → 200 all active/check/incident counts 0.
- Independent SQL matches every overview key: `totalMonitors=2 activeMonitors=1 pausedMonitors=1 totalChecks=4 successfulChecks=2 failedChecks=2 uptimePercentage=50 averageResponseTimeMs=250 minResponseTimeMs=100 maxResponseTimeMs=400 totalIncidents=3 openIncidents=1 acknowledgedIncidents=1 resolvedIncidents=1 activeIncidents=2`.
- SQL evidence: `api_endpoints` rows `phase7-active OPERATIONAL enabled=1`, `phase7-paused OPERATIONAL enabled=0`, `phase7-archived DOWN enabled=0 deleted_at!=null`; `monitoring_results` known rows `1/200/100/NONE`, `1/200/200/NONE`, `0/500/300/HTTP_STATUS`, `0/503/400/HTTP_STATUS`, `1/200/9999/NONE`, `0/500/1/HTTP_STATUS`; `incidents` `OPEN/CRITICAL`, `ACKNOWLEDGED/MAJOR`, `RESOLVED/MINOR/AUTOMATIC`. Full API+SQL output `C:\Users\dsouz\AppData\Local\Temp\opencode\phase7-runtime-evidence.json`.
- `GET /api/monitoring/checks?period=24h` → `200`, one bulk array with the 4 in-window checks only (archived monitor's result excluded, paused monitor has no results), each `monitorId` equal to the active monitor; this replaces the workspace's per-monitor check-history requests.
- `failure=null`, all 6 `checks` true; `overviewMatchesKnownSeed`, `overviewMatchesIndependentSql`, `historicalSeries24h7d30d`, `slowestAndLeastReliable`, `bulkCheckHistoryOneRequestNoNPlusOne`, `archivedExcludedFromActiveAnalytics`. Packaged runtime Java stopped. No production `api_sentinel` write.

**Outstanding issues**
- None within user Phase 7 scope.
- Existing outside scope: no schema migration tooling; no production DB write; no frontend redesign; `npm run lint` non-green; browser E2E completed in user Phase 8; the empty-DB settings `409` was fixed in user Phase 8; production MySQL must run UTC and application `-Duser.timezone=UTC`.

---

### Phase 9 — Frontend integration (user Phase 8)

**Status: COMPLETED**

**Scope and approach**
- The existing UI was preserved: green brand token theme, typography, spacing, cards, sidebar, layout, charts, animations, and responsive behaviour. No redesign, no new runtime dependency, and no component library replacement.
- Routes read and write through the API-backed store and service layer; no page reads sample data. Sample data remains confined to `src/lib/mock/seed.ts` and is not used by the API-backed workspace.
- Environment: packaged jar `backend/target/api-sentinel-backend-1.0.0.jar` on `127.0.0.1:8080`, Vite dev server on `localhost:5173` with `VITE_API_BASE_URL=http://127.0.0.1:8080`, isolated MySQL 8.4.9 (`api_sentinel_test` only), and installed Chrome 158 driven over CDP. No Playwright/Puppeteer and no browser mocks; every assertion read the real backend and MySQL.

**Routes and workflows verified**
- **Monitors** (`/monitors`, `/monitors/new`, `/monitors/$monitorId`, `/monitors/$monitorId/edit`): list count + real status/latency/uptime, status filter, search, client validation, create, detail configuration + empty history, real Check Now, 7-day history/latency refetch, edit, pause/resume, archive, and private-network URL rejection.
  - Create used `https://example.com/?phase8=created`; the new monitor started `PENDING`, then Check Now persisted **1** `monitoring_results` row, status code `200`, and a real latency value.
  - Pause persisted `enabled=0` and the backend DTO returned `PAUSED`; resume persisted `enabled=1`; archive returned `204`, set `deleted_at`, set `enabled=0`, and removed the row from active views.
  - A private URL (`http://127.0.0.1:8080/actuator/health`) returned `400`; the form showed an inline server error and persisted no monitor. SSRF/security behaviour was not weakened.
- **Incidents** (`/incidents`, `/incidents/$incidentId`): Active/Resolved counts, severity filter, detail summary, acknowledge, note, resolve, timeline, and affected-API navigation.
  - Detail used backend fields `failureCount=24`, `lastFailureAt`, and `lastError="HTTP 500 from upstream service"`; the timeline came from `incident_events`.
  - Acknowledge persisted `ACKNOWLEDGED`; the note persisted as a `NOTE` event; resolve persisted `RESOLVED`; the note remained in the timeline. The list then reported Active (1) / Resolved (2).
- **Notifications** (`/notifications`): 7 rendered / 6 unread, unread filter, mark one read, incident navigation marks read, mark all read, unread empty state, dismiss, and backend-down recovery.
  - Actions hit the real `PATCH /read`, `POST /read-all`, and `DELETE` routes; MySQL reflected each change.
- **Settings** (`/settings`): empty-DB defaults, validation, first save, reload persistence, thresholds, inline error, workspace error state, and save recovery.
  - With `app_settings` empty, the page showed the documented defaults and `GET /api/settings` left **0** rows.
  - After the backend fix, the first `PUT /api/settings` returned `200` and created exactly one row; a reload showed the saved values; thresholds persisted as `99.9` / `850`.
  - With the backend stopped, the save showed an inline `role="alert"` plus a toast; the workspace showed “Can't reach the backend” with Retry; after restart, Retry reloaded saved settings and a subsequent save succeeded.
- **Dashboard** (`/`): real 30-day overview, 24h/7d period switches, bulk check history, endpoint strips, response-time chart, and uptime chart.
  - Displayed monitor/uptime/incident values matched `/api/analytics/overview`; 24h and 7d switches issued `overview`, `uptime`, and `latency` requests with the selected period; charts used returned buckets only.
- **Analytics** (`/analytics`): all five real endpoints (`overview`, `uptime`, `latency`, `comparison`, `failures`) for 24h/7d/30d, endpoint scoping, comparison table, and empty state.
  - The default 7d view loaded all five; 24h/30d refetched all five; the endpoint filter scoped overview/comparison and hid unrelated rows; the empty DB showed “No data yet”.
- **Responsive** (390×844): dashboard, monitors, incidents, notifications, settings, and analytics passed page-level overflow checks; the mobile sidebar trigger was present and opened the sheet.

**States, contracts, and caching**
- Loading, empty, error, and recovery states were verified for the workspace gate, pages, and mutations. `GET /api/settings` does not create a row; empty analytics return zeroed overview plus bucket skeletons with null values, which the UI correctly renders as empty.
- Mappings use backend DTO fields (`status`, `lastResponseTimeMs`, `lastCheckedAt`, `uptimePercentage`; incident `failureCount`, `lastFailureAt`, `lastError`) and treat timezone-less backend `LocalDateTime` strings as UTC. `VITE_API_BASE_URL` was exercised against the live backend.
- Mutations invalidate TanStack Query caches; post-create/edit/pause/resume/archive/action requests re-read `monitors`, `incidents`, `notifications`, and `settings` as expected. No duplicate **successful** requests were observed; the paired aborted requests in dev are React StrictMode double-mount artifacts.
- Browser console: no runtime exceptions. The only console errors observed during backend-down tests were the expected failed `fetch`/network entries.

**Defect fixed in this phase**
- **First settings save returned `409` on an empty database.** Root cause: `SettingsService.update()` read `app_settings` inside the caller transaction, while `getEntity()` created the singleton in a nested `REQUIRES_NEW` transaction; the caller's snapshot could not see the new row, so `save()` attempted a duplicate insert of id 1. `getEntity()` now reads/creates in a fresh transaction whenever a transaction is already active, and still re-reads after a unique-key conflict. A MySQL regression test (`SettingsServiceIntegrationTest`) covers the empty-DB first update. The packaged jar was rebuilt; the live first `PUT` returned `200` and created exactly one row.
- The fix changes only singleton-row transaction handling; monitoring logic, SSRF validation, and API contracts are unchanged.

**Gates and evidence**
- `npx tsc --noEmit`: **PASS** (exit 0).
- `npm test -- --run`: **PASS** — 3 files / **16 tests**.
- `npm run build`: **PASS** — client + SSR + Nitro output, exit 0.
- Backend: **85 tests, 0 failures, 0 errors, 0 skipped** in the Phase 8 round; the final Workstream 10 suite is **116 tests, 0 failures, 0 errors, 10 skipped** (the two opt-in classes).
- `npm run lint`: **PASS in Workstream 10** — 0 errors and 10 pre-existing `react-refresh` warnings after formatting autofix (the 284 Prettier errors in the Phase 8 round were formatting only).
- Evidence: `C:\Users\dsouz\AppData\Local\Temp\opencode\phase8-evidence\results.json` (sections for settings, monitors, incidents, notifications, dashboard, analytics, responsive, emptyDatabase, verification) and 59 screenshots. The final `api_sentinel_test` state was all six tables at 0 rows at the end of Phase 8; Workstream 10 later migrated and used that same isolated schema. Production `api_sentinel` was not mounted or written.

**Outstanding / notes**
- Lint and settings controller HTTP coverage were completed in Workstream 10.
- `npm run preview` is broken by existing TanStack Start/Nitro preview tooling; this is unrelated to Phase 8 and was not changed.
- `AGENTS.md` still says the UI is “dark-only”, but the actual `src/styles.css` tokens are the green brand light theme described above. The tokens and visuals were preserved; the stale documentation note was not edited.
- Auth/session plumbing remains even though authentication is out of scope.

**Next action**
- None for this phase. The remaining Workstream 10 hardening is complete and verified.

---

### Phase 10 — Tests, build, and runtime verification

**Status: COMPLETED**

**Scope and approach**
- Completed the remaining hardening without changing the application architecture or the existing UI: Flyway baseline/versioned migrations, a database-level uniqueness guarantee for active monitors, controller HTTP coverage, additional invalid-filter regression tests, lint formatting cleanup, and a full re-verification of every gate plus browser and runtime flows.
- Only the isolated `api_sentinel_test` schema was used for migration/uniqueness/runtime checks. The destructive tests refuse to run unless the JDBC database name is exactly `api_sentinel_test`; production `api_sentinel` was never mounted or written.

**Flyway migrations**
- Added `flyway-core` and `flyway-mysql` **10.20.1** to `backend/pom.xml`.
- `application.properties` now defaults to `spring.jpa.hibernate.ddl-auto=validate`, enables Flyway, sets `baseline-on-migrate=true` and `baseline-version=0`, and keeps `clean-disabled=true`.
- `V1__baseline_schema.sql` mirrors the Hibernate model at the start of Workstream 10 with `CREATE TABLE IF NOT EXISTS` so an existing schema is adopted without drops or rewrites.
- `V2__add_active_monitor_unique_hash.sql` adds `active_url_method_hash binary(32) GENERATED ALWAYS AS (...) STORED` using `SHA2(LOWER(TRIM(url)) + '|' + http_method, 256)`; archived rows (`deleted_at IS NOT NULL`) hash to `NULL`.
- `V3__enforce_active_monitor_uniqueness.sql` adds the unique index `uq_active_endpoint_url_method` on the generated column. Splitting V2/V3 means pre-existing duplicate data fails at V3 without row deletion and can be repaired and retried.
- Test profiles (`application-test.properties`, `application-mysql-test.properties`) disable Flyway because they intentionally use Hibernate `create-drop`; the gated migration/uniqueness tests enable Flyway explicitly.

**Database uniqueness**
- MySQL now enforces one **active** monitor per normalized URL + HTTP method. Archived monitors never conflict; the same URL with a different method is a distinct monitor; repeated `monitoring_results` are never constrained.
- `ApiEndpointService` keeps the application-level pre-check for a friendly `409` and now calls `saveAndFlush`, translating a unique-index race (`DataIntegrityViolationException`) into the same `ConflictException` message.
- Concurrency, update-collision, direct-insert, normalization, archived-recreation, and repeated-result behaviour are covered by the gated uniqueness suite.

**Controller and filter hardening**
- `SettingsControllerHttpTest` — 7 tests: defaults/no-row GET, first PUT, persistence, idempotency, bean validation, malformed/missing bodies, nested nulls, and service validation.
- `MonitoringControllerHttpTest` — 7 tests: latest `204`/`404`, period filtering, pagination clamping, invalid periods, archived bulk filtering, paused/unknown check, and unknown history.
- `NotificationControllerHttpTest` — 5 tests: empty list, mark read/`404`/bad UUID, read-all, delete/`404`, and persisted fields.
- `AnalyticsServiceIntegrationTest` and `IncidentLifecycleIntegrationTest` gained invalid-period and invalid-filter HTTP cases (period, status, severity, monitorId).

**Test and gate results**
- Migration tests: **5/5 PASS** (`DatabaseMigrationIntegrationTest`).
- Uniqueness tests: **5/5 PASS** (`MonitorUniquenessIntegrationTest`, Hibernate `validate`).
- Full backend suite: **116 tests, 0 failures, 0 errors, 10 skipped** (the two gated classes) on the isolated test database.
- Packaged jar with Flyway + `JPA_DDL_AUTO=validate`: health `UP`; settings GET/PUT 200; create 201; duplicate 409; different method 201; archive 204; recreate 201.
- Phase 10 browser smoke: settings defaults/save on an empty table, create, duplicate form `409`, archive, recreate, dashboard, analytics, incidents, and notifications all passed on the migrated schema with no console errors or uncaught exceptions; 9 screenshots.
- `npx tsc --noEmit` exit 0; `npm test -- --run` 3 files / 16 tests; `npm run build` exit 0; `npm run lint` exit 0 with **0 errors and 10 pre-existing warnings**.
- Post-format and post-migration re-runs confirmed the frontend gates and browser smoke still pass. Lint autofix changed ~39 frontend files but formatting only; no logic, layout, or UI changes.

**Residual notes (non-blocking)**
- The 10 `react-refresh/only-export-components` warnings are pre-existing and do not fail lint.
- `npm run preview` remains broken by the existing TanStack Start/Nitro preview tooling; production build succeeds.
- Auth/session plumbing remains out of scope.
- Hibernate still logs the incubating `HHH90006001` UUID JDBC-type warning; behaviour is verified on MySQL 8.4.9 / Hibernate 6.6.13.

## 5. Blocker status

### Resolved and verified in Phase 4 and Phase 5 rounds

1. **DNS misclassification** — unresolvable hosts during a check were persisted as `INVALID_URL`. `DnsResolutionException` separates runtime DNS failure from SSRF policy rejection while remaining a `SsrfBlockedException` for registration; checks now record `FailureKind.DNS`.
2. **Circuit-open attempt count** — circuit-skipped checks recorded 1 attempt despite making no request; persistence now preserves `0`.
3. **Concurrent settings initialization** — two fresh-database checks raced to insert `app_settings` id 1. `SettingsService.getEntity()` serializes local creation, inserts in `REQUIRES_NEW`, and re-reads after a unique-key conflict.
4. **Scheduler loop isolation** — a submission exception for one endpoint could stop the tick; it is now logged per endpoint and the loop continues.
5. **Scheduler verification gap** — 9 deterministic integration tests plus a real timer runtime demonstration now cover scheduling, intervals, pause/resume, archive, concurrency, failure isolation, retries, timeouts, and recovery.
6. **Non-retryable failures bypassed breaker accounting** — 404/redirect/invalid-URL outcomes had to count as failed logical checks without being retried. `NonRetryableCheckException` carries the outcome through the breaker and is converted back once by `MonitoringHttpClient`.
7. **Empty actuator event history** — dynamically created breakers/retries were not registered with the actuator event consumer registry. Per-instance consumers are now attached when registry entries are added.
8. **Runtime breaker verification gap** — 13 client tests, 11 MySQL-backed integration tests and a full packaged-jar runtime run now cover retry, all documented breaker transitions, non-retryable accounting, manual bypass, isolation and actuator event history.

### Resolved and verified in the Workstream 10 round

9. **First settings save returned `409` on an empty database** — fixed in user Phase 8: `SettingsService.update()` read the singleton row inside the caller transaction while `getEntity()` created it in a nested `REQUIRES_NEW` transaction, so the caller snapshot missed the new row and `save()` attempted a duplicate id-1 insert. `getEntity()` now reads/creates in a fresh transaction when a transaction is active; Workstream 10 added HTTP-level coverage in `SettingsControllerHttpTest`, where the first `PUT /api/settings` returns `200` and creates exactly one row.
10. **No schema migration strategy** — Flyway V1–V3 now owns the schema; `ddl-auto` defaults to `validate`, legacy Hibernate schemas are baselined without data loss, and the gated migration suite proves fresh, no-op, legacy-adoption, duplicate-repair, and repeated-result cases.
11. **Duplicate guard was application-level** — the generated-hash unique index `uq_active_endpoint_url_method` now enforces one active monitor per normalized URL + method at the database level; concurrent creates, update collisions, direct inserts, archived re-creation, and normalization are covered by the gated uniqueness suite.
12. **Settings controller HTTP coverage gap** — 7 settings HTTP tests now cover defaults/no-row, first save, persistence, idempotency, validation, malformed bodies, nested nulls, and service validation; monitoring and notification HTTP hardening suites add 12 more tests.
13. **Lint formatting baseline** — the approved `eslint --fix` formatting pass reduced `npm run lint` to exit 0 with 0 errors and 10 pre-existing `react-refresh` warnings; tsc/tests/build/browser smoke were re-run afterward.

### Previously resolved, still green

- UUID/schema mismatch (`hibernate.type.preferred_uuid_jdbc_type=CHAR`).
- Auth-secret reuse on auth-type changes.
- Duplicate active monitors (`409`).
- Backend bean collision (`monitoringOkHttpClient`) and Lombok/JDK 23 annotation processing.
- Frontend missing modules/wiring; API-backed routing, UTC mapping, analytics hooks, and full browser E2E are now verified.

### Remaining risks (no blockers)

1. **Hibernate logs an incubating-setting warning** (`HHH90006001`) for the preferred UUID JDBC type; behaviour is verified on MySQL 8.4.9/Hibernate 6.6.13.
2. **Lint warnings remain** — 10 `react-refresh/only-export-components` warnings do not fail lint; they are pre-existing component/file-organization warnings.
3. **Auth/session plumbing remains** — authentication is out of scope.
4. **Transport retry accounting** — a stale pooled connection can make `attempt_count=2` while the controlled server logs one request; this is one logical check and one persisted row.
5. **Resilience4j time-series metrics** — `/actuator/metrics` does not list Resilience4j metric names; use the dedicated breaker/retry endpoints until a metrics binder is added.
6. **Documentation drift** — `AGENTS.md` calls the UI “dark-only”, while `src/styles.css` defines the green brand light theme. Visuals are unchanged; the stale note was intentionally not edited.
7. **Preview tooling** — `npm run preview` is broken by the existing TanStack Start/Nitro preview setup; production `npm run build` succeeds.
8. **Migration tests are opt-in and destructive** — they require `-Dmigration.tests=true`/`-Duniqueness.tests=true`, a running MySQL, and the exact `api_sentinel_test` database; they are intentionally skipped in the default suite.

## 6. Completion accounting

| Category | Count |
|---|---:|
| `COMPLETED` workstreams | **10** |
| `IN PROGRESS` workstreams | **0** |
| `BLOCKED` workstreams | **0** |
| `NOT STARTED` workstreams | **0** |
| **Total workstreams** | **10** |

**Overall completion = verified completed workstreams ÷ total workstreams = 10 ÷ 10 = 100%.**

All ten workstreams satisfy the completion rule. Workstream 5 is counted as complete because the user's Phase 4 scope explicitly includes scheduled monitoring; workstream 6 is counted as complete because user Phase 5 resilience behaviour passed both automated and real-runtime verification; workstream 7 is counted as complete because user Phase 6 incident lifecycle passed both automated MySQL tests and packaged-jar runtime verification; workstream 8 is counted as complete because user Phase 7 dashboard/analytics metrics passed 10 independent MySQL comparisons and packaged-jar runtime verification; workstream 9 is counted as complete because user Phase 8 frontend workflows passed full Chrome E2E against the packaged backend and MySQL, including empty, error, and responsive states; workstream 10 is counted as complete because the Flyway migrations, database uniqueness, settings/monitoring/notification HTTP coverage, analytics/incident invalid-filter coverage, lint cleanup, packaged-jar Flyway runtime, Phase 10 browser smoke, and every frontend/backend gate passed. The 10 opt-in tests skipped in the default suite were run separately with their gates enabled and passed 5/5 and 5/5.

## 7. Recommended recovery order

No workstream recovery is required. For future maintenance:

1. Run the normal gates: `npx tsc --noEmit`, `npm test -- --run`, `npm run build`, `npm run lint`, and `mvn test`.
2. With MySQL running, run the opt-in schema gates: `mvn test "-Dtest=DatabaseMigrationIntegrationTest" "-Dmigration.tests=true"` and `mvn test "-Dtest=MonitorUniquenessIntegrationTest" "-Duniqueness.tests=true"` against `api_sentinel_test` only.
3. Keep Flyway as the schema owner; add new migrations rather than editing applied ones, and never point `clean` or the destructive tests at production.
4. Optional cleanups: reduce the 10 `react-refresh` warnings, repair `npm run preview`, and add Resilience4j metrics binding if time-series metrics are needed.

## 8. Files changed

### Backend — main

- `backend/src/main/java/com/apisentinel/exception/DnsResolutionException.java` — **new**; distinguishes unresolvable-host failures from SSRF policy rejections while preserving registration-time `400` behaviour.
- `backend/src/main/java/com/apisentinel/security/UrlSafetyValidator.java` — throws `DnsResolutionException` for unresolved hosts; SSRF checks unchanged.
- `backend/src/main/java/com/apisentinel/client/MonitoringHttpClient.java` — Phase 4 DNS classification plus Phase 5 retry/breaker wrapping; retries only `RetryableCheckException` and converts carried outcomes back into one persisted result.
- `backend/src/main/java/com/apisentinel/client/NonRetryableCheckException.java` — **new**; carries non-5xx status, redirect and invalid-URL failures through the breaker without retrying them.
- `backend/src/main/java/com/apisentinel/config/MonitoringConfig.java` — retry/circuit-breaker registries plus per-instance event consumers so dynamically created `endpoint-<monitorId>` instances appear in actuator event endpoints.
- `backend/src/main/resources/application.properties` — actuator exposure includes `circuitbreakerevents` and `retryevents` alongside the existing breaker/retry/metrics endpoints.
- `backend/src/main/java/com/apisentinel/service/MonitoringPersistenceService.java` — preserves `attempt_count=0` for circuit-open checks instead of forcing 1.
- `backend/src/main/java/com/apisentinel/service/MonitoringScheduler.java` — logs and isolates per-endpoint submission/runtime failures so one monitor cannot stop the dispatch loop.
- `backend/src/main/java/com/apisentinel/service/SettingsService.java` — synchronized, `REQUIRES_NEW` single-row initialization with re-read after unique-key conflict; user Phase 8 additionally reads/creates in a fresh transaction whenever a transaction is already active, fixing the first-save `409` on an empty database.

**User Phase 6 additions**
- `backend/src/main/java/com/apisentinel/repository/IncidentRepository.java` — `PESSIMISTIC_WRITE` locked open-incident lookups for lifecycle/concurrency safety.
- `backend/src/main/java/com/apisentinel/service/IncidentService.java` — paginated/filtered `listPage`, acknowledgement audit + notification, manual-resolution linked recovery notification, archive notification, locked failure/recovery/archive handling.
- `backend/src/main/java/com/apisentinel/service/NotificationService.java` — `incidentAcknowledged`, manual-vs-automatic `incidentResolved`, `incidentArchived`, retained settings/read/dismiss behavior.
- `backend/src/main/java/com/apisentinel/controller/IncidentController.java` — `GET /api/incidents/page`; unpaged `/api/incidents`, detail, acknowledge, resolve, notes unchanged.
- No schema/migration changes; no frontend changes.

**User Phase 7 additions**
- `backend/src/main/java/com/apisentinel/service/AnalyticsService.java` — consistent paused/archived handling, `overviewAt` deterministic window, open/acknowledged/resolved incident counts, explicit slowest/least-reliable rankings, active-only result loading, failure-label fix, and grouped no-N+1 calculations.
- `backend/src/main/java/com/apisentinel/controller/AnalyticsController.java` — `GET /api/analytics/slowest` and `GET /api/analytics/least-reliable` with period/monitor/limit filters.
- `backend/src/main/java/com/apisentinel/dto/OverviewResponse.java` — additive `openIncidents` and `acknowledgedIncidents` fields; existing fields preserved.
- `backend/src/main/java/com/apisentinel/repository/IncidentRepository.java` — status counts and archived-monitor exclusion in overlapping-history queries.
- `backend/src/main/java/com/apisentinel/repository/MonitoringResultRepository.java` — active-only bulk history, grouped 30-day uptime, and failure grouping by status/failure kind.
- `backend/src/main/java/com/apisentinel/service/ApiEndpointService.java` — one grouped uptime query instead of per-monitor queries.
- `backend/src/main/java/com/apisentinel/service/MonitoringService.java` and `backend/src/main/java/com/apisentinel/controller/MonitoringController.java` — `GET /api/monitoring/checks` bulk active-monitor history for the workspace loader.
- No schema/migration changes and no production DB writes.

**Workstream 10 additions**
- `backend/pom.xml` — added `org.flywaydb:flyway-core` and `org.flywaydb:flyway-mysql` **10.20.1**.
- `backend/src/main/resources/application.properties` — Flyway enabled; `ddl-auto` defaults to `validate`; baseline-on-migrate at version `0`; clean disabled; existing MySQL/JPA/CORS/scheduler/retry/security settings preserved.
- `backend/src/main/resources/db/migration/V1__baseline_schema.sql` — **new**; idempotent baseline schema for all six tables and named indexes, safe for legacy Hibernate schemas.
- `backend/src/main/resources/db/migration/V2__add_active_monitor_unique_hash.sql` — **new**; stored generated `BINARY(32)` normalized URL + method hash, `NULL` for archived rows.
- `backend/src/main/resources/db/migration/V3__enforce_active_monitor_uniqueness.sql` — **new**; unique index `uq_active_endpoint_url_method`.
- `backend/src/main/java/com/apisentinel/service/ApiEndpointService.java` — create/update use `saveAndFlush` and translate the database unique-index race into the existing `ConflictException`/`409` message.
- `backend/src/test/resources/application-test.properties` and `application-mysql-test.properties` — Flyway disabled for the intentional Hibernate `create-drop` test profiles.

### Backend — tests (new/extended)

- `backend/src/test/java/com/apisentinel/client/MonitoringHttpClientRequestTest.java` — **new**, 3 tests: methods, headers, bearer/basic/API-key auth.
- `backend/src/test/java/com/apisentinel/client/MonitoringHttpClientCircuitBreakerTest.java` — extended from 7 to 13 tests: DNS/TLS classification, retry, timeout, connection, circuit states, non-retryable status accounting and redirects.
- `backend/src/test/java/com/apisentinel/service/MonitoringSchedulerTest.java` — **new**, 9 MySQL-backed scheduler integration tests using real local HTTP servers.
- `backend/src/test/java/com/apisentinel/service/MonitoringResilienceIntegrationTest.java` — **new**, 11 MySQL-backed resilience/actuator tests covering every documented fault-tolerance behaviour.
- `backend/src/test/java/com/apisentinel/service/IncidentLifecycleIntegrationTest.java` — **new**, 10 MySQL-backed tests with real `MockWebServer` HTTP checks, production monitoring service, MockMvc APIs, lifecycle notifications, pagination, archive retention, and concurrent failure deduplication.
- `backend/src/test/java/com/apisentinel/service/AnalyticsServiceIntegrationTest.java` — **new**, 10 MySQL-backed analytics tests with deterministic rows, independent SQL comparisons, UTC/boundary cases, empty/healthy/failed/mixed data, incidents, archived monitors, rankings, and real MockMvc HTTP requests.
- `backend/src/test/java/com/apisentinel/service/SettingsServiceIntegrationTest.java` — **new**, 1 MySQL-backed regression test: deletes the singleton settings row, performs the first update on an empty database, verifies the persisted account/company/thresholds, and restores the fixture.
- `backend/src/test/java/com/apisentinel/migration/DatabaseMigrationIntegrationTest.java` — **new, gated** (`-Dmigration.tests=true`), 5 tests: fresh V1–V3 migration, no-op re-run, legacy baseline adoption without data loss, duplicate-data V3 failure plus repair/retry, and repeated monitoring results. A hard guard refuses any JDBC schema name other than `api_sentinel_test`.
- `backend/src/test/java/com/apisentinel/service/MonitorUniquenessIntegrationTest.java` — **new, gated** (`-Duniqueness.tests=true`), 5 tests: concurrent creates, archived re-creation, update collisions, direct database rejection/normalization, and repeated results; runs with Flyway enabled and Hibernate `validate`.
- `backend/src/test/java/com/apisentinel/controller/SettingsControllerHttpTest.java` — **new**, 7 HTTP tests: defaults/no-row GET, first PUT, persistence, idempotency, bean validation, malformed/missing bodies, nested nulls, and service validation.
- `backend/src/test/java/com/apisentinel/controller/MonitoringControllerHttpTest.java` — **new**, 7 HTTP tests: latest `204`/`404`, period filtering, pagination clamp, invalid periods, archived bulk filtering, paused/unknown checks, and unknown history.
- `backend/src/test/java/com/apisentinel/controller/NotificationControllerHttpTest.java` — **new**, 5 HTTP tests: empty list, mark read/`404`/bad UUID, read-all, delete/`404`, and persisted fields.
- `backend/src/test/java/com/apisentinel/service/AnalyticsServiceIntegrationTest.java` — extended with invalid-period HTTP regression cases.
- `backend/src/test/java/com/apisentinel/service/IncidentLifecycleIntegrationTest.java` — extended with invalid status/severity/period/monitorId filter cases.

Previously added Phase 2/3 files remain in place: `application-mysql-test.properties`, `SchemaVerificationTest`, `RepositoryPersistenceTest`, `ApiEndpointServiceTest`, and `ApiEndpointControllerHttpTest`.

### Database

- `api_sentinel_test` — recreated clean for runtime demos; the normal automated suite uses `create-drop`, while the gated migration/uniqueness tests and Workstream 10 runtime use Flyway `V1`–`V3` with `ddl-auto=validate`. Phase 5 retained 9 endpoints/20 results/9 incidents; Phase 6 runtime captured 4 endpoints/14 results/5 incidents and notifications in `phase6-runtime-evidence.json`; Phase 7 runtime seeded 3 monitors/6 results/3 incidents in `phase7-runtime-evidence.json`; Phase 8 truncated all six tables and verified the empty-database UI. Workstream 10 finally left 2 endpoint rows for the Phase 10 smoke URL (1 archived, 1 active) and 1 settings row, with `flyway_schema_history` containing only V1–V3 all successful (`phase10-evidence\final-db-state.txt`).
- `api_sentinel_backend_test` — separate database previously used by the 85-test backend suite with `ddl-auto=create-drop`. The final 116-test suite ran against `api_sentinel_test`; the gated schema tests use that same isolated schema.
- `api_sentinel` — no production `api_sentinel` schema exists in the isolated MySQL datadir; it was never mounted, recreated, erased, or written to.

### Frontend

- No frontend files changed in Phase 4 or Phase 5. Existing design, colors, layout, animations, and functionality were preserved.
- User Phase 7 changed only frontend data fetching, not styling/layout/animations: `src/services/monitors.ts` added `monitorsService.allChecks`; `src/hooks/use-api.ts` added `useAllChecks`; `src/lib/store/sentinel-store.tsx` replaced per-monitor check-history requests in `useWorkspaceData` with one bulk request/one backend query; `GET /api/monitoring/checks` was added server-side. Existing `useChecksForMonitors` remains for page-specific uses.

**User Phase 8 additions (API-backed integration; no styling/layout/theme redesign)**
- `src/services/dto.ts`, `src/services/mappers.ts`, `src/services/mappers.test.ts` — backend DTO contracts, UTC `LocalDateTime` mapping, monitor/incident/notification/settings/analytics mappers, and 11 mapper/contract tests.
- `src/services/analytics.ts`, `src/services/monitors.ts` — analytics overview/uptime/latency/comparison/failures and monitor Check Now/history calls.
- `src/hooks/use-api.ts` — analytics/filter queries and mutation invalidation for monitors, incidents, notifications, and settings.
- `src/lib/store/sentinel-store.tsx`, `src/lib/types.ts` — API-backed workspace loader, error state, loading state, and shared domain types.
- `src/routes/index.tsx` — dashboard loads real analytics overview/uptime/latency plus bulk checks; period switch 24h/7d/30d.
- `src/routes/analytics.tsx` — all five analytics endpoints, period switch, endpoint filter, comparison table, empty/error states.
- `src/routes/monitors.index.tsx`, `src/routes/monitors.$monitorId.index.tsx` — list filters/search, create/edit validation, detail, Check Now, history, pause/resume, archive.
- `src/routes/incidents.index.tsx`, `src/routes/incidents.$incidentId.tsx` — active/resolved/severity filters, detail fields, acknowledge, note, resolve, timeline, affected-API navigation.
- `src/routes/notifications.tsx` — list, unread filter, read, read-all, dismiss, navigation, empty and error/Retry states.
- `src/routes/settings.tsx` — defaults, validation, save, persistence, thresholds, inline error and workspace error/Retry.
- `src/components/layout/page.tsx` — shared page container/header adjustments needed by the pages above.
- `src/test/app-routing.test.tsx` — route rendering/guard tests; `src/routeTree.gen.ts` regenerated by TanStack Router.

**Workstream 10 (formatting only)**
- `npx eslint . --fix` formatted ~39 frontend files. No component logic, styling tokens, layout, animations, API calls, or route behavior changed; only formatting. Post-format `tsc`, 16 tests, build, and Phase 10 browser smoke all passed.

### Documentation

- `DEVELOPMENT_PROGRESS.md` — updated with Phase 4, user Phase 5, user Phase 6, user Phase 7, user Phase 8, and Workstream 10 implementation details, defect fixes, the 116-test verification matrix (10 opt-in tests documented separately), Flyway migration/uniqueness evidence, controller hardening, lint cleanup, controlled runtime/SQL/browser evidence, actuator capture, phase-number reconciliation, remaining issues, and 10/10 = 100% accounting.

### Build artifact / verification tooling

- `backend/target/api-sentinel-backend-1.0.0.jar` — rebuilt from final Workstream 10 sources with `mvn -q -DskipTests package` after the full test run (**66,856,776 bytes**, SHA-256 `9D96B1C62CB7E689A6EEBD5AA520C4892866F6B3484C28D68EE1367F9AC1BB22`).
- Temporary verification tooling only: `phase5-server.js`, `phase5-create-monitors.ps1`, `phase5-runtime-scenarios.ps1`, `phase5-monitors.json`, `phase5-full-test.log`, `phase5-resilience-test.log`, `phase5-package.log`, `phase5-runtime-evidence.txt`, `phase6-runtime.cjs`, `phase6-runtime-evidence.json`, `phase6-java.log`, `phase7-runtime.cjs`, `phase7-runtime-evidence.json`, and `phase7-java.log`. User Phase 8 added the CDP harness `cdp-lib.cjs`/`phase8-util.cjs`, the E2E scripts `phase8-settings*.cjs`, `phase8-monitors*.cjs`, `phase8-incidents.cjs`, `phase8-notifications*.cjs`, `phase8-dashboard.cjs`, `phase8-responsive.cjs`, and `phase8-empty.cjs`, plus `phase8-evidence/results.json` and 59 screenshots. Workstream 10 added `phase10-smoke.cjs`, `cdp-lib-phase10.cjs`, `phase10-evidence\runtime-flow.json`, `phase10-evidence\browser-results.json`, `phase10-evidence\final-db-state.txt`, 9 screenshots, and the `phase10-migration-tests.log`/`phase10-uniqueness-tests.log` logs under `C:\Users\dsouz\AppData\Local\Temp\opencode`. None are part of the shipped application source.

### Notes

- No production code uses mock monitoring results; all runtime checks were real HTTP requests to the controlled Node server, and automated tests use real local HTTP servers plus MySQL.
- The scheduler bean is disabled in the shared test profile, so scheduler tests construct the production scheduler and call `dispatchDueChecks()` deterministically; the runtime demonstration verified the actual `@Scheduled` timer.
- `/actuator/metrics` does not list Resilience4j metric names in this configuration; breaker/retry state and event history are captured from the dedicated actuator endpoints instead.
- User Phase 8 browser evidence used the installed Chrome 158 over the DevTools Protocol (no Playwright/Puppeteer), the packaged jar on `127.0.0.1:8080`, Vite on `localhost:5173` with `VITE_API_BASE_URL=http://127.0.0.1:8080`, and the isolated MySQL datadir. All assertions read the real API and MySQL; no browser mocks were used.
- The paired aborted/successful API requests seen in DevTools are React StrictMode double-mount artifacts of the Vite dev server; production behaviour is one successful query per request.
- `AGENTS.md` says the UI is “dark-only”, but `src/styles.css` is the green brand light theme. The Phase 8 work preserved the actual theme tokens and changed no styles.
- Flyway is now the schema owner. `V1` is a safe baseline for pre-existing Hibernate schemas, `V2` adds the generated hash column, and `V3` adds the unique index; do not edit applied migrations. `spring.flyway.clean-disabled=true` is intentional.
- The migration and uniqueness suites are destructive by design and opt-in (`-Dmigration.tests=true`, `-Duniqueness.tests=true`). They hard-fail unless the JDBC database is exactly `api_sentinel_test`; never run them against production.
- Lint autofix changed ~39 frontend files with formatting only. The 10 remaining `react-refresh/only-export-components` warnings are pre-existing and non-failing.
