import type { MusicSourceId } from "./musicSources";

export type MusicCacheRangeDays = 1 | 7 | 30;

export type MusicCacheTotals = {
  requests: number;
  hits: number;
  misses: number;
  hitRate: number | null;
};

export type MusicCacheSeriesPoint = MusicCacheTotals & { bucket: number };

export type MusicCacheSourceRow = MusicCacheTotals & { source: MusicSourceId | "cloud" | "unknown" };

export type MusicCacheTopRow = MusicCacheTotals & {
  key: string;
  source: MusicSourceId | "cloud" | "unknown";
  songId: string;
  variant: "quality" | "br" | "level" | string;
  quality: string;
};

export type MusicCacheOverview = {
  days: MusicCacheRangeDays;
  bucketMs: number;
  series: MusicCacheSeriesPoint[];
  totals: MusicCacheTotals;
  cumulative: MusicCacheTotals;
  bySource: MusicCacheSourceRow[];
  requestCounts?: {
    today: string;
    yesterday: string;
    total: number;
    bySource: { source: string; today: number; yesterday: number; total: number }[];
  };
  top: MusicCacheTopRow[];
  generatedAt: number;
};

export type MusicCacheEntry = {
  key: string;
  source: MusicSourceId | "cloud" | "unknown";
  songId: string;
  variant: string;
  quality: string;
  requests: number;
  hits: number;
  hitRate: number | null;
  fetchedAt: number;
  expiresAt: number | null;
  remainingMs: number;
  mediaUrl: string;
  host: string;
};

export type MusicCacheEntryResponse = {
  list: MusicCacheEntry[];
  total: number;
  offset?: number;
  limit?: number;
  hasMore?: boolean;
  memory: MusicCacheRuntime["memory"];
  redis: MusicCacheRuntime["redis"];
  generatedAt: number;
};

export type MusicCacheDeleteResult = {
  requested: number;
  memory: number;
  shared: number;
  persistent: number;
};

export type MusicCacheClearResult = {
  memory: number;
  shared: number;
  sharedTruncated: boolean;
  persistent: number;
};

export type MusicCacheRuntime = {
  memory: {
    size: number; capacity: number; enabled: boolean;
    role?: "standalone" | "master" | "worker";
    disabledReason?: "policy_disabled" | "worker_role" | null;
    valid: number; expired: number;
    estimatedBytes: number; maxEstimatedBytes: number; cleanupSeconds: number; instance: number;
    process: { rss: number; heapUsed: number; heapTotal: number; external: number };
    counters: { expired: number; evicted: number; redisCommands: number; redisErrors: number; redisTimeouts: number;
      redisLastLatencyMs: number | null; redisWrites: number; redisWriteFailures: number; redisAdmissionSkipped: number;
      memoryHits: number; redisHits: number; dbHits: number; origin: number };
  };
  redis: { configured: boolean; ready: boolean; keys: number; truncated: boolean; sampledAt: number;
    softMaxEntries: number; observedEntries: number | null;
    usedMemory: number | null; maxMemory: number | null; policy: string | null; sampledKeys: number; estimatedBytes: number | null };
  generatedAt: number;
};
