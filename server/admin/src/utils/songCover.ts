import type { SyntheticEvent } from "react";
import defaultMusicCover from "../assets/default-music-cover.webp";
import defaultPlaylistCover from "../assets/default-playlist-cover.webp";

export const DEFAULT_MUSIC_COVER_URL = defaultMusicCover;
export const DEFAULT_PLAYLIST_COVER_URL = defaultPlaylistCover;

/** 规范化歌曲封面 URL（将 KG 模板中的 {size} / %7Bsize%7D 替换为指定分辨率，默认 240）。 */
export function resolveSongCoverUrl(url?: string | null, size = 240): string {
  const raw = String(url ?? "").trim();
  if (!raw) return "";
  return raw.replace(/\{size\}|%7Bsize%7D/gi, String(size));
}

/** 原生 <img> 加载封面失败时回退到默认音乐封面，防止死循环。 */
export function handleMusicCoverError(e: SyntheticEvent<HTMLImageElement>): void {
  const img = e.currentTarget;
  if (img.dataset.fallbackApplied === "1") return;
  img.dataset.fallbackApplied = "1";
  img.src = DEFAULT_MUSIC_COVER_URL;
}

export function formatDurationMs(durationMs?: number | null): string {
  if (typeof durationMs !== "number" || !Number.isFinite(durationMs) || durationMs <= 0) {
    return "-";
  }
  const totalSeconds = Math.floor(durationMs / 1000);
  const minutes = Math.floor(totalSeconds / 60);
  const seconds = totalSeconds % 60;
  return `${minutes}:${seconds < 10 ? `0${seconds}` : seconds}`;
}
