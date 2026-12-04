import { describe, expect, it } from "vitest";

import {
  toComparison,
  toEpoch,
  toFailureBucket,
  toIncident,
  toMonitor,
  toOverview,
} from "@/services/mappers";

describe("toEpoch", () => {
  it("treats a timezone-less Spring LocalDateTime as UTC", () => {
    expect(toEpoch("2026-12-03T05:14:01")).toBe(Date.UTC(2026, 11, 3, 5, 14, 1));
  });

  it("accepts fractional seconds without an offset", () => {
    expect(toEpoch("2026-12-03T05:14:01.250")).toBe(Date.UTC(2026, 11, 3, 5, 14, 1, 250));
  });

  it("honours an explicit offset", () => {
    expect(toEpoch("2026-12-03T05:14:01Z")).toBe(Date.UTC(2026, 11, 3, 5, 14, 1));
    expect(toEpoch("2026-12-03T06:14:01+01:00")).toBe(Date.UTC(2026, 11, 3, 5, 14, 1));
  });

  it("treats a date-only value as UTC midnight", () => {
    expect(toEpoch("2026-12-03")).toBe(Date.UTC(2026, 11, 3));
  });

  it("keeps epoch milliseconds and rejects invalid values", () => {
    expect(toEpoch(1_765_000_000_000)).toBe(1_765_000_000_000);
    expect(toEpoch("")).toBeNull();
    expect(toEpoch("not-a-date")).toBeNull();
    expect(toEpoch(null)).toBeNull();
  });
});

describe("analytics mappers", () => {
  it("maps overview totals from the backend", () => {
    expect(
      toOverview({
        totalMonitors: 3,
        operationalMonitors: 1,
        degradedMonitors: 1,
        downMonitors: 1,
        pausedMonitors: 0,
        activeIncidents: 2,
        uptimePercentage: 98.333,
        averageResponseTimeMs: 124.5,
        minResponseTimeMs: 90,
        maxResponseTimeMs: 400,
        totalChecks: 120,
        successfulChecks: 118,
        failedChecks: 2,
      }),
    ).toEqual({
      totalMonitors: 3,
      operationalMonitors: 1,
      degradedMonitors: 1,
      downMonitors: 1,
      pausedMonitors: 0,
      activeIncidents: 2,
      uptimePercent: 98.333,
      avgResponseMs: 124.5,
      minResponseMs: 90,
      maxResponseMs: 400,
      totalChecks: 120,
      successfulChecks: 118,
      failedChecks: 2,
    });
  });

  it("maps the endpoint comparison contract", () => {
    expect(
      toComparison({
        monitorId: 42,
        monitorName: "Payments API",
        status: "DEGRADED",
        uptimePercentage: 97.5,
        averageResponseTimeMs: 320,
        minResponseTimeMs: 180,
        maxResponseTimeMs: 900,
        p95ResponseTimeMs: 780,
        failures: 3,
        checks: 120,
      }),
    ).toEqual({
      monitorId: "42",
      monitorName: "Payments API",
      status: "degraded",
      uptimePercent: 97.5,
      avgMs: 320,
      minMs: 180,
      maxMs: 900,
      p95Ms: 780,
      failures: 3,
      checks: 120,
    });
  });

  it("maps failure distribution rows", () => {
    expect(toFailureBucket({ code: "TIMEOUT", count: 4 })).toEqual({ code: "TIMEOUT", count: 4 });
  });
});

describe("monitor and incident mappers", () => {
  it("uses backend status, latency and uptime fields for a monitor", () => {
    expect(
      toMonitor({
        id: "6f1c2f42-1f6e-4a1f-a3d7-35a3f4f5a0a1",
        name: "Payments API",
        url: "https://example.com/health",
        method: "GET",
        intervalSeconds: 60,
        timeoutMs: 5000,
        expectedStatusCode: 200,
        status: "DEGRADED",
        lastResponseTimeMs: 812,
        uptimePercentage: 99.25,
        lastCheckedAt: "2026-12-03T05:14:01",
      }),
    ).toMatchObject({
      status: "degraded",
      paused: false,
      lastResponseMs: 812,
      uptimePercent: 99.25,
      lastCheckedAt: Date.UTC(2026, 11, 3, 5, 14, 1),
    });
  });

  it("maps incident summary fields without needing check history", () => {
    const incident = toIncident({
      id: "inc-1",
      monitorId: 42,
      monitorName: "Payments API",
      title: "Payments API is down",
      severity: "CRITICAL",
      status: "OPEN",
      startedAt: "2026-12-03T05:00:00",
      lastFailureAt: "2026-12-03T05:14:01",
      lastError: "Connection timed out after 5000 ms",
      failureCount: 7,
    });

    expect(incident).toMatchObject({
      id: "inc-1",
      monitorId: "42",
      severity: "critical",
      status: "open",
      startedAt: Date.UTC(2026, 11, 3, 5, 0, 0),
      lastFailureAt: Date.UTC(2026, 11, 3, 5, 14, 1),
      lastError: "Connection timed out after 5000 ms",
      failureCount: 7,
    });
  });
});
