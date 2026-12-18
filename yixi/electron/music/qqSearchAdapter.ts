import type { CanonicalMusicServiceTrack, MusicServicePlaylist } from "./musicServiceClient";
import { sanitizeMusicServiceExtra } from "../../src/musicQuality/musicSourceRuntime";
import { artistKey, createArtistRef, type ArtistRef } from "../../src/types/artist";

type JsonRecord = Record<string, unknown>;
function record(value: unknown): JsonRecord {
  return value && typeof value === "object" && !Array.isArray(value) ? value as JsonRecord : {};
}
function text(value: unknown): string {
  return typeof value === "string" ? value.trim().replace(/<\/?em>/gi, "") : "";
}
function numericId(value: unknown): string {
  const id = typeof value === "number" && Number.isSafeInteger(value) ? String(value) : text(value);
  return /^[0-9]{1,20}$/.test(id) && !/^0+$/.test(id) ? id : "";
}
function count(value: unknown): number | undefined {
  const n = typeof value === "number" ? value : typeof value === "string" && /^\d+$/.test(value) ? Number(value) : NaN;
  return Number.isSafeInteger(n) && n >= 0 ? n : undefined;
}

export function unwrapQqSearchData(response: unknown, field: "song" | "songlist"): unknown[] {
  const envelope = record(response);
  if (envelope.code !== 0) throw Object.assign(new Error(text(envelope.msg) || "QQ 搜索请求失败"), { code: envelope.code });
  const rows = record(envelope.data)[field];
  if (!Array.isArray(rows)) throw new Error("QQ 搜索响应格式无效");
  return rows;
}

export function mapQqSearchTrack(value: unknown): CanonicalMusicServiceTrack | null {
  const item = record(value), album = record(item.album), file = record(item.file);
  const id = text(item.mid), name = text(item.name) || text(item.title);
  if (!/^[A-Za-z0-9]{1,32}$/.test(id) || /^\d+$/.test(id) || !name) return null;
  const extra = sanitizeMusicServiceExtra("qq", {
    songmid: id, song_id: numericId(item.id), media_mid: file.media_mid,
    song_type: item.type, album_mid: album.mid,
  });
  const durationMs = (count(item.interval) ?? 0) * 1000;
  const albumMid = extra?.album_mid;
  const singerRows = Array.isArray(item.singer) ? item.singer : [];
  const artists: ArtistRef[] = [];
  const seenArtists = new Set<string>();
  for (const s of singerRows) {
    const rec = record(s);
    const ref = createArtistRef("qq", text(rec.mid), text(rec.name) || text(rec.title));
    if (ref && !seenArtists.has(artistKey(ref.source, ref.id))) {
      seenArtists.add(artistKey(ref.source, ref.id));
      artists.push(ref);
    }
  }
  return {
    id, source: "qq", urlParam: id, name,
    singer: singerRows.map(s => text(record(s).name)).filter(Boolean).join(" / "),
    album: text(album.name) || text(album.title),
    cover: albumMid ? "https://y.gtimg.cn/music/photo_new/T002R300x300M000" + albumMid + ".jpg" : "",
    duration: durationMs, durationMs, playable: true, musicServiceExtra: extra,
    ...(artists.length ? { artists } : {}),
  };
}

export function mapQqSearchPlaylist(value: unknown): MusicServicePlaylist | null {
  const item = record(value);
  const id = numericId(item.id) || numericId(item.dissid) || numericId(item.diss_id) || numericId(item.tid);
  const name = text(item.title) || text(item.name) || text(item.dissname) || text(item.dirName);
  if (!id || !name) return null;
  const cover = (text(item.picurl) || text(item.logo) || text(item.cover) || text(item.picUrl) || text(item.imgurl) || text(record(item.cover).default_url)).replace(/^\/\//, "https://").replace(/^http:\/\//, "https://");
  return {
    id, source: "qq", name, cover,
    creator: text(item.creator_nick) || text(item.nickname) || text(record(item.creator).nick) || text(record(item.creator).name),
    description: text(item.desc) || text(item.introduction),
    link: "https://y.qq.com/n/ryqq/playlist/" + id,
    track_count: count(item.songnum) ?? count(item.song_count) ?? count(item.songNum) ?? count(item.song_cnt) ?? count(item.song_num),
    play_count: count(item.listennum) ?? count(item.visitnum) ?? count(item.play_count) ?? count(item.playCnt) ?? count(item.play_cnt),
  };
}

export function unwrapQqData(response: unknown): JsonRecord {
  const envelope = record(response);
  if (envelope.code !== 0 || !envelope.data || typeof envelope.data !== "object" || Array.isArray(envelope.data)) {
    throw Object.assign(new Error(text(envelope.msg) || "QQ 接口响应无效"), { code: envelope.code });
  }
  return record(envelope.data);
}

/** 固定分页大小，重复页与不完整响应明确失败，避免部分歌单被误作完整结果。 */
export async function loadQqPlaylistPages(id: string, fetchPage: (page: number, size: number) => Promise<JsonRecord>) {
  const size = 100, maxPages = 200;
  const songs: CanonicalMusicServiceTrack[] = [], fingerprints = new Set<string>();
  let playlist: MusicServicePlaylist | null = null, total: number | undefined, rawCount = 0;
  for (let page = 1; page <= maxPages; page++) {
    const data = await fetchPage(page, size);
    if (!Array.isArray(data.songs)) throw new Error("QQ 歌单曲目响应无效");
    const info = record(data.info);
    const returnedId = info.id ?? info.dissid;
    if (returnedId != null && String(returnedId) !== id) throw new Error("QQ 歌单详情标识不匹配");
    if (page === 1) playlist = mapQqSearchPlaylist({ ...info, id }) ?? { id, source: "qq", name: id };
    const reported = count(data.total) ?? count(info.songnum);
    if (reported !== undefined) {
      if (total !== undefined && total !== reported) throw new Error("QQ 歌单曲目数量已变化，请刷新");
      total = reported;
    }
    const rows = data.songs;
    const mapped = rows.map(mapQqSearchTrack);
    if (mapped.some(row => row === null)) throw new Error("QQ 歌单曲目格式无效");
    const tracks = mapped as CanonicalMusicServiceTrack[];
    const signature = JSON.stringify(tracks.map(row => row.id));
    if (rows.length && fingerprints.has(signature)) throw new Error("QQ 歌单分页重复，请刷新");
    fingerprints.add(signature);
    songs.push(...tracks); rawCount += rows.length;
    if (total !== undefined && rawCount > total) throw new Error("QQ 歌单曲目数量异常");
    const explicitEnd = data.hasmore === 0 || data.hasmore === false;
    if (!rows.length || explicitEnd || rawCount === total || (total === undefined && data.hasmore == null && rows.length < size)) {
      if (total !== undefined && rawCount !== total) throw new Error("QQ 歌单未完整加载，请刷新");
      return { playlist: playlist!, songs };
    }
  }
  throw new Error("QQ 歌单超出安全分页上限");
}
