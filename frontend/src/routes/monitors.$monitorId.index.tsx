import { createFileRoute, Link, useNavigate } from "@tanstack/react-router";
import { useMemo, useState } from "react";
import {
  Activity,
  Archive,
  ArrowLeft,
  CheckCircle2,
  Gauge,
  Loader2,
  Pause,
  Pencil,
  Play,
  RefreshCw,
  SearchX,
  Timer,
  TriangleAlert,
} from "lucide-react";
import { toast } from "sonner";

import {
  EmptyState,
  PageContainer,
  PageHeader,
  Panel,
  WorkspaceGate,
} from "@/components/layout/page";
import { ApiErrorState, toApiError } from "@/components/api-state";
import { ResponseTimeChart } from "@/components/charts/time-series-charts";
import { StatCard } from "@/components/stat-card";
import { MethodBadge, MonitorStatusBadge } from "@/components/status/status-badges";
import { Button } from "@/components/ui/button";
import {
  AlertDialog,
  AlertDialogAction,
  AlertDialogCancel,
  AlertDialogContent,
  AlertDialogDescription,
  AlertDialogFooter,
  AlertDialogHeader,
  AlertDialogTitle,
} from "@/components/ui/alert-dialog";
import {
  Table,
  TableBody,
  TableCell,
  TableHead,
  TableHeader,
  TableRow,
} from "@/components/ui/table";
import { ToggleGroup, ToggleGroupItem } from "@/components/ui/toggle-group";
import { ChartSkeleton, TableSkeleton } from "@/components/skeletons";
import { useLatencySeries, useMonitorChecks } from "@/hooks/use-api";
import { useRunMonitorCheck } from "@/hooks/use-run-check";
import { useSentinel } from "@/lib/store/sentinel-store";
import {
  formatDateTime,
  formatInterval,
  formatMs,
  formatPercent,
  formatRelative,
  hostOf,
} from "@/lib/format";
import { PERIODS } from "@/lib/monitoring/metrics";
import type { CheckResult, Monitor, Period, WorkspaceData } from "@/lib/types";
import { cn } from "@/lib/utils";

export const Route = createFileRoute("/monitors/$monitorId/")({
  head: () => ({
    meta: [
      { title: "Monitor details — API Sentinel" },
      {
        name: "description",
        content: "Live status, recent checks and configuration for a monitored API.",
      },
      { property: "og:title", content: "Monitor details — API Sentinel" },
      {
        property: "og:description",
        content: "Live status, recent checks and configuration for a monitored API.",
      },
      { property: "og:type", content: "website" },
      { name: "twitter:card", content: "summary_large_image" },
    ],
  }),
  component: MonitorDetailPage,
});

function MonitorDetailPage() {
  const { monitorId } = Route.useParams();
  return (
    <WorkspaceGate>
      {(data) => {
        const monitor = data.monitors.find((m) => m.id === monitorId);
        if (!monitor) {
          return (
            <PageContainer className="max-w-5xl">
              <Panel>
                <EmptyState
                  icon={SearchX}
                  title="Monitor not found"
                  description="It may have been archived."
                  action={
                    <Button asChild>
                      <Link to="/monitors">Back to monitors</Link>
                    </Button>
                  }
                />
              </Panel>
            </PageContainer>
          );
        }
        return <MonitorDetail data={data} monitor={monitor} />;
      }}
    </WorkspaceGate>
  );
}

function MonitorDetail({ data, monitor }: { data: WorkspaceData; monitor: Monitor }) {
  const { actions } = useSentinel();
  const navigate = useNavigate();
  const { runCheck, runningId } = useRunMonitorCheck();
  const [period, setPeriod] = useState<Period>("24h");
  const [archiveOpen, setArchiveOpen] = useState(false);
  const checksQuery = useMonitorChecks(monitor.id, period);
  const latencyQuery = useLatencySeries({ period, monitorId: monitor.id });
  const running = runningId === monitor.id;

  const checks = useMemo(
    () => [...(checksQuery.data ?? [])].sort((a, b) => b.at - a.at),
    [checksQuery.data],
  );
  const buckets = useMemo(
    () =>
      (latencyQuery.data ?? []).map((point) => ({
        t: point.at,
        uptime: null,
        avgMs: point.avgMs,
        maxMs: point.maxMs,
        count: 0,
      })),
    [latencyQuery.data],
  );
  const hasLatency = buckets.some((point) => point.avgMs !== null);
  const periodLabel = PERIODS[period].label.toLowerCase();
  const target = data.settings.thresholds.uptimeTarget;

  const togglePaused = () => {
    void actions
      .setPaused(monitor.id, !monitor.paused)
      .then(() =>
        toast.success(monitor.paused ? "Monitoring resumed" : "Monitoring paused", {
          description: monitor.name,
        }),
      )
      .catch((error) =>
        toast.error("Couldn't update monitoring", { description: toApiError(error).message }),
      );
  };

  const archive = () => {
    void actions
      .deleteMonitor(monitor.id)
      .then(async () => {
        toast.success("Monitor archived", { description: monitor.name });
        await navigate({ to: "/monitors" });
      })
      .catch((error) =>
        toast.error("Monitor wasn't archived", { description: toApiError(error).message }),
      );
  };

  return (
    <PageContainer className="max-w-6xl">
      <Button asChild variant="ghost" size="sm" className="-ml-2 mb-4">
        <Link to="/monitors">
          <ArrowLeft /> All monitors
        </Link>
      </Button>

      <PageHeader
        title={monitor.name}
        description={
          <span className="flex flex-wrap items-center gap-2">
            <span className="font-mono text-xs text-muted-foreground">{hostOf(monitor.url)}</span>
            <MonitorStatusBadge status={monitor.status} />
            {monitor.paused ? (
              <span className="text-xs text-muted-foreground">Monitoring paused</span>
            ) : null}
          </span>
        }
        actions={
          <>
            <ToggleGroup
              type="single"
              value={period}
              onValueChange={(value) => value && setPeriod(value as Period)}
              variant="outline"
              aria-label="History period"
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
            <Button
              variant="outline"
              size="sm"
              disabled={monitor.paused || running}
              onClick={() => void runCheck(monitor)}
            >
              {running ? <Loader2 className="animate-spin" /> : <RefreshCw />} Check now
            </Button>
            <Button variant="outline" size="sm" onClick={togglePaused}>
              {monitor.paused ? <Play /> : <Pause />} {monitor.paused ? "Resume" : "Pause"}
            </Button>
            <Button asChild variant="outline" size="sm">
              <Link to="/monitors/$monitorId/edit" params={{ monitorId: monitor.id }}>
                <Pencil /> Edit
              </Link>
            </Button>
            <Button variant="outline" size="sm" onClick={() => setArchiveOpen(true)}>
              <Archive /> Archive
            </Button>
          </>
        }
      />

      <div className="grid grid-cols-2 gap-3 sm:gap-4 lg:grid-cols-4">
        <StatCard
          label="Uptime · 30d"
          value={formatPercent(monitor.uptimePercent)}
          hint={`Target ${target}%`}
          icon={Gauge}
          tone={
            monitor.uptimePercent !== null && monitor.uptimePercent < target ? "warning" : "success"
          }
        />
        <StatCard
          label="Last response"
          value={formatMs(monitor.lastResponseMs)}
          hint="Latest stored check"
          icon={Timer}
        />
        <StatCard
          label={`Checks · ${period}`}
          value={checksQuery.data?.length ?? "—"}
          hint={checksQuery.isPending ? "Loading history…" : periodLabel}
          icon={Activity}
        />
        <StatCard
          label="Last checked"
          value={formatRelative(monitor.lastCheckedAt)}
          hint={monitor.lastCheckedAt ? formatDateTime(monitor.lastCheckedAt) : "No checks yet"}
          icon={CheckCircle2}
          tone={
            monitor.status === "down"
              ? "danger"
              : monitor.status === "degraded"
                ? "warning"
                : "default"
          }
        />
      </div>

      <div className="mt-4 grid gap-4 lg:grid-cols-3">
        <Panel
          className="lg:col-span-2"
          title="Response time"
          description={`Average and maximum, ${periodLabel}`}
          bodyClassName="p-3 sm:p-5"
        >
          {latencyQuery.isPending ? (
            <ChartSkeleton />
          ) : latencyQuery.isError ? (
            <ApiErrorState
              error={latencyQuery.error}
              onRetry={() => void latencyQuery.refetch()}
              compact
            />
          ) : hasLatency ? (
            <ResponseTimeChart
              buckets={buckets}
              showMax
              threshold={data.settings.thresholds.latencyWarningMs}
            />
          ) : (
            <EmptyState
              icon={Timer}
              title="No latency data"
              description="Run a check to start charting response times."
              className="h-64"
            />
          )}
        </Panel>

        <Panel title="Configuration">
          <dl className="grid grid-cols-[auto_1fr] gap-x-4 gap-y-3 text-sm">
            <dt className="text-muted-foreground">Method</dt>
            <dd className="text-right">
              <MethodBadge method={monitor.method} />
            </dd>
            <dt className="text-muted-foreground">URL</dt>
            <dd className="break-all text-right font-mono text-xs" title={monitor.url}>
              {monitor.url}
            </dd>
            <dt className="text-muted-foreground">Expected status</dt>
            <dd className="tabular text-right font-mono">{monitor.expectedStatus}</dd>
            <dt className="text-muted-foreground">Interval</dt>
            <dd className="text-right">every {formatInterval(monitor.intervalSeconds)}</dd>
            <dt className="text-muted-foreground">Timeout</dt>
            <dd className="tabular text-right font-mono">{formatMs(monitor.timeoutMs)}</dd>
            <dt className="text-muted-foreground">Authentication</dt>
            <dd className="text-right">
              {monitor.authType === "none"
                ? "None"
                : monitor.authType === "basic"
                  ? `Basic (${monitor.authUsername ?? "username"})`
                  : monitor.authType === "apiKey"
                    ? `API key (${monitor.apiKeyHeader ?? "header"})`
                    : "Bearer token"}
            </dd>
            <dt className="text-muted-foreground">Headers</dt>
            <dd className="tabular text-right font-mono">{monitor.headers.length}</dd>
            {monitor.createdAt ? (
              <>
                <dt className="text-muted-foreground">Created</dt>
                <dd className="text-right">{formatDateTime(monitor.createdAt)}</dd>
              </>
            ) : null}
          </dl>
        </Panel>
      </div>

      <Panel
        className="mt-4"
        title="Check history"
        description={`${checks.length.toLocaleString()} checks · ${periodLabel} · newest first`}
        bodyClassName="p-0"
      >
        {checksQuery.isPending ? (
          <TableSkeleton rows={5} columns={4} />
        ) : checksQuery.isError ? (
          <ApiErrorState error={checksQuery.error} onRetry={() => void checksQuery.refetch()} />
        ) : checks.length === 0 ? (
          <EmptyState
            icon={Activity}
            title="No checks in this period"
            description={
              monitor.paused
                ? "Monitoring is paused. Resume it to collect new checks."
                : "Checks will appear here after the next run."
            }
          />
        ) : (
          <Table className="min-w-[680px]">
            <TableHeader>
              <TableRow className="hover:bg-transparent">
                <TableHead className="pl-5">Checked</TableHead>
                <TableHead>Result</TableHead>
                <TableHead className="text-right">Status</TableHead>
                <TableHead className="text-right">Latency</TableHead>
                <TableHead className="pr-5">Error</TableHead>
              </TableRow>
            </TableHeader>
            <TableBody>
              {checks.slice(0, 100).map((check) => (
                <CheckRow key={check.id ?? `${check.monitorId}-${check.at}`} check={check} />
              ))}
            </TableBody>
          </Table>
        )}
      </Panel>

      <AlertDialog open={archiveOpen} onOpenChange={setArchiveOpen}>
        <AlertDialogContent>
          <AlertDialogHeader>
            <AlertDialogTitle>Archive {monitor.name}?</AlertDialogTitle>
            <AlertDialogDescription>
              This stops monitoring and removes the endpoint from active views. Its check history
              and incidents are retained. This can't be undone from the UI.
            </AlertDialogDescription>
          </AlertDialogHeader>
          <AlertDialogFooter>
            <AlertDialogCancel>Cancel</AlertDialogCancel>
            <AlertDialogAction
              className="bg-destructive text-destructive-foreground hover:bg-destructive/90"
              onClick={archive}
            >
              Archive monitor
            </AlertDialogAction>
          </AlertDialogFooter>
        </AlertDialogContent>
      </AlertDialog>
    </PageContainer>
  );
}

function CheckRow({ check }: { check: CheckResult }) {
  return (
    <TableRow>
      <TableCell className="pl-5 text-xs text-muted-foreground">
        {formatDateTime(check.at)}
        <span className="block text-[0.7rem]">{formatRelative(check.at)}</span>
      </TableCell>
      <TableCell>
        <span
          className={cn(
            "inline-flex items-center gap-1.5 text-xs font-medium",
            check.ok ? "text-success" : "text-destructive",
          )}
        >
          {check.ok ? (
            <CheckCircle2 className="size-3.5" />
          ) : (
            <TriangleAlert className="size-3.5" />
          )}
          {check.ok ? "Success" : "Failed"}
        </span>
      </TableCell>
      <TableCell className="tabular text-right font-mono text-xs">
        {check.statusCode ?? "—"}
      </TableCell>
      <TableCell className="tabular text-right font-mono text-xs">
        {formatMs(check.responseMs)}
      </TableCell>
      <TableCell
        className="max-w-[280px] truncate pr-5 text-xs text-muted-foreground"
        title={check.error ?? undefined}
      >
        {check.error ?? "—"}
      </TableCell>
    </TableRow>
  );
}
