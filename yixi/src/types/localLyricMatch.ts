import type { OnlineMusicSource } from "../musicQuality/musicSourceRuntime";

export const LOCAL_LYRIC_SOURCES = ["kg", "wy", "kw", "qq", "soda", "migu", "fivesing", "joox"] as const;
export type LocalLyricSource = typeof LOCAL_LYRIC_SOURCES[number];
export interface LocalLyricPayload {
  krc: string;
  lrc: string;
  tlyric?: string;
  romalrc?: string;
  ytlrc?: string;
  yromalrc?: string;
}
export interface LocalLyricTarget { id: string; }
export interface SaveLocalLyricMatchPayload extends LocalLyricTarget {
  sourceType: LocalLyricSource;
  sourceSongId: string;
  sourceSongName: string;
  sourceArtist: string;
  sourceDurationMs?: number;
  lyrics: LocalLyricPayload;
}
export interface LocalLyricMatchKeys { songKeys: string[]; filePaths: string[]; }
export interface OnlineLyricTarget extends LocalLyricTarget { source: OnlineMusicSource; }
export type SaveOnlineLyricMatchPayload = SaveLocalLyricMatchPayload & OnlineLyricTarget;
export interface OnlineLyricMatch { sourceType: LocalLyricSource; lyrics: LocalLyricPayload; }
