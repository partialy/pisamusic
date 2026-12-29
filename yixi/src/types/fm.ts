import type { Song } from "./song";

export type FmSource = "Y" | "K" | "Q";

export type FmStreamMode =
  | "single_fetch"
  | "batch_refill"
  | "similar_snowball"
  | "fixed_batch";

export type WyFmMoodKey = "DEFAULT" | "FAMILIAR" | "EXPLORE" | "aidj";

export type WyFmSceneKey = "EXERCISE" | "FOCUS" | "NIGHT_EMO";

export type KgSceneTone =
  | "rose"
  | "violet"
  | "amber"
  | "sky"
  | "emerald"
  | "indigo"
  | "cyan"
  | "orange"
  | "pink";

export interface KgConceptSceneDto {
  sceneId: string;
  name: string;
  tagId: number;
  freqMHz: number;
  tone: KgSceneTone;
  iconUrl?: string;
  homeIconUrl?: string;
  homeIconDarkUrl?: string;
}

export interface KgFmStationDto {
  fmId: string;
  fmType: number;
  name: string;
  className: string;
  coverUrl?: string;
  previewSongName?: string;
}

export interface KgFmCatalogDto {
  recommended: KgFmStationDto[];
  categories: {
    className: string;
    stations: KgFmStationDto[];
  }[];
}

export interface KgStationSongsPageDto {
  songs: Song[];
  nextOffset: number;
  hasMore: boolean;
}

export interface WyDailyStyleTagDto {
  tagId: number;
  tagName: string;
}

export interface WyDailyStyleDimDto {
  categoryId: number;
  categoryName: string;
  tags: WyDailyStyleTagDto[];
}

export interface QqSimilarBundleDto {
  seedSong: Song;
  reasonTitle: string;
  tags: string[];
  songs: Song[];
}

export interface FmSessionMeta {
  sessionKey: string;
  source: FmSource;
  mode: FmStreamMode;
  title: string;
}
