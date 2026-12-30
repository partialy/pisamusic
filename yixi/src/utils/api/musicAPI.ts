import { GuestPlaybackQuotaError } from "@/composables/useGuestPlaybackQuota";
import type { Song } from "@/types/song";
import { reportError } from "@/utils/errorReporter";
import { sanitizeMusicServiceExtra, type OnlineMusicSource } from "@/musicQuality/musicSourceRuntime";
import { toRaw } from 'vue';
import electronAPI from "@/utils/electron";

export type SearchableMusicSource = Exclude<OnlineMusicSource, "cloud">;

export type MusicSearchPayload = {
  source: SearchableMusicSource;
  keywords: string;
  page?: number;
  pageSize?: number;
  searchRoute?: "legacy" | "music-service";
  preview?: boolean;
};

export type PlaylistSearchPayload = {
  source: "kg" | "wy" | import("@/musicQuality/musicSourceRuntime").MusicServiceSource;
  keywords: string;
  page?: number;
  pageSize?: number;
};

export async function searchMusic<T = any>(payload: MusicSearchPayload): Promise<T> {
  return invokeMusicApi("searchMusic", payload, () => electronAPI.searchMusic<T>(payload));
}

export async function searchSuggest(keywords: string): Promise<string[]> {
  const payload = { keywords };
  return invokeMusicApi("searchSuggest", payload, () => electronAPI.searchSuggest(payload));
}

export async function searchPlaylists<T = any>(payload: PlaylistSearchPayload): Promise<T> {
  return invokeMusicApi("searchPlaylists", payload, () => electronAPI.searchPlaylists<T>(payload));
}

export async function getKgPlaylistTags<T = any>(): Promise<T> {
  return invokeMusicApi("getKgPlaylistTags", {}, () => electronAPI.getKgPlaylistTags<T>());
}

export async function getPlaylistTags<T = any>(payload: { source: "kg" | "wy" | import("@/musicQuality/musicSourceRuntime").MusicServiceSource }): Promise<T> {
  return invokeMusicApi("getPlaylistTags", payload, () => electronAPI.getPlaylistTags<T>(payload));
}

export async function getTopPlaylists<T = any>(payload: {
  source: "kg" | "wy" | import("@/musicQuality/musicSourceRuntime").MusicServiceSource;
  categoryId?: string | number;
  cat?: string;
  order?: "hot" | "new";
  page?: number;
  pageSize?: number;
}): Promise<T> {
  return invokeMusicApi("getTopPlaylists", payload, () => electronAPI.getTopPlaylists<T>(payload));
}

export async function getTopSongs<T = any>(payload: { source: "kg" } = { source: "kg" }): Promise<T> {
  return invokeMusicApi("getTopSongs", payload, () => electronAPI.getTopSongs<T>(payload));
}

export async function getKgHotSearch<T = any>(): Promise<T> {
  return invokeMusicApi("getKgHotSearch", {}, () => electronAPI.getKgHotSearch() as Promise<T>);
}

export async function getWyPersonalizedPlaylists<T = any>(payload: { limit?: number } = {}): Promise<T> {
  return invokeMusicApi("getWyPersonalizedPlaylists", payload, () =>
    electronAPI.getWyPersonalizedPlaylists<T>(payload)
  );
}

export async function getWyPersonalizedNewSongs<T = any>(payload: { limit?: number } = {}): Promise<T> {
  return invokeMusicApi("getWyPersonalizedNewSongs", payload, () =>
    electronAPI.getWyPersonalizedNewSongs<T>(payload)
  );
}

export async function getKgDailyRecommend<T = any>(platform?: string): Promise<T> {
  return invokeMusicApi("getKgDailyRecommend", { platform }, () =>
    electronAPI.getKgDailyRecommend<T>(platform)
  );
}

export async function getHomeRecommendations<T = any>(forceRefresh = false): Promise<T> {
  return invokeMusicApi("getHomeRecommendations", { forceRefresh }, () =>
    electronAPI.getHomeRecommendations<T>(forceRefresh)
  );
}

export async function getPlaylistDetail<T = any>(payload: {
  source: "kg" | "wy";
  id: string;
  publicOnly?: boolean;
  forceRefresh?: boolean;
}): Promise<T> {
  return invokeMusicApi("getPlaylistDetail", payload, () => electronAPI.getPlaylistDetail<T>(payload));
}

export async function getPlaylistTracks<T = any>(payload: {
  source: "kg" | "wy" | import("@/musicQuality/musicSourceRuntime").MusicServiceSource;
  id: string;
  publicOnly?: boolean;
  expectedSessionKey?: string | null;
  forceRefresh?: boolean;
  offset?: number;
  page?: number;
  pageSize?: number;
}): Promise<T> {
  return invokeMusicApi("getPlaylistTracks", payload, () => electronAPI.getPlaylistTracks<T>(payload));
}

export async function getDynamicCover<T = any>(id: string | number): Promise<T> {
  const payload = { source: "wy" as const, id };
  return invokeMusicApi("getDynamicCover", payload, () => electronAPI.getDynamicCover<T>(payload));
}

export type PlayableUrlResolution = {
  url: string;
  qualityKey?: string;
  actualSource?: string;
  actualSongId?: string;
  isSwitched?: boolean;
  fromCache?: boolean;
  fromLocalFile?: boolean;
  noAvailableSource?: boolean;
  originExhausted?: boolean;
  message?: string;
  errorMessage?: string;
};

export type PlayableUrlRequestOptions = {
  listenTogetherActive?: boolean;
  triggerReason?: "initial" | "cdn_recovery" | "resumption" | "restore" | "manual_revert_original";
  excludedCandidates?: string[];
  forceOriginalSource?: boolean;
  allowFallback?: boolean;
  skipLocalFile?: boolean;
};

export async function resolvePlayableTrackByMusicApi(
  song: Song,
  qualityKey?: string,
  options?: PlayableUrlRequestOptions,
): Promise<PlayableUrlResolution> {
  const rawSong = toRaw(song);
  const musicServiceExtra = sanitizeMusicServiceExtra(rawSong.source, rawSong.musicServiceExtra);
  const payload = {
    source: rawSong.source,
    id: String(rawSong.id || ""),
    urlParam: rawSong.urlParam ? String(rawSong.urlParam) : undefined,
    filePath: rawSong.filePath ? String(rawSong.filePath) : undefined,
    qualityKey: qualityKey ? String(toRaw(qualityKey)) : undefined,
    name: rawSong.name ? String(rawSong.name) : undefined,
    singer: rawSong.singer ? String(rawSong.singer) : undefined,
    album: rawSong.album ? String(rawSong.album) : undefined,
    duration: typeof rawSong.duration === "number" ? rawSong.duration : undefined,
    durationMs: typeof rawSong.durationMs === "number" ? rawSong.durationMs : undefined,
    ...(options?.listenTogetherActive !== undefined
      ? { listenTogetherActive: Boolean(options.listenTogetherActive) }
      : {}),
    ...(options?.triggerReason ? { triggerReason: options.triggerReason } : {}),
    ...(options?.excludedCandidates?.length
      ? { excludedCandidates: [...options.excludedCandidates] }
      : {}),
    ...(options?.forceOriginalSource ? { forceOriginalSource: true } : {}),
    ...(options?.allowFallback !== undefined ? { allowFallback: Boolean(options.allowFallback) } : {}),
    ...(options?.skipLocalFile ? { skipLocalFile: true } : {}),
    ...(rawSong.kgMixSongId ? { kgMixSongId: String(rawSong.kgMixSongId) } : {}),
    ...(musicServiceExtra ? { musicServiceExtra } : {}),
  };
  try {
    const result = await electronAPI.resolvePlayableUrl(payload);
    if ("noAvailableSource" in result && result.noAvailableSource) {
      return {
        url: "",
        noAvailableSource: true,
        originExhausted: result.originExhausted === true,
        message: result.message || "该歌曲无可用源",
      };
    }
    if ("reason" in result) throw new GuestPlaybackQuotaError(result);
    if (!("url" in result)) return { url: "" };
    return {
      url: result.url || "",
      qualityKey: result.qualityKey,
      actualSource: result.actualSource,
      actualSongId: result.actualSongId,
      isSwitched: Boolean(result.isSwitched),
      fromCache: Boolean(result.fromCache),
      fromLocalFile: result.fromLocalFile === true,
    };
  } catch (error) {
    if (error instanceof GuestPlaybackQuotaError) throw error;
    void reportError(error, {
      scope: "music",
      action: "resolvePlayableUrl",
      songId: payload.id,
      source: payload.source,
      qualityKey: payload.qualityKey,
    });
    const rawMsg = error instanceof Error ? error.message : String(error ?? "");
    const cleanMsg = rawMsg
      .replace(/^Error invoking remote method '[^']+':\s*(?:Error:\s*)?/i, "")
      .trim();
    return { url: "", errorMessage: cleanMsg || undefined };
  }
}

export async function getPlayableUrlByMusicApi(
  song: Song,
  qualityKey?: string,
  onQuality?: (key?: string) => void,
  options?: PlayableUrlRequestOptions,
) {
  const resolved = await resolvePlayableTrackByMusicApi(song, qualityKey, options);
  onQuality?.(resolved.qualityKey);
  return resolved.url;
}

export async function getKgLiteSongQualities(
  song: Pick<Song, "id" | "urlParam" | "musicServiceExtra">,
): Promise<import("@/types/kgLite").KgLiteSongQualitiesDto> {
  const raw = toRaw(song);
  const hash = String(raw.urlParam || raw.id || "").trim();
  const extra = sanitizeMusicServiceExtra("kg-lite", raw.musicServiceExtra);
  const payload = {
    hash,
    ...(extra?.album_id ? { albumId: extra.album_id } : {}),
    ...(extra?.album_audio_id ? { albumAudioId: extra.album_audio_id } : {}),
  };
  return invokeMusicApi("getKgLiteSongQualities", payload, () =>
    electronAPI.getKgLiteSongQualities(payload),
  );
}

export async function fetchLyricsByMusicApi(song: Song) {
  if (/^pc:(kg|wy):/.test(song.id)) return {lrc:'',tlyric:'',romalrc:'',krc:''};
  const payload = {
    source: song.source,
    id: song.id,
    hash: song.urlParam,
    musicServiceExtra: sanitizeMusicServiceExtra(song.source, song.musicServiceExtra),
  };
  return invokeMusicApi("fetchLyrics", payload, () => electronAPI.fetchLyrics(payload));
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
