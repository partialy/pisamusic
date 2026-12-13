import { candidateBudget } from "./budget";
import type { QualityAccessLevel } from "../../../src/musicQuality/musicQualityPolicy";
import { entryToMatchCandidate, PlaybackSourceMatchCache } from "./matchCache";
import { PlaybackSourceMatcher, type RankedMatchDiagnostics } from "./matcher";
import type { PlaybackSourceMetadataResolver } from "./metadataResolver";
import type { TrackMatchMetadata } from "./metadataTypes";
import { PlaybackSourceNormalizer } from "./normalizer";
import { PlaybackSourceQueryPlanner } from "./queryPlanner";
import {
  buildRuleOrder,
  matchParamsFingerprint,
  type PlaybackSourceFallbackRuleSnapshot,
  type PlaybackSourcePolicySnapshot,
} from "./policy";
import { PlaybackSourceTraceCollector } from "./traceCollector";
import {
  candidateToSong,
  isTerminalNonSourceError,
  NoAvailableSourceError,
  NoOpPlaybackSourceTraceSink,
  type FallbackCandidateSource,
  type PhysicalCacheHit,
  type PlaybackMatchCandidate,
  type PlaybackSourceAttempt,
  type PlaybackSourceSong,
  type PlaybackSourceTraceSink,
  type RejectedMatchCandidate,
  type ResolvedPlaybackSource,
  type ScoredMatchCandidate,
} from "./types";

export const SEARCH_TIMEOUT_MS = 2_500;
export const URL_TIMEOUT_MS = 3_500;
export const PER_SOURCE_TIMEOUT_MS = 6_000;
export const TOTAL_TIMEOUT_MS = 15_000;
export const MAX_CANDIDATES_PER_SOURCE = 2;

export type PlaybackSourceResolveRequest = {
  song: PlaybackSourceSong;
  originalQualityKey?: string | null;
  identityRevision?: number;
  listenTogetherActive?: boolean;
  excludedCandidates?: Set<string>;
  allowNetwork?: boolean;
  triggerReason?: string;
};

export interface PlaybackSourceSearchGateway {
  canSearchAndPlay(source: FallbackCandidateSource): boolean;
  routeFingerprint(source: FallbackCandidateSource): string;
  search(
    source: FallbackCandidateSource,
    keyword: string,
    limit: number,
  ): Promise<PlaybackMatchCandidate[]>;
}

export type SingleSourceUrlResult = {
  url: string;
  effectiveQualityKey?: string | null;
  routeIdentity?: string;
};

export type PlaybackSourceResolverDeps = {
  policyProvider: () => PlaybackSourcePolicySnapshot;
  accessLevelProvider: () => QualityAccessLevel;
  isOriginalSourceEnabled: (source: string) => boolean;
  searchGateway: PlaybackSourceSearchGateway;
  singleUrlResolver: (
    song: PlaybackSourceSong,
    requestedQualityKey: string | null | undefined,
    allowSameSourceFallback: boolean,
  ) => Promise<SingleSourceUrlResult>;
  lowestQualityKeySelector: (
    source: FallbackCandidateSource,
    accessLevel: QualityAccessLevel,
  ) => string | null;
  isQualityKeyAllowedForSource: (
    source: FallbackCandidateSource,
    qualityKey: string,
    accessLevel: QualityAccessLevel,
  ) => boolean;
  physicalCacheLookup?: ((song: PlaybackSourceSong, qualityKey: string) => Promise<PhysicalCacheHit | null>) | null;
  matchCache?: PlaybackSourceMatchCache;
  matcher?: PlaybackSourceMatcher;
  normalizer?: PlaybackSourceNormalizer;
  metadataResolver?: PlaybackSourceMetadataResolver | null;
  queryPlanner?: PlaybackSourceQueryPlanner;
  clockMillis?: () => number;
  traceSink?: PlaybackSourceTraceSink;
};

class TimeoutBudgetError extends Error {
  constructor(message = "操作超时") {
    super(message);
    this.name = "TimeoutBudgetError";
  }
}

async function withTimeoutBudget<T>(promise: Promise<T>, timeoutMs: number, label: string): Promise<T> {
  if (timeoutMs <= 0) {
    throw new TimeoutBudgetError(`${label}超时`);
  }
  let timer: ReturnType<typeof setTimeout> | undefined;
  try {
    return await Promise.race([
      promise,
      new Promise<T>((_resolve, reject) => {
        timer = setTimeout(() => reject(new TimeoutBudgetError(`${label}超时`)), timeoutMs);
      }),
    ]);
  } finally {
    if (timer) clearTimeout(timer);
  }
}

function isValidHttpUrl(value: string | null | undefined): boolean {
  if (!value || typeof value !== "string") return false;
  try {
    const parsed = new URL(value.trim());
    return parsed.protocol === "http:" || parsed.protocol === "https:";
  } catch {
    return false;
  }
}

export class PlaybackSourceResolver {
  private readonly policyProvider: PlaybackSourceResolverDeps["policyProvider"];
  private readonly accessLevelProvider: PlaybackSourceResolverDeps["accessLevelProvider"];
  private readonly isOriginalSourceEnabled: PlaybackSourceResolverDeps["isOriginalSourceEnabled"];
  private readonly searchGateway: PlaybackSourceSearchGateway;
  private readonly singleUrlResolver: PlaybackSourceResolverDeps["singleUrlResolver"];
  private readonly lowestQualityKeySelector: PlaybackSourceResolverDeps["lowestQualityKeySelector"];
  private readonly isQualityKeyAllowedForSource: PlaybackSourceResolverDeps["isQualityKeyAllowedForSource"];
  private readonly physicalCacheLookup: PlaybackSourceResolverDeps["physicalCacheLookup"];
  private readonly matchCache: PlaybackSourceMatchCache;
  private readonly matcher: PlaybackSourceMatcher;
  private readonly normalizer: PlaybackSourceNormalizer;
  private readonly metadataResolver: PlaybackSourceMetadataResolver | null;
  private readonly queryPlanner: PlaybackSourceQueryPlanner;
  private readonly clockMillis: () => number;
  private readonly traceSink: PlaybackSourceTraceSink;

  private readonly inFlight = new Map<string, Promise<ResolvedPlaybackSource>>();

  constructor(deps: PlaybackSourceResolverDeps) {
    this.policyProvider = deps.policyProvider;
    this.accessLevelProvider = deps.accessLevelProvider;
    this.isOriginalSourceEnabled = deps.isOriginalSourceEnabled;
    this.searchGateway = deps.searchGateway;
    this.singleUrlResolver = deps.singleUrlResolver;
    this.lowestQualityKeySelector = deps.lowestQualityKeySelector;
    this.isQualityKeyAllowedForSource = deps.isQualityKeyAllowedForSource;
    this.physicalCacheLookup = deps.physicalCacheLookup ?? null;
    this.matchCache = deps.matchCache ?? new PlaybackSourceMatchCache();
    this.matcher = deps.matcher ?? new PlaybackSourceMatcher();
    this.normalizer = deps.normalizer ?? new PlaybackSourceNormalizer();
    this.metadataResolver = deps.metadataResolver ?? null;
    this.queryPlanner = deps.queryPlanner ?? new PlaybackSourceQueryPlanner(this.normalizer);
    this.clockMillis = deps.clockMillis ?? (() => Date.now());
    this.traceSink = deps.traceSink ?? NoOpPlaybackSourceTraceSink;
  }

  isCachedFallbackTargetAllowed(origin:string,target:string):boolean {
    const rule=origin.toLowerCase()==="kg"?this.policyProvider().rules.kg:null;
    return !!rule?.enabled && rule.sources.some(source=>source===target) && this.isOriginalSourceEnabled(target);
  }

  isFallbackEnabledFor(source: string): boolean {
    const key = source.trim().toLowerCase();
    if (key !== "kg") return false;
    return this.policyProvider().rules.kg?.enabled === true;
  }

  async resolve(request: PlaybackSourceResolveRequest): Promise<ResolvedPlaybackSource> {
    const song = request.song;
    if (song.availableForPlayback === false) {
      throw new Error("song is disabled");
    }

    const excludedList = [...(request.excludedCandidates ?? [])].sort();
    const key = JSON.stringify({
      origin: `${song.source.toLowerCase()}_${song.id}`,
      rev: request.identityRevision ?? 0,
      lt: Boolean(request.listenTogetherActive),
      ex: excludedList,
      q: request.originalQualityKey ?? "",
      net: request.allowNetwork !== false,
    });

    const existing = this.inFlight.get(key);
    if (existing) {
      return existing;
    }

    const task = this.resolveInternal(request).finally(() => {
      if (this.inFlight.get(key) === task) {
        this.inFlight.delete(key);
      }
    });
    this.inFlight.set(key, task);
    return task;
  }

  private async resolveInternal(request: PlaybackSourceResolveRequest): Promise<ResolvedPlaybackSource> {
    const startedAtMs = this.clockMillis();
    const song = request.song;
    const originKey = song.source.trim().toLowerCase();
    const policy = this.policyProvider();
    const rule = originKey === "kg" ? policy.rules.kg ?? null : null;
    const accessLevel = this.accessLevelProvider();
    const listenTogetherActive = Boolean(request.listenTogetherActive);
    const allowNetwork = request.allowNetwork !== false;
    const excludedCandidates = request.excludedCandidates ?? new Set<string>();
    const triggerReason = request.triggerReason ?? "initial";
    const attempts: PlaybackSourceAttempt[] = [];

    const collector =
      rule && rule.enabled
        ? new PlaybackSourceTraceCollector(
            song,
            request.originalQualityKey ?? null,
            triggerReason,
            policy,
            rule,
            accessLevel,
            listenTogetherActive,
            allowNetwork,
            excludedCandidates,
            startedAtMs,
          )
        : null;

    // 一起听房间活跃态或未启用自动换源：固定仅走原源
    if (listenTogetherActive || !rule || !rule.enabled) {
      if (listenTogetherActive) {
        collector?.markSkipReason("listen_together_active");
      }
      if (!this.isOriginalSourceEnabled(song.source)) {
        collector?.recordCapability(song.source, false, "skipped_disabled");
        collector?.setTimeline(attempts);
        if (collector) {
          this.persistTraceSafely(
            collector.buildRecord({
              endedAtMs: this.clockMillis(),
              finalOutcome: listenTogetherActive ? "skipped_listen_together" : "no_available_source",
              failedStage: "capability",
              errorSummary: "原音源已禁用",
            }),
          );
        }
        throw new NoAvailableSourceError("原音源已禁用", attempts);
      }
      if (!allowNetwork) {
        collector?.markSkipReason(listenTogetherActive ? "listen_together_active" : "network_disallowed");
        collector?.setTimeline(attempts);
        if (collector) {
          this.persistTraceSafely(
            collector.buildRecord({
              endedAtMs: this.clockMillis(),
              finalOutcome: listenTogetherActive ? "skipped_listen_together" : "no_available_source",
              failedStage: "capability",
              errorSummary: "离线恢复未命中缓存",
            }),
          );
        }
        throw new NoAvailableSourceError("离线恢复未命中缓存", attempts);
      }
      let resolved: ResolvedPlaybackSource | null = null;
      try {
        resolved = await this.resolveOriginalSingleSource(
          song,
          request.originalQualityKey,
          attempts,
          policy.revision,
          collector,
        );
      } catch (error) {
        collector?.setTimeline(attempts);
        if (collector) {
          this.persistTraceSafely(
            collector.buildRecord({
              endedAtMs: this.clockMillis(),
              finalOutcome:
                error instanceof Error && error.name === "AbortError" ? "cancelled" : "terminal_error",
              failedStage: "resolve_url",
              errorSummary: error instanceof Error ? error.message : String(error),
            }),
          );
        }
        throw error;
      }
      if (!resolved) {
        collector?.setTimeline(attempts);
        if (collector) {
          this.persistTraceSafely(
            collector.buildRecord({
              endedAtMs: this.clockMillis(),
              finalOutcome: listenTogetherActive ? "skipped_listen_together" : "no_available_source",
              failedStage: "resolve_url",
              errorSummary: attempts[attempts.length - 1]?.detail ?? "该歌曲无可用源",
            }),
          );
        }
        throw new NoAvailableSourceError("该歌曲无可用源", attempts);
      }
      collector?.setTimeline(attempts);
      if (collector) {
        this.persistTraceSafely(
          collector.buildRecord({
            endedAtMs: this.clockMillis(),
            finalOutcome: listenTogetherActive ? "skipped_listen_together" : "origin_success",
            actualSong: resolved.actualSong,
            actualQualityKey: resolved.actualQualityKey,
            isSwitched: false,
          }),
        );
      }
      return resolved;
    }

    // 优先检查已验证映射对应的完整物理缓存（零网络复用，按规则顺序检查）
    const physicalHit = await this.findPhysicalCacheHit(song, rule, accessLevel,excludedCandidates);
    collector?.recordPhysicalCacheCheck(physicalHit);
    if (physicalHit) {
      collector?.markSkipReason("physical_cache_hit");
      collector?.setTimeline(attempts);
      if (collector) {
        this.persistTraceSafely(
          collector.buildRecord({
            endedAtMs: this.clockMillis(),
            finalOutcome: "physical_cache_hit",
            actualSong: physicalHit.actualSong,
            actualQualityKey: physicalHit.actualQualityKey,
            isSwitched: physicalHit.actualSong.source.toLowerCase() !== originKey,
            fromMatchCache: true,
            fromPhysicalCache: true,
          }),
        );
      }
      return {
        originalSong: song,
        actualSong: physicalHit.actualSong,
        actualQualityKey: physicalHit.actualQualityKey,
        url: "",
        isSwitched: physicalHit.actualSong.source.toLowerCase() !== originKey,
        fromPhysicalCache: true,
        fromMatchCache: true,
        policyRevision: policy.revision,
        attempts,
        routeIdentity: physicalHit.actualRouteIdentity,
      };
    }

    if (!allowNetwork) {
      collector?.markSkipReason("network_disallowed");
      collector?.setTimeline(attempts);
      if (collector) {
        this.persistTraceSafely(
          collector.buildRecord({
            endedAtMs: this.clockMillis(),
            finalOutcome: "no_available_source",
            failedStage: "capability",
            errorSummary: "离线恢复未命中缓存",
          }),
        );
      }
      throw new NoAvailableSourceError("离线恢复未命中缓存", attempts);
    }

    const deadlineMs = this.clockMillis() + TOTAL_TIMEOUT_MS;
    const order = buildRuleOrder(rule);
    let enteredFallback = false;

    try {
      for (const [orderIndex, targetSource] of order.entries()) {
        const remainingTotal = deadlineMs - this.clockMillis();
        if (remainingTotal <= 0) {
          throw new TimeoutBudgetError("换源总预算超时");
        }

        if (targetSource === originKey) {
          if (!this.isOriginalSourceEnabled(song.source)) {
            attempts.push({
              source: targetSource,
              stage: "capability",
              outcome: "skipped_disabled",
              durationMs: 0,
            });
            collector?.recordCapability(targetSource, false, "skipped_disabled");
            continue;
          }
          collector?.recordCapability(targetSource, true, null);
          const originalResolved = await this.runWithTerminalPropagate(() =>
            withTimeoutBudget(
              this.resolveOriginalSingleSource(
                song,
                request.originalQualityKey,
                attempts,
                policy.revision,
                collector,
              ),
              Math.min(remainingTotal, PER_SOURCE_TIMEOUT_MS),
              "原源取链",
            ),
          );
          if (originalResolved) {
            if (!enteredFallback) {
              collector?.markSkipReason("origin_success");
            }
            collector?.setTimeline(attempts);
            if (collector) {
              this.persistTraceSafely(
                collector.buildRecord({
                  endedAtMs: this.clockMillis(),
                  finalOutcome: "origin_success",
                  actualSong: originalResolved.actualSong,
                  actualQualityKey: originalResolved.actualQualityKey,
                  isSwitched: false,
                }),
              );
            }
            return originalResolved;
          }
          continue;
        }

        const candSource = targetSource as FallbackCandidateSource;
        enteredFallback = true;
        collector?.markEnteredFallback();

        if (!this.searchGateway.canSearchAndPlay(candSource)) {
          attempts.push({
            source: candSource,
            stage: "capability",
            outcome: "skipped_unavailable",
            durationMs: 0,
          });
          collector?.recordCapability(candSource, false, "skipped_unavailable");
          continue;
        }
        collector?.recordCapability(candSource, true, null);

        const metadataState: {
          resolvedOnce: boolean;
          metadata: TrackMatchMetadata | null;
          aliasEnrichedOnce: boolean;
        } = {
          resolvedOnce: false,
          metadata: null,
          aliasEnrichedOnce: false,
        };
        const sourceBudget = candidateBudget(remainingTotal, PER_SOURCE_TIMEOUT_MS, order.slice(orderIndex + 1).some(source => source === originKey) && this.isOriginalSourceEnabled(song.source), URL_TIMEOUT_MS);
        if (sourceBudget <= 0) {
          attempts.push({source:candSource,stage:"total_budget",outcome:"skipped_origin_reserve",durationMs:0});
          continue;
        }
        const sourceDeadline = Math.min(deadlineMs, this.clockMillis() + sourceBudget);
        const resolved = await this.runWithTerminalPropagate(() =>
          withTimeoutBudget(
            this.resolveTargetSource(
              song,
              candSource,
              rule,
              policy.revision,
              accessLevel,
              excludedCandidates,
              metadataState,
              sourceDeadline,
              attempts,
              collector,
            ),
            sourceBudget,
            `${candSource.toUpperCase()}换源`,
          ),
        );
        if (resolved) {
          collector?.setTimeline(attempts);
          if (collector) {
            this.persistTraceSafely(
              collector.buildRecord({
                endedAtMs: this.clockMillis(),
                finalOutcome: "switched_success",
                actualSong: resolved.actualSong,
                actualQualityKey: resolved.actualQualityKey,
                isSwitched: true,
                fromMatchCache: resolved.fromMatchCache,
                fromPhysicalCache: resolved.fromPhysicalCache,
              }),
            );
          }
          return resolved;
        }
      }

      const lastAttempt = attempts[attempts.length - 1];
      const detailAttempt = [...attempts].reverse().find((item) => Boolean(item.detail));
      collector?.setTimeline(attempts);
      if (collector) {
        this.persistTraceSafely(
          collector.buildRecord({
            endedAtMs: this.clockMillis(),
            finalOutcome: "no_available_source",
            failedStage: lastAttempt?.stage ?? null,
            errorSummary: detailAttempt?.detail ?? "该歌曲无可用源",
          }),
        );
      }
      throw new NoAvailableSourceError("该歌曲无可用源", attempts);
    } catch (error) {
      if (NoAvailableSourceError.isNoAvailableSourceError(error)) {
        throw error;
      }
      if (error instanceof TimeoutBudgetError) {
        attempts.push({
          source: originKey,
          stage: "total_budget",
          outcome: "timeout",
          durationMs: Math.max(0, this.clockMillis() - startedAtMs),
          detail: error.message,
        });
        collector?.setTimeline(attempts);
        if (collector) {
          this.persistTraceSafely(
            collector.buildRecord({
              endedAtMs: this.clockMillis(),
              finalOutcome: "timeout",
              failedStage: "total_budget",
              errorSummary: error.message,
            }),
          );
        }
        throw new NoAvailableSourceError("该歌曲无可用源", attempts);
      }
      const isAbort = error instanceof Error && error.name === "AbortError";
      collector?.setTimeline(attempts);
      if (collector) {
        this.persistTraceSafely(
          collector.buildRecord({
            endedAtMs: this.clockMillis(),
            finalOutcome: isAbort ? "cancelled" : "terminal_error",
            failedStage: attempts[attempts.length - 1]?.stage ?? null,
            errorSummary: error instanceof Error ? error.message : String(error),
          }),
        );
      }
      throw error;
    }
  }

  private persistTraceSafely(record: ReturnType<PlaybackSourceTraceCollector["buildRecord"]>): void {
    try {
      this.traceSink.insert(record);
    } catch {
      // 追踪落库绝不影响正常播放链路
    }
  }

  private async findPhysicalCacheHit(
    originSong: PlaybackSourceSong,
    rule: PlaybackSourceFallbackRuleSnapshot,
    accessLevel: QualityAccessLevel,
    excludedCandidates: Set<string>,
  ): Promise<PhysicalCacheHit | null> {
    if (!this.physicalCacheLookup) return null;
    const paramsFp = matchParamsFingerprint(rule);
    const mappings = this.matchCache.findValidPositiveMappings(
      originSong,
      paramsFp,
      (src) => this.searchGateway.routeFingerprint(src),
    );
    if (mappings.length === 0) return null;

    for (const target of rule.sources) {
      if (!this.searchGateway.canSearchAndPlay(target)) continue;
      const entry = mappings.find((item) => item.targetSource === target);
      if (!entry) continue;
      const candidate = entryToMatchCandidate(entry);
      if (!candidate) continue;
      if(excludedCandidates.has(candidate.source+"_"+candidate.playRef))continue;
      const candidateSong = candidateToSong(candidate);
      const savedKey = entry.actualQualityKey?.trim();
      const qualityKey =
        savedKey && this.isQualityKeyAllowedForSource(target, savedKey, accessLevel)
          ? savedKey
          : this.lowestQualityKeySelector(target, accessLevel);
      if (!qualityKey) continue;
      const hit = await this.physicalCacheLookup(candidateSong, qualityKey);
      if (hit) return hit;
    }
    return null;
  }

  private async resolveOriginalSingleSource(
    song: PlaybackSourceSong,
    originalQualityKey: string | null | undefined,
    attempts: PlaybackSourceAttempt[],
    revision: number,
    collector: PlaybackSourceTraceCollector | null,
  ): Promise<ResolvedPlaybackSource | null> {
    const startMs = this.clockMillis();
    const requestedKey = originalQualityKey?.trim() || null;
    let result: SingleSourceUrlResult;
    try {
      result = await withTimeoutBudget(
        this.singleUrlResolver(song, requestedKey, true),
        URL_TIMEOUT_MS,
        "原源取链",
      );
    } catch (error) {
      const elapsed = Math.max(0, this.clockMillis() - startMs);
      const outcome = error instanceof TimeoutBudgetError ? "timeout" : "error";
      const detail = error instanceof Error ? error.message : String(error);
      attempts.push({
        source: song.source.toLowerCase(),
        candidateId: song.id,
        qualityKey: requestedKey,
        stage: "resolve_url",
        outcome,
        durationMs: elapsed,
        detail,
      });
      collector?.recordUrlAttempt(
        song.source,
        song.id,
        requestedKey,
        null,
        false,
        outcome,
        elapsed,
        null,
        detail,
      );
      if (isTerminalNonSourceError(error)) {
        throw error;
      }
      return null;
    }

    const elapsed = Math.max(0, this.clockMillis() - startMs);
    if (!isValidHttpUrl(result.url)) {
      attempts.push({
        source: song.source.toLowerCase(),
        candidateId: song.id,
        qualityKey: requestedKey,
        stage: "resolve_url",
        outcome: "invalid_url",
        durationMs: elapsed,
      });
      collector?.recordUrlAttempt(
        song.source,
        song.id,
        requestedKey,
        null,
        false,
        "invalid_url",
        elapsed,
        result.url,
        "返回地址无效",
      );
      return null;
    }

    const resolvedQuality = result.effectiveQualityKey?.trim() || requestedKey || "auto";
    attempts.push({
      source: song.source.toLowerCase(),
      candidateId: song.id,
      qualityKey: resolvedQuality,
      stage: "resolve_url",
      outcome: "success",
      durationMs: elapsed,
    });
    collector?.recordUrlAttempt(
      song.source,
      song.id,
      requestedKey ?? "auto",
      resolvedQuality,
      false,
      "success",
      elapsed,
      result.url,
      null,
    );
    return {
      originalSong: song,
      actualSong: song,
      actualQualityKey: resolvedQuality,
      url: result.url,
      isSwitched: false,
      fromPhysicalCache: false,
      fromMatchCache: false,
      policyRevision: revision,
      attempts: [...attempts],
      routeIdentity: result.routeIdentity ?? "",
    };
  }

  private async resolveTargetSource(
    originSong: PlaybackSourceSong,
    targetSource: FallbackCandidateSource,
    rule: PlaybackSourceFallbackRuleSnapshot,
    revision: number,
    accessLevel: QualityAccessLevel,
    excludedCandidates: Set<string>,
    metadataState: {
      resolvedOnce: boolean;
      metadata: TrackMatchMetadata | null;
      aliasEnrichedOnce: boolean;
    },
    resolveDeadlineMs: number,
    attempts: PlaybackSourceAttempt[],
    collector: PlaybackSourceTraceCollector | null,
  ): Promise<ResolvedPlaybackSource | null> {
    const routeFp = this.searchGateway.routeFingerprint(targetSource);
    const paramsFp = matchParamsFingerprint(rule);

    const cached = this.matchCache.read(originSong, targetSource, routeFp, paramsFp);
    if (cached) {
      if (cached.isNegative) {
        attempts.push({
          source: targetSource,
          stage: "match_cache",
          outcome: "negative_hit",
          durationMs: 0,
        });
        collector?.recordMatchCache(targetSource, "negative_hit");
        return null;
      }

      const cachedCandidate = entryToMatchCandidate(cached);
      const excludedKey = cachedCandidate ? `${cachedCandidate.source}_${cachedCandidate.playRef}` : "";
      if (cachedCandidate && !excludedCandidates.has(excludedKey)) {
        collector?.recordMatchCache(targetSource, "hit");
        const cachedResolved = await this.tryCandidateUrl(
          originSong,
          cachedCandidate,
          cached.matchScore ?? null,
          true,
          revision,
          accessLevel,
          attempts,
          collector,
        );
        if (cachedResolved) {
          return cachedResolved;
        }
        this.matchCache.invalidate(originSong, targetSource, routeFp, paramsFp);
        collector?.recordMatchCache(targetSource, "stale_invalidated");
      } else if (cachedCandidate) {
        collector?.recordMatchCache(targetSource, "excluded_candidate");
      }
    } else {
      collector?.recordMatchCache(targetSource, "miss");
    }

    if (this.metadataResolver && !metadataState.resolvedOnce) {
      metadataState.resolvedOnce = true;
      const outcome = await this.metadataResolver.resolveOriginMetadata(originSong, resolveDeadlineMs);
      metadataState.metadata = outcome.metadata ?? null;
      collector?.recordMatchingMetadata(outcome);
    }

    const queries = this.queryPlanner.planQueries(originSong, metadataState.metadata);
    if (queries.length === 0) return null;

    const sourceSearchDeadline = this.clockMillis() + SEARCH_TIMEOUT_MS;
    const mergedByKey = new Map<string, PlaybackMatchCandidate>();
    let anySearchFailedOrTimedOut = false;
    let aliasLookupTransientFailure = false;
    let primarySearchRecorded = false;
    let latestDiagnostics: RankedMatchDiagnostics = { qualified: [], rejected: [] };
    let ranked: ScoredMatchCandidate[] = [];
    let excludedRejections: RejectedMatchCandidate[] = [];

    for (const query of queries) {
      const remainingSearch = Math.min(
        sourceSearchDeadline - this.clockMillis(),
        resolveDeadlineMs - this.clockMillis(),
      );
      if (remainingSearch <= 40) {
        anySearchFailedOrTimedOut = true;
        break;
      }

      const searchStartMs = this.clockMillis();
      let rawCandidates: PlaybackMatchCandidate[];
      try {
        rawCandidates = await withTimeoutBudget(
          this.searchGateway.search(targetSource, query, rule.searchLimit),
          remainingSearch,
          `${targetSource.toUpperCase()}搜索`,
        );
      } catch (error) {
        const searchElapsed = Math.max(0, this.clockMillis() - searchStartMs);
        const outcome = error instanceof TimeoutBudgetError ? "timeout" : "error";
        const detail = error instanceof Error ? error.message : String(error);
        anySearchFailedOrTimedOut = true;
        attempts.push({
          source: targetSource,
          stage: "search",
          outcome,
          durationMs: searchElapsed,
          detail,
        });
        if (!primarySearchRecorded) {
          primarySearchRecorded = true;
          collector?.recordSearch(
            targetSource,
            query,
            routeFp.slice(0, 16),
            searchElapsed,
            null,
            detail,
          );
        }
        collector?.recordSearchAttempt(targetSource, {
          query,
          route: routeFp.slice(0, 16),
          resultCount: null,
          elapsedMs: searchElapsed,
          outcome,
          error: detail,
        });
        if (isTerminalNonSourceError(error)) {
          throw error;
        }
        break;
      }

      const searchElapsed = Math.max(0, this.clockMillis() - searchStartMs);
      attempts.push({
        source: targetSource,
        stage: "search",
        outcome: `ok_${rawCandidates.length}`,
        durationMs: searchElapsed,
      });
      if (!primarySearchRecorded) {
        primarySearchRecorded = true;
        collector?.recordSearch(
          targetSource,
          query,
          routeFp.slice(0, 16),
          searchElapsed,
          rawCandidates.length,
          null,
        );
      }
      collector?.recordSearchAttempt(targetSource, {
        query,
        route: routeFp.slice(0, 16),
        resultCount: rawCandidates.length,
        elapsedMs: searchElapsed,
        outcome: "ok",
      });

      for (const cand of rawCandidates) {
        const key = `${cand.source}_${cand.playRef}`;
        if (!mergedByKey.has(key)) mergedByKey.set(key, cand);
      }

      const mergedList = [...mergedByKey.values()];
      latestDiagnostics = this.matcher.rankCandidatesWithDiagnostics(
        originSong,
        mergedList,
        rule.minMatchScore,
        rule.maxDurationDiffSec,
        metadataState.metadata,
      );

      ranked = [];
      excludedRejections = [];
      for (const scored of latestDiagnostics.qualified) {
        const candidateKey = `${scored.candidate.source}_${scored.candidate.playRef}`;
        if (excludedCandidates.has(candidateKey)) {
          excludedRejections.push({
            candidate: scored.candidate,
            reason: "excluded_candidate",
            titleSim: scored.titleSim,
            artistSim: scored.artistSim,
            durationDiffSec: scored.durationDiffSec,
            durationDiffMs: scored.durationDiffMs,
            score: scored.score,
          });
        } else {
          ranked.push(scored);
        }
      }

      const currentMeta = metadataState.metadata;
      if (
        ranked.length === 0 &&
        mergedList.length > 0 &&
        this.metadataResolver &&
        currentMeta &&
        !metadataState.aliasEnrichedOnce
      ) {
        const needAuthorIds = this.matcher.findAuthorIdsNeedingAliasLookup(
          originSong,
          currentMeta,
          mergedList,
          rule.minMatchScore,
          rule.maxDurationDiffSec,
        );
        if (needAuthorIds.length > 0) {
          metadataState.aliasEnrichedOnce = true;
          const enriched = await this.metadataResolver.enrichArtistAliases(
            currentMeta,
            needAuthorIds,
            resolveDeadlineMs,
          );
          aliasLookupTransientFailure = enriched.transientFailure;
          metadataState.metadata = enriched.metadata;
          collector?.updateMatchingMetadata(enriched.metadata);

          latestDiagnostics = this.matcher.rankCandidatesWithDiagnostics(
            originSong,
            mergedList,
            rule.minMatchScore,
            rule.maxDurationDiffSec,
            enriched.metadata,
          );
          ranked = [];
          excludedRejections = [];
          for (const scored of latestDiagnostics.qualified) {
            const candidateKey = `${scored.candidate.source}_${scored.candidate.playRef}`;
            if (excludedCandidates.has(candidateKey)) {
              excludedRejections.push({
                candidate: scored.candidate,
                reason: "excluded_candidate",
                titleSim: scored.titleSim,
                artistSim: scored.artistSim,
                durationDiffSec: scored.durationDiffSec,
                durationDiffMs: scored.durationDiffMs,
                score: scored.score,
              });
            } else {
              ranked.push(scored);
            }
          }
        }
      }

      if (ranked.length > 0) {
        break;
      }
    }

    collector?.recordMatch(targetSource, ranked, [...latestDiagnostics.rejected, ...excludedRejections]);

    if (ranked.length === 0) {
      const uncertain =
        anySearchFailedOrTimedOut ||
        excludedRejections.length > 0 ||
        aliasLookupTransientFailure ||
        Boolean(metadataState.metadata?.transientEnrichmentFailure);
      if (!uncertain) {
        this.matchCache.writeNegative(
          originSong,
          targetSource,
          routeFp,
          paramsFp,
          rule.negativeCacheTtlSec,
        );
      }
      attempts.push({
        source: targetSource,
        stage: "match",
        outcome: "no_qualified_candidate",
        durationMs: 0,
      });
      return null;
    }

    for (const scored of ranked.slice(0, MAX_CANDIDATES_PER_SOURCE)) {
      const resolved = await this.tryCandidateUrl(
        originSong,
        scored.candidate,
        scored.score,
        false,
        revision,
        accessLevel,
        attempts,
        collector,
      );
      if (resolved) {
        this.matchCache.writePositive(
          originSong,
          scored,
          routeFp,
          paramsFp,
          rule.matchCacheTtlSec,
          resolved.actualQualityKey,
          resolved.routeIdentity,
        );
        return resolved;
      }
    }
    return null;
  }

  private async tryCandidateUrl(
    originSong: PlaybackSourceSong,
    candidate: PlaybackMatchCandidate,
    matchScore: number | null,
    fromMatchCache: boolean,
    revision: number,
    accessLevel: QualityAccessLevel,
    attempts: PlaybackSourceAttempt[],
    collector: PlaybackSourceTraceCollector | null,
  ): Promise<ResolvedPlaybackSource | null> {
    const candidateSong = candidateToSong(candidate);
    const qualityKey = this.lowestQualityKeySelector(candidate.source, accessLevel);
    if (!qualityKey) {
      attempts.push({
        source: candidate.source,
        candidateId: candidate.playRef,
        stage: "quality_select",
        outcome: "no_allowed_quality",
        durationMs: 0,
      });
      collector?.recordUrlAttempt(
        candidate.source,
        candidate.playRef,
        null,
        null,
        fromMatchCache,
        "no_allowed_quality",
        0,
        null,
        "当前账号无可用播放音质",
      );
      return null;
    }

    const startMs = this.clockMillis();
    let result: SingleSourceUrlResult;
    try {
      result = await withTimeoutBudget(
        this.singleUrlResolver(candidateSong, qualityKey, false),
        URL_TIMEOUT_MS,
        `${candidate.source.toUpperCase()}取链`,
      );
    } catch (error) {
      const elapsed = Math.max(0, this.clockMillis() - startMs);
      const outcome = error instanceof TimeoutBudgetError ? "timeout" : "error";
      const detail = error instanceof Error ? error.message : String(error);
      attempts.push({
        source: candidate.source,
        candidateId: candidate.playRef,
        qualityKey,
        stage: "resolve_url",
        outcome,
        durationMs: elapsed,
        detail,
      });
      collector?.recordUrlAttempt(
        candidate.source,
        candidate.playRef,
        qualityKey,
        null,
        fromMatchCache,
        outcome,
        elapsed,
        null,
        detail,
      );
      if (isTerminalNonSourceError(error)) {
        throw error;
      }
      return null;
    }

    const elapsed = Math.max(0, this.clockMillis() - startMs);
    if (!isValidHttpUrl(result.url)) {
      attempts.push({
        source: candidate.source,
        candidateId: candidate.playRef,
        qualityKey,
        stage: "resolve_url",
        outcome: "invalid_url",
        durationMs: elapsed,
      });
      collector?.recordUrlAttempt(
        candidate.source,
        candidate.playRef,
        qualityKey,
        null,
        fromMatchCache,
        "invalid_url",
        elapsed,
        result.url,
        "返回地址无效",
      );
      return null;
    }

    const effectiveKey = result.effectiveQualityKey?.trim() || qualityKey;
    const isDowngraded = effectiveKey !== qualityKey;
    if (isDowngraded && !this.isQualityKeyAllowedForSource(candidate.source, effectiveKey, accessLevel)) {
      attempts.push({
        source: candidate.source,
        candidateId: candidate.playRef,
        qualityKey: effectiveKey,
        stage: "resolve_url",
        outcome: "quality_changed_rejected",
        durationMs: elapsed,
      });
      collector?.recordUrlAttempt(
        candidate.source,
        candidate.playRef,
        qualityKey,
        effectiveKey,
        fromMatchCache,
        "quality_changed_rejected",
        elapsed,
        result.url,
        "音质变更校验未通过",
      );
      return null;
    }

    const outcome = isDowngraded
      ? "quality_downgraded_accepted"
      : fromMatchCache
        ? "cache_hit_success"
        : "success";
    attempts.push({
      source: candidate.source,
      candidateId: candidate.playRef,
      qualityKey: effectiveKey,
      stage: "resolve_url",
      outcome,
      durationMs: elapsed,
    });
    collector?.recordUrlAttempt(
      candidate.source,
      candidate.playRef,
      qualityKey,
      effectiveKey,
      fromMatchCache,
      outcome,
      elapsed,
      result.url,
      null,
    );
    return {
      originalSong: originSong,
      actualSong: candidateSong,
      actualQualityKey: effectiveKey,
      url: result.url,
      isSwitched: true,
      fromPhysicalCache: false,
      fromMatchCache,
      matchScore,
      policyRevision: revision,
      attempts: [...attempts],
      routeIdentity: candidate.routeIdentity,
    };
  }

  private async runWithTerminalPropagate<T>(fn: () => Promise<T | null>): Promise<T | null> {
    try {
      return await fn();
    } catch (error) {
      if (isTerminalNonSourceError(error)) {
        throw error;
      }
      return null;
    }
  }
}
