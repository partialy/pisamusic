import type { DatabaseSync } from "node:sqlite";

export function migratePlaybackSourceTraces(db: DatabaseSync) {
  db.exec(`
    CREATE TABLE IF NOT EXISTS playback_source_traces (
      trace_id TEXT PRIMARY KEY,
      occurred_at INTEGER NOT NULL,
      trigger_reason TEXT NOT NULL DEFAULT 'initial',
      policy_revision INTEGER NOT NULL DEFAULT 0,
      policy_mode TEXT NOT NULL DEFAULT 'prefer',
      entered_fallback INTEGER NOT NULL DEFAULT 0,
      skip_reason TEXT,
      try_order TEXT NOT NULL DEFAULT '',
      origin_source TEXT NOT NULL,
      origin_song_id TEXT NOT NULL,
      origin_title TEXT NOT NULL DEFAULT '',
      origin_artist TEXT NOT NULL DEFAULT '',
      origin_duration_sec INTEGER,
      origin_info_json TEXT NOT NULL DEFAULT '{}',
      kw_info_json TEXT,
      wy_info_json TEXT,
      qq_info_json TEXT,
      kg_info_json TEXT,
      extra_sources_json TEXT,
      final_outcome TEXT NOT NULL,
      actual_source TEXT,
      actual_song_id TEXT,
      actual_quality_key TEXT,
      is_switched INTEGER NOT NULL DEFAULT 0,
      from_match_cache INTEGER NOT NULL DEFAULT 0,
      from_physical_cache INTEGER NOT NULL DEFAULT 0,
      failed_stage TEXT,
      error_summary TEXT,
      total_duration_ms INTEGER NOT NULL DEFAULT 0,
      timeline_json TEXT NOT NULL DEFAULT '[]',
      is_uploaded INTEGER NOT NULL DEFAULT 0,
      uploaded_at INTEGER
    );

    CREATE INDEX IF NOT EXISTS idx_pst_occurred_at
      ON playback_source_traces(occurred_at DESC);

    CREATE INDEX IF NOT EXISTS idx_pst_upload_occurred
      ON playback_source_traces(is_uploaded, occurred_at ASC);

    CREATE TABLE IF NOT EXISTS playback_source_match_cache (
      cache_key TEXT PRIMARY KEY,
      origin_key TEXT NOT NULL,
      origin_meta_fp TEXT NOT NULL,
      target_source TEXT NOT NULL,
      route_fp TEXT NOT NULL,
      matcher_version INTEGER NOT NULL,
      params_fp TEXT NOT NULL,
      is_negative INTEGER NOT NULL DEFAULT 0,
      candidate_play_ref TEXT,
      candidate_extra_json TEXT,
      candidate_title TEXT,
      candidate_artist TEXT,
      candidate_duration_sec INTEGER,
      match_score REAL,
      actual_quality_key TEXT,
      actual_route_identity TEXT,
      expires_at INTEGER NOT NULL,
      last_accessed_at INTEGER NOT NULL,
      updated_at INTEGER NOT NULL
    );

    CREATE INDEX IF NOT EXISTS idx_psmc_origin
      ON playback_source_match_cache(origin_key, is_negative, updated_at DESC);

    CREATE INDEX IF NOT EXISTS idx_psmc_lru
      ON playback_source_match_cache(last_accessed_at ASC);
  `);
}
