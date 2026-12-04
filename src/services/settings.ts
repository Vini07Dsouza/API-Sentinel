import { apiRequest } from "@/services/http";
import { ApiError } from "@/services/errors";
import { toSettings } from "@/services/mappers";
import type { SettingsDto } from "@/services/dto";
import type { Settings } from "@/lib/types";

const path = "/api/settings";

function requireSettings(body: SettingsDto | null): Settings {
  if (!body) throw new ApiError("parse", "The backend returned empty settings.", { path });
  return toSettings(body);
}

export const settingsService = {
  /** GET /api/settings */
  async get(signal?: AbortSignal): Promise<Settings> {
    return requireSettings(await apiRequest<SettingsDto>(path, { signal }));
  },
  /** PUT /api/settings */
  async update(settings: Settings): Promise<Settings> {
    return requireSettings(await apiRequest<SettingsDto>(path, { method: "PUT", body: settings }));
  },
};
