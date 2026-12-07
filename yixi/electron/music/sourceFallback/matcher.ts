import { MAX_ALIAS_LOOKUP_IDS } from "./metadataResolver";
import type { ArtistMatchPair, MatchArtist, TrackMatchMetadata } from "./metadataTypes";
import { PlaybackSourceNormalizer, type NormalizedTrackTitle, type VersionToken } from "./normalizer";
import type {
  PlaybackMatchCandidate,
  PlaybackSourceSong,
  RejectedMatchCandidate,
  ScoredMatchCandidate,
} from "./types";

export type MatchCandidateEvaluation =
  | { qualified: true; scored: ScoredMatchCandidate }
  | { qualified: false; rejected: RejectedMatchCandidate };

export type RankedMatchDiagnostics = {
  qualified: ScoredMatchCandidate[];
  rejected: RejectedMatchCandidate[];
};

const TITLE_HARD_MIN = 0.85;
const ARTIST_HARD_MIN = 0.90;
const WEIGHT_TITLE = 0.50;
const WEIGHT_ARTIST = 0.30;
const WEIGHT_DURATION = 0.15;
const WEIGHT_ALBUM = 0.05;
const MAX_ARTISTS_PER_SIDE = 16;
const LOW_CONFIDENCE_MAX_DURATION_DIFF_MS = 2_000;

const STRONG_CONFLICT_TOKENS: readonly VersionToken[] = [
  "DJ",
  "REMIX",
  "INSTRUMENTAL",
  "COVER",
  "SPEED",
  "RE_RECORDED",
];

function setsEqual<T>(a: Set<T>, b: Set<T>): boolean {
  if (a.size !== b.size) return false;
  for (const item of a) {
    if (!b.has(item)) return false;
  }
  return true;
}

function isCompactShort(base: string): boolean {
  const compact = base.replace(/ /g, "");
  const chars = [...compact];
  if (chars.length === 0) return true;
  const hasCjk = chars.some((ch) => {
    const code = ch.codePointAt(0) ?? 0;
    return (code >= 0x4e00 && code <= 0x9fff) || (code >= 0x3400 && code <= 0x4dbf);
  });
  return hasCjk ? chars.length <= 2 : chars.length <= 3;
}

function hasCrossScriptCandidate(originNorm: string, pairs: ArtistMatchPair[]): boolean {
  const originLatin = /[a-z]/i.test(originNorm);
  const originNonLatin = /[^\x00-\x7f]/.test(originNorm);
  return pairs.some(
    (pair) =>
      pair.score < ARTIST_HARD_MIN &&
      ((originLatin && /[^\x00-\x7f]/.test(pair.candidateArtist)) ||
        (originNonLatin && /[a-z]/i.test(pair.candidateArtist))),
  );
}

/** 确定性匈牙利最大权重匹配（方阵大小 <= 16）。 */
function maxWeightBipartiteMatch(weights: number[][], n: number): number[] {
  const u = new Array<number>(n + 1).fill(0);
  const v = new Array<number>(n + 1).fill(0);
  const p = new Array<number>(n + 1).fill(0);
  const way = new Array<number>(n + 1).fill(0);

  for (let i = 1; i <= n; i += 1) {
    p[0] = i;
    let j0 = 0;
    const minv = new Array<number>(n + 1).fill(Number.POSITIVE_INFINITY);
    const used = new Array<boolean>(n + 1).fill(false);
    do {
      used[j0] = true;
      const i0 = p[j0];
      let delta = Number.POSITIVE_INFINITY;
      let j1 = 0;
      for (let j = 1; j <= n; j += 1) {
        if (!used[j]) {
          const cur = -weights[i0 - 1][j - 1] - u[i0] - v[j];
          if (cur < minv[j]) {
            minv[j] = cur;
            way[j] = j0;
          }
          if (minv[j] < delta) {
            delta = minv[j];
            j1 = j;
          }
        }
      }
      for (let j = 0; j <= n; j += 1) {
        if (used[j]) {
          u[p[j]] += delta;
          v[j] -= delta;
        } else {
          minv[j] -= delta;
        }
      }
      j0 = j1;
    } while (p[j0] !== 0);
    do {
      const j1 = way[j0];
      p[j0] = p[j1];
      j0 = j1;
    } while (j0 !== 0);
  }

  const result = new Array<number>(n).fill(0);
  for (let j = 1; j <= n; j += 1) {
    if (p[j] >= 1 && p[j] <= n) {
      result[p[j] - 1] = j - 1;
    }
  }
  return result;
}

export class PlaybackSourceMatcher {
  static readonly MATCHER_VERSION = 2;
  private readonly normalizer: PlaybackSourceNormalizer;

  constructor(normalizer: PlaybackSourceNormalizer = new PlaybackSourceNormalizer()) {
    this.normalizer = normalizer;
  }

  evaluateCandidate(
    origin: PlaybackSourceSong,
    candidate: PlaybackMatchCandidate,
    minMatchScore: number,
    maxDurationDiffSec: number,
    originMetadata: TrackMatchMetadata | null = null,
  ): MatchCandidateEvaluation {
    const originTitleNorm = this.normalizer.normalizeTitle(origin.name);
    const candTitleNorm = this.normalizer.normalizeTitle(candidate.title);
    const candMeta = candidate.metadata ?? null;

    const candPrimaryBase =
      (candMeta?.primaryTitle ? this.normalizer.normalizeTitle(candMeta.primaryTitle).baseTitle : "") ||
      candTitleNorm.baseTitle;

    if (!originTitleNorm.baseTitle && !originMetadata?.primaryTitle?.trim()) {
      return { qualified: false, rejected: { candidate, reason: "empty_title" } };
    }
    if (!candPrimaryBase) {
      return { qualified: false, rejected: { candidate, reason: "empty_title" } };
    }

    const originTokens = new Set<VersionToken>([
      ...originTitleNorm.versionTokens,
      ...(originMetadata?.versionTokens ?? []),
    ]);
    const candTokens = new Set<VersionToken>([
      ...candTitleNorm.versionTokens,
      ...(candMeta?.versionTokens ?? []),
    ]);
    const originParts = new Set<string>([
      ...originTitleNorm.partNumberTokens,
      ...(originMetadata?.partNumberTokens ?? []),
    ]);
    const candParts = new Set<string>([
      ...candTitleNorm.partNumberTokens,
      ...(candMeta?.partNumberTokens ?? []),
    ]);

    for (const strong of STRONG_CONFLICT_TOKENS) {
      if (originTokens.has(strong) !== candTokens.has(strong)) {
        return {
          qualified: false,
          rejected: {
            candidate,
            reason: originMetadata ? "version_conflict" : "strong_version_conflict",
            versionConflict: strong.toLowerCase(),
          },
        };
      }
    }
    if (!setsEqual(originParts, candParts)) {
      return {
        qualified: false,
        rejected: {
          candidate,
          reason: "version_conflict",
          versionConflict: `part_number:${[...originParts].join(",")}_vs_${[...candParts].join(",")}`,
        },
      };
    }

    const originDurationMs =
      typeof originMetadata?.durationMs === "number" && originMetadata.durationMs > 0
        ? Math.round(originMetadata.durationMs)
        : typeof origin.durationMs === "number" && origin.durationMs > 0
          ? Math.round(origin.durationMs)
          : typeof origin.durationSec === "number" && origin.durationSec > 0
            ? Math.round(origin.durationSec * 1000)
            : null;
    const candDurationMs =
      typeof candMeta?.durationMs === "number" && candMeta.durationMs > 0
        ? Math.round(candMeta.durationMs)
        : typeof candidate.durationMs === "number" && candidate.durationMs > 0
          ? Math.round(candidate.durationMs)
          : typeof candidate.durationSec === "number" && candidate.durationSec > 0
            ? Math.round(candidate.durationSec * 1000)
            : null;
    const bothDurationKnown = originDurationMs !== null && candDurationMs !== null;
    const durationDiffMs = bothDurationKnown ? Math.abs(originDurationMs - candDurationMs) : null;
    const durationDiffSec = durationDiffMs !== null ? Math.round(durationDiffMs / 1000) : null;

    const liveDiff = originTokens.has("LIVE") !== candTokens.has("LIVE");
    if (liveDiff) {
      if (!bothDurationKnown) {
        return {
          qualified: false,
          rejected: {
            candidate,
            reason: "live_without_duration",
            durationDiffSec,
            durationDiffMs,
            versionConflict: "live_without_duration",
          },
        };
      }
      if (originMetadata) {
        return {
          qualified: false,
          rejected: {
            candidate,
            reason: "version_conflict",
            durationDiffSec,
            durationDiffMs,
            versionConflict: "live_vs_studio",
          },
        };
      }
    }

    const maxDiffMs = Math.max(0, maxDurationDiffSec) * 1000;
    if (bothDurationKnown && durationDiffMs! > maxDiffMs) {
      return {
        qualified: false,
        rejected: {
          candidate,
          reason: "duration_diff_exceeded",
          durationDiffSec,
          durationDiffMs,
        },
      };
    }

    const trustedOriginVariants = this.buildOriginTitleVariants(originTitleNorm, originMetadata);
    const candVariants = this.buildCandidateTitleVariants(candPrimaryBase, candTitleNorm, candMeta);

    let bestTrustedTitleSim = -1;
    let bestTrustedVariantName: string | null = null;
    for (const [label, oTitle] of trustedOriginVariants) {
      for (const cTitle of candVariants) {
        const sim = this.textSimilarity(oTitle, cTitle);
        if (sim > bestTrustedTitleSim) {
          bestTrustedTitleSim = sim;
          bestTrustedVariantName = label;
        }
      }
    }

    const shortViolation = this.isShortTitleViolation(
      trustedOriginVariants.map((v) => v[1]),
      candVariants,
      originTitleNorm,
      candTitleNorm,
    );
    let usedLowConfidenceVariant = false;
    let titleSim = bestTrustedTitleSim;
    let matchedTitleVariant = bestTrustedVariantName;

    if (
      (shortViolation || titleSim < TITLE_HARD_MIN) &&
      !originMetadata &&
      originTitleNorm.lowConfidenceCore
    ) {
      if (candVariants.has(originTitleNorm.lowConfidenceCore)) {
        usedLowConfidenceVariant = true;
        titleSim = 1.0;
        matchedTitleVariant = "low_confidence_core";
      }
    }

    if (shortViolation && !usedLowConfidenceVariant) {
      return {
        qualified: false,
        rejected: {
          candidate,
          reason: "short_title_mismatch",
          titleSim: titleSim >= 0 ? titleSim : null,
          durationDiffSec,
          durationDiffMs,
          matchedTitleVariant,
        },
      };
    }

    if (titleSim < TITLE_HARD_MIN) {
      return {
        qualified: false,
        rejected: {
          candidate,
          reason: "title_sim_below_min",
          titleSim,
          durationDiffSec,
          durationDiffMs,
          matchedTitleVariant,
        },
      };
    }

    const originArtists = this.buildOriginArtists(origin, originTitleNorm, originMetadata);
    const candArtists = this.buildCandidateArtists(candidate, candTitleNorm, candMeta);
    if (originArtists.length === 0 || candArtists.length === 0) {
      return {
        qualified: false,
        rejected: {
          candidate,
          reason: "empty_artist",
          titleSim,
          durationDiffSec,
          durationDiffMs,
          matchedTitleVariant,
        },
      };
    }

    const artistMatch = this.matchArtistsOneToOne(originArtists, candArtists);
    if (artistMatch.conflictReason) {
      return {
        qualified: false,
        rejected: {
          candidate,
          reason: artistMatch.conflictReason,
          titleSim,
          artistSim: artistMatch.averageScore,
          durationDiffSec,
          durationDiffMs,
          matchedTitleVariant,
          artistPairs: artistMatch.pairs,
          aliasEvidence: artistMatch.evidences,
        },
      };
    }

    if (usedLowConfidenceVariant) {
      const lowValid =
        bothDurationKnown &&
        durationDiffMs! <= LOW_CONFIDENCE_MAX_DURATION_DIFF_MS &&
        artistMatch.averageScore >= ARTIST_HARD_MIN &&
        setsEqual(originTokens, candTokens);
      if (!lowValid) {
        return {
          qualified: false,
          rejected: {
            candidate,
            reason: "unverified_title_variant",
            titleSim,
            artistSim: artistMatch.averageScore,
            durationDiffSec,
            durationDiffMs,
            matchedTitleVariant,
            artistPairs: artistMatch.pairs,
            aliasEvidence: artistMatch.evidences,
          },
        };
      }
    }

    if (!bothDurationKnown) {
      const exactTitleMatch = trustedOriginVariants.some(([, oTitle]) => candVariants.has(oTitle));
      if (!exactTitleMatch || artistMatch.averageScore < 1.0 - 1e-6 || !setsEqual(originTokens, candTokens)) {
        return {
          qualified: false,
          rejected: {
            candidate,
            reason: "unknown_duration_strict_mismatch",
            titleSim,
            artistSim: artistMatch.averageScore,
            durationDiffSec,
            durationDiffMs,
            matchedTitleVariant,
            artistPairs: artistMatch.pairs,
            aliasEvidence: artistMatch.evidences,
          },
        };
      }
    }

    const originAlbumRaw = originMetadata?.album ?? origin.album;
    const candAlbumRaw = candMeta?.album ?? candidate.album;
    const originAlbum = originAlbumRaw ? this.normalizer.cleanTokensText(originAlbumRaw) || null : null;
    const candAlbum = candAlbumRaw ? this.normalizer.cleanTokensText(candAlbumRaw) || null : null;
    const albumSim =
      originAlbum !== null && candAlbum !== null ? this.textSimilarity(originAlbum, candAlbum) : null;

    const durationSim =
      durationDiffMs !== null
        ? maxDiffMs === 0
          ? durationDiffMs === 0
            ? 1.0
            : 0.0
          : Math.max(0.0, Math.min(1.0, 1.0 - durationDiffMs / maxDiffMs))
        : null;

    let weightedSum = titleSim * WEIGHT_TITLE + artistMatch.averageScore * WEIGHT_ARTIST;
    let totalWeight = WEIGHT_TITLE + WEIGHT_ARTIST;
    if (durationSim !== null) {
      weightedSum += durationSim * WEIGHT_DURATION;
      totalWeight += WEIGHT_DURATION;
    }
    if (albumSim !== null) {
      weightedSum += albumSim * WEIGHT_ALBUM;
      totalWeight += WEIGHT_ALBUM;
    }

    const finalScore = weightedSum / totalWeight;
    if (finalScore < minMatchScore) {
      return {
        qualified: false,
        rejected: {
          candidate,
          reason: "score_below_min",
          titleSim,
          artistSim: artistMatch.averageScore,
          durationDiffSec,
          durationDiffMs,
          score: finalScore,
          matchedTitleVariant,
          artistPairs: artistMatch.pairs,
          aliasEvidence: artistMatch.evidences,
        },
      };
    }

    return {
      qualified: true,
      scored: {
        candidate,
        score: finalScore,
        titleSim,
        artistSim: artistMatch.averageScore,
        durationDiffSec,
        durationDiffMs,
        sameVersionClass: setsEqual(originTokens, candTokens) && setsEqual(originParts, candParts),
        matchedTitleVariant,
        artistPairs: artistMatch.pairs,
        aliasEvidence: artistMatch.evidences,
      },
    };
  }

  findAuthorIdsNeedingAliasLookup(
    origin: PlaybackSourceSong,
    originMetadata: TrackMatchMetadata,
    candidates: PlaybackMatchCandidate[],
    minMatchScore: number,
    maxDurationDiffSec: number,
  ): string[] {
    const originArtists = this.buildOriginArtists(
      origin,
      this.normalizer.normalizeTitle(origin.name),
      originMetadata,
    );
    const lookupCandidates = originArtists.filter(
      (a) => Boolean(a.sourceArtistId?.trim()) && a.aliases.length === 0,
    );
    if (lookupCandidates.length === 0) return [];

    const needed = new Set<string>();
    for (const cand of candidates) {
      const evalRes = this.evaluateCandidate(
        origin,
        cand,
        minMatchScore,
        maxDurationDiffSec,
        originMetadata,
      );
      if (evalRes.qualified) return [];
      const rej = evalRes.rejected;
      if (rej.reason !== "artist_identity_conflict" && rej.reason !== "artist_sim_below_min") {
        continue;
      }
      const pairs = rej.artistPairs ?? [];
      const matchedOriginNames = new Set(
        pairs.filter((p) => p.score >= ARTIST_HARD_MIN).map((p) => p.originArtist),
      );
      if (matchedOriginNames.size === 0) continue;
      for (const artist of lookupCandidates) {
        const normName = this.normalizer.normalizeText(artist.name);
        if (!matchedOriginNames.has(normName) && hasCrossScriptCandidate(normName, pairs)) {
          if (artist.sourceArtistId) needed.add(artist.sourceArtistId);
          if (needed.size >= MAX_ALIAS_LOOKUP_IDS) return [...needed];
        }
      }
    }
    return [...needed];
  }

  scoreCandidate(
    origin: PlaybackSourceSong,
    candidate: PlaybackMatchCandidate,
    minMatchScore: number,
    maxDurationDiffSec: number,
    originMetadata: TrackMatchMetadata | null = null,
  ): ScoredMatchCandidate | null {
    const evalResult = this.evaluateCandidate(
      origin,
      candidate,
      minMatchScore,
      maxDurationDiffSec,
      originMetadata,
    );
    return evalResult.qualified ? evalResult.scored : null;
  }

  rankCandidatesWithDiagnostics(
    origin: PlaybackSourceSong,
    candidates: PlaybackMatchCandidate[],
    minMatchScore: number,
    maxDurationDiffSec: number,
    originMetadata: TrackMatchMetadata | null = null,
  ): RankedMatchDiagnostics {
    const qualified: ScoredMatchCandidate[] = [];
    const rejected: RejectedMatchCandidate[] = [];

    candidates.forEach((item, index) => {
      const withIndex = item.searchIndex === index ? item : { ...item, searchIndex: index };
      const res = this.evaluateCandidate(
        origin,
        withIndex,
        minMatchScore,
        maxDurationDiffSec,
        originMetadata,
      );
      if (res.qualified) {
        qualified.push(res.scored);
      } else {
        rejected.push(res.rejected);
      }
    });

    qualified.sort((a, b) => {
      if (a.sameVersionClass !== b.sameVersionClass) {
        return a.sameVersionClass ? -1 : 1;
      }
      if (b.score !== a.score) return b.score - a.score;
      const diffA = a.durationDiffMs ?? (a.durationDiffSec !== null ? a.durationDiffSec * 1000 : Number.MAX_SAFE_INTEGER);
      const diffB = b.durationDiffMs ?? (b.durationDiffSec !== null ? b.durationDiffSec * 1000 : Number.MAX_SAFE_INTEGER);
      if (diffA !== diffB) return diffA - diffB;
      if (a.candidate.searchIndex !== b.candidate.searchIndex) {
        return a.candidate.searchIndex - b.candidate.searchIndex;
      }
      return a.candidate.stableId.localeCompare(b.candidate.stableId);
    });

    return { qualified, rejected };
  }

  rankCandidates(
    origin: PlaybackSourceSong,
    candidates: PlaybackMatchCandidate[],
    minMatchScore: number,
    maxDurationDiffSec: number,
    originMetadata: TrackMatchMetadata | null = null,
  ): ScoredMatchCandidate[] {
    return this.rankCandidatesWithDiagnostics(
      origin,
      candidates,
      minMatchScore,
      maxDurationDiffSec,
      originMetadata,
    ).qualified;
  }

  artistSetSimilarity(a: Set<string>, b: Set<string>): number {
    if (setsEqual(a, b)) return 1.0;
    if (a.size === 0 || b.size === 0) return 0.0;
    const arrA = [...a];
    const arrB = [...b];
    const forward =
      arrA.reduce((sum, itemA) => sum + Math.max(...arrB.map((itemB) => this.textSimilarity(itemA, itemB))), 0) /
      arrA.length;
    const backward =
      arrB.reduce((sum, itemB) => sum + Math.max(...arrA.map((itemA) => this.textSimilarity(itemB, itemA))), 0) /
      arrB.length;
    return (forward + backward) / 2.0;
  }

  textSimilarity(a: string, b: string): number {
    if (a === b) return 1.0;
    if (!a || !b) return 0.0;
    const lev = normalizedLevenshtein(a, b);
    const jw = jaroWinkler(a, b);
    return 0.6 * lev + 0.4 * jw;
  }

  private buildOriginTitleVariants(
    originTitleNorm: NormalizedTrackTitle,
    meta: TrackMatchMetadata | null,
  ): Array<[string, string]> {
    const list: Array<[string, string]> = [];
    const seen = new Set<string>();
    const addVariant = (label: string, raw?: string | null) => {
      if (!raw) return;
      const cleaned = this.normalizer.normalizeTitle(raw).baseTitle;
      if (cleaned && !seen.has(cleaned)) {
        seen.add(cleaned);
        list.push([label, cleaned]);
      }
    };
    if (meta) {
      addVariant("primaryTitle", meta.primaryTitle);
      meta.titleAliases.forEach((alias, idx) => addVariant(`titleAlias_${idx}`, alias));
      addVariant("rawTitle", meta.rawTitle);
    }
    if (originTitleNorm.baseTitle && !seen.has(originTitleNorm.baseTitle)) {
      list.push(["originBase", originTitleNorm.baseTitle]);
    }
    return list;
  }

  private buildCandidateTitleVariants(
    candPrimaryBase: string,
    candTitleNorm: NormalizedTrackTitle,
    meta: TrackMatchMetadata | null,
  ): Set<string> {
    const set = new Set<string>();
    if (candPrimaryBase) set.add(candPrimaryBase);
    if (candTitleNorm.baseTitle) set.add(candTitleNorm.baseTitle);
    for (const alias of meta?.titleAliases ?? []) {
      const cleaned = this.normalizer.normalizeTitle(alias).baseTitle;
      if (cleaned) set.add(cleaned);
    }
    return set;
  }

  private isShortTitleViolation(
    originVariants: string[],
    candVariants: Set<string>,
    originNorm: NormalizedTrackTitle,
    candNorm: NormalizedTrackTitle,
  ): boolean {
    const anyShort =
      originNorm.isShortTitle ||
      candNorm.isShortTitle ||
      originVariants.some(isCompactShort) ||
      [...candVariants].some(isCompactShort);
    if (!anyShort) return false;
    return !originVariants.some((v) => candVariants.has(v));
  }

  private buildOriginArtists(
    origin: PlaybackSourceSong,
    originTitleNorm: NormalizedTrackTitle,
    meta: TrackMatchMetadata | null,
  ): MatchArtist[] {
    const result: MatchArtist[] = [];
    const seenCompact = new Set<string>();
    const knownAliasCompacts = new Set<string>();

    const addArtist = (artist: MatchArtist) => {
      const norm = this.normalizer.normalizeText(artist.name);
      const compact = this.normalizer.compactKey(norm);
      if (!compact || knownAliasCompacts.has(compact)) return;
      if (seenCompact.add(compact)) {
        for (const alias of artist.aliases) {
          const aliasCompact = this.normalizer.compactKey(this.normalizer.normalizeText(alias));
          if (aliasCompact) knownAliasCompacts.add(aliasCompact);
        }
        result.push({ ...artist, name: norm });
      }
    };

    if (meta && meta.identityVerified && meta.artists.length > 0) {
      meta.artists.forEach(addArtist);
    } else {
      if (meta && meta.artists.length > 0) {
        meta.artists.forEach(addArtist);
        meta.featuredArtists.forEach((feat) => addArtist({ name: feat, aliases: [], aliasEvidence: {} }));
      } else {
        for (const name of this.normalizer.normalizeArtists(origin.artist)) {
          addArtist({ name, aliases: [], aliasEvidence: {} });
        }
      }
      for (const feat of originTitleNorm.featuredArtists) {
        addArtist({ name: feat, aliases: [], aliasEvidence: {} });
      }
    }
    return result;
  }

  private buildCandidateArtists(
    candidate: PlaybackMatchCandidate,
    candTitleNorm: NormalizedTrackTitle,
    meta: TrackMatchMetadata | null,
  ): string[] {
    const rawList: string[] = [];
    if (meta && meta.artists.length > 0) {
      meta.artists.forEach((a) => rawList.push(a.name));
      rawList.push(...meta.featuredArtists);
    } else if (candidate.structuredArtists && candidate.structuredArtists.length > 0) {
      rawList.push(...candidate.structuredArtists);
    } else {
      rawList.push(...this.normalizer.normalizeArtists(candidate.artist));
    }
    rawList.push(...candTitleNorm.featuredArtists);
    return this.normalizer.normalizeArtistList(rawList);
  }

  private matchArtistsOneToOne(
    originArtists: MatchArtist[],
    candArtists: string[],
  ): {
    averageScore: number;
    pairs: ArtistMatchPair[];
    evidences: string[];
    conflictReason: string | null;
  } {
    if (originArtists.length > MAX_ARTISTS_PER_SIDE || candArtists.length > MAX_ARTISTS_PER_SIDE) {
      const origCompact = new Set(originArtists.map((a) => this.normalizer.compactKey(a.name)));
      const candCompact = new Set(candArtists.map((a) => this.normalizer.compactKey(a)));
      return setsEqual(origCompact, candCompact)
        ? { averageScore: 1.0, pairs: [], evidences: [], conflictReason: null }
        : { averageScore: 0.0, pairs: [], evidences: [], conflictReason: "artist_identity_conflict" };
    }

    const n = originArtists.length;
    const m = candArtists.length;
    const size = Math.max(n, m);
    const matrix: number[][] = Array.from({ length: size }, () => new Array<number>(size).fill(0));
    const methodMatrix: string[][] = Array.from({ length: size }, () => new Array<string>(size).fill("text"));
    const evidenceMatrix: Array<Array<string | null>> = Array.from({ length: size }, () =>
      new Array<string | null>(size).fill(null),
    );

    for (let i = 0; i < n; i += 1) {
      const orig = originArtists[i];
      const origCompact = this.normalizer.compactKey(orig.name);
      const aliasNorms = orig.aliases.map((a) => this.normalizer.normalizeText(a));
      const aliasCompacts = new Set(aliasNorms.map((a) => this.normalizer.compactKey(a)));

      for (let j = 0; j < m; j += 1) {
        const cand = candArtists[j];
        const candCompact = this.normalizer.compactKey(cand);
        if (orig.name === cand) {
          matrix[i][j] = 1.0;
          methodMatrix[i][j] = "exact";
        } else if (origCompact && origCompact === candCompact) {
          matrix[i][j] = 1.0;
          methodMatrix[i][j] = "compact";
        } else if (aliasNorms.includes(cand) || aliasCompacts.has(candCompact)) {
          matrix[i][j] = 1.0;
          methodMatrix[i][j] = "alias";
          const ev =
            orig.aliasEvidence[cand] ??
            Object.entries(orig.aliasEvidence).find(
              ([k]) => this.normalizer.compactKey(k) === candCompact,
            )?.[1] ??
            `${orig.name}→${cand}`;
          evidenceMatrix[i][j] = ev;
        } else {
          matrix[i][j] = this.textSimilarity(orig.name, cand);
          methodMatrix[i][j] = "text";
        }
      }
    }

    const assignment = maxWeightBipartiteMatch(matrix, size);
    const pairs: ArtistMatchPair[] = [];
    const evidences: string[] = [];
    let scoreSum = 0;
    let hasLowPair = false;

    for (let i = 0; i < n; i += 1) {
      const j = assignment[i];
      if (j < m) {
        const s = matrix[i][j];
        scoreSum += s;
        if (s < ARTIST_HARD_MIN) hasLowPair = true;
        const ev = evidenceMatrix[i][j];
        if (ev) evidences.push(ev);
        pairs.push({
          originArtist: originArtists[i].name,
          candidateArtist: candArtists[j],
          score: s,
          matchedBy: methodMatrix[i][j],
          aliasEvidence: ev,
        });
      } else {
        hasLowPair = true;
      }
    }

    const countMismatch = n !== m;
    const avgScore = scoreSum / size;
    const conflictReason = countMismatch
      ? "artist_identity_conflict"
      : hasLowPair && n > 1
        ? "artist_identity_conflict"
        : hasLowPair || avgScore < ARTIST_HARD_MIN
          ? "artist_sim_below_min"
          : null;

    return { averageScore: avgScore, pairs, evidences, conflictReason };
  }
}

function normalizedLevenshtein(a: string, b: string): number {
  const arrA = [...a];
  const arrB = [...b];
  const maxLen = Math.max(arrA.length, arrB.length);
  if (maxLen === 0) return 1.0;
  const dp = new Array<number>(arrB.length + 1);
  for (let j = 0; j <= arrB.length; j += 1) dp[j] = j;

  for (let i = 1; i <= arrA.length; i += 1) {
    let prev = dp[0];
    dp[0] = i;
    for (let j = 1; j <= arrB.length; j += 1) {
      const temp = dp[j];
      const cost = arrA[i - 1] === arrB[j - 1] ? 0 : 1;
      dp[j] = Math.min(dp[j] + 1, dp[j - 1] + 1, prev + cost);
      prev = temp;
    }
  }
  return 1.0 - dp[arrB.length] / maxLen;
}

function jaroWinkler(s1: string, s2: string): number {
  if (s1 === s2) return 1.0;
  const a = [...s1];
  const b = [...s2];
  const len1 = a.length;
  const len2 = b.length;
  if (len1 === 0 || len2 === 0) return 0.0;

  const matchDistance = Math.max(0, Math.floor(Math.max(len1, len2) / 2) - 1);
  const s1Matches = new Array<boolean>(len1).fill(false);
  const s2Matches = new Array<boolean>(len2).fill(false);
  let matches = 0;

  for (let i = 0; i < len1; i += 1) {
    const start = Math.max(0, i - matchDistance);
    const end = Math.min(i + matchDistance + 1, len2);
    for (let j = start; j < end; j += 1) {
      if (s2Matches[j] || a[i] !== b[j]) continue;
      s1Matches[i] = true;
      s2Matches[j] = true;
      matches += 1;
      break;
    }
  }
  if (matches === 0) return 0.0;

  let t = 0;
  let k = 0;
  for (let i = 0; i < len1; i += 1) {
    if (!s1Matches[i]) continue;
    while (!s2Matches[k]) k += 1;
    if (a[i] !== b[k]) t += 1;
    k += 1;
  }
  const m = matches;
  const jaro = (m / len1 + m / len2 + (m - t / 2.0) / m) / 3.0;

  let prefix = 0;
  const maxPrefix = Math.min(4, Math.min(len1, len2));
  while (prefix < maxPrefix && a[prefix] === b[prefix]) {
    prefix += 1;
  }
  return jaro + prefix * 0.1 * (1.0 - jaro);
}
