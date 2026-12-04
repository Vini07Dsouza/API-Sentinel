import { apiRequest } from "@/services/http";
import { ApiError } from "@/services/errors";
import { compact, toIncident, unwrapList } from "@/services/mappers";
import type { IncidentDto, ListResponse } from "@/services/dto";
import type { Incident } from "@/lib/types";

const base = "/api/incidents";
const enc = encodeURIComponent;

function requireIncident(body: IncidentDto | null, path: string): Incident {
  const incident = body ? toIncident(body) : null;
  if (!incident) throw new ApiError("parse", "The backend returned an invalid incident.", { path });
  return incident;
}

export const incidentsService = {
  /** GET /api/incidents — newest first. */
  async list(signal?: AbortSignal): Promise<Incident[]> {
    const body = await apiRequest<ListResponse<IncidentDto>>(base, { signal });
    return compact(unwrapList(body).map(toIncident)).sort((a, b) => b.startedAt - a.startedAt);
  },
  /** GET /api/incidents/{id} */
  async get(id: string, signal?: AbortSignal): Promise<Incident> {
    const path = `${base}/${enc(id)}`;
    return requireIncident(await apiRequest<IncidentDto>(path, { signal }), path);
  },
  /** PATCH /api/incidents/{id}/acknowledge */
  async acknowledge(id: string): Promise<Incident> {
    const path = `${base}/${enc(id)}/acknowledge`;
    return requireIncident(await apiRequest<IncidentDto>(path, { method: "PATCH" }), path);
  },
  /** PATCH /api/incidents/{id}/resolve */
  async resolve(id: string): Promise<Incident> {
    const path = `${base}/${enc(id)}/resolve`;
    return requireIncident(await apiRequest<IncidentDto>(path, { method: "PATCH" }), path);
  },
  /** POST /api/incidents/{id}/notes */
  async addNote(id: string, message: string): Promise<Incident> {
    const path = `${base}/${enc(id)}/notes`;
    return requireIncident(
      await apiRequest<IncidentDto>(path, { method: "POST", body: { message } }),
      path,
    );
  },
};
