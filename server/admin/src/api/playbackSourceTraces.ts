import { fetchWithAuth, parseJson } from "./client";

export type PlaybackTracePlatform = "android" | "desktop";

export type PlaybackTraceOutcome =
  | "switched_success"
  | "origin_success"
  | "physical_cache_hit"
  | "skipped_listen_together"
  | "no_available_source"
  | "terminal_error"
  | "cancelled"
  | "timeout";

export type PlaybackSourceStepBrief = {
  source: string;
  status: string;
  durationMs: number | null;
  summary: string | null;
};

export type PlaybackSourceTraceListItem = {
  traceId: string;
  platform: PlaybackTracePlatform;
  userId: string | null;
  userName: string | null;
  deviceId: string | null;
  appVersion: string;
  appVersionCode: number;
  osVersion: string;
  deviceModel: string;
  networkType: string;
  occurredAt: number;
  receivedAt: number;
  triggerReason: string;
  policyRevision: number;
  policyMode: string;
  enteredFallback: boolean;
  skipReason: string | null;
  tryOrder: string;
  originSource: string;
  originSongId: string;
  originTitle: string;
  originArtist: string;
  originDurationSec: number | null;
  finalOutcome: PlaybackTraceOutcome | string;
  actualSource: string | null;
  actualSongId: string | null;
  actualQualityKey: string | null;
  isSwitched: boolean;
  fromMatchCache: boolean;
  fromPhysicalCache: boolean;
  failedStage: string | null;
  errorSummary: string | null;
  totalDurationMs: number;
  sourceSteps: PlaybackSourceStepBrief[];
};

export type PlaybackSourceTraceDetail = PlaybackSourceTraceListItem & {
  originInfo: Record<string, unknown> | null;
  kwInfo: Record<string, unknown> | null;
  wyInfo: Record<string, unknown> | null;
  qqInfo: Record<string, unknown> | null;
  kgInfo: Record<string, unknown> | null;
  extraSources: Record<string, unknown> | null;
  timeline: Array<Record<string, unknown>> | null;
};

export type PlaybackSourceTraceSummary = {
  total: number;
  enteredFallbackCount: number;
  switchedSuccessCount: number;
  originSuccessCount: number;
  physicalCacheHitCount: number;
  skippedListenTogetherCount: number;
  noAvailableSourceCount: number;
  errorOrTimeoutCount: number;
  avgDurationMs: number;
  byActualSource: Record<string, number>;
};

export type PlaybackSourceTracePage = {
  list: PlaybackSourceTraceListItem[];
  total: number;
  offset: number;
  limit: number;
  hasMore: boolean;
  summary: PlaybackSourceTraceSummary;
};

export type PlaybackSourceTraceFilter = {
  platform?: PlaybackTracePlatform;
  finalOutcome?: PlaybackTraceOutcome;
  originSource?: string;
  actualSource?: string;
  enteredFallback?: boolean;
  policyRevision?: number;
  keyword?: string;
  from?: number;
  to?: number;
};

export type PlaybackSourceTraceCleanupPayload =
  | { mode: "before_days"; days: number }
  | { mode: "all" };

export type PlaybackSourceTraceCleanupResult = {
  mode: "before_days" | "all";
  days: number | null;
  cutoff: number | null;
  deleted: number;
  remaining: number;
  hasMore: boolean;
};

const BASE = "/api/admin/playback-source-traces";

async function request<T>(path = "", options?: RequestInit): Promise<T> {
  const res = await fetchWithAuth(BASE + path, options);
  const body = await parseJson<T>(res);
  if (!res.ok || !body.success || body.data == null) {
    throw new Error(body.msg || "换源日志请求失败");
  }
  return body.data;
}

function buildQuery(params: Record<string, unknown>): string {
  const qs = new URLSearchParams();
  for (const [key, value] of Object.entries(params)) {
    if (value === undefined || value === null || value === "") continue;
    qs.set(key, String(value));
  }
  const str = qs.toString();
  return str ? `?${str}` : "";
}

export function fetchPlaybackSourceTraces(
  filter: PlaybackSourceTraceFilter,
  offset: number,
  limit: number,
  signal?: AbortSignal,
): Promise<PlaybackSourceTracePage> {
  return request<PlaybackSourceTracePage>(buildQuery({ ...filter, offset, limit }), { signal });
}

export function fetchPlaybackSourceTraceDetail(
  traceId: string,
  signal?: AbortSignal,
): Promise<PlaybackSourceTraceDetail> {
  return request<PlaybackSourceTraceDetail>(`/${encodeURIComponent(traceId)}`, { signal });
}

export function cleanupPlaybackSourceTraces(
  payload: PlaybackSourceTraceCleanupPayload,
): Promise<PlaybackSourceTraceCleanupResult> {
  return request<PlaybackSourceTraceCleanupResult>("", {
    method: "DELETE",
    body: JSON.stringify(payload),
  });
}
