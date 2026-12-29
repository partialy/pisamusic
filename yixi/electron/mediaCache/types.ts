import type { PlayableMusicSource } from "../music/types";
import type { DiagnosticTraceContext } from "../clientLogs/capture";

export type MediaCacheTrack = {
  source: PlayableMusicSource;
  id?: string;
  urlParam?: string;
  filePath?: string;
  qualityKey?: string;
  quality?: string;
  br?: number;
  level?: string;
  musicServiceExtra?: Record<string, string>;
  name?: string;
  singer?: string;
  album?: string;
  duration?: number;
  durationMs?: number;
  listenTogetherActive?: boolean;
  triggerReason?: string;
  excludedCandidates?: string[];
  forceOriginalSource?: boolean;
  skipLocalFile?: boolean;
  allowFallback?: boolean;
  kgMixSongId?: string;
};

export type MediaCachePolicy = {
  enabled: boolean;
  configuredDirectory: string;
  directory: string;
  limitBytes: number;
  fallbackDirectory: boolean;
};

export type MediaCacheStatus = {
  enabled: boolean;
  directory: string;
  limitBytes: number;
  usedBytes: number;
  entryCount: number;
  readyCount: number;
  writingCount: number;
  fallbackDirectory: boolean;
};

export type MediaCacheEntryStatus = "partial" | "ready";

export type MediaCacheEntry = {
  cacheKey: string;
  source: string;
  songId: string;
  qualityKey: string;
  totalBytes: number;
  cachedBytes: number;
  mimeType: string;
  status: MediaCacheEntryStatus;
  hitCount: number;
  lastAccessedAt: string;
  createdAt: string;
  updatedAt: string;
};

export type MediaCacheSegment = {
  id: number;
  cacheKey: string;
  startByte: number;
  endByte: number;
  filePath: string;
  sizeBytes: number;
  createdAt: string;
  lastAccessedAt: string;
};

export type ByteRange = {
  start: number;
  end: number | null;
};

export type ParsedContentRange = {
  start: number;
  end: number;
  total: number | null;
};

export type MediaCacheRepositoryStats = {
  usedBytes: number;
  entryCount: number;
  readyCount: number;
};

export type MediaCacheDescriptor = {
  diagnostic?:DiagnosticTraceContext;
  revision: number;
  cacheKey: string;
  track: MediaCacheTrack;
  originUrl: string;
  originResolvedAt: number;
};
