import { useState } from "react";
import { useQueryClient } from "@tanstack/react-query";
import { CheckCircle2, Eye, Loader2 } from "lucide-react";
import { toast } from "sonner";

import { toApiError } from "@/components/api-state";
import { Button } from "@/components/ui/button";
import { queryKeys } from "@/hooks/use-api";
import { incidentsService } from "@/services/incidents";
import type { Incident } from "@/lib/types";

/** Acknowledge / resolve controls shared by the incident list and detail pages. */
export function IncidentActions({
  incident,
  size = "sm",
}: {
  incident: Incident;
  size?: "default" | "sm";
}) {
  const queryClient = useQueryClient();
  const [pending, setPending] = useState<"acknowledge" | "resolve" | null>(null);

  if (incident.status === "resolved") return null;

  const run = async (action: "acknowledge" | "resolve") => {
    setPending(action);
    try {
      if (action === "acknowledge") await incidentsService.acknowledge(incident.id);
      else await incidentsService.resolve(incident.id);
      toast.success(action === "acknowledge" ? "Incident acknowledged" : "Incident resolved");
      await Promise.all([
        queryClient.invalidateQueries({ queryKey: queryKeys.incidents }),
        queryClient.invalidateQueries({ queryKey: queryKeys.notifications }),
        queryClient.invalidateQueries({ queryKey: queryKeys.analytics }),
      ]);
    } catch (error) {
      toast.error(
        action === "acknowledge"
          ? "Couldn't acknowledge the incident"
          : "Couldn't resolve the incident",
        {
          description: toApiError(error).message,
        },
      );
    } finally {
      setPending(null);
    }
  };

  const busy = pending !== null;

  return (
    <div className="flex items-center justify-end gap-2">
      {incident.status === "open" ? (
        <Button
          variant="outline"
          size={size}
          disabled={busy}
          onClick={() => void run("acknowledge")}
        >
          {pending === "acknowledge" ? <Loader2 className="animate-spin" /> : <Eye />}
          Acknowledge
        </Button>
      ) : null}
      <Button variant="outline" size={size} disabled={busy} onClick={() => void run("resolve")}>
        {pending === "resolve" ? <Loader2 className="animate-spin" /> : <CheckCircle2 />}
        Resolve
      </Button>
    </div>
  );
}
