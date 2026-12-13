// yixi Song 与一起听协议歌曲的映射。
// 约束：不向房间发送本地 filePath 与真实播放 URL；接收远端歌曲后由本端自行取链播放。

import { LISTEN_TOGETHER_ALLOWED_SOURCES, sanitizeMusicServiceExtra } from "../musicQuality/musicSourceRuntime";
import type { Song } from "../types/song";
import type {
  ListenTogetherSong,
  ListenTogetherSongRef,
  ListenTogetherSongSource,
} from "../types/listenTogether";

/** 服务端要求 name/singer 非空，空值用占位文案兜底（仅影响展示，不影响歌曲身份） */
const FALLBACK_SONG_NAME = "未知歌曲";
const FALLBACK_SINGER = "未知歌手";
const KG_LITE_FILE_HASH = /^[a-f0-9]{32}$/i;

function isProtocolSongSource(source: string): source is ListenTogetherSongSource {
  return (LISTEN_TOGETHER_ALLOWED_SOURCES as readonly string[]).includes(source);
}

function assertProtocolSongSource(source: string): ListenTogetherSongSource {
  if (isProtocolSongSource(source)) return source;
  throw new Error(`当前音源 ${source} 不支持一起听`);
}

/** 是否允许进入一起听房间：必须有 id，且为一起听协议支持且未停用的非本地歌曲 */
export function canShareSong(song: Pick<Song, "id" | "source" | "playable"> | null | undefined): boolean {
  if (!song || !song.id || /^pc:(kg|wy):/.test(song.id)) return false;
  if (song.source === "kg-lite" && !KG_LITE_FILE_HASH.test(song.id)) return false;
  return (
    song.source !== "local"
    && (LISTEN_TOGETHER_ALLOWED_SOURCES as readonly string[]).includes(song.source)
    && song.playable !== false
  );
}

/**
 * yixi Song → 协议歌曲。
 * url 固定发空字符串（避免传播短期/账号相关播放地址），不携带 filePath。
 */
export function toListenTogetherSong(song: Song): ListenTogetherSong {
  if (/^pc:(kg|wy):/.test(song.id)) throw new Error('私人云盘不支持一起听');
  const source = assertProtocolSongSource(song.source);
  if (source === "kg-lite" && !KG_LITE_FILE_HASH.test(song.id)) throw new Error("酷狗概念版歌曲标识无效");
  return {
    id: song.id,
    source,
    urlParam: source === "kg" || source === "wy" || source === "kw" ? song.urlParam || song.id : song.id,
    name: song.name || FALLBACK_SONG_NAME,
    singer: song.singer || FALLBACK_SINGER,
    album: song.album || "",
    cover: song.cover || "",
    ...(song.coverSize ? { coverSize: { ...song.coverSize } } : {}),
    url: "",
    duration: Math.max(0, Math.floor((source === "kg-lite" ? song.durationMs ?? song.duration : song.duration) || 0)),
    ...(typeof song.vip === "boolean" ? { vip: song.vip } : {}),
    ...(song.size ? { size: { ...song.size } } : {}),
    musicServiceExtra: sanitizeMusicServiceExtra(source, song.musicServiceExtra),
  };
}

/**
 * 协议歌曲 → yixi Song。
 * 不信任远端 url（置空，播放时经现有取链逻辑获取本端可播地址），不还原 filePath。
 */
export function fromListenTogetherSong(remote: ListenTogetherSong): Song {
  if (remote.source === "kg-lite" && !KG_LITE_FILE_HASH.test(remote.id)) throw new Error("酷狗概念版歌曲标识无效");
  const duration = Math.max(0, Math.floor(remote.duration || 0));
  return {
    id: remote.id,
    source: assertProtocolSongSource(remote.source),
    urlParam: remote.source === "kg" || remote.source === "wy" || remote.source === "kw" ? remote.urlParam || remote.id : remote.id,
    name: remote.name,
    singer: remote.singer,
    album: remote.album || "",
    cover: remote.cover || "",
    ...(remote.coverSize ? { coverSize: { ...remote.coverSize } } : {}),
    url: "",
    duration,
    ...(remote.source === "kg-lite" && duration > 0 ? { durationMs: duration } : {}),
    ...(typeof remote.vip === "boolean" ? { vip: remote.vip } : {}),
    ...(remote.size ? { size: { ...remote.size } } : {}),
    musicServiceExtra: sanitizeMusicServiceExtra(remote.source, remote.musicServiceExtra),
  };
}

export function songRefOf(
  song: Pick<Song, "source" | "id"> | Pick<ListenTogetherSong, "source" | "id">,
): ListenTogetherSongRef {
  return { source: assertProtocolSongSource(song.source), id: song.id };
}

export function sameSongRef(
  a: ListenTogetherSongRef | null | undefined,
  b: ListenTogetherSongRef | null | undefined,
): boolean {
  if (!a || !b) return false;
  return a.source.toLowerCase() === b.source.toLowerCase() && a.id === b.id;
}

/** 队列/播放器通用歌曲键：source:id */
export function songKeyOf(song: Pick<Song, "source" | "id">): string {
  return `${song.source}:${song.id}`;
}

/** 协议歌曲再净化：转发/落队列时不携带任何播放 URL */
export function sanitizeProtocolSong(song: ListenTogetherSong): ListenTogetherSong {
  return toListenTogetherSong(fromListenTogetherSong(song));
}
