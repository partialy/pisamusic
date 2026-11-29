export const MUSIC_LINK_CACHE_SQL = `
CREATE TABLE IF NOT EXISTS music_link_cache (
    cache_key TEXT PRIMARY KEY,
    response_json TEXT NOT NULL,
    fetched_at INTEGER NOT NULL,
    accessed_at INTEGER NOT NULL
);
CREATE INDEX IF NOT EXISTS idx_music_link_cache_accessed ON music_link_cache (accessed_at, cache_key);
CREATE TABLE IF NOT EXISTS music_link_cache_stats (
    cache_key TEXT PRIMARY KEY,
    source TEXT NOT NULL,
    song_id TEXT NOT NULL,
    variant TEXT NOT NULL,
    quality TEXT NOT NULL,
    requests INTEGER NOT NULL,
    hits INTEGER NOT NULL
);
CREATE INDEX IF NOT EXISTS idx_music_link_cache_stats_hits ON music_link_cache_stats (hits, cache_key);
CREATE TABLE IF NOT EXISTS music_download_plans (
    plan_key TEXT PRIMARY KEY,
    manifest_json TEXT NOT NULL,
    issued_json TEXT NOT NULL,
    created_at INTEGER NOT NULL
);
CREATE TABLE IF NOT EXISTS music_link_cache_stats_hourly (
    hour_bucket INTEGER NOT NULL,
    source TEXT NOT NULL,
    requests INTEGER NOT NULL,
    hits INTEGER NOT NULL,
    PRIMARY KEY (hour_bucket, source)
);
CREATE INDEX IF NOT EXISTS idx_music_link_cache_stats_hourly_bucket ON music_link_cache_stats_hourly (hour_bucket);
`;
