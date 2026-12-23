import type { CommonPlaylist, Song } from "@/types/song";
import { getPlaylistDetail, getPlaylistTracks } from "@/utils/api/musicAPI";
import { convertor } from "@/utils/convertor";
import { fetchPlaylistTrackPageResult, resolveDynamicBatchSize } from "@/utils/playlistTracks";
import { traversePlaylistPages } from "./playlistPaging";
import { PLAYLIST_ACCOUNT_LOAD_FAILED } from "./playlistLoadError";
import { isMusicServiceSource } from "@/musicQuality/musicSourceRuntime";
import electronAPI from "@/utils/electron";
type Source = Exclude<CommonPlaylist["source"], "local">;
type LoadOptions = { signal?: AbortSignal; onProgress?: (loaded: number, total: number) => void; fallback?: CommonPlaylist };
function checkCancelled(signal?: AbortSignal) { if (signal?.aborted) throw new DOMException("已取消加载", "AbortError"); }
export async function loadOnlinePlaylist(source: Source, id: string, options: LoadOptions = {}): Promise<{ playlist: CommonPlaylist; songs: Song[]; warning?: string }> {
  checkCancelled(options.signal);
  if (isMusicServiceSource(source)) {
    const result = await getPlaylistTracks<{ items: Song[] }>({ source, id });
    checkCancelled(options.signal);
    const songs = result.items.filter(song => song.source === source && song.id);
    const playlist = options.fallback;
    if (!playlist || playlist.source !== source || playlist.id !== id) throw new Error("歌单身份不匹配");
    options.onProgress?.(songs.length, songs.length);
    return { playlist: { ...playlist, song_count: songs.length }, songs };
  }
  const sessionKey = source === "wy" ? await electronAPI.getPlaylistSessionKey("wy") : undefined;
  const response = await getPlaylistDetail({ source, id }).catch(error => {
    if (source === "wy") throw new Error(PLAYLIST_ACCOUNT_LOAD_FAILED);
    throw error;
  });
  checkCancelled(options.signal);
  const raw = source === "wy" ? response?.playlist : response?.data?.[0];
  if (!raw || String(source === "wy" ? raw.id : raw.global_collection_id) !== id) {
    throw new Error(source === "wy" ? PLAYLIST_ACCOUNT_LOAD_FAILED : "歌单身份不匹配");
  }
  const playlist = source === "wy" ? convertor.WY.convertWYPlaylist(raw) : convertor.KG.convertKGPlaylist(raw, "detail");
  const count = Number(source === "wy" ? raw.trackCount : raw.count) || 0;
  let totalHint = count;
  const result = await traversePlaylistPages({
    pageSize: resolveDynamicBatchSize(count),
    fetchPage: async (offset, size) => {
      const result = await fetchPlaylistTrackPageResult(id, source, offset, size, false, false, sessionKey);
      totalHint = result.totalHint ?? totalHint;
      return result;
    },
    key: song => song.id && song.source === source ? source + ":" + song.id : undefined,
    signal: options.signal,
    onPage: (_items, read) => options.onProgress?.(read, Math.max(totalHint, read)),
  });
  checkCancelled(options.signal);
  return { playlist: { ...playlist, song_count: result.items.length }, songs: result.items, warning: result.warning };
}
