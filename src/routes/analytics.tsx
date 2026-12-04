import { createFileRoute } from "@tanstack/react-router";
import { useMemo, useState } from "react";
import {
  ArrowDownToLine,
  ArrowUpToLine,
  BarChart3,
  CheckCircle2,
  Gauge,
  Timer,
} from "lucide-react";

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
  SimpleBarChart,
  UptimeChart,
} from "@/components/charts/time-series-charts";
import { ChartSkeleton, StatCardSkeleton, TableSkeleton } from "@/components/skeletons";
import {
  Select,
  SelectContent,
  SelectItem,
  SelectTrigger,
  SelectValue,
} from "@/components/ui/select";
import { ToggleGroup, ToggleGroupItem } from "@/components/ui/toggle-group";
import {
  Table,
  TableBody,
  TableCell,
  TableHead,
  TableHeader,
  TableRow,
} from "@/components/ui/table";
import { StatusDot } from "@/components/status/status-badges";
import {
  useAnalyticsOverview,
  useEndpointComparison,
  useFailureDistribution,
  useLatencySeries,
  useUptimeSeries,
} from "@/hooks/use-api";
import { PERIODS, type MetricBucket } from "@/lib/monitoring/metrics";
import { formatMs, formatPercent } from "@/lib/format";
import type { Period, WorkspaceData } from "@/lib/types";
import { cn } from "@/lib/utils";

export const Route = createFileRoute("/analytics")({
  head: () => ({
    meta: [
      { title: "Analytics — API Sentinel" },
      {
        name: "description",
        content: "Uptime, latency and failure analytics across your monitored APIs.",
      },
      { property: "og:title", content: "Analytics — API Sentinel" },
      {
        property: "og:description",
        content: "Uptime, latency and failure analytics across your monitored APIs.",
      },
      { property: "og:type", content: "website" },
      { property: "twitter:card", content: "summary_large_image" },
    ],
  }),
  component: AnalyticsPage,
});

function AnalyticsPage() {
  return (
    <WorkspaceGate>
      {(data) => (data.monitors.length === 0 ? <AnalyticsEmpty /> : <AnalyticsView data={data} />)}
    </WorkspaceGate>
  );
}

function AnalyticsEmpty() {
  return (
    <PageContainer>
      <PageHeader title="Analytics" />
      <Panel>
        <EmptyState
          icon={BarChart3}
          title="No data yet"
          description="Add a monitor and run checks to see analytics."
        />
      </Panel>
    </PageContainer>
  );
}

function AnalyticsView({ data }: { data: WorkspaceData }) {
  const [period, setPeriod] = useState<Period>("7d");
  const [monitorId, setMonitorId] = useState<string>("all");
  const query = useMemo(
    () => ({ period, ...(monitorId === "all" ? {} : { monitorId }) }),
    [period, monitorId],
  );
  const overviewQuery = useAnalyticsOverview(query);
  const uptimeQuery = useUptimeSeries(query);
  const latencyQuery = useLatencySeries(query);
  const comparisonQuery = useEndpointComparison(query);
  const failuresQuery = useFailureDistribution(query);

  const error =
    overviewQuery.error ??
    uptimeQuery.error ??
    latencyQuery.error ??
    comparisonQuery.error ??
    failuresQuery.error;
  const loading =
    overviewQuery.isPending ||
    uptimeQuery.isPending ||
    latencyQuery.isPending ||
    comparisonQuery.isPending ||
    failuresQuery.isPending;

  if (error) {
    return (
      <PageContainer>
        <PageHeader title="Analytics" description="Uptime, latency and failure analytics." />
        <Panel>
          <ApiErrorState
            error={error}
            onRetry={() => {
              void Promise.all([
                overviewQuery.refetch(),
                uptimeQuery.refetch(),
                latencyQuery.refetch(),
                comparisonQuery.refetch(),
                failuresQuery.refetch(),
              ]);
            }}
          />
        </Panel>
      </PageContainer>
    );
  }

  if (loading || !overviewQuery.data || !comparisonQuery.data || !failuresQuery.data)
    return <AnalyticsSkeleton />;

  const overview = overviewQuery.data;
  const comparison = comparisonQuery.data;
  const failures = failuresQuery.data;
  const target = data.settings.thresholds.uptimeTarget;
  const periodLabel = PERIODS[period].label;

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
  const comparisonBars = comparison
    .filter((endpoint) => endpoint.avgMs !== null)
    .map((endpoint) => ({ label: endpoint.monitorName, value: Math.round(endpoint.avgMs ?? 0) }))
    .sort((a, b) => b.value - a.value);

  return (
    <PageContainer>
      <PageHeader
        title="Analytics"
        description={`${overview.totalChecks.toLocaleString()} checks · ${periodLabel.toLowerCase()}`}
        actions={
          <>
            <Select value={monitorId} onValueChange={setMonitorId}>
              <SelectTrigger className="w-full sm:w-56" aria-label="Endpoint">
                <SelectValue />
              </SelectTrigger>
              <SelectContent>
                <SelectItem value="all">All endpoints</SelectItem>
                {data.monitors.map((monitor) => (
                  <SelectItem key={monitor.id} value={monitor.id}>
                    {monitor.name}
                  </SelectItem>
                ))}
              </SelectContent>
            </Select>
            <ToggleGroup
              type="single"
              value={period}
              onValueChange={(value) => value && setPeriod(value as Period)}
              variant="outline"
              aria-label="Time period"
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
          </>
        }
      />

      <div className="grid grid-cols-2 gap-3 sm:gap-4 lg:grid-cols-4">
        <StatCard
          label="Uptime"
          value={formatPercent(overview.uptimePercent, 3)}
          hint={`Target ${target}%`}
          icon={Gauge}
          tone={
            overview.uptimePercent !== null && overview.uptimePercent < target
              ? "warning"
              : "success"
          }
        />
        <StatCard
          label="Avg latency"
          value={formatMs(overview.avgResponseMs)}
          hint={`${overview.totalChecks.toLocaleString()} checks`}
          icon={Timer}
        />
        <StatCard
          label="Min latency"
          value={formatMs(overview.minResponseMs)}
          icon={ArrowDownToLine}
          tone="success"
        />
        <StatCard
          label="Max latency"
          value={formatMs(overview.maxResponseMs)}
          icon={ArrowUpToLine}
          tone="warning"
        />
      </div>

      <div className="mt-4 grid gap-4 lg:grid-cols-2">
        <Panel
          title="Response time"
          description={`Average and maximum per interval, ${periodLabel.toLowerCase()}`}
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
          title="Uptime"
          description={`Availability per interval, ${periodLabel.toLowerCase()}`}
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
        <Panel
          title="Failures by status code"
          description="Failed checks grouped by HTTP response"
          bodyClassName="p-3 sm:p-5"
        >
          {failures.length === 0 ? (
            <EmptyState
              icon={CheckCircle2}
              title="No failures"
              description="Every check in this period succeeded."
              className="h-64"
            />
          ) : (
            <SimpleBarChart
              data={failures.map((failure) => ({ label: failure.code, value: failure.count }))}
              valueLabel="Failed checks"
              color="var(--chart-5)"
            />
          )}
        </Panel>
        <Panel
          title="Average latency by endpoint"
          description={periodLabel}
          bodyClassName="p-3 sm:p-5"
        >
          {comparisonBars.length === 0 ? (
            <EmptyState icon={BarChart3} title="No latency data" className="h-64" />
          ) : (
            <SimpleBarChart
              data={comparisonBars}
              valueLabel="Avg latency"
              valueFormatter={(value) => `${value} ms`}
              layout="vertical"
              color="var(--chart-2)"
            />
          )}
        </Panel>
      </div>

      <Panel
        className="mt-4"
        title="Endpoint comparison"
        description={periodLabel}
        bodyClassName="p-0"
      >
        {comparison.length === 0 ? (
          <EmptyState
            icon={BarChart3}
            title="No endpoints match"
            description="Clear the endpoint filter to see all monitors."
          />
        ) : (
          <Table className="min-w-[760px]">
            <TableHeader>
              <TableRow className="hover:bg-transparent">
                <TableHead className="pl-5">Endpoint</TableHead>
                <TableHead className="text-right">Uptime</TableHead>
                <TableHead className="text-right">Avg</TableHead>
                <TableHead className="text-right">Min</TableHead>
                <TableHead className="text-right">Max</TableHead>
                <TableHead className="text-right">p95</TableHead>
                <TableHead className="pr-5 text-right">Failures</TableHead>
              </TableRow>
            </TableHeader>
            <TableBody>
              {comparison.map((endpoint) => (
                <TableRow
                  key={endpoint.monitorId}
                  className={cn(monitorId === endpoint.monitorId && "bg-accent/40")}
                >
                  <TableCell className="pl-5">
                    <span className="flex items-center gap-2.5">
                      <StatusDot status={endpoint.status} />
                      <span className="truncate font-medium">{endpoint.monitorName}</span>
                    </span>
                  </TableCell>
                  <TableCell
                    className={cn(
                      "tabular text-right font-mono text-xs",
                      endpoint.uptimePercent !== null &&
                        endpoint.uptimePercent < target &&
                        "text-warning",
                    )}
                  >
                    {formatPercent(endpoint.uptimePercent)}
                  </TableCell>
                  <TableCell className="tabular text-right font-mono text-xs">
                    {formatMs(endpoint.avgMs)}
                  </TableCell>
                  <TableCell className="tabular text-right font-mono text-xs">
                    {formatMs(endpoint.minMs)}
                  </TableCell>
                  <TableCell className="tabular text-right font-mono text-xs">
                    {formatMs(endpoint.maxMs)}
                  </TableCell>
                  <TableCell className="tabular text-right font-mono text-xs">
                    {formatMs(endpoint.p95Ms)}
                  </TableCell>
                  <TableCell
                    className={cn(
                      "tabular pr-5 text-right font-mono text-xs",
                      endpoint.failures > 0 && "text-destructive",
                    )}
                  >
                    {endpoint.failures} / {endpoint.checks}
                  </TableCell>
                </TableRow>
              ))}
            </TableBody>
          </Table>
        )}
      </Panel>
    </PageContainer>
  );
}

function AnalyticsSkeleton() {
  return (
    <PageContainer>
      <PageHeader title="Analytics" description="Loading analytics…" />
      <div className="grid grid-cols-2 gap-3 sm:gap-4 lg:grid-cols-4">
        {[0, 1, 2, 3].map((key) => (
          <StatCardSkeleton key={key} />
        ))}
      </div>
      <div className="mt-4 grid gap-4 lg:grid-cols-2">
        <Panel title="Response time" bodyClassName="p-3 sm:p-5">
          <ChartSkeleton />
        </Panel>
        <Panel title="Uptime" bodyClassName="p-3 sm:p-5">
          <ChartSkeleton />
        </Panel>
      </div>
      <Panel className="mt-4" bodyClassName="p-0">
        <TableSkeleton rows={5} columns={6} />
      </Panel>
    </PageContainer>
  );
}
