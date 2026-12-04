# FRONTEND_ANALYSIS.md

## Scope
Analysis of the existing **API Sentinel** frontend in `C:\Users\dsouz\API-Sentinel-main` before implementing a Java Spring Boot + MySQL backend and integrating it.

> Important observation: the frontend is currently in a **transitional/broken state**. Routes/pages are mostly wired to a legacy local store (`@/lib/store/sentinel-store`, `WorkspaceGate`, `useSentinel`, `summarizeMonitors`, `AppData`), while a newer API/service layer (`src/services/*`, `src/hooks/use-api.ts`, `src/components/api-state.tsx`) also exists but is not connected to routes. Several imported modules are missing. Integration must restore a working frontend while preserving UI/layout/theme/components.

## 1. Existing Frontend Structure

### Root / config
- `package.json` - TanStack Start + React 19 + TS + Vite 8 + TanStack Router/Query + Tailwind v4 + shadcn/ui + RHF/Zod + Recharts + Vitest.
- `vite.config.ts` - uses `@lovable.dev/vite-tanstack-config`; SSR server entry `server`.
- `tsconfig.json` - strict TS, `@/* -> src/*`, bundler resolution.
- `vitest.config.ts` - jsdom tests.
- `components.json` - shadcn new-york config.
- `src/styles.css` - dark-only theme tokens; success/warning/destructive map to operational/degraded/down.
- `AGENTS.md` - legacy rules mention local store + mock seed + server check function; current code differs.

### App/runtime
- `src/router.tsx` - creates QueryClient per request; retries only retryable ApiErrors.
- `src/routes/__root.tsx` - root shell, QueryClientProvider, lazy `AppShell`.
- `src/start.ts` - TanStack Start middleware (error + CSRF for server functions).
- `src/server.ts` - SSR fetch wrapper/error normalization.
- `src/routeTree.gen.ts` - generated route tree.

### Routes/pages (`src/routes`)
| Route | File | Current UI purpose | Current data wiring | Status |
|---|---|---|---|---|
| `/` | `index.tsx` | Dashboard: stats, response/uptime charts, endpoint list, recent incident activity | Legacy store: `WorkspaceGate`, `summarizeMonitors`, `AppData`, `bucketize/checksInWindow` | Broken imports |
| `/monitors` | `monitors.index.tsx` | Monitors table: search/filter/sort, check now/edit/pause-resume/delete | Legacy store + missing `useRunMonitorCheck` | Broken imports |
| `/monitors/new` | `monitors.new.tsx` | Create monitor form | Legacy `actions.addMonitor` | Broken imports |
| `/monitors/$monitorId/edit` | `monitors.$monitorId.edit.tsx` | Edit monitor form | Legacy `actions.updateMonitor` | Broken imports |
| `/incidents` | `incidents.index.tsx` | Incident table, tabs/filters, actions, history | Legacy store + missing `IncidentActions` | Broken imports |
| `/incidents/$incidentId` | `incidents.$incidentId.tsx` | Incident detail, timeline, add note, affected API, details | Legacy store + missing `IncidentActions` | Broken imports |
| `/analytics` | `analytics.tsx` | Period/endpoint analytics, charts, comparison table | Legacy store, missing `bucketize/deriveStatus` | Broken imports |
| `/notifications` | `notifications.tsx` | Notification feed, read/dismiss | Legacy store, missing `NotificationKind` type | Broken imports |
| `/settings` | `settings.tsx` | Account/notifications/thresholds/monitoring/data settings | Legacy store actions | Broken imports |

No login/register route files exist, but `app-shell.tsx` treats `/login,/register` as auth pages.

### Components
- Layout: `components/layout/app-shell.tsx`, `app-header.tsx`, `app-sidebar.tsx`, `page.tsx` (`PageContainer/PageHeader/Panel/EmptyState`), `logo.tsx`.
- Shared state/UI: `components/api-state.tsx` (`ApiErrorState`, `QueryState`), `skeletons.tsx`, `stat-card.tsx`, `error-boundary.tsx`.
- Monitoring: `components/monitors/monitor-form.tsx` - full create/edit form with Zod/RHF and backend field error mapping.
- Status: `components/status/status-badges.tsx` - monitor/severity/incident/method badges and status meta.
- Charts: `components/charts/time-series-charts.tsx` - `ResponseTimeChart`, `UptimeChart`, `SimpleBarChart` (expects `points`; legacy routes pass `buckets/bucketMs`).
- Incidents: `components/incidents/timeline.tsx`; missing `incident-actions.tsx`.
- `components/ui/*` - shadcn primitives.

### Lib
- `lib/types.ts` - UI domain types.
- `lib/format.ts` - formatting helpers.
- `lib/monitoring/metrics.ts` - pure helpers: `uptimePercent`, `latencyStats`, `failureDistribution`, `checksInWindow`, `PERIODS`. Missing exports used by routes: `bucketize`, `deriveStatus`.
- `lib/preferences.ts` - local browser preferences (small subset).
- `lib/auth/session.ts` - localStorage JWT session.
- `lib/utils.ts`, error helpers, hooks.

### Services/hooks (newer API layer, partially complete)
- `services/config.ts` - `VITE_API_BASE_URL`.
- `services/http.ts` - central fetch client, timeout, auth bearer, ApiError mapping.
- `services/errors.ts` - `ApiError` kinds.
- `services/dto.ts` - backend DTO contract shapes.
- `services/mappers.ts` - DTO <-> UI mapping.
- `services/auth.ts` - login/register.
- `services/monitors.ts` - list/get/create/update/delete/pause/resume/checks.
- `services/incidents.ts` - list only.
- `services/analytics.ts` - overview/uptime/latency.
- `hooks/use-api.ts` - TanStack Query hooks/mutations for monitors/incidents/analytics.
- `hooks/use-session.ts`, `use-sign-out.ts`.

### Missing modules referenced by current routes
- `src/lib/store/sentinel-store.tsx` (WorkspaceGate, useSentinel, summarizeMonitors, MonitorSummary)
- `src/hooks/use-run-check.ts`
- `src/components/incidents/incident-actions.tsx`
- `src/lib/mock/seed.ts` (mentioned by AGENTS, absent)
- `src/lib/monitoring/checks.functions.ts` (mentioned by AGENTS, absent)
- Missing chart export: `UptimeStrip` from `time-series-charts.tsx`
- Missing metrics exports: `bucketize`, `deriveStatus`
- Missing types referenced by routes: `AppData`, `Settings`, `Notification`, `NotificationKind`

## 2. Existing TypeScript Interfaces / Data Models

### UI domain (`src/lib/types.ts`)
- `HttpMethod = GET|POST|PUT|PATCH|DELETE|HEAD`
- `MonitorStatus = operational|degraded|down|paused|pending`
- `Monitor` - id,name,url,method,intervalSeconds,timeoutMs,expectedStatus,headers,authType,authUsername,apiKeyHeader,paused,status,lastResponseMs,uptimePercent,lastCheckedAt,createdAt
- `MonitorInput` - create/edit input; auth secrets blank means keep existing.
- `CheckResult` - id,monitorId,at,responseMs,statusCode,ok,error
- `Incident` - id,monitorId,monitorName,title,severity,status,startedAt,acknowledgedAt,resolvedAt,events[]
- `IncidentEvent` - at,type(`opened|acknowledged|resolved|note|update`),message
- `AnalyticsOverview`, `UptimePoint`, `LatencyPoint`, `Period`
- `AuthUser/AuthSession`
- `LocalPreferences`

### DTO contract (`src/services/dto.ts`)
- Auth: `LoginRequestDto`, `RegisterRequestDto`, `AuthResponseDto`
- Monitors: `MonitorDto`, `MonitorRequestDto`, `CheckDto`
- Incidents: `IncidentDto`, `IncidentEventDto`
- Analytics: `AnalyticsOverviewDto`, `UptimePointDto`, `LatencyPointDto`
- `PageDto<T>`/`ListResponse<T>` support.

## 3. Mock/Sample/Local Persistence

- No `src/lib/mock/seed.ts` file exists currently.
- No localStorage business-data store file exists currently; routes still expect one.
- `lib/preferences.ts` stores browser-only UI preferences (`api-sentinel:preferences`).
- `lib/auth/session.ts` stores session token in localStorage (`api-sentinel:session`).
- Settings page includes "Reset sample data"/"Start from scratch" actions from old store model - these are incompatible with real backend persistence and should be replaced/disabled appropriately.

## 4. Frontend Operations Requiring Backend

### Endpoint management
- List monitors, get monitor detail, create, update, delete.
- Pause/resume monitoring.
- Manual "Check now".

### Monitoring/check history
- Run real check and persist result.
- Fetch latest check/result and history by period.
- Display response time, status code, ok/failure, timestamps.

### Dashboard/analytics
- Overview stats (total/active/inactive/healthy/unhealthy/avg response/uptime/incidents/active incidents).
- Uptime series, response/latency series, failure distribution, endpoint comparison.

### Incidents
- List incidents, incident detail.
- Auto-create on failure, avoid duplicate open incident per ongoing failure period.
- Acknowledge, resolve, add note/update.
- Resolve/update on recovery.

### Settings/notifications (frontend currently has UI)
- Settings UI exists but backend persistence is not in existing service layer; can be implemented as backend settings endpoints or adapted to local preferences where safe. User asked for full functional app; prefer backend persistence for monitoring-relevant settings, keep harmless UI prefs local if needed.
- Notifications UI exists; backend can expose notifications derived from incidents/events or a notifications table. Minimal viable integration: derive notifications from incident events or persist notifications.

## 5. Required Backend Features (from request)

1. **API Endpoint Management** - CRUD, toggle/enable-disable, validate URL/method/interval, manual check.
2. **Automated Monitoring Engine** - scheduled checks at configured intervals, real HTTP requests, capture status/response time/timestamp/success/failure, handle timeout/DNS/connectivity errors, async/non-blocking, persist every result.
3. **Dashboard** - real DB stats: total/active/inactive/healthy/unhealthy/avg response/overall uptime/total incidents/active incidents.
4. **Incident Management** - auto create on failure/unhealthy, fields, history, acknowledge/resolve, filtering, no duplicate incidents per ongoing failure period, recovery updates incident.
5. **Analytics** - avg/min/max response, uptime %, downtime duration, success/failure rate, historical data, filters 24h/7d/30d.
6. **Manual Check Now** - real request, measure, capture, save, update latest status, return result.
7. **Retry + Circuit Breaker** - Resilience4j configurable retries/delay/circuit breaker states/threshold/recovery; reflect retries correctly; no misleading duplicate incidents for internal retries.

## 6. Proposed MySQL Entities

### `api_endpoints`
- `id` (PK, UUID/CHAR(36) or BIGINT; prefer UUID string for frontend compatibility)
- `name`, `url`, `http_method` (enum), `monitoring_interval_seconds`, `timeout_ms`, `expected_status_code`
- `description` (nullable), `enabled`/`paused` boolean
- `headers_json` (JSON/text), auth fields (`auth_type`, `auth_username`, `api_key_header`, encrypted/secret refs or encrypted values; never return secrets)
- `last_status`, `last_response_ms`, `last_checked_at`, `created_at`, `updated_at`
- indexes: enabled, last_checked_at, created_at

### `monitoring_results`
- `id` PK
- `endpoint_id` FK -> api_endpoints
- `checked_at`, `response_time_ms` nullable, `status_code` nullable
- `success` boolean, `error_message` nullable
- `attempt_count`/retry metadata optional
- indexes: endpoint_id+checked_at, checked_at, success

### `incidents`
- `id` PK
- `endpoint_id` FK
- `title`, `description`
- `severity` enum, `status` enum
- `started_at`, `acknowledged_at`, `resolved_at`
- `failure_count`, `last_failure_at`, `last_error`
- indexes: endpoint_id+status, status, started_at

### `incident_events`
- `id` PK
- `incident_id` FK
- `event_type` enum, `message`, `created_at`
- index: incident_id+created_at

### Optional `monitoring_configuration` / `app_settings`
- only if needed for global defaults/thresholds; can be single-row settings table.

## 7. API Endpoint Mapping

The user requested specific routes; existing frontend services expect slightly different routes. I will implement the requested routes and provide compatibility where practical, while updating frontend service layer to the canonical backend contract.

### Requested by user
- Endpoints: `GET/POST /api/endpoints`, `GET/PUT/DELETE /api/endpoints/{id}`, `PATCH /api/endpoints/{id}/toggle`
- Monitoring: `POST /api/monitoring/{id}/check`, `GET /api/monitoring/{id}/history`, `GET /api/monitoring/history`, `GET /api/monitoring/{id}/latest`
- Dashboard: `GET /api/dashboard/overview`, `/uptime`, `/response-times`, `/health-distribution`
- Incidents: `GET /api/incidents`, `GET /api/incidents/{id}`, `PATCH /api/incidents/{id}/acknowledge`, `PATCH /api/incidents/{id}/resolve`
- Analytics: `GET /api/analytics/uptime`, `/response-time`, `/availability`

### Frontend currently expects
- `/api/monitors` CRUD + `/pause` `/resume` + `/checks?period=`
- `/api/incidents` list
- `/api/analytics/overview?period=&monitorId=`, `/uptime`, `/latency`
- Auth `/api/auth/login|register`

### Integration mapping (planned)
| Frontend need | Backend endpoint (planned) | Notes |
|---|---|---|
| List monitors | `GET /api/endpoints` (+ alias `/api/monitors`) | Return monitor DTO shape used by mapper |
| Get monitor | `GET /api/endpoints/{id}` |  |
| Create monitor | `POST /api/endpoints` | validate URL/method/interval/timeout |
| Update monitor | `PUT /api/endpoints/{id}` |  |
| Delete monitor | `DELETE /api/endpoints/{id}` |  |
| Pause/resume/toggle | `PATCH /api/endpoints/{id}/toggle` and/or `/pause` `/resume` | Frontend currently calls pause/resume |
| Manual check | `POST /api/monitoring/{id}/check` | also expose service hook |
| History | `GET /api/monitoring/{id}/history?period=24h|7d|30d` | map to CheckResult |
| Dashboard overview | `GET /api/dashboard/overview` | use for dashboard cards |
| Dashboard charts | `GET /api/dashboard/response-times`, `/uptime`, `/health-distribution` | adapt to chart components |
| Incidents list/detail | `GET /api/incidents`, `/api/incidents/{id}` |  |
| Ack/resolve | `PATCH /api/incidents/{id}/acknowledge`, `/resolve` | add UI actions |
| Add note | `POST /api/incidents/{id}/notes` (needed by existing detail UI) | user requested incident history; note is existing UI feature |
| Analytics | `/api/analytics/uptime`, `/response-time`, `/availability` (+ overview/latency aliases as needed) | align with requested names |

## 8. Frontend-to-Backend Integration Plan

### Phase A - Stabilize frontend contracts
1. Add missing type exports/interfaces needed by routes or refactor routes to existing types.
2. Implement missing UI wiring pieces: `QueryState`-based loading/error/empty handling, incident actions, check-now hook/mutation, chart/metrics adapters.
3. Replace legacy store imports in routes with TanStack Query hooks/services.
4. Preserve visual layout/components/styles.

### Phase B - Backend foundation
1. Create `backend/` Spring Boot Maven project (Java 21, Boot 3.x, JPA, Validation, Actuator, MySQL, Resilience4j, Lombok optional, springdoc).
2. Configure `application.properties`/env vars, CORS, Jackson, scheduling, async executor, HTTP client timeouts.
3. Add entities, repositories, DTOs, mappers, services, controllers, exception handler.

### Phase C - Core features
1. Endpoint CRUD + validation + toggle.
2. Monitoring engine: scheduler + async checks + persistence + latest status update.
3. Manual check endpoint.
4. Incident creation/update/ack/resolve with dedupe per open failure period.
5. Dashboard and analytics queries from real DB records.

### Phase D - Integration
1. Update frontend `services/*`, `dto.ts`, `mappers.ts`, `hooks/use-api.ts` to match backend.
2. Wire all routes/pages to real API.
3. Add Vite dev proxy or CORS; set `VITE_API_BASE_URL` env example.
4. Handle auth: if backend has no auth requirement, frontend should not block; adapt session-gated UI.

### Phase E - Tests and verification
1. JUnit/Mockito unit tests for services/metrics/incident dedupe.
2. MockMvc controller tests.
3. Frontend tests/build (`npm run test`, `npm run build`).
4. Run backend with MySQL config and smoke test APIs.

## 9. Risks / Decisions

- **Route contract mismatch**: user-specified API paths differ from existing frontend services; resolve by supporting requested paths and updating frontend service layer.
- **Broken frontend baseline**: current routes reference missing modules; integration must fix these without redesigning UI.
- **Auth mismatch**: frontend has auth/session plumbing and login/register service calls, but user said "Authentication is NOT required for this version". I will avoid forcing login; backend can run without auth, frontend should allow access.
- **Notifications/settings**: UI exists but no backend contract in services. Implement minimal backend support or convert to clearly-labeled local/browser-only settings where appropriate; avoid fake data.
- **Secrets**: monitor auth secrets must not be returned in plain GET responses; store securely/configurably.
- **Scheduler blocking**: use async executor + per-request timeouts + Resilience4j; never block scheduler on slow endpoint.
- **No git repo**: be careful not to overwrite unrelated files; keep changes targeted.

## 10. Files Most Likely to Change

### Frontend
- `src/lib/types.ts`
- `src/lib/monitoring/metrics.ts`
- `src/services/dto.ts`, `mappers.ts`, `monitors.ts`, `incidents.ts`, `analytics.ts`, `auth.ts`, `config.ts`
- `src/hooks/use-api.ts` (+ new hooks as needed)
- `src/routes/*.tsx` (data wiring only)
- `src/components/incidents/incident-actions.tsx` (new)
- `src/components/charts/time-series-charts.tsx` (add `UptimeStrip` adapter if needed)
- `src/components/layout/page.tsx` or new `WorkspaceGate` compatibility wrapper (if chosen)
- `.env.example` / README updates

### Backend (new)
- `backend/pom.xml`
- `backend/src/main/resources/application.properties`
- `backend/src/main/java/com/apisentinel/**`
- `backend/src/test/java/com/apisentinel/**`
- `backend/README.md`
