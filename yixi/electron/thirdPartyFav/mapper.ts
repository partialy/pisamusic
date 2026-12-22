import { createHash } from "node:crypto";
import type { Song } from "../../src/types/song";
import type { ThirdPartyFavoriteSource } from "../../src/types/thirdPartyFavorites";

export const REFRESH_INTERVAL_MS = 24 * 60 * 60 * 1000;
const AUDIO_EXT_RE = /\.(mp3|flac|m4a|wav|ogg|ape)$/i;
const QQ_MEDIA_MID_RE = /^[A-Za-z0-9]{10,32}$/;

export interface ThirdPartyFavoriteTrackDto {
  source?: string | null;
  id?: string | number | null;
  name?: string | null;
  singer?: string | null;
  album?: string | null;
  cover?: string | null;
  duration?: number | null;
  playback?: Record<string, unknown> | null;
}

export interface IndexedFavoriteSong {
  song: Song;
  sortOrder: number;
  fingerprint: string;
}

export interface ThirdPartyFavoriteDiffPlan {
  removedIds: string[];
  upsertedItems: IndexedFavoriteSong[];
  addedCount: number;
  removedCount: number;
  updatedCount: number;
  totalCount: number;
  listHash: string;
  changed: boolean;
}

export function shouldAutoRefresh(
  lastRefreshedAt: number,
  nowMs: number,
  intervalMs: number = REFRESH_INTERVAL_MS,
): boolean {
  return lastRefreshedAt <= 0 || nowMs - lastRefreshedAt >= intervalMs;
}

function scalarString(obj: Record<string, unknown> | null | undefined, key: string): string {
  if (!obj) return "";
  const val = obj[key];
  if (typeof val === "string") return val.trim();
  if (typeof val === "number" && Number.isFinite(val)) return String(val);
  return "";
}

function positiveLongString(obj: Record<string, unknown> | null | undefined, key: string): string | undefined {
  const s = scalarString(obj, key);
  if (!s) return undefined;
  return /^[1-9]\d{0,19}$/.test(s) ? s : undefined;
}

function isValidQqMediaMid(value: string): boolean {
  return QQ_MEDIA_MID_RE.test(value);
}

function buildQqAlbumCoverUrl(albumMid: string | undefined, size = 300): string {
  if (!albumMid || !isValidQqMediaMid(albumMid)) return "";
  return `https://y.gtimg.cn/music/photo_new/T002R${size}x${size}M000${albumMid}.jpg`;
}

function normalizeRemoteCover(raw: string | null | undefined): string {
  const trimmed = (raw ?? "").trim();
  if (!trimmed) return "";
  if (trimmed.startsWith("//")) return `https:${trimmed}`;
  return trimmed;
}

function normalizeTitleAndArtist(
  source: ThirdPartyFavoriteSource,
  rawName: string,
  rawSinger: string,
): { title: string; artist: string } {
  if (source !== "kg") {
    return { title: rawName, artist: rawSinger };
  }
  const stripped = rawName.replace(AUDIO_EXT_RE, "").trim();
  if (rawSinger) {
    const idx = stripped.indexOf(" - ");
    const cleanedTitle = idx >= 0 ? stripped.slice(idx + 3).trim() || stripped : stripped;
    return { title: cleanedTitle, artist: rawSinger };
  }
  const idx = stripped.indexOf(" - ");
  if (idx >= 0) {
    const parsedArtist = stripped.slice(0, idx).trim();
    const parsedTitle = stripped.slice(idx + 3).trim();
    return { title: parsedTitle || stripped, artist: parsedArtist };
  }
  return { title: stripped, artist: "" };
}

function buildQqExtra(songId: string, playback: Record<string, unknown> | null | undefined): Record<string, string> | undefined {
  const extra: Record<string, string> = {};
  const mid = scalarString(playback, "mid");
  const sid = scalarString(playback, "song_id");
  const mediaMid = scalarString(playback, "media_mid");
  const songType = scalarString(playback, "song_type");
  const albumMid = scalarString(playback, "album_mid");
  if (mid) extra.songmid = mid;
  if (sid) extra.song_id = sid;
  if (mediaMid) extra.media_mid = mediaMid;
  if (songType) extra.song_type = songType;
  if (albumMid) extra.album_mid = albumMid;
  if (!extra.songmid && isValidQqMediaMid(songId)) {
    extra.songmid = songId;
  }
  return Object.keys(extra).length > 0 ? extra : undefined;
}

export function mapDtoToSong(
  source: ThirdPartyFavoriteSource,
  dto: ThirdPartyFavoriteTrackDto,
): Song | null {
  const songId = dto.id !== undefined && dto.id !== null ? String(dto.id).trim() : "";
  if (!songId) return null;

  const rawName = (dto.name ?? "").trim();
  const rawSinger = (dto.singer ?? "").trim();
  const { title, artist } = normalizeTitleAndArtist(source, rawName, rawSinger);
  const album = (dto.album ?? "").trim();

  const durationMs = typeof dto.duration === "number" && Number.isFinite(dto.duration) && dto.duration > 0
    ? Math.round(dto.duration)
    : 0;

  const playback = dto.playback && typeof dto.playback === "object" ? dto.playback : null;
  const kgMixSongId = source === "kg" ? positiveLongString(playback, "album_audio_id") : undefined;
  const qqExtra = source === "qq" ? buildQqExtra(songId, playback) : undefined;

  const rawCover = normalizeRemoteCover(dto.cover);
  const cover = rawCover || (source === "qq" ? buildQqAlbumCoverUrl(qqExtra?.album_mid, 300) : "");

  const urlParam = source === "qq" ? (qqExtra?.songmid || songId) : songId;

  return {
    id: songId,
    urlParam,
    name: title || songId,
    singer: artist,
    album,
    cover,
    duration: durationMs,
    ...(durationMs > 0 ? { durationMs } : {}),
    source,
    playable: true,
    ...(qqExtra ? { musicServiceExtra: qqExtra } : {}),
    ...(kgMixSongId ? { kgMixSongId } : {}),
  };
}

function sha256(input: string): string {
  return createHash("sha256").update(input, "utf8").digest("hex");
}

export function songContentFingerprint(song: Song, sortOrder: number): string {
  const extra = song.musicServiceExtra
    ? Object.entries(song.musicServiceExtra)
        .sort(([a], [b]) => (a < b ? -1 : a > b ? 1 : 0))
        .map(([k, v]) => `${k}=${v}`)
        .join("&")
    : "";
  const payload = [
    song.id,
    song.name,
    song.singer,
    song.album || "",
    song.cover || "",
    song.duration || 0,
    song.durationMs ?? "",
    song.kgMixSongId ?? "",
    extra,
    sortOrder,
  ].join("|");
  return sha256(payload);
}

export function computeListHash(songs: Song[]): string {
  const lines = songs.map((song, index) => `${song.id}:${songContentFingerprint(song, index)}`);
  return sha256(lines.join("\n"));
}

export function computeDiff(oldSongs: Song[], newSongs: Song[]): ThirdPartyFavoriteDiffPlan {
  const oldFp = new Map<string, string>();
  oldSongs.forEach((song, index) => {
    oldFp.set(song.id, songContentFingerprint(song, index));
  });

  const newIds = new Set<string>();
  const upsertedItems: IndexedFavoriteSong[] = [];
  let addedCount = 0;
  let updatedCount = 0;

  newSongs.forEach((song, index) => {
    newIds.add(song.id);
    const nextFp = songContentFingerprint(song, index);
    const prevFp = oldFp.get(song.id);
    if (prevFp === undefined) {
      addedCount++;
      upsertedItems.push({ song, sortOrder: index, fingerprint: nextFp });
    } else if (prevFp !== nextFp) {
      updatedCount++;
      upsertedItems.push({ song, sortOrder: index, fingerprint: nextFp });
    }
  });

  const removedIds: string[] = [];
  for (const id of oldFp.keys()) {
    if (!newIds.has(id)) removedIds.push(id);
  }
  const removedCount = removedIds.length;

  return {
    removedIds,
    upsertedItems,
    addedCount,
    removedCount,
    updatedCount,
    totalCount: newSongs.length,
    listHash: computeListHash(newSongs),
    changed: addedCount > 0 || removedCount > 0 || updatedCount > 0,
  };
}
