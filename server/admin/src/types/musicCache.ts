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
  memory: { size: number; capacity: number };
  redis: { ready: boolean; keys: number; truncated: boolean };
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
