import { apiRequest } from "@/services/http";
import { ApiError } from "@/services/errors";
import { compact, toNotification, unwrapList } from "@/services/mappers";
import type { ListResponse, NotificationDto } from "@/services/dto";
import type { AppNotification } from "@/lib/types";

const base = "/api/notifications";
const enc = encodeURIComponent;

function requireNotification(body: NotificationDto | null, path: string): AppNotification {
  const notification = body ? toNotification(body) : null;
  if (!notification)
    throw new ApiError("parse", "The backend returned an invalid notification.", { path });
  return notification;
}

export const notificationsService = {
  /** GET /api/notifications — newest first. */
  async list(signal?: AbortSignal): Promise<AppNotification[]> {
    const body = await apiRequest<ListResponse<NotificationDto>>(base, { signal });
    return compact(unwrapList(body).map(toNotification)).sort((a, b) => b.at - a.at);
  },
  /** PATCH /api/notifications/{id}/read */
  async markRead(id: string): Promise<AppNotification> {
    const path = `${base}/${enc(id)}/read`;
    return requireNotification(await apiRequest<NotificationDto>(path, { method: "PATCH" }), path);
  },
  /** POST /api/notifications/read-all */
  async markAllRead(): Promise<void> {
    await apiRequest<unknown>(`${base}/read-all`, { method: "POST" });
  },
  /** DELETE /api/notifications/{id} */
  async remove(id: string): Promise<void> {
    await apiRequest<unknown>(`${base}/${enc(id)}`, { method: "DELETE" });
  },
};
