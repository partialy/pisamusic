import type { DatabaseSync } from "node:sqlite";
import {
  createArtistRef,
  isArtistSource,
  isValidArtistId,
  type ArtistRef,
  type ArtistSource,
  type FavoriteArtistItem,
} from "../../src/types/artist";

type FavoriteArtistRow = {
  account_id: string;
  source: string;
  artist_id: string;
  name: string;
  avatar_url: string;
  created_at: number;
  updated_at: number;
};

function toFavoriteArtistItem(row: FavoriteArtistRow): FavoriteArtistItem | null {
  if (!isArtistSource(row.source) || !isValidArtistId(row.source, row.artist_id)) {
    return null;
  }
  return {
    source: row.source,
    artistId: row.artist_id,
    name: row.name,
    avatarUrl: row.avatar_url ?? "",
    createdAt: Number(row.created_at) || 0,
    updatedAt: Number(row.updated_at) || 0,
  };
}

/**
 * 本地收藏歌手仓库：严格按 account_id 隔离，纯本机 SQLite 存储，严禁写入 sync_outbox。
 */
export class FavoriteArtistRepository {
  private readonly db: DatabaseSync;
  readonly accountId: string;

  constructor(db: DatabaseSync, accountId: string) {
    this.db = db;
    this.accountId = typeof accountId === "string" ? accountId.trim() : "";
  }

  list(): FavoriteArtistItem[] {
    const rows = this.db
      .prepare(
        `SELECT account_id, source, artist_id, name, avatar_url, created_at, updated_at
         FROM favorite_artists
         WHERE account_id = ?
         ORDER BY updated_at DESC, source ASC, artist_id ASC`,
      )
      .all(this.accountId) as FavoriteArtistRow[];
    return rows
      .map(toFavoriteArtistItem)
      .filter((item): item is FavoriteArtistItem => item !== null);
  }

  contains(source: ArtistSource, artistId: string): boolean {
    if (!isArtistSource(source) || !isValidArtistId(source, artistId)) return false;
    const row = this.db
      .prepare(
        `SELECT 1 FROM favorite_artists
         WHERE account_id = ? AND source = ? AND artist_id = ?`,
      )
      .get(this.accountId, source, artistId.trim());
    return Boolean(row);
  }

  add(input: ArtistRef, now = Date.now()): FavoriteArtistItem {
    const ref = createArtistRef(input?.source, input?.id, input?.name, input?.avatarUrl);
    if (!ref) {
      throw new Error("收藏歌手需要合法的 KG/WY/QQ 音源、ID 与名称");
    }
    const ts = Number.isSafeInteger(now) && now > 0 ? now : Date.now();
    const avatarUrl = ref.avatarUrl ?? "";
    this.db
      .prepare(
        `INSERT INTO favorite_artists (
           account_id, source, artist_id, name, avatar_url, created_at, updated_at
         ) VALUES (?, ?, ?, ?, ?, ?, ?)
         ON CONFLICT(account_id, source, artist_id) DO UPDATE SET
           name = excluded.name,
           avatar_url = CASE
             WHEN excluded.avatar_url <> '' THEN excluded.avatar_url
             ELSE favorite_artists.avatar_url
           END,
           updated_at = excluded.updated_at`,
      )
      .run(this.accountId, ref.source, ref.id, ref.name, avatarUrl, ts, ts);

    const row = this.db
      .prepare(
        `SELECT account_id, source, artist_id, name, avatar_url, created_at, updated_at
         FROM favorite_artists
         WHERE account_id = ? AND source = ? AND artist_id = ?`,
      )
      .get(this.accountId, ref.source, ref.id) as FavoriteArtistRow | undefined;
    const item = row ? toFavoriteArtistItem(row) : null;
    if (!item) throw new Error("保存收藏歌手失败");
    return item;
  }

  remove(source: ArtistSource, artistId: string): boolean {
    if (!isArtistSource(source) || !isValidArtistId(source, artistId)) return false;
    const result = this.db
      .prepare(
        `DELETE FROM favorite_artists
         WHERE account_id = ? AND source = ? AND artist_id = ?`,
      )
      .run(this.accountId, source, artistId.trim());
    return Number(result.changes) > 0;
  }

  toggle(input: ArtistRef, now = Date.now()): { collected: boolean; item: FavoriteArtistItem | null } {
    const ref = createArtistRef(input?.source, input?.id, input?.name, input?.avatarUrl);
    if (!ref) {
      throw new Error("收藏歌手需要合法的 KG/WY/QQ 音源、ID 与名称");
    }
    if (this.contains(ref.source, ref.id)) {
      this.remove(ref.source, ref.id);
      return { collected: false, item: null };
    }
    return { collected: true, item: this.add(ref, now) };
  }
}
