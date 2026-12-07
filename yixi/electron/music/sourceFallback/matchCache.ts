import { getAppDatabase } from "../../database";
import type { PlaybackSourceMatchCacheEntry } from "../../database/playbackSourceTraceRepository";
import { PlaybackSourceMatcher } from "./matcher";
import { PlaybackSourceNormalizer } from "./normalizer";
import { sha256Hex } from "./policy";
import type {
  FallbackCandidateSource,
  PlaybackMatchCandidate,
  PlaybackSourceSong,
  ScoredMatchCandidate,
} from "./types";

export interface PlaybackSourceMatchCacheStore {
  get(cacheKey: string, nowMillis: number): PlaybackSourceMatchCacheEntry | null;
  findPositiveByOrigin(originKey: string, nowMillis: number): PlaybackSourceMatchCacheEntry[];
  put(entry: PlaybackSourceMatchCacheEntry, maxEntries: number): void;
  delete(cacheKey: string): void;
  clear(): void;
}

export class InMemoryPlaybackSourceMatchCacheStore implements PlaybackSourceMatchCacheStore {
  private readonly entries = new Map<string, PlaybackSourceMatchCacheEntry>();

  get(cacheKey: string, nowMillis: number): PlaybackSourceMatchCacheEntry | null {
    const entry = this.entries.get(cacheKey);
    if (!entry) return null;
    if (entry.expiresAt <= nowMillis) {
      this.entries.delete(cacheKey);
      return null;
    }
    const touched = { ...entry, lastAccessedAt: nowMillis };
    this.entries.delete(cacheKey);
    this.entries.set(cacheKey, touched);
    return touched;
  }

  findPositiveByOrigin(originKey: string, nowMillis: number): PlaybackSourceMatchCacheEntry[] {
    const matched: PlaybackSourceMatchCacheEntry[] = [];
    for (const [key, entry] of this.entries.entries()) {
      if (entry.expiresAt <= nowMillis) {
        this.entries.delete(key);
      } else if (entry.originKey === originKey && !entry.isNegative) {
        matched.push(entry);
      }
    }
    return matched.sort((a, b) => b.updatedAt - a.updatedAt);
  }

  put(entry: PlaybackSourceMatchCacheEntry, maxEntries: number): void {
    this.entries.delete(entry.cacheKey);
    this.entries.set(entry.cacheKey, entry);
    while (this.entries.size > maxEntries) {
      const eldestKey = this.entries.keys().next().value as string | undefined;
      if (!eldestKey) break;
      this.entries.delete(eldestKey);
    }
  }

  delete(cacheKey: string): void {
    this.entries.delete(cacheKey);
  }

  clear(): void {
    this.entries.clear();
  }
}

export const SqlitePlaybackSourceMatchCacheStore: PlaybackSourceMatchCacheStore = {
  get(cacheKey, nowMillis) {
    return getAppDatabase().playbackTraces.getMatchCache(cacheKey, nowMillis);
  },
  findPositiveByOrigin(originKey, nowMillis) {
    return getAppDatabase().playbackTraces.findPositiveMatchCacheByOrigin(originKey, nowMillis);
  },
  put(entry, maxEntries) {
    getAppDatabase().playbackTraces.putMatchCache(entry, maxEntries);
  },
  delete(cacheKey) {
    getAppDatabase().playbackTraces.deleteMatchCache(cacheKey);
  },
  clear() {
    getAppDatabase().playbackTraces.clearMatchCache();
  },
};

export function entryToMatchCandidate(entry: PlaybackSourceMatchCacheEntry): PlaybackMatchCandidate | null {
  if (entry.isNegative) return null;
  const playRef = entry.candidatePlayRef?.trim();
  if (!playRef) return null;
  const targetSource = entry.targetSource as FallbackCandidateSource;
  return {
    stableId: `${targetSource}_${playRef}`,
    source: targetSource,
    playRef,
    title: entry.candidateTitle ?? "",
    artist: entry.candidateArtist ?? "",
    durationSec: entry.candidateDurationSec ?? null,
    musicServiceExtra: entry.candidateExtra ?? undefined,
    routeIdentity: entry.actualRouteIdentity ?? "",
    searchIndex: 0,
  };
}

export class PlaybackSourceMatchCache {
  static readonly MAX_ENTRIES = 2000;
  private readonly store: PlaybackSourceMatchCacheStore;
  private readonly nowMillis: () => number;
  private readonly normalizer: PlaybackSourceNormalizer;

  constructor(
    store: PlaybackSourceMatchCacheStore = SqlitePlaybackSourceMatchCacheStore,
    nowMillis: () => number = () => Date.now(),
    normalizer: PlaybackSourceNormalizer = new PlaybackSourceNormalizer(),
  ) {
    this.store = store;
    this.nowMillis = nowMillis;
    this.normalizer = normalizer;
  }

  originKey(originSong: PlaybackSourceSong): string {
    return `${originSong.source.toLowerCase()}_${originSong.id}`;
  }

  originMetadataFingerprint(originSong: PlaybackSourceSong): string {
    const title = this.normalizer.normalizeTitle(originSong.name).baseTitle;
    const artists = [...this.normalizer.normalizeArtists(originSong.artist)].sort().join(",");
    const duration =
      typeof originSong.durationSec === "number" && originSong.durationSec > 0
        ? String(Math.round(originSong.durationSec))
        : "";
    return sha256Hex(`${title}|${artists}|${duration}`);
  }

  buildKey(
    originSong: PlaybackSourceSong,
    targetSource: FallbackCandidateSource,
    routeFingerprint: string,
    paramsFingerprint: string,
  ): string {
    const raw = [
      this.originKey(originSong),
      this.originMetadataFingerprint(originSong),
      targetSource,
      routeFingerprint,
      String(PlaybackSourceMatcher.MATCHER_VERSION),
      paramsFingerprint,
    ].join("|");
    return sha256Hex(raw);
  }

  read(
    originSong: PlaybackSourceSong,
    targetSource: FallbackCandidateSource,
    routeFingerprint: string,
    paramsFingerprint: string,
  ): PlaybackSourceMatchCacheEntry | null {
    const key = this.buildKey(originSong, targetSource, routeFingerprint, paramsFingerprint);
    return this.store.get(key, this.nowMillis());
  }

  findValidPositiveMappings(
    originSong: PlaybackSourceSong,
    paramsFingerprint: string,
    routeFingerprintOf: (source: FallbackCandidateSource) => string,
  ): PlaybackSourceMatchCacheEntry[] {
    const originMetaFp = this.originMetadataFingerprint(originSong);
    return this.store
      .findPositiveByOrigin(this.originKey(originSong), this.nowMillis())
      .filter((entry) => {
        const target = entry.targetSource as FallbackCandidateSource;
        return (
          entry.originMetaFingerprint === originMetaFp &&
          entry.matcherVersion === PlaybackSourceMatcher.MATCHER_VERSION &&
          entry.paramsFingerprint === paramsFingerprint &&
          entry.routeFingerprint === routeFingerprintOf(target)
        );
      });
  }

  writePositive(
    originSong: PlaybackSourceSong,
    scored: ScoredMatchCandidate,
    routeFingerprint: string,
    paramsFingerprint: string,
    ttlSec: number,
    actualQualityKey?: string | null,
    actualRouteIdentity?: string | null,
  ): void {
    if (ttlSec <= 0) return;
    const now = this.nowMillis();
    const candidate = scored.candidate;
    const key = this.buildKey(originSong, candidate.source, routeFingerprint, paramsFingerprint);
    this.store.put(
      {
        cacheKey: key,
        originKey: this.originKey(originSong),
        originMetaFingerprint: this.originMetadataFingerprint(originSong),
        targetSource: candidate.source,
        routeFingerprint,
        matcherVersion: PlaybackSourceMatcher.MATCHER_VERSION,
        paramsFingerprint,
        isNegative: false,
        candidatePlayRef: candidate.playRef,
        candidateExtra: candidate.musicServiceExtra ?? null,
        candidateTitle: candidate.title,
        candidateArtist: candidate.artist,
        candidateDurationSec: candidate.durationSec ?? null,
        matchScore: scored.score,
        actualQualityKey: actualQualityKey ?? null,
        actualRouteIdentity: actualRouteIdentity ?? null,
        expiresAt: now + ttlSec * 1000,
        lastAccessedAt: now,
        updatedAt: now,
      },
      PlaybackSourceMatchCache.MAX_ENTRIES,
    );
  }

  writeNegative(
    originSong: PlaybackSourceSong,
    targetSource: FallbackCandidateSource,
    routeFingerprint: string,
    paramsFingerprint: string,
    ttlSec: number,
  ): void {
    if (ttlSec <= 0) return;
    const now = this.nowMillis();
    const key = this.buildKey(originSong, targetSource, routeFingerprint, paramsFingerprint);
    this.store.put(
      {
        cacheKey: key,
        originKey: this.originKey(originSong),
        originMetaFingerprint: this.originMetadataFingerprint(originSong),
        targetSource,
        routeFingerprint,
        matcherVersion: PlaybackSourceMatcher.MATCHER_VERSION,
        paramsFingerprint,
        isNegative: true,
        expiresAt: now + ttlSec * 1000,
        lastAccessedAt: now,
        updatedAt: now,
      },
      PlaybackSourceMatchCache.MAX_ENTRIES,
    );
  }

  invalidate(
    originSong: PlaybackSourceSong,
    targetSource: FallbackCandidateSource,
    routeFingerprint: string,
    paramsFingerprint: string,
  ): void {
    const key = this.buildKey(originSong, targetSource, routeFingerprint, paramsFingerprint);
    this.store.delete(key);
  }
}
