import type { ArtistMatchPair, TrackMatchMetadata } from "./metadataTypes";
import type { DownloadFallbackSource } from "./qualityPlanner";

export type FallbackOriginSource = "kg";

export type FallbackCandidateSource = Exclude<DownloadFallbackSource, FallbackOriginSource>;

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
