export const STORAGE_UPLOAD_TABLE = "storage_upload_sessions";
export const CLOUD_DELETION_TABLE = "cloud_music_deletions";

export const SQLITE_STORAGE_UPLOAD_SQL = [
  "CREATE TABLE IF NOT EXISTS storage_upload_sessions (id TEXT PRIMARY KEY NOT NULL, owner TEXT NOT NULL, context_key TEXT NOT NULL, provider TEXT NOT NULL, bucket TEXT NOT NULL, object_key TEXT NOT NULL, mime_type TEXT NOT NULL, file_size INTEGER NOT NULL, upload_id TEXT, part_size INTEGER NOT NULL DEFAULT 0, state TEXT NOT NULL, expires_at INTEGER NOT NULL, ticket_expires_at INTEGER NOT NULL, lease_until INTEGER NOT NULL DEFAULT 0, hash TEXT, object_mime TEXT)",
  "CREATE UNIQUE INDEX IF NOT EXISTS ux_storage_upload_location ON storage_upload_sessions(provider,bucket,object_key)",
  "CREATE INDEX IF NOT EXISTS idx_storage_upload_expiry ON storage_upload_sessions(expires_at,lease_until)",
  "CREATE TABLE IF NOT EXISTS cloud_music_deletions (uuid TEXT PRIMARY KEY NOT NULL, created_at INTEGER NOT NULL, lease_until INTEGER NOT NULL DEFAULT 0)",
];
