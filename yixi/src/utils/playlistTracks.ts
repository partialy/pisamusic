import { listMinePlaylistSongs } from "@/utils/api/mineLibraryAPI";
import type { CommonPlaylist, Song } from "@/types/song";
import { getPlaylistDetail, getPlaylistTracks } from "@/utils/api/musicAPI";
import { convertor } from "@/utils/convertor";
import { traversePlaylistPages, type PageResult } from "@/playlist/playlistPaging";
import { PLAYLIST_ACCOUNT_LOAD_FAILED } from "@/playlist/playlistLoadError";

/**
 * 根据歌单总曲目数动态计算单页/单批拉取大小。
 * 目标是将全量加载平摊为约 3 批次，并强制限制在 [50, 200] 黄金性能区间内：
 * - 小于等于 150 首时单批 50；
 * - 301 首时单批 Math.ceil(301 / 3) = 101；
 * - 大于等于 600 首时单批 200。
 */
export function resolveDynamicBatchSize(totalCount: number): number {
  if (!Number.isFinite(totalCount) || totalCount <= 0) return 50;
  return Math.min(200, Math.max(50, Math.ceil(totalCount / 3)));
}

import { isMusicServiceSource } from "@/musicQuality/musicSourceRuntime";
import electronAPI from "@/utils/electron";
type SupportedPlaylistSource = "kg" | "wy" | "local";
type NetworkPlaylistSource = Exclude<SupportedPlaylistSource, "local">;

export async function fetchAllPlaylistTracks(playlist: CommonPlaylist, publicOnly = false): Promise<Song[]> {
  if (isMusicServiceSource(playlist.source)) {
    const result = await getPlaylistTracks<{ items: Song[] }>({ source: playlist.source, id: playlist.id });
    return result.items;
  }
  const source = assertSupportedSource(playlist.source);
  if (source === "local") {
    return listMinePlaylistSongs(playlist.id);
  }

  const sessionKey = source === "wy" ? await electronAPI.getPlaylistSessionKey("wy") : undefined;
  const total = await fetchPlaylistTotal(playlist, source, publicOnly);
  const result = await traversePlaylistPages({
    pageSize: resolveDynamicBatchSize(total),
    fetchPage: (offset, size) => fetchPlaylistTrackPageResult(playlist.id, source, offset, size, false, publicOnly, sessionKey),
    key: song => song.source === source && song.id ? source + ":" + song.id : undefined,
  });
  if (result.warning) window.$message.warning(source === "wy" ? PLAYLIST_ACCOUNT_LOAD_FAILED : "部分曲目读取失败，仍可使用已加载歌曲");
  return result.items;
}

function assertSupportedSource(source: CommonPlaylist["source"]): SupportedPlaylistSource {
  if (source === "kg" || source === "wy" || source === "local") return source;
  throw new Error("暂不支持该来源歌单播放");
}

async function fetchPlaylistTotal(playlist: CommonPlaylist, source: NetworkPlaylistSource, publicOnly: boolean) {
  try {
    const detail: any = await getPlaylistDetail({
      source,
      id: playlist.id,
      publicOnly,
    });

    if (source === "wy") {
      return toPositiveNumber(detail?.playlist?.trackCount) || toPositiveNumber(playlist.song_count);
    }

    return toPositiveNumber(detail?.data?.[0]?.count) || toPositiveNumber(playlist.song_count);
  } catch {
    return toPositiveNumber(playlist.song_count);
  }
}

export async function fetchPlaylistTrackPage(
  id: string,
  source: NetworkPlaylistSource,
  offset: number,
  pageSize: number
): Promise<Song[]> {
  return (await fetchPlaylistTrackPageResult(id, source, offset, pageSize)).items;
}

export async function fetchPlaylistTrackPageResult(
  id: string, source: NetworkPlaylistSource, offset: number, pageSize: number,
  forceRefresh = false, publicOnly = false, expectedSessionKey?: string | null,
): Promise<PageResult<Song>> {
  const res: any = await getPlaylistTracks({
    source,
    id,
    offset,
    pageSize,
    forceRefresh,
    publicOnly,
    expectedSessionKey,
  });

  const kgData = source === "kg" ? res?.data : undefined;
  const raw = source === "wy" ? res?.songs : (Array.isArray(kgData?.songs) ? kgData.songs : kgData?.info);
  if (!Array.isArray(raw) || (source === "wy" && res.code != null && res.code !== 200)) throw new Error("歌单曲目响应无效");
  if (source === "kg") {
    if (res.status !== 1 || res.error_code !== 0) throw new Error("歌单曲目响应无效");
    const responseOffset = kgData.begin_idx ?? (kgData.page == null ? offset : (kgData.page - 1) * pageSize);
    if (responseOffset !== offset) throw new Error("歌单曲目分页位置异常");
  }
  const items: Song[] = [];
  for (const row of raw) {
    if (!row || typeof row !== "object") continue;
    try {
      const song = source === "wy" ? convertor.WY.convertPlaylistSong(row) : convertor.KG.convertKGPlaylistSong(row);
      if (song?.id && song.source === source) items.push(song);
    } catch { /* 跳过无法识别的单条曲目，不改变原始游标 */ }
  }
  const count = kgData?.count;
  const totalHint = Number.isSafeInteger(count) && count >= 0 ? count : undefined;
  return {
    items,
    rawCount: raw.length,
    fingerprint: JSON.stringify(raw.map(row => source === "wy" ? row?.id : row?.hash || row?.fileid)),
    totalHint,
  };
}

function toPositiveNumber(value: unknown) {
  const count = Number(value);
  return Number.isFinite(count) && count > 0 ? count : 0;
}
