import type { DatabaseSync } from "node:sqlite";

/** V15：新增三方红心收藏只读镜像表，按 cache_scope + source 隔离，不参与云同步。 */
export function migrateThirdPartyFavorites(db: DatabaseSync) {
  db.exec(`
    CREATE TABLE IF NOT EXISTS third_party_favorite_songs (
      cache_scope TEXT NOT NULL,
      source TEXT NOT NULL,
      song_id TEXT NOT NULL,
      sort_order INTEGER NOT NULL,
      payload_json TEXT NOT NULL,
      content_fingerprint TEXT NOT NULL,
      updated_at INTEGER NOT NULL,
      PRIMARY KEY (cache_scope, source, song_id)
    );
    CREATE INDEX IF NOT EXISTS idx_tp_fav_songs_scope_order
      ON third_party_favorite_songs (cache_scope, source, sort_order);

    CREATE TABLE IF NOT EXISTS third_party_favorite_meta (
      cache_scope TEXT NOT NULL,
      source TEXT NOT NULL,
      account_id TEXT NOT NULL DEFAULT '',
      last_refreshed_at INTEGER NOT NULL DEFAULT 0,
      song_count INTEGER NOT NULL DEFAULT 0,
      list_hash TEXT NOT NULL DEFAULT '',
      updated_at INTEGER NOT NULL DEFAULT 0,
      PRIMARY KEY (cache_scope, source)
    );
  `);

  db.prepare(
    `INSERT INTO schema_migrations (version, name, applied_at)
     VALUES (15, 'third party favorite songs mirror', ?)
     ON CONFLICT(version) DO NOTHING`,
  ).run(new Date().toISOString());
}
