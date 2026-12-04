// Converts backend DTOs into UI domain types. Adjust here if the real JSON differs.
import type {
  AnalyticsOverviewDto,
  AuthResponseDto,
  CheckDto,
  ComparisonDto,
  FailureDistributionDto,
  IncidentDto,
  LatencyPointDto,
  ListResponse,
  MonitorDto,
  MonitorRequestDto,
  NotificationDto,
  SettingsDto,
  Timestamp,
  UptimePointDto,
} from "@/services/dto";
import { ApiError } from "@/services/errors";
import {
  HTTP_METHODS,
  type AnalyticsOverview,
  type AppNotification,
  type AuthSession,
  type AuthType,
  type CheckResult,
  type EndpointComparison,
  type FailureBucket,
  type HeaderPair,
  type HttpMethod,
  type Incident,
  type IncidentEvent,
  type IncidentSeverity,
  type IncidentStatus,
  type LatencyPoint,
  type Monitor,
  type MonitorInput,
  type MonitorStatus,
  type NotificationKind,
  type Settings,
  type UptimePoint,
} from "@/lib/types";

/**
 * Parses ISO strings or epoch ms. Spring Boot serializes `LocalDateTime` without an offset;
 * the backend stores timestamps in UTC (`hibernate.jdbc.time_zone=UTC`), so append `Z`
 * unless the value already carries an explicit zone.
 */
export function toEpoch(value: Timestamp | null | undefined): number | null {
  if (value === null || value === undefined || value === "") return null;
  if (typeof value === "number") return Number.isFinite(value) ? value : null;

  const raw = value.trim();
  if (!raw) return null;
  const dateOnly = /^\d{4}-\d{2}-\d{2}$/.test(raw);
  const naiveDateTime = /^\d{4}-\d{2}-\d{2}[T ]\d{2}:\d{2}(?::\d{2}(?:\.\d+)?)?$/.test(raw);
  const normalized = dateOnly
    ? `${raw}T00:00:00Z`
    : naiveDateTime
      ? `${raw.replace(" ", "T")}Z`
      : raw;

  const n = Date.parse(normalized);
  return Number.isFinite(n) ? n : null;
}

function num(value: number | null | undefined): number | null {
  return typeof value === "number" && Number.isFinite(value) ? value : null;
}

/** Accepts a plain array or a Spring `Page<T>`; anything else is treated as an empty list. */
export function unwrapList<T>(body: ListResponse<T> | null): T[] {
  if (!body) return [];
  if (Array.isArray(body)) return body;
  if (Array.isArray(body.content)) return body.content;
  return [];
}

export function toMonitorStatus(status: string | null | undefined, paused: boolean): MonitorStatus {
  if (paused) return "paused";
  switch ((status ?? "").toUpperCase()) {
    case "OPERATIONAL":
    case "UP":
      return "operational";
    case "DEGRADED":
      return "degraded";
    case "DOWN":
      return "down";
    case "PAUSED":
      return "paused";
    default:
      return "pending";
  }
}

const AUTH_FROM_DTO: Record<string, AuthType> = {
  NONE: "none",
  BEARER: "bearer",
  BASIC: "basic",
  API_KEY: "apiKey",
};
const AUTH_TO_DTO = { none: "NONE", bearer: "BEARER", basic: "BASIC", apiKey: "API_KEY" } as const;

function toHeaders(headers: MonitorDto["headers"]): HeaderPair[] {
  if (!headers) return [];
  if (Array.isArray(headers))
    return headers.filter((h) => h && h.key).map((h) => ({ key: h.key, value: h.value ?? "" }));
  return Object.entries(headers).map(([key, value]) => ({ key, value: String(value) }));
}

function toMethod(method: string | undefined): HttpMethod {
  const upper = (method ?? "GET").toUpperCase();
  return (HTTP_METHODS as readonly string[]).includes(upper) ? (upper as HttpMethod) : "GET";
}

export function toMonitor(dto: MonitorDto): Monitor {
  const paused = dto.paused === true || (dto.status ?? "").toUpperCase() === "PAUSED";
  return {
    id: String(dto.id),
    name: dto.name,
    url: dto.url,
    method: toMethod(dto.method),
    intervalSeconds: dto.intervalSeconds ?? 60,
    timeoutMs: dto.timeoutMs ?? 10000,
    expectedStatus: dto.expectedStatusCode ?? 200,
    headers: toHeaders(dto.headers),
    authType: AUTH_FROM_DTO[(dto.authType ?? "NONE").toUpperCase()] ?? "none",
    authUsername: dto.authUsername ?? null,
    apiKeyHeader: dto.apiKeyHeader ?? null,
    paused,
    status: toMonitorStatus(dto.status, paused),
    lastResponseMs: num(dto.lastResponseTimeMs),
    uptimePercent: num(dto.uptimePercentage),
    lastCheckedAt: toEpoch(dto.lastCheckedAt),
    createdAt: toEpoch(dto.createdAt),
  };
}

export function toMonitorRequest(input: MonitorInput): MonitorRequestDto {
  const req: MonitorRequestDto = {
    name: input.name,
    url: input.url,
    method: input.method,
    intervalSeconds: input.intervalSeconds,
    timeoutMs: input.timeoutMs,
    expectedStatusCode: input.expectedStatus,
    headers: Object.fromEntries(
      input.headers.filter((h) => h.key.trim()).map((h) => [h.key.trim(), h.value]),
    ),
    authType: AUTH_TO_DTO[input.auth.type],
  };
  const auth = input.auth;
  if (auth.type === "bearer" && auth.token) req.authToken = auth.token;
  if (auth.type === "basic") {
    req.authUsername = auth.username;
    if (auth.password) req.authPassword = auth.password;
  }
  if (auth.type === "apiKey") {
    req.apiKeyHeader = auth.headerName;
    if (auth.value) req.apiKeyValue = auth.value;
  }
  return req;
}

export function toCheck(dto: CheckDto, monitorId: string): CheckResult | null {
  const at = toEpoch(dto.checkedAt);
  if (at === null) return null;
  return {
    id: dto.id === undefined ? null : String(dto.id),
    monitorId: dto.monitorId === undefined ? monitorId : String(dto.monitorId),
    at,
    responseMs: num(dto.responseTimeMs),
    statusCode: num(dto.statusCode),
    ok: dto.success === true,
    error: dto.errorMessage ?? null,
  };
}

function toSeverity(value: string | undefined): IncidentSeverity {
  const v = (value ?? "").toUpperCase();
  return v === "CRITICAL" ? "critical" : v === "MINOR" ? "minor" : "major";
}

function toIncidentStatus(
  value: string | undefined,
  resolvedAt: number | null,
  acknowledgedAt: number | null,
): IncidentStatus {
  const v = (value ?? "").toUpperCase();
  if (v === "RESOLVED" || (!v && resolvedAt)) return "resolved";
  if (v === "ACKNOWLEDGED" || (!v && acknowledgedAt)) return "acknowledged";
  return "open";
}

const EVENT_TYPES: IncidentEvent["type"][] = [
  "opened",
  "acknowledged",
  "resolved",
  "note",
  "update",
];

export function toIncident(dto: IncidentDto): Incident | null {
  const startedAt = toEpoch(dto.startedAt);
  if (startedAt === null) return null;
  const acknowledgedAt = toEpoch(dto.acknowledgedAt);
  const resolvedAt = toEpoch(dto.resolvedAt);
  const title =
    dto.title || dto.description || `Incident on ${dto.monitorName ?? `monitor ${dto.monitorId}`}`;

  let events: IncidentEvent[] = [];
  for (const e of dto.events ?? []) {
    const at = toEpoch(e.timestamp);
    if (at === null) continue;
    const t = (e.type ?? "update").toLowerCase() as IncidentEvent["type"];
    events.push({ at, type: EVENT_TYPES.includes(t) ? t : "update", message: e.message });
  }
  // Without an events list, build the timeline only from timestamps the backend provided.
  if (events.length === 0) {
    events = [{ at: startedAt, type: "opened", message: dto.description || title }];
    if (acknowledgedAt)
      events.push({ at: acknowledgedAt, type: "acknowledged", message: "Incident acknowledged." });
    if (resolvedAt)
      events.push({ at: resolvedAt, type: "resolved", message: "Incident resolved." });
  }
  events.sort((a, b) => a.at - b.at);

  return {
    id: String(dto.id),
    monitorId: String(dto.monitorId),
    monitorName: dto.monitorName ?? null,
    title,
    severity: toSeverity(dto.severity),
    status: toIncidentStatus(dto.status, resolvedAt, acknowledgedAt),
    startedAt,
    acknowledgedAt,
    resolvedAt,
    failureCount: dto.failureCount ?? 0,
    lastFailureAt: toEpoch(dto.lastFailureAt),
    lastError: dto.lastError ?? null,
    events,
  };
}

export function toOverview(dto: AnalyticsOverviewDto): AnalyticsOverview {
  return {
    totalMonitors: dto.totalMonitors ?? 0,
    operationalMonitors: dto.operationalMonitors ?? 0,
    degradedMonitors: dto.degradedMonitors ?? 0,
    downMonitors: dto.downMonitors ?? 0,
    pausedMonitors: dto.pausedMonitors ?? 0,
    activeIncidents: dto.activeIncidents ?? 0,
    uptimePercent: num(dto.uptimePercentage),
    avgResponseMs: num(dto.averageResponseTimeMs),
    minResponseMs: num(dto.minResponseTimeMs),
    maxResponseMs: num(dto.maxResponseTimeMs),
    totalChecks: dto.totalChecks ?? 0,
    successfulChecks: dto.successfulChecks ?? 0,
    failedChecks: dto.failedChecks ?? 0,
  };
}

export function toComparison(dto: ComparisonDto): EndpointComparison {
  const paused = (dto.status ?? "").toUpperCase() === "PAUSED";
  return {
    monitorId: String(dto.monitorId),
    monitorName: dto.monitorName,
    status: toMonitorStatus(dto.status, paused),
    uptimePercent: num(dto.uptimePercentage),
    avgMs: num(dto.averageResponseTimeMs),
    minMs: num(dto.minResponseTimeMs),
    maxMs: num(dto.maxResponseTimeMs),
    p95Ms: num(dto.p95ResponseTimeMs),
    failures: dto.failures ?? 0,
    checks: dto.checks ?? 0,
  };
}

export function toFailureBucket(dto: FailureDistributionDto): FailureBucket {
  return { code: dto.code || "Unknown", count: dto.count ?? 0 };
}

export function toUptimePoint(dto: UptimePointDto): UptimePoint | null {
  const at = toEpoch(dto.timestamp);
  return at === null ? null : { at, uptimePercent: num(dto.uptimePercentage) };
}

export function toLatencyPoint(dto: LatencyPointDto): LatencyPoint | null {
  const at = toEpoch(dto.timestamp);
  return at === null
    ? null
    : {
        at,
        avgMs: num(dto.averageResponseTimeMs),
        minMs: num(dto.minResponseTimeMs),
        maxMs: num(dto.maxResponseTimeMs),
      };
}

export function toSettings(dto: SettingsDto): Settings {
  return {
    account: {
      name: dto.account?.name ?? "",
      email: dto.account?.email ?? "",
      company: dto.account?.company ?? "",
      timezone: dto.account?.timezone ?? "UTC",
    },
    notifications: {
      email: dto.notifications?.email ?? false,
      slack: dto.notifications?.slack ?? false,
      slackWebhook: dto.notifications?.slackWebhook ?? "",
      sms: dto.notifications?.sms ?? false,
      phone: dto.notifications?.phone ?? "",
      onIncidentOpened: dto.notifications?.onIncidentOpened ?? false,
      onIncidentResolved: dto.notifications?.onIncidentResolved ?? false,
      onDegraded: dto.notifications?.onDegraded ?? false,
      weeklyReport: dto.notifications?.weeklyReport ?? false,
    },
    thresholds: {
      latencyWarningMs: dto.thresholds?.latencyWarningMs ?? 800,
      latencyCriticalMs: dto.thresholds?.latencyCriticalMs ?? 2500,
      consecutiveFailures: dto.thresholds?.consecutiveFailures ?? 1,
      uptimeTarget: dto.thresholds?.uptimeTarget ?? 99.5,
    },
    monitoring: {
      defaultIntervalSeconds: dto.monitoring?.defaultIntervalSeconds ?? 60,
      defaultTimeoutMs: dto.monitoring?.defaultTimeoutMs ?? 10000,
      followRedirects: dto.monitoring?.followRedirects ?? true,
      region: dto.monitoring?.region ?? "eu-west",
    },
  };
}

const NOTIFICATION_KINDS: NotificationKind[] = ["incident", "degraded", "recovery", "system"];

export function toNotification(dto: NotificationDto): AppNotification | null {
  const at = toEpoch(dto.createdAt);
  if (at === null) return null;
  const kind = (dto.kind ?? "system").toLowerCase() as NotificationKind;
  return {
    id: String(dto.id),
    kind: NOTIFICATION_KINDS.includes(kind) ? kind : "system",
    title: dto.title ?? "Notification",
    body: dto.body ?? "",
    incidentId:
      dto.incidentId === null || dto.incidentId === undefined ? null : String(dto.incidentId),
    monitorId:
      dto.endpointId === null || dto.endpointId === undefined ? null : String(dto.endpointId),
    read: dto.read === true,
    at,
  };
}

export function toSession(dto: AuthResponseDto | null): AuthSession {
  const token = dto?.token ?? dto?.accessToken;
  if (!token) throw new ApiError("parse", "The login response didn't include a token.");
  const user = dto?.user;
  return {
    token,
    user: user
      ? {
          id: user.id === undefined ? null : String(user.id),
          name: user.name ?? user.fullName ?? null,
          email: user.email,
        }
      : null,
    expiresAt: typeof dto?.expiresIn === "number" ? Date.now() + dto.expiresIn * 1000 : null,
  };
}

export function compact<T>(items: (T | null)[]): T[] {
  return items.filter((x): x is T => x !== null);
}
