import type { KGAPI } from "../utils/webapi";
import type { AllSongSource } from "../musicQuality/musicSourceRuntime";
export interface Song {
  id: string;
  urlParam: string;
  name: string;
  singer: string;
  album: string;
  cover: string;
  d_cover?: string;
  coverSize?: {
    s: string;
    m: string;
    l: string;
    xl: string;
  };
  url?: string;
  lyric?: string;
  krc?: string;
  size?: {
    [key: string]: number;
  };
  vip?: boolean;
  // 单位ms
  duration: number;
  durationMs?: number;
  // 来源
  source: AllSongSource;
  filePath?: string;
  playable?: boolean;
  musicServiceExtra?: Record<string, string>;
  kgMixSongId?: string;
  showKuwoMusicServiceLabel?: boolean;
  artists?: import("./artist").ArtistRef[];
}

export interface API {
  kg: KGAPI;
  qq: QQAPI;
  wy: WYAPI;
  kw: KWAPI;
}

export interface CommonPlaylist {
    coverLocalPreview?: string;
    coverUploadStatus?: import("./playlistCover").PlaylistCoverStatus;
  coverResource?: { resourceId: string } | null;
  coverPreset?: string | null;
  id: string;
  source: Exclude<AllSongSource, "cloud" | "kg-lite">;
  name: string;
  desc: string;
  cover: string;
  coverSize?: {
    s: string;
    m: string;
    l: string;
    xl: string;
  };
  tags: {
    name: string;
    id: string;
  }[];
  song_count?: number | string;
  play_count?: number | string;
  collect_count?: number | string;
}
