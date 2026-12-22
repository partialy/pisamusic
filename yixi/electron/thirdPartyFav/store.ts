import type { DatabaseSync } from "node:sqlite";
import type { Song } from "../../src/types/song";
import type {
  ThirdPartyFavoriteRefreshResult,
  ThirdPartyFavoriteSource,
} from "../../src/types/thirdPartyFavorites";
import { computeDiff } from "./mapper";

export interface ThirdPartyFavoriteMetaRow {
  cacheScope: string;
  source: ThirdPartyFavoriteSource;
  accountId: string;
  lastRefreshedAt: number;
  songCount: number;
  listHash: string;
}

export interface StoredThirdPartyFavoriteSnapshot {
  songs: Song[];
  lastRefreshedAt: number;
  hasSynced: boolean;
  accountId: string;
}

export class ThirdPartyFavoriteStore {
  private readonly db: DatabaseSync;

  constructor(db: DatabaseSync) {
    this.db = db;
  }

  readMeta(cacheScope: string, source: ThirdPartyFavoriteSource): ThirdPartyFavoriteMetaRow | null {
    const row = this.db
      .prepare(
        `SELECT cache_scope, source, account_id, last_refreshed_at, song_count, list_hash
         FROM third_party_favorite_meta
         WHERE cache_scope = ? AND source = ?`,
      )
      .get(cacheScope, source) as
      | {
          cache_scope: string;
          source: string;
          account_id: string;
          last_refreshed_at: number;
          song_count: number;
          list_hash: string;
        }
      | undefined;

    if (!row) return null;
    return {
      cacheScope: row.cache_scope,
      source: row.source as ThirdPartyFavoriteSource,
      accountId: row.account_id || "",
      lastRefreshedAt: Number(row.last_refreshed_at || 0),
      songCount: Number(row.song_count || 0),
      listHash: row.list_hash || "",
    };
  }

  readSnapshot(cacheScope: string, source: ThirdPartyFavoriteSource): StoredThirdPartyFavoriteSnapshot {
    const meta = this.readMeta(cacheScope, source);
    const rows = this.db
      .prepare(
        `SELECT payload_json
         FROM third_party_favorite_songs
         WHERE cache_scope = ? AND source = ?
         ORDER BY sort_order ASC`,
      )
      .all(cacheScope, source) as { payload_json: string }[];

    const songs: Song[] = [];
    for (const row of rows) {
      try {
        const parsed = JSON.parse(row.payload_json) as Song;
        if (parsed && typeof parsed.id === "string" && parsed.id) {
          songs.push(parsed);
        }
      } catch {
        // 忽略损坏单行，防止整页无法加载
      }
    }

    return {
      songs,
      lastRefreshedAt: meta?.lastRefreshedAt ?? 0,
      hasSynced: Boolean(meta && meta.lastRefreshedAt > 0),
      accountId: meta?.accountId ?? "",
    };
  }

  applyIncrementalUpdate(params: {
    cacheScope: string;
    source: ThirdPartyFavoriteSource;
    accountId: string;
    newSongs: Song[];
    refreshedAt: number;
  }): ThirdPartyFavoriteRefreshResult {
    const { cacheScope, source, accountId, newSongs, refreshedAt } = params;
    const existing = this.readSnapshot(cacheScope, source).songs;
    const diff = computeDiff(existing, newSongs);

    this.db.exec("BEGIN IMMEDIATE");
    try {
      // 清理同一平台下历史旧账号的残留 scope
      this.db
        .prepare(`DELETE FROM third_party_favorite_songs WHERE source = ? AND cache_scope <> ?`)
        .run(source, cacheScope);
      this.db
        .prepare(`DELETE FROM third_party_favorite_meta WHERE source = ? AND cache_scope <> ?`)
        .run(source, cacheScope);

      if (diff.removedIds.length > 0) {
        const delStmt = this.db.prepare(
          `DELETE FROM third_party_favorite_songs WHERE cache_scope = ? AND source = ? AND song_id = ?`,
        );
        for (const id of diff.removedIds) {
          delStmt.run(cacheScope, source, id);
        }
      }

      if (diff.upsertedItems.length > 0) {
        const upsertStmt = this.db.prepare(
          `INSERT INTO third_party_favorite_songs
           (cache_scope, source, song_id, sort_order, payload_json, content_fingerprint, updated_at)
           VALUES (?, ?, ?, ?, ?, ?, ?)
           ON CONFLICT(cache_scope, source, song_id) DO UPDATE SET
             sort_order = excluded.sort_order,
             payload_json = excluded.payload_json,
             content_fingerprint = excluded.content_fingerprint,
             updated_at = excluded.updated_at`,
        );
        for (const item of diff.upsertedItems) {
          upsertStmt.run(
            cacheScope,
            source,
            item.song.id,
            item.sortOrder,
            JSON.stringify(item.song),
            item.fingerprint,
            refreshedAt,
          );
        }
      }

      this.db
        .prepare(
          `INSERT INTO third_party_favorite_meta
           (cache_scope, source, account_id, last_refreshed_at, song_count, list_hash, updated_at)
           VALUES (?, ?, ?, ?, ?, ?, ?)
           ON CONFLICT(cache_scope, source) DO UPDATE SET
             account_id = excluded.account_id,
             last_refreshed_at = excluded.last_refreshed_at,
             song_count = excluded.song_count,
             list_hash = excluded.list_hash,
             updated_at = excluded.updated_at`,
        )
        .run(cacheScope, source, accountId, refreshedAt, diff.totalCount, diff.listHash, refreshedAt);

      this.db.exec("COMMIT");
    } catch (error) {
      this.db.exec("ROLLBACK");
      throw error;
    }

    return {
      addedCount: diff.addedCount,
      removedCount: diff.removedCount,
      updatedCount: diff.updatedCount,
      totalCount: diff.totalCount,
      changed: diff.changed,
    };
  }

  clearSource(source: ThirdPartyFavoriteSource): void {
    this.db.exec("BEGIN IMMEDIATE");
    try {
      this.db.prepare(`DELETE FROM third_party_favorite_songs WHERE source = ?`).run(source);
      this.db.prepare(`DELETE FROM third_party_favorite_meta WHERE source = ?`).run(source);
      this.db.exec("COMMIT");
    } catch (error) {
      this.db.exec("ROLLBACK");
      throw error;
    }
  }
}
