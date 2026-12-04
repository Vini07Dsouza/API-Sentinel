import { useState } from "react";
import { useQueryClient } from "@tanstack/react-query";
import { toast } from "sonner";

import { toApiError } from "@/components/api-state";
import { queryKeys } from "@/hooks/use-api";
import { monitorsService } from "@/services/monitors";
import type { Monitor } from "@/lib/types";

/** Runs a real check immediately and refreshes every view that depends on it. */
export function useRunMonitorCheck() {
  const queryClient = useQueryClient();
  const [runningId, setRunningId] = useState<string | null>(null);

  const runCheck = async (monitor: Monitor) => {
    setRunningId(monitor.id);
    try {
      const result = await monitorsService.runCheck(monitor.id);
      if (result.ok) {
        toast.success("Check passed", {
          description: `${monitor.name} · ${result.responseMs === null ? "no response time" : `${Math.round(result.responseMs)} ms`}`,
        });
      } else {
        toast.error("Check failed", { description: result.error ?? monitor.name });
      }
      await Promise.all([
        queryClient.invalidateQueries({ queryKey: queryKeys.monitors }),
        queryClient.invalidateQueries({ queryKey: queryKeys.incidents }),
        queryClient.invalidateQueries({ queryKey: queryKeys.notifications }),
        queryClient.invalidateQueries({ queryKey: queryKeys.analytics }),
      ]);
    } catch (error) {
      toast.error("Check couldn't run", { description: toApiError(error).message });
    } finally {
      setRunningId(null);
    }
  };

  return { runCheck, runningId };
}
