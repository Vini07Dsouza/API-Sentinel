import { createFileRoute, Link } from "@tanstack/react-router";
import { useMemo, useState } from "react";
import { Activity, AlertOctagon, ArrowRight, CheckCircle2, Gauge, Plus, Timer } from "lucide-react";

import {
  EmptyState,
  PageContainer,
  PageHeader,
  Panel,
  WorkspaceGate,
} from "@/components/layout/page";
import { ApiErrorState } from "@/components/api-state";
import { StatCard } from "@/components/stat-card";
import {
  ResponseTimeChart,
  UptimeChart,
  UptimeStrip,
} from "@/components/charts/time-series-charts";
import { ChartSkeleton, StatCardSkeleton } from "@/components/skeletons";
import {
  IncidentStatusBadge,
  MonitorStatusBadge,
  SeverityBadge,
  StatusDot,
} from "@/components/status/status-badges";
import { Button } from "@/components/ui/button";
import { ToggleGroup, ToggleGroupItem } from "@/components/ui/toggle-group";
import {
  useAllChecks,
  useAnalyticsOverview,
  useLatencySeries,
  useUptimeSeries,
} from "@/hooks/use-api";
import {
  bucketize,
  checksInWindow,
  DAY,
  PERIODS,
  type MetricBucket,
} from "@/lib/monitoring/metrics";
import { formatMs, formatPercent, formatRelative, hostOf } from "@/lib/format";
import type { Period, WorkspaceData } from "@/lib/types";

export const Route = createFileRoute("/")({
  head: () => ({
    meta: [
      { title: "Dashboard — API Sentinel" },
      {
        name: "description",
        content: "Live overview of endpoint availability, response times and incidents.",
      },
      { property: "og:title", content: "Dashboard — API Sentinel" },
      {
        property: "og:description",
        content: "Live overview of endpoint availability, response times and incidents.",
      },
      { property: "og:type", content: "website" },
      { property: "twitter:card", content: "summary_large_image" },
    ],
  }),
  component: DashboardPage,
});

function DashboardPage() {
  return (
    <WorkspaceGate>
      {(data) => (data.monitors.length === 0 ? <DashboardEmpty /> : <DashboardLive data={data} />)}
    </WorkspaceGate>
  );
}

function DashboardEmpty() {
  return (
    <PageContainer>
      <PageHeader title="Dashboard" description="Overview of your monitored APIs." />
      <Panel>
        <EmptyState
          icon={Activity}
          title="No monitors yet"
          description="Add your first API endpoint to start tracking availability and response times."
          action={
            <Button asChild>
              <Link to="/monitors/new">
                <Plus /> Add monitor
              </Link>
            </Button>
          }
        />
      </Panel>
    </PageContainer>
  );
}

function DashboardLive({ data }: { data: WorkspaceData }) {
  const [period, setPeriod] = useState<Period>("30d");
  const analyticsQuery = useMemo(() => ({ period }), [period]);
  const overviewQuery = useAnalyticsOverview(analyticsQuery);
  const uptimeQuery = useUptimeSeries(analyticsQuery);
  const latencyQuery = useLatencySeries(analyticsQuery);
  const checksQuery = useAllChecks("30d");
  const checks = checksQuery.data;
  const now = Date.now();

  const checksByMonitor = useMemo(() => {
    const map = new Map<string, NonNullable<typeof checks>>();
    for (const monitor of data.monitors) {
      map.set(
        monitor.id,
        (checks ?? []).filter((check) => check.monitorId === monitor.id),
      );
    }
    return map;
  }, [data.monitors, checks]);

  const strips = useMemo(() => {
    const map = new Map<string, MetricBucket[]>();
    const from = now - 30 * DAY;
    for (const monitor of data.monitors) {
      const monitorChecks = checksByMonitor.get(monitor.id) ?? [];
      map.set(monitor.id, bucketize(checksInWindow(monitorChecks, from, now), from, now, DAY));
    }
    return map;
  }, [checksByMonitor, data.monitors, now]);

  const error = overviewQuery.error ?? uptimeQuery.error ?? latencyQuery.error ?? checksQuery.error;
  const loading =
    overviewQuery.isPending ||
    uptimeQuery.isPending ||
    latencyQuery.isPending ||
    checksQuery.isPending;

  if (error) {
    return (
      <PageContainer>
        <PageHeader title="Dashboard" description="Overview of your monitored APIs." />
        <Panel>
          <ApiErrorState
            error={error}
            onRetry={() => {
              void Promise.all([
                overviewQuery.refetch(),
                uptimeQuery.refetch(),
                latencyQuery.refetch(),
                checksQuery.refetch(),
              ]);
            }}
          />
        </Panel>
      </PageContainer>
    );
  }

  if (loading || !overviewQuery.data) return <DashboardSkeleton />;

  const overview = overviewQuery.data;
  const target = data.settings.thresholds.uptimeTarget;
  const running = Math.max(0, overview.totalMonitors - overview.pausedMonitors);
  const activeIncidents = data.incidents.filter((incident) => incident.status !== "resolved");
  const criticalIncidents = activeIncidents.filter(
    (incident) => incident.severity === "critical",
  ).length;

  const uptimeBuckets: MetricBucket[] = (uptimeQuery.data ?? []).map((point) => ({
    t: point.at,
    uptime: point.uptimePercent,
    avgMs: null,
    maxMs: null,
    count: 0,
  }));
  const latencyBuckets: MetricBucket[] = (latencyQuery.data ?? []).map((point) => ({
    t: point.at,
    uptime: null,
    avgMs: point.avgMs,
    maxMs: point.maxMs,
    count: 0,
  }));
  const hasUptime = uptimeBuckets.some((point) => point.uptime !== null);
  const hasLatency = latencyBuckets.some((point) => point.avgMs !== null);
  const periodLabel = PERIODS[period].label;

  const activity = data.incidents
    .flatMap((incident) =>
      incident.events.map((event) => ({
        incident,
        event,
        monitor:
          data.monitors.find((monitor) => monitor.id === incident.monitorId)?.name ??
          incident.monitorName ??
          "Unknown",
      })),
    )
    .sort((a, b) => b.event.at - a.event.at)
    .slice(0, 7);

  return (
    <PageContainer>
      <PageHeader
        title="Dashboard"
        description={
          overview.downMonitors > 0
            ? `${overview.downMonitors} endpoint${overview.downMonitors > 1 ? "s are" : " is"} currently down.`
            : overview.degradedMonitors > 0
              ? `${overview.degradedMonitors} endpoint${overview.degradedMonitors > 1 ? "s are" : " is"} degraded. Everything else is operational.`
              : "All active endpoints are operational."
        }
        actions={
          <>
            <ToggleGroup
              type="single"
              value={period}
              onValueChange={(value) => value && setPeriod(value as Period)}
              variant="outline"
              aria-label="Analytics period"
            >
              {(Object.keys(PERIODS) as Period[]).map((value) => (
                <ToggleGroupItem
                  key={value}
                  value={value}
                  aria-label={PERIODS[value].label}
                  className="px-3 font-mono text-xs"
                >
                  {value}
                </ToggleGroupItem>
              ))}
            </ToggleGroup>
            <Button asChild variant="outline" size="sm">
              <Link to="/analytics">
                View analytics <ArrowRight />
              </Link>
            </Button>
          </>
        }
      />

      <div className="grid grid-cols-2 gap-3 sm:gap-4 lg:grid-cols-5">
        <StatCard
          label="Monitored"
          value={overview.totalMonitors}
          hint={`${overview.pausedMonitors} paused`}
          icon={Activity}
        />
        <StatCard
          label="Operational"
          value={`${overview.operationalMonitors}/${running}`}
          hint={`${overview.degradedMonitors} degraded · ${overview.downMonitors} down`}
          icon={CheckCircle2}
          tone="success"
        />
        <StatCard
          label="Incidents"
          value={overview.activeIncidents}
          hint={`Active · ${criticalIncidents} critical`}
          icon={AlertOctagon}
          tone={overview.activeIncidents > 0 ? "danger" : "default"}
        />
        <StatCard
          label={`Uptime · ${period}`}
          value={formatPercent(overview.uptimePercent)}
          hint={`Target ${target}% · ${periodLabel.toLowerCase()}`}
          icon={Gauge}
          tone={
            overview.uptimePercent !== null && overview.uptimePercent < target
              ? "warning"
              : "success"
          }
        />
        <div className="col-span-2 lg:col-span-1">
          <StatCard
            label={`Latency · ${period}`}
            value={formatMs(overview.avgResponseMs)}
            hint={`Average · ${overview.totalChecks.toLocaleString()} checks`}
            icon={Timer}
          />
        </div>
      </div>

      <div className="mt-4 grid gap-4 lg:grid-cols-2">
        <Panel
          title="Response time"
          description={`Average and maximum, ${periodLabel.toLowerCase()}`}
          bodyClassName="p-3 sm:p-5"
        >
          {hasLatency ? (
            <ResponseTimeChart
              buckets={latencyBuckets}
              showMax
              threshold={data.settings.thresholds.latencyWarningMs}
            />
          ) : (
            <EmptyState
              icon={Timer}
              title="No latency data"
              description="No successful checks with a response time were recorded in this period."
              className="h-64"
            />
          )}
        </Panel>
        <Panel
          title="Uptime trend"
          description={`Availability, ${periodLabel.toLowerCase()}`}
          bodyClassName="p-3 sm:p-5"
        >
          {hasUptime ? (
            <UptimeChart buckets={uptimeBuckets} target={target} />
          ) : (
            <EmptyState
              icon={Gauge}
              title="No uptime data"
              description="Run checks to start charting availability for this period."
              className="h-64"
            />
          )}
        </Panel>
      </div>

      <div className="mt-4 grid gap-4 lg:grid-cols-5">
        <Panel
          className="lg:col-span-3"
          title="Monitored endpoints"
          description="Current status and 30-day availability"
          bodyClassName="p-0"
          actions={
            <Button asChild variant="ghost" size="sm">
              <Link to="/monitors">
                All monitors <ArrowRight />
              </Link>
            </Button>
          }
        >
          <ul className="divide-y">
            {data.monitors.slice(0, 8).map((monitor) => (
              <li
                key={monitor.id}
                className="flex flex-col gap-3 px-5 py-3.5 sm:flex-row sm:items-center"
              >
                <div className="flex min-w-0 flex-1 items-center gap-3">
                  <StatusDot status={monitor.status} />
                  <div className="min-w-0">
                    <Link
                      to="/monitors/$monitorId"
                      params={{ monitorId: monitor.id }}
                      className="block truncate text-sm font-medium text-foreground hover:text-primary focus-visible:text-primary focus-visible:outline-none"
                    >
                      {monitor.name}
                    </Link>
                    <p className="truncate font-mono text-xs text-muted-foreground">
                      {hostOf(monitor.url)}
                    </p>
                  </div>
                </div>
                <div className="flex items-center gap-4 sm:w-[340px]">
                  <UptimeStrip
                    className="hidden flex-1 md:flex"
                    buckets={strips.get(monitor.id) ?? []}
                  />
                  <span className="tabular w-16 text-right font-mono text-xs text-muted-foreground">
                    {formatMs(monitor.lastResponseMs)}
                  </span>
                  <span className="ml-auto flex sm:ml-0 sm:w-28 sm:justify-end">
                    <MonitorStatusBadge status={monitor.status} />
                  </span>
                </div>
              </li>
            ))}
          </ul>
        </Panel>

        <Panel
          className="lg:col-span-2"
          title="Recent incident activity"
          bodyClassName="p-0"
          actions={
            <Button asChild variant="ghost" size="sm">
              <Link to="/incidents">
                Incidents <ArrowRight />
              </Link>
            </Button>
          }
        >
          {activity.length === 0 ? (
            <EmptyState
              icon={CheckCircle2}
              title="No incidents"
              description="Incident activity will show up here."
            />
          ) : (
            <ol className="divide-y">
              {activity.map(({ incident, event, monitor }) => (
                <li key={`${incident.id}-${event.at}-${event.type}`}>
                  <Link
                    to="/incidents/$incidentId"
                    params={{ incidentId: incident.id }}
                    className="block px-5 py-3 transition-colors hover:bg-accent/50 focus-visible:bg-accent/50 focus-visible:outline-none"
                  >
                    <div className="flex items-center justify-between gap-2">
                      <span className="truncate text-sm font-medium">{monitor}</span>
                      <span className="shrink-0 text-xs text-muted-foreground">
                        {formatRelative(event.at)}
                      </span>
                    </div>
                    <p className="mt-0.5 line-clamp-1 text-xs text-muted-foreground">
                      {event.message}
                    </p>
                    <div className="mt-2 flex gap-1.5">
                      <SeverityBadge severity={incident.severity} />
                      <IncidentStatusBadge status={incident.status} />
                    </div>
                  </Link>
                </li>
              ))}
            </ol>
          )}
        </Panel>
      </div>
    </PageContainer>
  );
}

function DashboardSkeleton() {
  return (
    <PageContainer>
      <PageHeader title="Dashboard" description="Loading workspace analytics…" />
      <div className="grid grid-cols-2 gap-3 sm:gap-4 lg:grid-cols-5">
        {[0, 1, 2, 3].map((key) => (
          <StatCardSkeleton key={key} />
        ))}
        <div className="col-span-2 lg:col-span-1">
          <StatCardSkeleton />
        </div>
      </div>
      <div className="mt-4 grid gap-4 lg:grid-cols-2">
        <Panel title="Response time" bodyClassName="p-3 sm:p-5">
          <ChartSkeleton />
        </Panel>
        <Panel title="Uptime trend" bodyClassName="p-3 sm:p-5">
          <ChartSkeleton />
        </Panel>
      </div>
    </PageContainer>
  );
}
