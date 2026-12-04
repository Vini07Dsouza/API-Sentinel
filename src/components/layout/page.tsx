import type { ReactNode } from "react";

import { ApiErrorState } from "@/components/api-state";
import { ErrorBoundary } from "@/components/error-boundary";
import { TableSkeleton } from "@/components/skeletons";
import { useWorkspaceData } from "@/lib/store/sentinel-store";
import type { WorkspaceData } from "@/lib/types";
import { cn } from "@/lib/utils";

export function PageContainer({
  children,
  className,
}: {
  children: ReactNode;
  className?: string;
}) {
  return (
    <div
      className={cn(
        "mx-auto w-full max-w-7xl min-w-0 px-4 py-6 sm:px-6 lg:px-8 lg:py-8",
        className,
      )}
    >
      {children}
    </div>
  );
}

/** Page title row. Sits directly on the brand background, so it uses the strong foreground color. */
export function PageHeader({
  title,
  description,
  actions,
}: {
  title: string;
  description?: ReactNode;
  actions?: ReactNode;
}) {
  return (
    <div className="mb-6 flex flex-col gap-4 sm:flex-row sm:items-end sm:justify-between">
      <div className="min-w-0">
        <h1 className="truncate text-2xl font-semibold tracking-tight text-foreground">{title}</h1>
        {description ? <div className="mt-1 text-sm text-foreground">{description}</div> : null}
      </div>
      {actions ? <div className="flex flex-wrap items-center gap-2">{actions}</div> : null}
    </div>
  );
}

/** White content card with optional header. Its body is wrapped in an error boundary. */
export function Panel({
  title,
  description,
  actions,
  children,
  className,
  bodyClassName,
}: {
  title?: ReactNode;
  description?: ReactNode;
  actions?: ReactNode;
  children: ReactNode;
  className?: string;
  bodyClassName?: string;
}) {
  return (
    <section
      className={cn(
        "min-w-0 rounded-xl border bg-card text-card-foreground shadow-card",
        className,
      )}
    >
      {title || actions ? (
        <header className="flex flex-wrap items-start justify-between gap-3 border-b px-5 py-4">
          <div className="min-w-0">
            {title ? <h2 className="text-sm font-semibold text-card-foreground">{title}</h2> : null}
            {description ? (
              <p className="mt-0.5 text-xs text-muted-foreground">{description}</p>
            ) : null}
          </div>
          {actions ? <div className="flex items-center gap-2">{actions}</div> : null}
        </header>
      ) : null}
      <div className={cn("p-5", bodyClassName)}>
        <ErrorBoundary>{children}</ErrorBoundary>
      </div>
    </section>
  );
}

export function EmptyState({
  icon: Icon,
  title,
  description,
  action,
  className,
}: {
  icon: React.ComponentType<{ className?: string }>;
  title: string;
  description?: string;
  action?: ReactNode;
  className?: string;
}) {
  return (
    <div
      className={cn("flex flex-col items-center justify-center px-6 py-12 text-center", className)}
    >
      <div className="mb-4 flex size-11 items-center justify-center rounded-xl border bg-secondary">
        <Icon className="size-5 text-secondary-foreground" />
      </div>
      <h3 className="text-sm font-semibold text-card-foreground">{title}</h3>
      {description ? (
        <p className="mt-1 max-w-sm text-sm text-muted-foreground">{description}</p>
      ) : null}
      {action ? <div className="mt-5">{action}</div> : null}
    </div>
  );
}

/** Loads workspace data from the backend and renders the page with it. */
export function WorkspaceGate({ children }: { children: (data: WorkspaceData) => ReactNode }) {
  const { data, isPending, error, refetch } = useWorkspaceData();

  if (error) {
    return (
      <PageContainer>
        <Panel>
          <ApiErrorState error={error} onRetry={() => void refetch()} />
        </Panel>
      </PageContainer>
    );
  }

  if (isPending || !data) {
    return (
      <PageContainer>
        <Panel bodyClassName="p-0">
          <TableSkeleton rows={6} columns={5} />
        </Panel>
      </PageContainer>
    );
  }

  return <>{children(data)}</>;
}
