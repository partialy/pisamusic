import type { CanonicalMusicServiceTrack, MusicServicePlaylist } from "./musicServiceClient";
import { sanitizeMusicServiceExtra } from "../../src/musicQuality/musicSourceRuntime";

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
  if (envelope.code !== 0) throw new Error(text(envelope.msg) || "QQ 搜索请求失败");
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
  return {
    id, source: "qq", urlParam: id, name,
    singer: Array.isArray(item.singer) ? item.singer.map(s => text(record(s).name)).filter(Boolean).join(" / ") : "",
    album: text(album.name) || text(album.title),
    cover: albumMid ? "https://y.gtimg.cn/music/photo_new/T002R300x300M000" + albumMid + ".jpg" : "",
    duration: durationMs, durationMs, playable: true, musicServiceExtra: extra,
  };
}

export function mapQqSearchPlaylist(value: unknown): MusicServicePlaylist | null {
  const item = record(value);
  const id = numericId(item.id) || numericId(item.dissid) || numericId(item.diss_id) || numericId(item.tid);
  const name = text(item.title) || text(item.name);
  if (!id || !name) return null;
  const cover = (text(item.picurl) || text(item.cover)).replace(/^\/\//, "https://").replace(/^http:\/\//, "https://");
  return {
    id, source: "qq", name, cover,
    creator: text(item.creator_nick) || text(item.nickname) || text(record(item.creator).nick),
    description: text(item.desc) || text(item.introduction),
    link: "https://y.qq.com/n/ryqq/playlist/" + id,
    track_count: count(item.songnum) ?? count(item.song_count),
    play_count: count(item.listennum) ?? count(item.play_count),
  };
}
