import type { VersionToken } from "./normalizer";

export type MatchMetadataSource =
  | "KG_KRM"
  | "KG_SEARCH_EXACT_HASH"
  | "KG_HASH_AUDIO"
  | "LOCAL";

export type MetadataCacheStatus =
  | "NOT_NEEDED"
  | "CACHE_HIT"
  | "MISS_FETCHED"
  | "FAILURE_CACHED"
  | "TIMEOUT"
  | "ERROR"
  | "IDENTITY_MISMATCH";

export type MatchArtist = {
  name: string;
  sourceArtistId?: string | null;
  aliases: string[];
  aliasEvidence: Record<string, string>;
};

export type TrackMatchMetadata = {
  primaryTitle: string;
  rawTitle: string;
  titleAliases: string[];
  suffix?: string | null;
  artists: MatchArtist[];
  featuredArtists: string[];
  versionTokens: VersionToken[];
  partNumberTokens: string[];
  album?: string | null;
  durationMs?: number | null;
  durationSec?: number | null;
  kgMixSongId?: string | null;
  verifiedHashes: string[];
  provenance: MatchMetadataSource;
  identityVerified: boolean;
  transientEnrichmentFailure?: boolean;
};

export type MetadataResolveOutcome = {
  metadata?: TrackMatchMetadata | null;
  cacheStatus: MetadataCacheStatus;
  elapsedMs: number;
  failureReason?: string | null;
};

export type ArtistAliasResult = {
  authorId: string;
  authorName: string;
  aliases: string[];
  evidence: Record<string, string>;
};

export type ArtistMatchPair = {
  originArtist: string;
  candidateArtist: string;
  score: number;
  matchedBy: string;
  aliasEvidence?: string | null;
};

export type SearchAttemptTraceRecord = {
  query: string;
  route: string | null;
  resultCount: number | null;
  elapsedMs: number;
  outcome: string;
  error?: string | null;
};
