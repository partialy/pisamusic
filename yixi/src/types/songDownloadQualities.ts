export type DynamicDownloadSource = "kg" | "kg-lite" | "wy" | "qq";
export interface SongDownloadQualityParams {
  source: DynamicDownloadSource;
  id: string;
  albumId?: string;
  albumAudioId?: string;
}
export interface SongDownloadQualityEntry {
  quality: string;
  exists: boolean | null;
  size?: number | null;
  [key: string]: unknown;
}
export interface SongDownloadQualityResult {
  source: DynamicDownloadSource;
  songId: string;
  qualities: SongDownloadQualityEntry[];
}
