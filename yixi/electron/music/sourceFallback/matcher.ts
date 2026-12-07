import { PlaybackSourceNormalizer, type VersionToken } from "./normalizer";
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

const STRONG_CONFLICT_TOKENS: readonly VersionToken[] = [
  "DJ",
  "REMIX",
  "INSTRUMENTAL",
  "COVER",
];

function setsEqual<T>(a: Set<T>, b: Set<T>): boolean {
  if (a.size !== b.size) return false;
  for (const item of a) {
    if (!b.has(item)) return false;
  }
  return true;
}

export class PlaybackSourceMatcher {
  static readonly MATCHER_VERSION = 1;
  private readonly normalizer: PlaybackSourceNormalizer;

  constructor(normalizer: PlaybackSourceNormalizer = new PlaybackSourceNormalizer()) {
    this.normalizer = normalizer;
  }

  evaluateCandidate(
    origin: PlaybackSourceSong,
    candidate: PlaybackMatchCandidate,
    minMatchScore: number,
    maxDurationDiffSec: number,
  ): MatchCandidateEvaluation {
    const originTitle = this.normalizer.normalizeTitle(origin.name);
    const candTitle = this.normalizer.normalizeTitle(candidate.title);
    if (!originTitle.baseTitle || !candTitle.baseTitle) {
      return { qualified: false, rejected: { candidate, reason: "empty_title" } };
    }

    const originTokens = originTitle.versionTokens;
    const candTokens = candTitle.versionTokens;

    for (const strong of STRONG_CONFLICT_TOKENS) {
      if (originTokens.has(strong) !== candTokens.has(strong)) {
        return {
          qualified: false,
          rejected: { candidate, reason: "strong_version_conflict" },
        };
      }
    }

    const originDuration =
      typeof origin.durationSec === "number" && origin.durationSec > 0
        ? Math.round(origin.durationSec)
        : null;
    const candDuration =
      typeof candidate.durationSec === "number" && candidate.durationSec > 0
        ? Math.round(candidate.durationSec)
        : null;
    const bothDurationKnown = originDuration !== null && candDuration !== null;
    const durationDiff = bothDurationKnown ? Math.abs(originDuration - candDuration) : null;

    const liveDiff = originTokens.has("LIVE") !== candTokens.has("LIVE");
    if (liveDiff && !bothDurationKnown) {
      return {
        qualified: false,
        rejected: {
          candidate,
          reason: "live_without_duration",
          durationDiffSec: durationDiff,
        },
      };
    }

    if (bothDurationKnown && durationDiff! > maxDurationDiffSec) {
      return {
        qualified: false,
        rejected: {
          candidate,
          reason: "duration_diff_exceeded",
          durationDiffSec: durationDiff,
        },
      };
    }

    if ((originTitle.isShortTitle || candTitle.isShortTitle) && originTitle.baseTitle !== candTitle.baseTitle) {
      return {
        qualified: false,
        rejected: {
          candidate,
          reason: "short_title_mismatch",
          durationDiffSec: durationDiff,
        },
      };
    }

    const originArtists = this.normalizer.normalizeArtists(origin.artist);
    const candArtists = this.normalizer.normalizeArtists(candidate.artist);
    if (originArtists.size === 0 || candArtists.size === 0) {
      return {
        qualified: false,
        rejected: {
          candidate,
          reason: "empty_artist",
          durationDiffSec: durationDiff,
        },
      };
    }

    if (!bothDurationKnown) {
      if (
        originTitle.baseTitle !== candTitle.baseTitle ||
        !setsEqual(originArtists, candArtists) ||
        !setsEqual(originTokens, candTokens)
      ) {
        return {
          qualified: false,
          rejected: {
            candidate,
            reason: "unknown_duration_strict_mismatch",
            durationDiffSec: durationDiff,
          },
        };
      }
    }

    const titleSim = this.textSimilarity(originTitle.baseTitle, candTitle.baseTitle);
    if (titleSim < TITLE_HARD_MIN) {
      return {
        qualified: false,
        rejected: {
          candidate,
          reason: "title_sim_below_min",
          titleSim,
          durationDiffSec: durationDiff,
        },
      };
    }

    const artistSim = this.artistSetSimilarity(originArtists, candArtists);
    if (artistSim < ARTIST_HARD_MIN) {
      return {
        qualified: false,
        rejected: {
          candidate,
          reason: "artist_sim_below_min",
          titleSim,
          artistSim,
          durationDiffSec: durationDiff,
        },
      };
    }

    const originAlbum = origin.album ? this.normalizer.cleanTokensText(origin.album) || null : null;
    const candAlbum = candidate.album ? this.normalizer.cleanTokensText(candidate.album) || null : null;
    const albumSim =
      originAlbum !== null && candAlbum !== null ? this.textSimilarity(originAlbum, candAlbum) : null;

    const durationSim =
      durationDiff !== null
        ? maxDurationDiffSec === 0
          ? durationDiff === 0
            ? 1.0
            : 0.0
          : Math.max(0.0, Math.min(1.0, 1.0 - durationDiff / maxDurationDiffSec))
        : null;

    let weightedSum = titleSim * WEIGHT_TITLE + artistSim * WEIGHT_ARTIST;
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
          artistSim,
          durationDiffSec: durationDiff,
          score: finalScore,
        },
      };
    }

    return {
      qualified: true,
      scored: {
        candidate,
        score: finalScore,
        titleSim,
        artistSim,
        durationDiffSec: durationDiff,
        sameVersionClass: setsEqual(originTokens, candTokens),
      },
    };
  }

  scoreCandidate(
    origin: PlaybackSourceSong,
    candidate: PlaybackMatchCandidate,
    minMatchScore: number,
    maxDurationDiffSec: number,
  ): ScoredMatchCandidate | null {
    const evalResult = this.evaluateCandidate(origin, candidate, minMatchScore, maxDurationDiffSec);
    return evalResult.qualified ? evalResult.scored : null;
  }

  rankCandidatesWithDiagnostics(
    origin: PlaybackSourceSong,
    candidates: PlaybackMatchCandidate[],
    minMatchScore: number,
    maxDurationDiffSec: number,
  ): RankedMatchDiagnostics {
    const qualified: ScoredMatchCandidate[] = [];
    const rejected: RejectedMatchCandidate[] = [];

    candidates.forEach((item, index) => {
      const withIndex = item.searchIndex === index ? item : { ...item, searchIndex: index };
      const res = this.evaluateCandidate(origin, withIndex, minMatchScore, maxDurationDiffSec);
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
      const diffA = a.durationDiffSec ?? Number.MAX_SAFE_INTEGER;
      const diffB = b.durationDiffSec ?? Number.MAX_SAFE_INTEGER;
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
  ): ScoredMatchCandidate[] {
    return this.rankCandidatesWithDiagnostics(origin, candidates, minMatchScore, maxDurationDiffSec)
      .qualified;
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
