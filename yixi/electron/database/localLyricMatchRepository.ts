import type { DatabaseSync } from "node:sqlite";
import { lyricPreview } from "../../src/lyricMatch/lyricMatchPolicy";
import { LOCAL_LYRIC_SOURCES, type LocalLyricPayload, type SaveLocalLyricMatchPayload } from "../../src/types/localLyricMatch";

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
    if (!LOCAL_LYRIC_SOURCES.includes(input.sourceType) || typeof input.sourceSongId !== "string" || !input.sourceSongId.trim() || input.sourceSongId.length > 512) throw new Error("歌词来源无效");
    const lyric = normalizeLocalLyric(input.lyrics);
    if (!lyricPreview(lyric)) throw new Error("歌词正文无效");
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
}
