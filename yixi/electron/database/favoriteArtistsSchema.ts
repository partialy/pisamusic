import type { DatabaseSync } from "node:sqlite";

/** V12：新增本机收藏歌手表 favorite_artists，按 account_id 隔离，纯本机持久化，不参与云同步。 */
export function migrateFavoriteArtists(db: DatabaseSync) {
  db.exec(`
    CREATE TABLE IF NOT EXISTS favorite_artists (
      account_id TEXT NOT NULL DEFAULT '',
      source TEXT NOT NULL,
      artist_id TEXT NOT NULL,
      name TEXT NOT NULL,
      avatar_url TEXT NOT NULL DEFAULT '',
      created_at INTEGER NOT NULL,
      updated_at INTEGER NOT NULL,
      PRIMARY KEY(account_id, source, artist_id)
    );
    CREATE INDEX IF NOT EXISTS idx_favorite_artists_account_time
      ON favorite_artists(account_id, updated_at DESC);
  `);

  db.prepare(
    `INSERT INTO schema_migrations (version, name, applied_at)
     VALUES (12, 'local favorite artists schema', ?)
     ON CONFLICT(version) DO NOTHING`,
  ).run(new Date().toISOString());
}
