import { randomUUID } from "node:crypto";
import { currentDiagnosticTraceId } from "../../clientLogs/capture";
import type { PlaybackSourceTraceRecord } from "../../database/playbackSourceTraceRepository";
import {
  buildRuleOrder,
  type PlaybackSourceFallbackRuleSnapshot,
  type PlaybackSourcePolicySnapshot,
} from "./policy";
import type {
  ArtistMatchPair,
  MetadataResolveOutcome,
  SearchAttemptTraceRecord,
  TrackMatchMetadata,
} from "./metadataTypes";
import {
  PlaybackSourceTraceSanitizer,
  type FallbackSource,
  type PhysicalCacheHit,
  type PlaybackSourceAttempt,
  type PlaybackSourceSong,
  type RejectedMatchCandidate,
  type ScoredMatchCandidate,
} from "./types";

const MAX_REJECTED_SAMPLE = 3;
const MAX_CANDIDATES_PER_SOURCE = 2;
const KNOWN_SOURCE_COLUMNS = new Set(["kw", "wy", "qq", "kg"]);

type SelectedCandidateTrace = {
  playRef: string;
  title: string;
  artist: string;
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

type RejectedCandidateTrace = {
  playRef: string;
  title: string;
  artist: string;
  titleSim?: number | null;
  artistSim?: number | null;
  durationDiffSec: number | null;
  durationDiffMs?: number | null;
  score: number | null;
  reason: string;
  matchedTitleVariant?: string | null;
  artistPairs?: ArtistMatchPair[];
  aliasEvidence?: string[];
  versionConflict?: string | null;
};

type UrlAttemptTrace = {
  candidateId: string | null;
  requestedQualityKey: string | null;
  effectiveQualityKey: string | null;
  fromMatchCache: boolean;
  outcome: string;
  durationMs: number;
  urlHost: string | null;
  error: string | null;
};

type SourceTraceBuilder = {
  source: string;
  orderIndex: number;
  status: string;
  totalDurationMs: number;
  summary: string | null;
  capability: { allowed: boolean; reason: string | null };
  matchCache: { checked: boolean; result: string | null };
  search: {
    query: string;
    route: string | null;
    durationMs: number | null;
    rawCount: number | null;
    error: string | null;
  } | null;
  searchAttempts?: SearchAttemptTraceRecord[];
  match: {
    qualifiedCount: number | null;
    selected: SelectedCandidateTrace[];
    rejectedSample: RejectedCandidateTrace[];
  } | null;
  urlAttempts: UrlAttemptTrace[];
};

function round4(value: number): number {
  return Math.round(value * 10000) / 10000;
}

export class PlaybackSourceTraceCollector {
  private readonly traceId = currentDiagnosticTraceId() ?? randomUUID();
  private readonly plannedOrder: FallbackSource[];
  private enteredFallback = false;
  private skipReason: string | null = null;
  private physicalCacheChecked = false;
  private physicalCacheHit = false;
  private physicalCacheKey: string | null = null;
  private physicalCacheTargetSource: string | null = null;
  private metadataOutcome: MetadataResolveOutcome | null = null;
  private readonly timeline: PlaybackSourceAttempt[] = [];
  private readonly sourceRecords = new Map<string, SourceTraceBuilder>();
  private readonly originSong: PlaybackSourceSong;
  private readonly originalQualityKey: string | null;
  private readonly triggerReason: string;
  private readonly policy: PlaybackSourcePolicySnapshot;
  private readonly rule: PlaybackSourceFallbackRuleSnapshot;
  private readonly accessLevel: string;
  private readonly listenTogetherActive: boolean;
  private readonly allowNetwork: boolean;
  private readonly excludedCandidates: Set<string>;
  private readonly startedAtMs: number;

  constructor(
    originSong: PlaybackSourceSong,
    originalQualityKey: string | null,
    triggerReason: string,
    policy: PlaybackSourcePolicySnapshot,
    rule: PlaybackSourceFallbackRuleSnapshot,
    accessLevel: string,
    listenTogetherActive: boolean,
    allowNetwork: boolean,
    excludedCandidates: Set<string>,
    startedAtMs: number,
  ) {
    this.originSong = originSong;
    this.originalQualityKey = originalQualityKey;
    this.triggerReason = triggerReason;
    this.policy = policy;
    this.rule = rule;
    this.accessLevel = accessLevel;
    this.listenTogetherActive = listenTogetherActive;
    this.allowNetwork = allowNetwork;
    this.excludedCandidates = excludedCandidates;
    this.startedAtMs = startedAtMs;
    this.plannedOrder = listenTogetherActive ? [rule.origin] : buildRuleOrder(rule);
  }

  private builderFor(source: string): SourceTraceBuilder {
    const canonical = source.toLowerCase();
    let builder = this.sourceRecords.get(canonical);
    if (!builder) {
      const idx = this.plannedOrder.indexOf(canonical as FallbackSource);
      builder = {
        source: canonical,
        orderIndex: idx >= 0 ? idx + 1 : this.sourceRecords.size + 1,
        status: "attempted",
        totalDurationMs: 0,
        summary: null,
        capability: { allowed: true, reason: null },
        matchCache: { checked: false, result: null },
        search: null,
        match: null,
        urlAttempts: [],
      };
      this.sourceRecords.set(canonical, builder);
    }
    return builder;
  }

  markEnteredFallback(): void {
    this.enteredFallback = true;
  }

  markSkipReason(reason: string): void {
    this.skipReason = reason;
  }

  recordMatchingMetadata(outcome: MetadataResolveOutcome): void {
    this.metadataOutcome = outcome;
  }

  updateMatchingMetadata(metadata: TrackMatchMetadata): void {
    this.metadataOutcome = this.metadataOutcome
      ? { ...this.metadataOutcome, metadata }
      : { metadata, cacheStatus: "NOT_NEEDED", elapsedMs: 0 };
  }

  recordSearchAttempt(source: string, attempt: SearchAttemptTraceRecord): void {
    const b = this.builderFor(source);
    if (!b.searchAttempts) b.searchAttempts = [];
    b.searchAttempts.push({
      ...attempt,
      error: PlaybackSourceTraceSanitizer.sanitizeErrorText(attempt.error),
    });
  }

  recordPhysicalCacheCheck(hit: PhysicalCacheHit | null): void {
    this.physicalCacheChecked = true;
    if (hit) {
      this.physicalCacheHit = true;
      this.physicalCacheKey = hit.cacheKey;
      this.physicalCacheTargetSource = hit.actualSong.source.toLowerCase();
    }
  }

  recordCapability(source: string, allowed: boolean, reason: string | null): void {
    const b = this.builderFor(source);
    b.capability = { allowed, reason };
    if (!allowed) {
      b.status = reason ?? "skipped_unavailable";
      b.summary = reason === "skipped_disabled" ? "音源已禁用" : "音源搜索或播放未启用";
    }
  }

  recordMatchCache(source: string, result: string): void {
    const b = this.builderFor(source);
    b.matchCache = { checked: true, result };
    if (result === "negative_hit") {
      b.status = "negative_cache";
      b.summary = "命中未匹配负缓存";
    }
  }

  recordSearch(
    source: string,
    query: string,
    route: string | null,
    durationMs: number,
    rawCount: number | null,
    error: string | null,
  ): void {
    const b = this.builderFor(source);
    const sanitizedError = PlaybackSourceTraceSanitizer.sanitizeErrorText(error);
    b.search = {
      query,
      route,
      durationMs,
      rawCount,
      error: sanitizedError,
    };
    b.totalDurationMs += Math.max(0, Math.trunc(durationMs));
    if (error !== null) {
      b.status = /timeout|超时/i.test(error) ? "timeout" : "failed";
      b.summary = `搜索异常：${sanitizedError}`;
    }
  }

  recordMatch(
    source: string,
    qualified: ScoredMatchCandidate[],
    rejected: RejectedMatchCandidate[],
  ): void {
    const b = this.builderFor(source);
    b.match = {
      qualifiedCount: qualified.length,
      selected: qualified.slice(0, MAX_CANDIDATES_PER_SOURCE).map((item) => ({
        playRef: item.candidate.playRef,
        title: item.candidate.title,
        artist: item.candidate.artist,
        score: round4(item.score),
        titleSim: round4(item.titleSim),
        artistSim: round4(item.artistSim),
        durationDiffSec: item.durationDiffSec,
        durationDiffMs: item.durationDiffMs ?? null,
        sameVersionClass: item.sameVersionClass,
        matchedTitleVariant: item.matchedTitleVariant ?? null,
        aliasEvidence: item.aliasEvidence ?? [],
        artistPairs: (item.artistPairs ?? []).map((p) => ({ ...p, score: round4(p.score) })),
      })),
      rejectedSample: rejected.slice(0, MAX_REJECTED_SAMPLE).map((rej) => ({
        playRef: rej.candidate.playRef,
        title: rej.candidate.title,
        artist: rej.candidate.artist,
        titleSim: typeof rej.titleSim === "number" ? round4(rej.titleSim) : null,
        artistSim: typeof rej.artistSim === "number" ? round4(rej.artistSim) : null,
        durationDiffSec: rej.durationDiffSec ?? null,
        durationDiffMs: rej.durationDiffMs ?? null,
        score: typeof rej.score === "number" ? round4(rej.score) : null,
        reason: rej.reason,
        matchedTitleVariant: rej.matchedTitleVariant ?? null,
        versionConflict: rej.versionConflict ?? null,
        aliasEvidence: rej.aliasEvidence ?? [],
        artistPairs: (rej.artistPairs ?? []).map((p) => ({ ...p, score: round4(p.score) })),
      })),
    };
    if (qualified.length === 0) {
      b.status = "no_match";
      const topReason = rejected[0]?.reason;
      b.summary = topReason ? `无合格候选（首条原因：${topReason}）` : "无合格候选";
    }
  }

  recordUrlAttempt(
    source: string,
    candidateId: string | null,
    requestedQualityKey: string | null,
    effectiveQualityKey: string | null,
    fromMatchCache: boolean,
    outcome: string,
    durationMs: number,
    rawUrl: string | null,
    error: string | null,
  ): void {
    const b = this.builderFor(source);
    const sanitizedUrl = PlaybackSourceTraceSanitizer.stripUrlQuery(rawUrl);
    const sanitizedErr = PlaybackSourceTraceSanitizer.sanitizeErrorText(error);
    b.urlAttempts.push({
      candidateId,
      requestedQualityKey,
      effectiveQualityKey,
      fromMatchCache,
      outcome,
      durationMs: Math.max(0, Math.trunc(durationMs)),
      urlHost: sanitizedUrl,
      error: sanitizedErr,
    });
    b.totalDurationMs += Math.max(0, Math.trunc(durationMs));
    switch (outcome) {
      case "success":
      case "cache_hit_success":
      case "quality_downgraded_accepted":
        b.status = outcome;
        b.summary =
          outcome === "cache_hit_success"
            ? "命中映射缓存并取链成功"
            : outcome === "quality_downgraded_accepted"
              ? `降档取链成功（${effectiveQualityKey ?? ""}）`
              : `取链成功（${effectiveQualityKey ?? requestedQualityKey ?? ""}）`;
        break;
      case "no_allowed_quality":
        b.status = "no_allowed_quality";
        b.summary = "当前账号无可用播放音质";
        break;
      case "timeout":
        b.status = "timeout";
        b.summary = `取链超时${sanitizedErr ? `：${sanitizedErr}` : ""}`;
        break;
      default:
        b.status = "failed";
        b.summary = sanitizedErr ?? `取链失败（${outcome}）`;
        break;
    }
  }

  setTimeline(attempts: PlaybackSourceAttempt[]): void {
    this.timeline.length = 0;
    this.timeline.push(...attempts);
  }

  buildRecord(params: {
    endedAtMs: number;
    finalOutcome: string;
    actualSong?: PlaybackSourceSong | null;
    actualQualityKey?: string | null;
    isSwitched?: boolean;
    fromMatchCache?: boolean;
    fromPhysicalCache?: boolean;
    failedStage?: string | null;
    errorSummary?: string | null;
  }): PlaybackSourceTraceRecord {
    const durationSec =
      typeof this.originSong.durationSec === "number" && this.originSong.durationSec > 0
        ? Math.round(this.originSong.durationSec)
        : null;

    const extraMap: Record<string, SourceTraceBuilder> = {};
    for (const [src, builder] of this.sourceRecords.entries()) {
      if (!KNOWN_SOURCE_COLUMNS.has(src)) {
        extraMap[src] = builder;
      }
    }

    const serializeSource = (src: string) => {
      const builder = this.sourceRecords.get(src);
      return builder ? JSON.stringify(builder) : null;
    };

    const originInfo = {
      source: this.originSong.source.toLowerCase(),
      songId: this.originSong.id,
      title: this.originSong.name,
      artist: this.originSong.artist,
      album: this.originSong.album ?? null,
      durationSec,
      originalQualityKey: this.originalQualityKey ?? "auto",
      triggerReason: this.triggerReason,
      listenTogetherActive: this.listenTogetherActive,
      allowNetwork: this.allowNetwork,
      accessLevel: this.accessLevel,
      physicalCacheChecked: this.physicalCacheChecked,
      physicalCacheHit: this.physicalCacheHit,
      physicalCacheKey: this.physicalCacheKey,
      physicalCacheTargetSource: this.physicalCacheTargetSource,
      excludedCandidates: [...this.excludedCandidates],
      policy: {
        schemaVersion: this.policy.schemaVersion,
        revision: this.policy.revision,
        enabled: this.rule.enabled,
        mode: this.rule.mode,
        sources: [...this.rule.sources],
        minMatchScore: this.rule.minMatchScore,
        maxDurationDiffSec: this.rule.maxDurationDiffSec,
        searchLimit: this.rule.searchLimit,
        matchCacheTtlSec: this.rule.matchCacheTtlSec,
        negativeCacheTtlSec: this.rule.negativeCacheTtlSec,
      },
      ...(this.metadataOutcome
        ? {
            matchingMetadata: {
              source: this.metadataOutcome.metadata?.provenance ?? null,
              identityVerified: Boolean(this.metadataOutcome.metadata?.identityVerified),
              cacheStatus: this.metadataOutcome.cacheStatus,
              elapsedMs: this.metadataOutcome.elapsedMs,
              primaryTitle: this.metadataOutcome.metadata?.primaryTitle ?? null,
              titleAliases: this.metadataOutcome.metadata?.titleAliases ?? [],
              featuredArtists: this.metadataOutcome.metadata?.featuredArtists ?? [],
              artists: (this.metadataOutcome.metadata?.artists ?? []).map((a) => ({
                name: a.name,
                sourceArtistId: a.sourceArtistId ?? null,
                aliases: a.aliases,
                aliasEvidence: Object.values(a.aliasEvidence),
              })),
              durationMs: this.metadataOutcome.metadata?.durationMs ?? null,
              versionTokens: this.metadataOutcome.metadata?.versionTokens ?? [],
              failureReason: PlaybackSourceTraceSanitizer.sanitizeErrorText(
                this.metadataOutcome.failureReason,
              ),
            },
          }
        : {}),
    };

    return {
      traceId: this.traceId,
      occurredAt: this.startedAtMs,
      triggerReason: this.triggerReason || "initial",
      policyRevision: this.policy.revision,
      policyMode: this.rule.mode,
      enteredFallback: this.enteredFallback,
      skipReason: this.skipReason,
      tryOrder: this.plannedOrder.join(","),
      originSource: this.originSong.source.toLowerCase(),
      originSongId: this.originSong.id,
      originTitle: this.originSong.name,
      originArtist: this.originSong.artist,
      originDurationSec: durationSec,
      originInfoJson: JSON.stringify(originInfo),
      kwInfoJson: serializeSource("kw"),
      wyInfoJson: serializeSource("wy"),
      qqInfoJson: serializeSource("qq"),
      kgInfoJson: serializeSource("kg"),
      extraSourcesJson: Object.keys(extraMap).length > 0 ? JSON.stringify(extraMap) : null,
      finalOutcome: params.finalOutcome,
      actualSource: params.actualSong?.source.toLowerCase() ?? null,
      actualSongId: params.actualSong?.id ?? null,
      actualQualityKey: params.actualQualityKey ?? null,
      isSwitched: Boolean(params.isSwitched),
      fromMatchCache: Boolean(params.fromMatchCache),
      fromPhysicalCache: Boolean(params.fromPhysicalCache),
      failedStage: params.failedStage ?? null,
      errorSummary: PlaybackSourceTraceSanitizer.sanitizeErrorText(params.errorSummary, 500),
      totalDurationMs: Math.max(0, Math.trunc(params.endedAtMs - this.startedAtMs)),
      timelineJson: JSON.stringify(
        this.timeline.map((item) => ({
          source: item.source.toLowerCase(),
          candidateId: item.candidateId ?? null,
          qualityKey: item.qualityKey ?? null,
          stage: item.stage,
          outcome: item.outcome,
          durationMs: item.durationMs,
          detail: PlaybackSourceTraceSanitizer.sanitizeErrorText(item.detail),
        })),
      ),
      isUploaded: false,
      uploadedAt: null,
    };
  }
}
