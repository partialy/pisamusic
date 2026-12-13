import type { DatabaseSync } from "node:sqlite";

export function migrateLocalLyricMatches(db: DatabaseSync) {
  db.exec(`
    CREATE TABLE IF NOT EXISTS local_lyric_match (
      song_key TEXT PRIMARY KEY NOT NULL,
      file_path_norm TEXT NOT NULL UNIQUE,
      source_type TEXT NOT NULL,
      source_song_id TEXT NOT NULL,
      source_song_name TEXT NOT NULL DEFAULT '',
      source_artist TEXT NOT NULL DEFAULT '',
      source_duration_ms INTEGER,
      krc TEXT NOT NULL DEFAULT '',
      lrc TEXT NOT NULL DEFAULT '',
      tlyric TEXT NOT NULL DEFAULT '',
      romalrc TEXT NOT NULL DEFAULT '',
      ytlrc TEXT NOT NULL DEFAULT '',
      yromalrc TEXT NOT NULL DEFAULT '',
      updated_at TEXT NOT NULL
    );
  `);
  db.prepare("INSERT INTO schema_migrations (version, name, applied_at) VALUES (13, 'local manual lyric match', ?) ON CONFLICT(version) DO NOTHING").run(new Date().toISOString());
  db.exec(`
    CREATE TABLE IF NOT EXISTS online_lyric_match (
      song_source TEXT NOT NULL,
      song_id TEXT NOT NULL,
      source_type TEXT NOT NULL,
      source_song_id TEXT NOT NULL,
      lyrics_json TEXT NOT NULL,
      updated_at TEXT NOT NULL,
      PRIMARY KEY (song_source, song_id)
    );
  `);
  db.prepare("INSERT INTO schema_migrations (version, name, applied_at) VALUES (14, 'online manual lyric match', ?) ON CONFLICT(version) DO NOTHING").run(new Date().toISOString());
}
