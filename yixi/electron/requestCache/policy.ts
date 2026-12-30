import type { ClientRequestCachePolicy } from "../system/types";

export const HOUR_MS = 3_600_000;
export const DAY_MS = HOUR_MS * 24;
export const SHANGHAI_OFFSET_MS = 8 * HOUR_MS;
export const MAX_TTL_SEC = 7_776_000;
export const MAX_NEGATIVE_CACHE_MS = 120_000;
export const MIN_CLEANUP_INTERVAL_MIN = 60;
export const MAX_CLEANUP_INTERVAL_MIN = 1440;
export const DEFAULT_CLEANUP_INTERVAL_MIN = 120;

export const CACHE_TIER_DEFAULTS = {
  archive: { ttlMs: 30 * DAY_MS, staleMs: 90 * DAY_MS },
  static: { ttlMs: 7 * DAY_MS, staleMs: 30 * DAY_MS },
  semiStatic: { ttlMs: DAY_MS, staleMs: 7 * DAY_MS },
  dynamic: { ttlMs: 2 * HOUR_MS, staleMs: DAY_MS },
  volatile: { ttlMs: 5 * 60_000, staleMs: 5 * 60_000 },
  daily: { ttlMs: DAY_MS, staleMs: 2 * DAY_MS },
} as const;

export type CacheTier = keyof typeof CACHE_TIER_DEFAULTS;

export interface OperationSpec {
  readonly tier: CacheTier;
  readonly preloadable: boolean;
  readonly allowStaleOnError: boolean;
  readonly defaultTtlMs?: number;
  readonly defaultStaleMs?: number;
}

export const CACHE_OPERATION_SPECS = {
  songSearch: { tier: "semiStatic", preloadable: false, allowStaleOnError: true },
  playlistSearch: { tier: "semiStatic", preloadable: false, allowStaleOnError: true },
  categories: { tier: "static", preloadable: true, allowStaleOnError: true },
  categoryList: { tier: "semiStatic", preloadable: false, allowStaleOnError: true },
  daily: { tier: "daily", preloadable: true, allowStaleOnError: false },
  hotSearch: { tier: "dynamic", preloadable: true, allowStaleOnError: true },
  newSongs: { tier: "dynamic", preloadable: true, allowStaleOnError: true },
  suggest: { tier: "dynamic", preloadable: false, allowStaleOnError: true },
  recommended: { tier: "dynamic", preloadable: true, allowStaleOnError: true },
  lyrics: { tier: "archive", preloadable: false, allowStaleOnError: true },
  metadata: { tier: "static", preloadable: false, allowStaleOnError: true },
  comments: { tier: "volatile", preloadable: false, allowStaleOnError: false },
  commentReplies: { tier: "volatile", preloadable: false, allowStaleOnError: false },
  playlistDetail: { tier: "semiStatic", preloadable: false, allowStaleOnError: false },
  playlistTracks: { tier: "semiStatic", preloadable: false, allowStaleOnError: false },
  fmCatalog: { tier: "semiStatic", preloadable: true, allowStaleOnError: true },
  discoverLayout: { tier: "dynamic", preloadable: true, allowStaleOnError: true },
  cloudSearch: { tier: "dynamic", preloadable: false, allowStaleOnError: true },
  cloudTrack: { tier: "dynamic", preloadable: false, allowStaleOnError: true },
  rankingFast: { tier: "volatile", preloadable: false, allowStaleOnError: true, defaultTtlMs: 5 * 60_000, defaultStaleMs: DAY_MS },
  rankingMedium: { tier: "dynamic", preloadable: false, allowStaleOnError: true, defaultTtlMs: 20 * 60_000, defaultStaleMs: DAY_MS },
  rankingSlow: { tier: "dynamic", preloadable: false, allowStaleOnError: true, defaultTtlMs: HOUR_MS, defaultStaleMs: 7 * DAY_MS },
} as const satisfies Record<string, OperationSpec>;

export type Operation = keyof typeof CACHE_OPERATION_SPECS;

/** 兼容既有导出：各操作默认 TTL（毫秒），优先取操作自定义默认值，否则回落到所属档位默认值。 */
export const publicCacheTtl: Record<Operation, number> = Object.fromEntries(
  (Object.keys(CACHE_OPERATION_SPECS) as Operation[]).map((op) => {
    const spec: OperationSpec = CACHE_OPERATION_SPECS[op];
    return [op, spec.defaultTtlMs ?? CACHE_TIER_DEFAULTS[spec.tier].ttlMs];
  }),
) as Record<Operation, number>;

const NAMESPACE_PREFIXES = new Set([
  "true",
  "false",
  "ms",
  "music-service",
  "local",
  "online",
  "artist-v4",
  "native-v4",
]);

export function resolveSource(namespace: string, explicitSource?: string): string {
  const explicit = explicitSource?.trim().toLowerCase();
  if (explicit) return explicit;
  const parts = namespace.split("|", 3);
  const first = (parts[0] ?? "").trim().toLowerCase();
  return NAMESPACE_PREFIXES.has(first) ? (parts[1] ?? "").trim().toLowerCase() : first;
}

export function nextShanghaiMidnightMs(nowMs: number): number {
  return (Math.floor((nowMs + SHANGHAI_OFFSET_MS) / DAY_MS) + 1) * DAY_MS - SHANGHAI_OFFSET_MS;
}

export function cacheExpiry(operation: Operation, nowMs: number): number {
  return operation === "daily"
    ? nextShanghaiMidnightMs(nowMs)
    : nowMs + publicCacheTtl[operation];
}

function validTtlSec(value: unknown): number | undefined {
  return typeof value === "number" && Number.isSafeInteger(value) && value >= 0 && value <= MAX_TTL_SEC
    ? value
    : undefined;
}

/**
 * 非 daily 业务 TTL 优先级：
 * sourceTtlSec["source.op"] > ttlSec[op] (>=0) > tierTtlSec[tier] (>=0) > 客户端档位默认值
 */
export function resolveTtlMs(
  operation: Operation,
  policy: ClientRequestCachePolicy,
  namespace: string,
  explicitSource?: string,
): number {
  const spec = CACHE_OPERATION_SPECS[operation];
  if (operation === "daily") return CACHE_TIER_DEFAULTS.daily.ttlMs;
  const source = resolveSource(namespace, explicitSource);
  const sourceOverride = source ? validTtlSec(policy.sourceTtlSec?.[`${source}.${operation}`]) : undefined;
  if (sourceOverride !== undefined) return sourceOverride * 1000;
  const opOverride = validTtlSec(policy.ttlSec?.[operation]);
  if (opOverride !== undefined) return opOverride * 1000;
  const tierOverride = validTtlSec(policy.tierTtlSec?.[spec.tier]);
  if (tierOverride !== undefined) return tierOverride * 1000;
  return (spec as OperationSpec).defaultTtlMs ?? CACHE_TIER_DEFAULTS[spec.tier].ttlMs;
}

export function resolveExpiryMs(
  operation: Operation,
  createdAt: number,
  policy: ClientRequestCachePolicy,
  namespace: string,
  explicitSource?: string,
): number {
  return operation === "daily"
    ? nextShanghaiMidnightMs(createdAt)
    : createdAt + resolveTtlMs(operation, policy, namespace, explicitSource);
}

export function resolveStaleUntilMs(
  operation: Operation,
  createdAt: number,
  policy: ClientRequestCachePolicy,
  namespace: string,
  explicitSource?: string,
): number {
  const spec: OperationSpec = CACHE_OPERATION_SPECS[operation];
  const defaultStale = spec.defaultStaleMs ?? CACHE_TIER_DEFAULTS[spec.tier].staleMs;
  const ttlMs = resolveTtlMs(operation, policy, namespace, explicitSource);
  return createdAt + Math.max(defaultStale, ttlMs);
}

export function isCacheAllowed(
  operation: Operation,
  policy: ClientRequestCachePolicy,
  localEnabled: boolean,
  namespace: string,
  explicitSource?: string,
): boolean {
  if (!localEnabled || policy.enabled === false || policy.yixiEnabled === false) return false;
  const source = resolveSource(namespace, explicitSource);
  if (operation === "daily") {
    return policy.dailyEnabled !== false && policy.sourceTtlSec?.[`${source}.daily`] !== 0;
  }
  return resolveTtlMs(operation, policy, namespace, explicitSource) > 0;
}

export function isStaleAllowed(operation: Operation, policy: ClientRequestCachePolicy): boolean {
  return policy.staleOnError !== false && CACHE_OPERATION_SPECS[operation].allowStaleOnError;
}

export function resolveCleanupIntervalMs(policy: ClientRequestCachePolicy): number {
  const raw = policy.cleanupIntervalMin;
  const minutes = typeof raw === "number" && Number.isFinite(raw) && raw > 0
    ? raw
    : DEFAULT_CLEANUP_INTERVAL_MIN;
  return Math.min(MAX_CLEANUP_INTERVAL_MIN, Math.max(MIN_CLEANUP_INTERVAL_MIN, Math.round(minutes))) * 60_000;
}
