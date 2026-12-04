import { useMemo } from "react";
import { useQueryClient } from "@tanstack/react-query";

import {
  queryKeys,
  useIncidents,
  useMonitors,
  useNotifications,
  useSettings,
} from "@/hooks/use-api";
import { incidentsService } from "@/services/incidents";
import { monitorsService } from "@/services/monitors";
import { notificationsService } from "@/services/notifications";
import { settingsService } from "@/services/settings";
import type { MonitorInput, Settings, WorkspaceData } from "@/lib/types";

/**
 * Backend-backed workspace store. Pages read it through `WorkspaceGate`; actions write
 * through the service layer and invalidate the TanStack Query cache. Check history is loaded
 * separately by the pages that render it, so settings/notifications do not fetch it.
 */

export interface SentinelActions {
  addMonitor(input: MonitorInput): Promise<void>;
  updateMonitor(id: string, input: MonitorInput): Promise<void>;
  deleteMonitor(id: string): Promise<void>;
  setPaused(id: string, paused: boolean): Promise<void>;
  updateSettings(settings: Settings): Promise<void>;
  addIncidentNote(id: string, message: string): Promise<void>;
  markNotificationRead(id: string): Promise<void>;
  markAllNotificationsRead(): Promise<void>;
  deleteNotification(id: string): Promise<void>;
  clearAllData(): Promise<void>;
}

export function useSentinel(): { actions: SentinelActions } {
  const queryClient = useQueryClient();

  const actions = useMemo<SentinelActions>(() => {
    const invalidate = (keys: readonly (readonly unknown[])[]) =>
      Promise.all(keys.map((queryKey) => queryClient.invalidateQueries({ queryKey })));
    const invalidateWorkspace = () =>
      invalidate([
        queryKeys.monitors,
        queryKeys.incidents,
        queryKeys.notifications,
        queryKeys.settings,
        queryKeys.analytics,
      ]);

    return {
      async addMonitor(input) {
        await monitorsService.create(input);
        await invalidateWorkspace();
      },
      async updateMonitor(id, input) {
        await monitorsService.update(id, input);
        await invalidateWorkspace();
      },
      async deleteMonitor(id) {
        await monitorsService.remove(id);
        await invalidateWorkspace();
      },
      async setPaused(id, paused) {
        if (paused) await monitorsService.pause(id);
        else await monitorsService.resume(id);
        await invalidateWorkspace();
      },
      async updateSettings(settings) {
        await settingsService.update(settings);
        await invalidate([queryKeys.settings, queryKeys.analytics]);
      },
      async addIncidentNote(id, message) {
        await incidentsService.addNote(id, message);
        await invalidate([queryKeys.incidents, queryKeys.notifications]);
      },
      async markNotificationRead(id) {
        await notificationsService.markRead(id);
        await invalidate([queryKeys.notifications]);
      },
      async markAllNotificationsRead() {
        await notificationsService.markAllRead();
        await invalidate([queryKeys.notifications]);
      },
      async deleteNotification(id) {
        await notificationsService.remove(id);
        await invalidate([queryKeys.notifications]);
      },
      async clearAllData() {
        const [monitors, notifications] = await Promise.all([
          monitorsService.list(),
          notificationsService.list(),
        ]);
        await Promise.all([
          ...monitors.map((monitor) => monitorsService.remove(monitor.id)),
          ...notifications.map((notification) => notificationsService.remove(notification.id)),
        ]);
        await invalidateWorkspace();
      },
    };
  }, [queryClient]);

  return { actions };
}

/** Loads the workspace collections every page needs. */
export function useWorkspaceData() {
  const monitorsQuery = useMonitors();
  const incidentsQuery = useIncidents();
  const notificationsQuery = useNotifications();
  const settingsQuery = useSettings();

  const data = useMemo<WorkspaceData | null>(() => {
    if (
      !monitorsQuery.data ||
      !incidentsQuery.data ||
      !notificationsQuery.data ||
      !settingsQuery.data
    )
      return null;
    return {
      monitors: monitorsQuery.data,
      incidents: incidentsQuery.data,
      notifications: notificationsQuery.data,
      settings: settingsQuery.data,
    };
  }, [monitorsQuery.data, incidentsQuery.data, notificationsQuery.data, settingsQuery.data]);

  const error =
    monitorsQuery.error ??
    incidentsQuery.error ??
    notificationsQuery.error ??
    settingsQuery.error ??
    null;

  const isPending =
    monitorsQuery.isPending ||
    incidentsQuery.isPending ||
    notificationsQuery.isPending ||
    settingsQuery.isPending;

  const refetch = () =>
    Promise.all([
      monitorsQuery.refetch(),
      incidentsQuery.refetch(),
      notificationsQuery.refetch(),
      settingsQuery.refetch(),
    ]);

  return { data, isPending, error, refetch };
}
