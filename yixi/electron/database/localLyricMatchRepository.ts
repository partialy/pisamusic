import type { DatabaseSync } from "node:sqlite";
import { lyricPreview } from "../../src/lyricMatch/lyricMatchPolicy";
import { ALL_SONG_SOURCES, type AllSongSource } from "../../src/musicQuality/musicSourceRuntime";
import {
  LOCAL_LYRIC_SOURCES,
  type LocalLyricPayload,
  type LocalLyricSource,
  type OnlineLyricMatch,
  type OnlineLyricTarget,
  type SaveLocalLyricMatchPayload,
  type SaveOnlineLyricMatchPayload,
} from "../../src/types/localLyricMatch";

const fields = ["krc", "lrc", "tlyric", "romalrc", "ytlrc", "yromalrc"] as const;
export function normalizeLocalLyric(value: unknown): Required<LocalLyricPayload> {
  if (!value || typeof value !== "object") throw new Error("歌词数据无效");
  const obj = value as Record<string, unknown>;
  const lyric = Object.fromEntries(fields.map(key => {
    const part = obj[key];
    if (part !== undefined && typeof part !== "string") throw new Error("歌词格式无效");
    return [key, part ?? ""];
  })) as Required<LocalLyricPayload>;
  if ((!lyric.krc.trim() && !lyric.lrc.trim()) || fields.reduce((n, key) => n + Buffer.byteLength(lyric[key], "utf8"), 0) > 4 * 1024 * 1024) {
    throw new Error("歌词为空或超过4MiB");
  }
  return lyric;
}

function validateCandidate(input: SaveLocalLyricMatchPayload) {
  if (!LOCAL_LYRIC_SOURCES.includes(input.sourceType) || typeof input.sourceSongId !== "string" || !input.sourceSongId.trim() || input.sourceSongId.length > 512) throw new Error("歌词来源无效");
  const lyric = normalizeLocalLyric(input.lyrics);
  if (!lyricPreview(lyric)) throw new Error("歌词正文无效");
  return lyric;
}

function validateOnlineTarget(target: { source: AllSongSource; id: string }) {
  if (!target || target.source === "local" || !ALL_SONG_SOURCES.includes(target.source) ||
      typeof target.id !== "string" || !target.id.trim() || target.id.length > 512) {
    throw new Error("在线歌曲标识无效");
  }
}

export class LocalLyricMatchRepository {
  private readonly db: DatabaseSync;
  constructor(db: DatabaseSync) { this.db = db; }

  find(songKey: string, pathNorm: string): Required<LocalLyricPayload> | null {
    const row = this.db.prepare("SELECT krc,lrc,tlyric,romalrc,ytlrc,yromalrc FROM local_lyric_match WHERE song_key = ? OR file_path_norm = ? ORDER BY CASE WHEN song_key = ? THEN 0 ELSE 1 END LIMIT 1").get(songKey, pathNorm, songKey);
    if (!row) return null;
    try { return normalizeLocalLyric(row); } catch { return null; }
  }

  listKeys() {
    const rows = this.db.prepare("SELECT song_key,file_path_norm FROM local_lyric_match").all() as {song_key:string;file_path_norm:string}[];
    return { songKeys: rows.map(row => row.song_key), filePaths: rows.map(row => row.file_path_norm) };
  }

  save(songKey: string, pathNorm: string, input: SaveLocalLyricMatchPayload) {
    const lyric = validateCandidate(input);
    const name = typeof input.sourceSongName === "string" ? input.sourceSongName.slice(0,512) : "";
    const artist = typeof input.sourceArtist === "string" ? input.sourceArtist.slice(0,512) : "";
    const duration = typeof input.sourceDurationMs === "number" && Number.isFinite(input.sourceDurationMs) && input.sourceDurationMs > 0 ? Math.round(input.sourceDurationMs) : null;
    this.db.exec("SAVEPOINT local_lyric_match_write");
    try {
      this.db.prepare("DELETE FROM local_lyric_match WHERE file_path_norm = ? OR song_key = ?").run(pathNorm,songKey);
      this.db.prepare("INSERT INTO local_lyric_match (song_key,file_path_norm,source_type,source_song_id,source_song_name,source_artist,source_duration_ms,krc,lrc,tlyric,romalrc,ytlrc,yromalrc,updated_at) VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?)")
        .run(songKey,pathNorm,input.sourceType,input.sourceSongId,name,artist,duration,lyric.krc,lyric.lrc,lyric.tlyric,lyric.romalrc,lyric.ytlrc,lyric.yromalrc,new Date().toISOString());
      this.db.exec("RELEASE local_lyric_match_write");
    } catch (error) {
      this.db.exec("ROLLBACK TO local_lyric_match_write; RELEASE local_lyric_match_write");
      throw error;
    }
    return { saved: true, songKey, filePathNorm: pathNorm };
  }

  remove(songKey: string, pathNorm: string) {
    return { removed: Number(this.db.prepare("DELETE FROM local_lyric_match WHERE song_key = ? OR file_path_norm = ?").run(songKey,pathNorm).changes) > 0 };
  }

  findOnline(target: OnlineLyricTarget): OnlineLyricMatch | null {
    validateOnlineTarget(target);
    const row = this.db.prepare(`SELECT source_type, lyrics_json FROM online_lyric_match
      WHERE song_source = ? AND song_id = ?`).get(target.source, target.id) as { source_type: LocalLyricSource; lyrics_json: string } | undefined;
    if (!row || !LOCAL_LYRIC_SOURCES.includes(row.source_type)) return null;
    try {
      return { sourceType: row.source_type, lyrics: normalizeLocalLyric(JSON.parse(row.lyrics_json)) };
    } catch {
      return null;
    }
  }

  saveOnline(input: SaveOnlineLyricMatchPayload) {
    validateOnlineTarget(input);
    const lyric = validateCandidate(input);
    this.db.prepare(`INSERT INTO online_lyric_match (song_source, song_id, source_type, source_song_id, lyrics_json, updated_at)
      VALUES (?, ?, ?, ?, ?, ?) ON CONFLICT (song_source, song_id) DO UPDATE SET
      source_type = excluded.source_type, source_song_id = excluded.source_song_id,
      lyrics_json = excluded.lyrics_json, updated_at = excluded.updated_at`)
      .run(input.source, input.id, input.sourceType, input.sourceSongId, JSON.stringify(lyric), new Date().toISOString());
  }

  removeOnline(target: OnlineLyricTarget) {
    validateOnlineTarget(target);
    return { removed: Number(this.db.prepare("DELETE FROM online_lyric_match WHERE song_source = ? AND song_id = ?")
      .run(target.source, target.id).changes) > 0 };
  }
}
