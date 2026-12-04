import { apiRequest } from "@/services/http";
import { ApiError } from "@/services/errors";
import {
  compact,
  toComparison,
  toFailureBucket,
  toLatencyPoint,
  toOverview,
  toUptimePoint,
  unwrapList,
} from "@/services/mappers";
import type {
  AnalyticsOverviewDto,
  ComparisonDto,
  FailureDistributionDto,
  LatencyPointDto,
  ListResponse,
  UptimePointDto,
} from "@/services/dto";
import type {
  AnalyticsOverview,
  EndpointComparison,
  FailureBucket,
  LatencyPoint,
  Period,
  UptimePoint,
} from "@/lib/types";

export interface AnalyticsQuery {
  period: Period;
  /** Omit for all monitors. */
  monitorId?: string | undefined;
}

export const analyticsService = {
  /** GET /api/analytics/overview?period=&monitorId= */
  async overview(q: AnalyticsQuery, signal?: AbortSignal): Promise<AnalyticsOverview> {
    const path = "/api/analytics/overview";
    const body = await apiRequest<AnalyticsOverviewDto>(path, { query: { ...q }, signal });
    if (!body) throw new ApiError("parse", "The backend returned an empty overview.", { path });
    return toOverview(body);
  },
  /** GET /api/analytics/uptime?period=&monitorId= */
  async uptime(q: AnalyticsQuery, signal?: AbortSignal): Promise<UptimePoint[]> {
    const body = await apiRequest<ListResponse<UptimePointDto>>("/api/analytics/uptime", {
      query: { ...q },
      signal,
    });
    return compact(unwrapList(body).map(toUptimePoint)).sort((a, b) => a.at - b.at);
  },
  /** GET /api/analytics/latency?period=&monitorId= */
  async latency(q: AnalyticsQuery, signal?: AbortSignal): Promise<LatencyPoint[]> {
    const body = await apiRequest<ListResponse<LatencyPointDto>>("/api/analytics/latency", {
      query: { ...q },
      signal,
    });
    return compact(unwrapList(body).map(toLatencyPoint)).sort((a, b) => a.at - b.at);
  },
  /** GET /api/analytics/comparison?period=&monitorId= */
  async comparison(q: AnalyticsQuery, signal?: AbortSignal): Promise<EndpointComparison[]> {
    const body = await apiRequest<ListResponse<ComparisonDto>>("/api/analytics/comparison", {
      query: { ...q },
      signal,
    });
    return unwrapList(body).map(toComparison);
  },
  /** GET /api/analytics/failures?period=&monitorId= */
  async failures(q: AnalyticsQuery, signal?: AbortSignal): Promise<FailureBucket[]> {
    const body = await apiRequest<ListResponse<FailureDistributionDto>>("/api/analytics/failures", {
      query: { ...q },
      signal,
    });
    return unwrapList(body)
      .map(toFailureBucket)
      .sort((a, b) => b.count - a.count);
  },
};
