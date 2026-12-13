import type { ArtistMatchPair, TrackMatchMetadata } from "./metadataTypes";
import { getAppDatabase } from "../../database";
import {recordDiagnosticEvents} from "../../clientLogs/capture";
import {sourceTraceEvents} from "../../clientLogs/legacyBridge";
import type { PlaybackSourceTraceRecord } from "../../database/playbackSourceTraceRepository";
import { getGuestPlaybackQuota } from "../guestPlaybackQuota";

export type FallbackOriginSource = "kg";
export type FallbackCandidateSource = "kg-lite" | "kw" | "wy" | "qq";
export type FallbackSource = FallbackOriginSource | FallbackCandidateSource;

export type PlaybackSourceSong = {
  id: string;
  source: string;
  urlParam?: string;
  name: string;
  artist: string;
  album?: string;
  cover?: string;
  durationSec?: number | null;
  durationMs?: number | null;
  kgMixSongId?: string;
  musicServiceExtra?: Record<string, string>;
  availableForPlayback?: boolean;
};

export type PlaybackSourceAttempt = {
  source: string;
  candidateId?: string | null;
  qualityKey?: string | null;
  stage: string;
  outcome: string;
  durationMs: number;
  detail?: string | null;
};

export type PlaybackMatchCandidate = {
  stableId: string;
  source: FallbackCandidateSource;
  playRef: string;
  title: string;
  artist: string;
  durationSec: number | null;
  durationMs?: number | null;
  structuredArtists?: string[];
  metadata?: TrackMatchMetadata | null;
  album?: string | null;
  musicServiceExtra?: Record<string, string>;
  routeIdentity: string;
  searchIndex: number;
};

export function candidateToSong(candidate: PlaybackMatchCandidate): PlaybackSourceSong {
  return {
    id: candidate.playRef,
    urlParam: candidate.playRef,
    source: candidate.source,
    name: candidate.title,
    artist: candidate.artist,
    album: candidate.album ?? undefined,
    durationSec: candidate.durationSec,
    durationMs: candidate.durationMs ?? (candidate.durationSec ? candidate.durationSec * 1000 : null),
    musicServiceExtra: candidate.musicServiceExtra,
    availableForPlayback: true,
  };
}

export type ScoredMatchCandidate = {
  candidate: PlaybackMatchCandidate;
  score: number;
  titleSim: number;
  artistSim: number;
  durationDiffSec: number | null;
  durationDiffMs?: number | null;
  sameVersionClass: boolean;
  matchedTitleVariant?: string | null;
  artistPairs?: ArtistMatchPair[];
  aliasEvidence?: string[];
};

export type RejectedMatchCandidate = {
  candidate: PlaybackMatchCandidate;
  reason: string;
  titleSim?: number | null;
  artistSim?: number | null;
  durationDiffSec?: number | null;
  durationDiffMs?: number | null;
  score?: number | null;
  matchedTitleVariant?: string | null;
  artistPairs?: ArtistMatchPair[];
  aliasEvidence?: string[];
  versionConflict?: string | null;
};

export type PhysicalCacheHit = {
  actualSong: PlaybackSourceSong;
  actualQualityKey: string;
  actualRouteIdentity: string;
  cacheKey: string;
};

export type ResolvedPlaybackSource = {
  originalSong: PlaybackSourceSong;
  actualSong: PlaybackSourceSong;
  actualQualityKey: string;
  url: string;
  isSwitched: boolean;
  fromPhysicalCache: boolean;
  fromMatchCache: boolean;
  matchScore?: number | null;
  policyRevision: number;
  attempts: PlaybackSourceAttempt[];
  routeIdentity: string;
};

export class NoAvailableSourceError extends Error {
  readonly attempts: PlaybackSourceAttempt[];

  constructor(message = "该歌曲无可用源", attempts: PlaybackSourceAttempt[] = []) {
    super(message);
    this.name = "NoAvailableSourceError";
    this.attempts = attempts;
  }

  static isNoAvailableSourceError(error: unknown): error is NoAvailableSourceError {
    return error instanceof NoAvailableSourceError || (error instanceof Error && error.name === "NoAvailableSourceError");
  }
}

export function isTerminalNonSourceError(error: unknown): boolean {
  if (!error) return false;
  if (error instanceof Error && error.name === "AbortError") return true;
  if (getGuestPlaybackQuota(error)) return true;
  const status = (error as { status?: unknown; code?: unknown })?.status;
  const code = (error as { code?: unknown })?.code;
  if (status === 401 || status === 429 || code === 401 || code === -233 || code === "ACCOUNT_BANNED") {
    return true;
  }
  const msg = error instanceof Error ? error.message : String(error);
  if (/fetch failed|ERR_INTERNET_DISCONNECTED|ENETUNREACH|ENOTFOUND|网络断开|无网络|配额不足|次数耗尽|账号封禁|维护模式/i.test(msg)) return true;
  if (
    msg.includes("账号或设备身份已变化") ||
    msg.includes("账号状态已变化") ||
    msg.includes("账号登录已失效") ||
    msg.includes("缺少有效的设备身份") ||
    msg.includes("播放音质策略已变化")
  ) {
    return true;
  }
  return false;
}

export function isExplicitNoSourceError(error: unknown): boolean {
  if (!error || isTerminalNonSourceError(error)) return false;
  const status = (error as {status?:unknown}).status;
  const msg = error instanceof Error ? error.message : String(error);
  return (status === 404 && /QQ 歌曲不存在或已下架|未找到对应的 QQ 歌曲信息|QQ 歌曲媒体标识缺失/.test(msg)) || (status === 502 && /没有可用的媒体链接|音源返回无效的媒体地址|音源刷新未返回可用链接/.test(msg));
}

export interface PlaybackSourceTraceSink {
  insert(record: PlaybackSourceTraceRecord): void;
}

export const NoOpPlaybackSourceTraceSink: PlaybackSourceTraceSink = {
  insert() {},
};

export class InMemoryPlaybackSourceTraceSink implements PlaybackSourceTraceSink {
  private readonly records: PlaybackSourceTraceRecord[] = [];
  private readonly maxRecords: number;

  constructor(maxRecords = 500) {
    this.maxRecords = maxRecords;
  }

  insert(record: PlaybackSourceTraceRecord): void {
    const idx = this.records.findIndex((item) => item.traceId === record.traceId);
    if (idx >= 0) this.records.splice(idx, 1);
    this.records.push(record);
    this.trim();
  }

  snapshot(): PlaybackSourceTraceRecord[] {
    return [...this.records];
  }

  private trim(): void {
    let overflow = this.records.length - this.maxRecords;
    if (overflow <= 0) return;
    const uploadedOldest = this.records
      .filter((r) => r.isUploaded)
      .sort((a, b) => a.occurredAt - b.occurredAt || a.traceId.localeCompare(b.traceId))
      .slice(0, overflow)
      .map((r) => r.traceId);
    if (uploadedOldest.length > 0) {
      const drop = new Set(uploadedOldest);
      for (let i = this.records.length - 1; i >= 0; i -= 1) {
        if (drop.has(this.records[i].traceId)) this.records.splice(i, 1);
      }
      overflow = this.records.length - this.maxRecords;
    }
    if (overflow > 0) {
      const oldest = this.records
        .slice()
        .sort((a, b) => a.occurredAt - b.occurredAt || a.traceId.localeCompare(b.traceId))
        .slice(0, overflow)
        .map((r) => r.traceId);
      const drop = new Set(oldest);
      for (let i = this.records.length - 1; i >= 0; i -= 1) {
        if (drop.has(this.records[i].traceId)) this.records.splice(i, 1);
      }
    }
  }
}

export const SqlitePlaybackSourceTraceSink: PlaybackSourceTraceSink = {
  insert(record: PlaybackSourceTraceRecord): void {
    getAppDatabase().playbackTraces.insertTrace(record);
    recordDiagnosticEvents(sourceTraceEvents(record));
  },
};

export const PlaybackSourceTraceSanitizer = {
  stripUrlQuery(rawUrl: string | null | undefined): string | null {
    const trimmed = typeof rawUrl === "string" ? rawUrl.trim() : "";
    if (!trimmed) return null;
    try {
      const parsed = new URL(trimmed);
      if (parsed.protocol === "http:" || parsed.protocol === "https:") {
        return `${parsed.protocol}//${parsed.host}${parsed.pathname}`.slice(0, 512);
      }
    } catch {
      // fallback below
    }
    return trimmed.split("?")[0].split("#")[0].slice(0, 512);
  },

  sanitizeErrorText(raw: string | null | undefined, maxLen = 320): string | null {
    const trimmed = typeof raw === "string" ? raw.trim() : "";
    if (!trimmed) return null;
    const cleaned = trimmed.replace(/https?:\/\/[^\s"']+/g, (match) => {
      return PlaybackSourceTraceSanitizer.stripUrlQuery(match) ?? match;
    });
    return cleaned.length <= maxLen ? cleaned : `${cleaned.slice(0, maxLen)}…`;
  },
};
