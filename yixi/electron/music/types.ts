import type { OnlineMusicSource } from "../../src/musicQuality/musicSourceRuntime";

export type MusicSource = OnlineMusicSource;
export type PlayableMusicSource = MusicSource | "local";

export type MusicSearchParams = {
  source: MusicSource;
  keywords: string;
  page?: number;
  pageSize?: number;
  searchRoute?: "legacy" | "music-service";
  preview?: boolean;
};

export type MusicSuggestParams = {
  keywords: string;
};

export type PlaylistSearchParams = {
  source: "kg" | "wy" | import("../../src/musicQuality/musicSourceRuntime").MusicServiceSource;
  keywords: string;
  page?: number;
  pageSize?: number;
};

export type PlaylistTagsParams = {
  source: "kg" | "wy" | import("../../src/musicQuality/musicSourceRuntime").MusicServiceSource;
};

export type TopPlaylistParams = {
  forceRefresh?: boolean;
  source: "kg" | "wy" | import("../../src/musicQuality/musicSourceRuntime").MusicServiceSource;
  categoryId?: string | number;
  cat?: string;
  order?: "hot" | "new";
  page?: number;
  pageSize?: number;
};

export type TopSongsParams = {
  source: "kg";
};

export type WyPersonalizedPlaylistParams = {
  limit?: number;
};

export type WyPersonalizedNewSongParams = {
  limit?: number;
};

export type PlaylistDetailParams = {
  source: "kg" | "wy";
  id: string;
  publicOnly?: boolean;
  forceRefresh?: boolean;
};

export type PlaylistTracksParams = {
  source: "kg" | "wy" | import("../../src/musicQuality/musicSourceRuntime").MusicServiceSource;
  id: string;
  publicOnly?: boolean;
  expectedSessionKey?: string | null;
  forceRefresh?: boolean;
  offset?: number;
  page?: number;
  pageSize?: number;
};

export type DynamicCoverParams = {
  source: "wy";
  id: string | number;
};

export type MusicUrlParams = {
  source: MusicSource;
  id: string;
  qualityKey?: string;
  quality?: string;
  br?: number;
  level?: string;
  durationMs?: number;
  allowFallback?: boolean;
  musicServiceExtra?: Record<string, string>;
};

export type MusicLyricParams = {
  source: PlayableMusicSource;
  id?: string;
  hash?: string;
  musicServiceExtra?: Record<string, string>;
  preview?: boolean;
};

export type MusicLyricResult = {
  krc: string;
  lrc: string;
  tlyric?: string;
  romalrc?: string;
  ytlrc?: string;
  yromalrc?: string;
};

export type PlayableTrackPayload = {
  source: PlayableMusicSource;
  urlParam?: string;
  id?: string;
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
  allowFallback?: boolean;
  kgMixSongId?: string;
};
