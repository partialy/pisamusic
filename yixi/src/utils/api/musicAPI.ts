import { GuestPlaybackQuotaError } from "@/composables/useGuestPlaybackQuota";
import type { Song } from "@/types/song";
import { reportError } from "@/utils/errorReporter";
import { sanitizeMusicServiceExtra, type OnlineMusicSource } from "@/musicQuality/musicSourceRuntime";
import { toRaw } from 'vue';

export type SearchableMusicSource = Exclude<OnlineMusicSource, "cloud">;

export type MusicSearchPayload = {
  source: SearchableMusicSource;
  keywords: string;
  page?: number;
  pageSize?: number;
  searchRoute?: "legacy" | "music-service";
};

export type PlaylistSearchPayload = {
  source: "kg" | "wy" | import("@/musicQuality/musicSourceRuntime").MusicServiceSource;
  keywords: string;
  page?: number;
  pageSize?: number;
};

export async function searchMusic<T = any>(payload: MusicSearchPayload): Promise<T> {
  return invokeMusicApi("searchMusic", payload, () => window.electronAPI.searchMusic<T>(payload));
}

export async function searchSuggest<T = any>(keywords: string): Promise<T> {
  const payload = { source: "wy" as const, keywords };
  return invokeMusicApi("searchSuggest", payload, () => window.electronAPI.searchSuggest<T>(payload));
}

export async function searchPlaylists<T = any>(payload: PlaylistSearchPayload): Promise<T> {
  return invokeMusicApi("searchPlaylists", payload, () => window.electronAPI.searchPlaylists<T>(payload));
}

export async function getKgPlaylistTags<T = any>(): Promise<T> {
  return invokeMusicApi("getKgPlaylistTags", {}, () => window.electronAPI.getKgPlaylistTags<T>());
}

export async function getPlaylistTags<T = any>(payload: { source: "kg" | "wy" | import("@/musicQuality/musicSourceRuntime").MusicServiceSource }): Promise<T> {
  return invokeMusicApi("getPlaylistTags", payload, () => window.electronAPI.getPlaylistTags<T>(payload));
}

export async function getTopPlaylists<T = any>(payload: {
  source: "kg" | "wy" | import("@/musicQuality/musicSourceRuntime").MusicServiceSource;
  categoryId?: string | number;
  cat?: string;
  order?: "hot" | "new";
  page?: number;
  pageSize?: number;
}): Promise<T> {
  return invokeMusicApi("getTopPlaylists", payload, () => window.electronAPI.getTopPlaylists<T>(payload));
}

export async function getTopSongs<T = any>(payload: { source: "kg" } = { source: "kg" }): Promise<T> {
  return invokeMusicApi("getTopSongs", payload, () => window.electronAPI.getTopSongs<T>(payload));
}

export async function getKgHotSearch<T = any>(): Promise<T> {
  return invokeMusicApi("getKgHotSearch", {}, () => window.electronAPI.getKgHotSearch() as Promise<T>);
}

export async function getWyPersonalizedPlaylists<T = any>(payload: { limit?: number } = {}): Promise<T> {
  return invokeMusicApi("getWyPersonalizedPlaylists", payload, () =>
    window.electronAPI.getWyPersonalizedPlaylists<T>(payload)
  );
}

export async function getWyPersonalizedNewSongs<T = any>(payload: { limit?: number } = {}): Promise<T> {
  return invokeMusicApi("getWyPersonalizedNewSongs", payload, () =>
    window.electronAPI.getWyPersonalizedNewSongs<T>(payload)
  );
}

export async function getKgDailyRecommend<T = any>(platform?: string): Promise<T> {
  return invokeMusicApi("getKgDailyRecommend", { platform }, () =>
    window.electronAPI.getKgDailyRecommend<T>(platform)
  );
}

export async function getHomeRecommendations<T = any>(): Promise<T> {
  return invokeMusicApi("getHomeRecommendations", {}, () =>
    window.electronAPI.getHomeRecommendations<T>()
  );
}

export async function getPlaylistDetail<T = any>(payload: {
  source: "kg" | "wy";
  id: string;
}): Promise<T> {
  return invokeMusicApi("getPlaylistDetail", payload, () => window.electronAPI.getPlaylistDetail<T>(payload));
}

export async function getPlaylistTracks<T = any>(payload: {
  source: "kg" | "wy" | import("@/musicQuality/musicSourceRuntime").MusicServiceSource;
  id: string;
  offset?: number;
  page?: number;
  pageSize?: number;
}): Promise<T> {
  return invokeMusicApi("getPlaylistTracks", payload, () => window.electronAPI.getPlaylistTracks<T>(payload));
}

export async function getDynamicCover<T = any>(id: string | number): Promise<T> {
  const payload = { source: "wy" as const, id };
  return invokeMusicApi("getDynamicCover", payload, () => window.electronAPI.getDynamicCover<T>(payload));
}

export async function getPlayableUrlByMusicApi(song: Song, qualityKey?: string, onQuality?: (key?: string) => void) {
  const rawSong = toRaw(song);
  const musicServiceExtra = sanitizeMusicServiceExtra(rawSong.source, rawSong.musicServiceExtra);
  const payload = {
    source: rawSong.source,
    id: String(rawSong.id || ""),
    urlParam: rawSong.urlParam ? String(rawSong.urlParam) : undefined,
    filePath: rawSong.filePath ? String(rawSong.filePath) : undefined,
    qualityKey: qualityKey ? String(toRaw(qualityKey)) : undefined,
    ...(musicServiceExtra ? { musicServiceExtra } : {}),
  };
  try {
    const result = await window.electronAPI.resolvePlayableUrl(payload);
    if (!("url" in result)) throw new GuestPlaybackQuotaError(result);
    onQuality?.(result.qualityKey);
    return result.url || "";
  } catch (error) {
    if (error instanceof GuestPlaybackQuotaError) throw error;
    void reportError(error, {
      scope: "music",
      action: "resolvePlayableUrl",
      songId: payload.id,
      source: payload.source,
      qualityKey: payload.qualityKey,
    });
    return "";
  }
}

export async function fetchLyricsByMusicApi(song: Song) {
  const payload = {
    source: song.source,
    id: song.id,
    hash: song.urlParam,
    musicServiceExtra: sanitizeMusicServiceExtra(song.source, song.musicServiceExtra),
  };
  return invokeMusicApi("fetchLyrics", payload, () => window.electronAPI.fetchLyrics(payload));
}

async function invokeMusicApi<T>(
  action: string,
  payload: Record<string, unknown>,
  invoker: () => Promise<T>
) {
  try {
    return await invoker();
  } catch (error) {
    void reportError(error, {
      scope: "music",
      action,
      payload,
    });
    throw error;
  }
}
