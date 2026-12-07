export const PLAYBACK_TRACE_PLATFORMS = ["android", "desktop"] as const;
export const PLAYBACK_TRACE_TRIGGER_REASONS = [
  "initial",
  "cdn_recovery",
  "resumption",
  "restore",
  "manual_revert_original",
] as const;
export const PLAYBACK_TRACE_POLICY_MODES = ["prefer", "failure", "disabled"] as const;
export const PLAYBACK_TRACE_OUTCOMES = [
  "switched_success",
  "origin_success",
  "physical_cache_hit",
  "skipped_listen_together",
  "no_available_source",
  "terminal_error",
  "cancelled",
  "timeout",
] as const;

export type PlaybackTracePlatform = (typeof PLAYBACK_TRACE_PLATFORMS)[number];
export type PlaybackTraceTriggerReason = (typeof PLAYBACK_TRACE_TRIGGER_REASONS)[number];
export type PlaybackTracePolicyMode = (typeof PLAYBACK_TRACE_POLICY_MODES)[number];
export type PlaybackTraceOutcome = (typeof PLAYBACK_TRACE_OUTCOMES)[number];

export type PlaybackSourceTraceEnvironment = {
  platform: PlaybackTracePlatform;
  deviceId: string | null;
  appVersion: string;
  appVersionCode: number;
  osVersion: string;
  deviceModel: string;
  networkType: string;
};

export type PlaybackSourceTraceItemInput = {
  traceId: string;
  occurredAt: number;
  triggerReason: PlaybackTraceTriggerReason;
  policyRevision: number;
  policyMode: PlaybackTracePolicyMode;
  enteredFallback: boolean;
  skipReason: string | null;
  tryOrder: string;
  originSource: string;
  originSongId: string;
  originTitle: string;
  originArtist: string;
  originDurationSec: number | null;
  originInfoJson: string;
  kwInfoJson: string | null;
  wyInfoJson: string | null;
  qqInfoJson: string | null;
  kgInfoJson: string | null;
  extraSourcesJson: string | null;
  finalOutcome: PlaybackTraceOutcome;
  actualSource: string | null;
  actualSongId: string | null;
  actualQualityKey: string | null;
  isSwitched: boolean;
  fromMatchCache: boolean;
  fromPhysicalCache: boolean;
  failedStage: string | null;
  errorSummary: string | null;
  totalDurationMs: number;
  timelineJson: string;
};

export type PlaybackSourceTraceBatchInput = {
  environment: PlaybackSourceTraceEnvironment;
  traces: PlaybackSourceTraceItemInput[];
};

export type PlaybackSourceTraceBatchResult = {
  receivedCount: number;
  acceptedCount: number;
  duplicateCount: number;
  acceptedTraceIds: string[];
};

export type PlaybackSourceStepBrief = {
  source: string;
  status: string;
  durationMs: number | null;
  summary: string | null;
};

export type AdminPlaybackSourceTraceListItem = {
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
  finalOutcome: string;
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

export type AdminPlaybackSourceTraceDetail = AdminPlaybackSourceTraceListItem & {
  originInfo: unknown;
  kwInfo: unknown;
  wyInfo: unknown;
  qqInfo: unknown;
  kgInfo: unknown;
  extraSources: unknown;
  timeline: unknown;
};

export type AdminPlaybackSourceTraceSummary = {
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

export type AdminPlaybackSourceTraceFilter = {
  platform?: PlaybackTracePlatform;
  finalOutcome?: PlaybackTraceOutcome;
  originSource?: string;
  actualSource?: string;
  enteredFallback?: boolean;
  policyRevision?: number;
  userId?: string;
  keyword?: string;
  from?: number;
  to?: number;
  offset?: unknown;
  limit?: unknown;
};

export class PlaybackSourceTraceValidationError extends Error {}

export const TRACE_UUID_RE = /^[0-9a-f]{8}-[0-9a-f]{4}-[1-8][0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$/i;
const MAX_BATCH_SIZE = 100;
const MAX_JSON_LENGTH = 65_536;
const SENSITIVE_KEY_RE = /(cookie|authorization|token|secret|password|passwd|api_?key|access_?key|private_?key|dfid)/i;
const URL_FIELD_RE = /(url|uri|href|link)/i;

function asRecord(value: unknown): Record<string, unknown> {
  return value && typeof value === "object" && !Array.isArray(value)
    ? (value as Record<string, unknown>)
    : {};
}

function readText(value: unknown, maxLength: number, field: string, required = false): string {
  const normalized = typeof value === "string" ? value.trim() : "";
  if (required && !normalized) {
    throw new PlaybackSourceTraceValidationError(`${field}不能为空`);
  }
  return [...normalized].length > maxLength ? [...normalized].slice(0, maxLength).join("") : normalized;
}

function readOptionalText(value: unknown, maxLength: number): string | null {
  if (value === null || value === undefined) return null;
  const normalized = typeof value === "string" ? value.trim() : "";
  if (!normalized) return null;
  return [...normalized].length > maxLength ? [...normalized].slice(0, maxLength).join("") : normalized;
}

function readInt(value: unknown, min: number, max: number, field: string): number {
  const parsed = Math.trunc(Number(value));
  if (!Number.isFinite(parsed) || parsed < min || parsed > max) {
    throw new PlaybackSourceTraceValidationError(`${field}无效`);
  }
  return parsed;
}

function readNullableInt(value: unknown, min: number, max: number, field: string): number | null {
  if (value === null || value === undefined || value === "") return null;
  return readInt(value, min, max, field);
}

function readBool(value: unknown, fallback = false): boolean {
  if (typeof value === "boolean") return value;
  if (value === 1 || value === "1" || value === "true") return true;
  if (value === 0 || value === "0" || value === "false") return false;
  return fallback;
}

function stripUrlQuery(raw: string): string {
  const trimmed = raw.trim();
  if (!/^https?:\/\//i.test(trimmed)) return trimmed;
  try {
    const parsed = new URL(trimmed);
    return `${parsed.origin}${parsed.pathname}`;
  } catch {
    const qIdx = trimmed.indexOf("?");
    return qIdx >= 0 ? trimmed.slice(0, qIdx) : trimmed;
  }
}

function sanitizeJsonValue(value: unknown, depth = 0): unknown {
  if (depth > 8) return "[depth-limit]";
  if (value === null || value === undefined) return null;
  if (typeof value === "string") {
    const cleaned = /^https?:\/\//i.test(value.trim()) ? stripUrlQuery(value) : value;
    return cleaned.length > 2048 ? `${cleaned.slice(0, 2048)}...` : cleaned;
  }
  if (typeof value === "number" || typeof value === "boolean") return value;
  if (Array.isArray(value)) {
    return value.slice(0, 100).map((item) => sanitizeJsonValue(item, depth + 1));
  }
  if (typeof value === "object") {
    const out: Record<string, unknown> = {};
    for (const [k, v] of Object.entries(value as Record<string, unknown>)) {
      if (SENSITIVE_KEY_RE.test(k)) {
        out[k] = "[redacted]";
        continue;
      }
      if (typeof v === "string" && URL_FIELD_RE.test(k)) {
        out[k] = stripUrlQuery(v);
      } else {
        out[k] = sanitizeJsonValue(v, depth + 1);
      }
    }
    return out;
  }
  return String(value);
}

function normalizeJsonColumn(raw: unknown, field: string, required: boolean): string | null {
  if (raw === null || raw === undefined || raw === "") {
    if (required) throw new PlaybackSourceTraceValidationError(`${field}不能为空`);
    return null;
  }
  let parsed: unknown = raw;
  if (typeof raw === "string") {
    const trimmed = raw.trim();
    if (!trimmed) {
      if (required) throw new PlaybackSourceTraceValidationError(`${field}不能为空`);
      return null;
    }
    try {
      parsed = JSON.parse(trimmed);
    } catch {
      throw new PlaybackSourceTraceValidationError(`${field}不是合法 JSON`);
    }
  }
  const serialized = JSON.stringify(sanitizeJsonValue(parsed));
  if (serialized.length > MAX_JSON_LENGTH) {
    throw new PlaybackSourceTraceValidationError(`${field}超出长度限制`);
  }
  return serialized;
}

export function parseStoredTraceJson(raw: string | null): unknown {
  if (!raw) return null;
  try {
    return JSON.parse(raw);
  } catch {
    return raw;
  }
}

export function normalizePlaybackSourceTraceBatchInput(
  body: unknown,
  fallbackDeviceId?: string | null,
): PlaybackSourceTraceBatchInput {
  const root = asRecord(body);
  const rawEnv = asRecord(root.environment);
  const rawPlatform = typeof rawEnv.platform === "string" ? rawEnv.platform.trim().toLowerCase() : "android";
  if (!PLAYBACK_TRACE_PLATFORMS.includes(rawPlatform as PlaybackTracePlatform)) {
    throw new PlaybackSourceTraceValidationError("environment.platform 无效");
  }
  const environment: PlaybackSourceTraceEnvironment = {
    platform: rawPlatform as PlaybackTracePlatform,
    deviceId: readOptionalText(rawEnv.deviceId, 191) ?? readOptionalText(fallbackDeviceId, 191),
    appVersion: readText(rawEnv.appVersion, 64, "environment.appVersion"),
    appVersionCode: readInt(rawEnv.appVersionCode ?? 0, 0, Number.MAX_SAFE_INTEGER, "environment.appVersionCode"),
    osVersion: readText(rawEnv.osVersion, 64, "environment.osVersion"),
    deviceModel: readText(
      rawEnv.deviceModel ?? rawEnv.model ?? [rawEnv.brand, rawEnv.model].filter(Boolean).join(" "),
      128,
      "environment.deviceModel",
    ),
    networkType: readText(rawEnv.networkType, 32, "environment.networkType"),
  };

  if (!Array.isArray(root.traces) || root.traces.length < 1 || root.traces.length > MAX_BATCH_SIZE) {
    throw new PlaybackSourceTraceValidationError(`traces 数量必须为 1-${MAX_BATCH_SIZE}`);
  }

  const seen = new Set<string>();
  const traces: PlaybackSourceTraceItemInput[] = [];

  for (let i = 0; i < root.traces.length; i += 1) {
    const item = asRecord(root.traces[i]);
    const traceId = readText(item.traceId, 64, `traces[${i}].traceId`, true);
    if (!TRACE_UUID_RE.test(traceId)) {
      throw new PlaybackSourceTraceValidationError(`traces[${i}].traceId 必须为合法 UUID`);
    }
    if (seen.has(traceId)) continue;
    seen.add(traceId);

    const rawTrigger = readText(item.triggerReason ?? "initial", 32, `traces[${i}].triggerReason`, true);
    const triggerReason = PLAYBACK_TRACE_TRIGGER_REASONS.includes(rawTrigger as PlaybackTraceTriggerReason)
      ? (rawTrigger as PlaybackTraceTriggerReason)
      : "initial";

    const rawMode = readText(item.policyMode ?? "prefer", 16, `traces[${i}].policyMode`, true);
    if (!PLAYBACK_TRACE_POLICY_MODES.includes(rawMode as PlaybackTracePolicyMode)) {
      throw new PlaybackSourceTraceValidationError(`traces[${i}].policyMode 无效`);
    }

    const rawOutcome = readText(item.finalOutcome, 32, `traces[${i}].finalOutcome`, true);
    if (!PLAYBACK_TRACE_OUTCOMES.includes(rawOutcome as PlaybackTraceOutcome)) {
      throw new PlaybackSourceTraceValidationError(`traces[${i}].finalOutcome 无效`);
    }

    traces.push({
      traceId,
      occurredAt: readInt(item.occurredAt, 1, Number.MAX_SAFE_INTEGER, `traces[${i}].occurredAt`),
      triggerReason,
      policyRevision: readInt(item.policyRevision ?? 0, 0, 1_000_000_000, `traces[${i}].policyRevision`),
      policyMode: rawMode as PlaybackTracePolicyMode,
      enteredFallback: readBool(item.enteredFallback, false),
      skipReason: readOptionalText(item.skipReason, 64),
      tryOrder: readText(item.tryOrder ?? "", 128, `traces[${i}].tryOrder`),
      originSource: readText(item.originSource, 32, `traces[${i}].originSource`, true).toLowerCase(),
      originSongId: readText(item.originSongId, 191, `traces[${i}].originSongId`, true),
      originTitle: readText(item.originTitle ?? "", 255, `traces[${i}].originTitle`),
      originArtist: readText(item.originArtist ?? "", 255, `traces[${i}].originArtist`),
      originDurationSec: readNullableInt(item.originDurationSec, 0, 86_400, `traces[${i}].originDurationSec`),
      originInfoJson: normalizeJsonColumn(item.originInfoJson ?? item.originInfo ?? {}, `traces[${i}].originInfoJson`, true)!,
      kwInfoJson: normalizeJsonColumn(item.kwInfoJson ?? item.kwInfo, `traces[${i}].kwInfoJson`, false),
      wyInfoJson: normalizeJsonColumn(item.wyInfoJson ?? item.wyInfo, `traces[${i}].wyInfoJson`, false),
      qqInfoJson: normalizeJsonColumn(item.qqInfoJson ?? item.qqInfo, `traces[${i}].qqInfoJson`, false),
      kgInfoJson: normalizeJsonColumn(item.kgInfoJson ?? item.kgInfo, `traces[${i}].kgInfoJson`, false),
      extraSourcesJson: normalizeJsonColumn(item.extraSourcesJson ?? item.extraSources, `traces[${i}].extraSourcesJson`, false),
      finalOutcome: rawOutcome as PlaybackTraceOutcome,
      actualSource: readOptionalText(item.actualSource, 32)?.toLowerCase() ?? null,
      actualSongId: readOptionalText(item.actualSongId, 191),
      actualQualityKey: readOptionalText(item.actualQualityKey, 64),
      isSwitched: readBool(item.isSwitched, false),
      fromMatchCache: readBool(item.fromMatchCache, false),
      fromPhysicalCache: readBool(item.fromPhysicalCache, false),
      failedStage: readOptionalText(item.failedStage, 32),
      errorSummary: readOptionalText(item.errorSummary, 512),
      totalDurationMs: readInt(item.totalDurationMs ?? 0, 0, 3_600_000, `traces[${i}].totalDurationMs`),
      timelineJson: normalizeJsonColumn(item.timelineJson ?? item.timeline ?? [], `traces[${i}].timelineJson`, true)!,
    });
  }

  return { environment, traces };
}
