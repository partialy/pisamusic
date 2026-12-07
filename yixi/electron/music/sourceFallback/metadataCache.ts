import fs from "node:fs";
import path from "node:path";
import { DatabaseSync } from "node:sqlite";
import { getDatabasePath } from "../../core/appPaths";
import type { ArtistAliasResult, TrackMatchMetadata } from "./metadataTypes";

export type TrackMetadataCacheRecord = {
  cacheKey: string;
  metadata: TrackMatchMetadata;
  expiresAt: number;
  lastAccessedAt: number;
};

export type ArtistAliasCacheRecord = {
  cacheKey: string;
  result: ArtistAliasResult;
  expiresAt: number;
  lastAccessedAt: number;
};

export interface PlaybackSourceMetadataStore {
  getTrack(cacheKey: string, nowMillis: number): TrackMetadataCacheRecord | null;
  putTrack(record: TrackMetadataCacheRecord, maxEntries: number): void;
  getArtist(cacheKey: string, nowMillis: number): ArtistAliasCacheRecord | null;
  putArtist(record: ArtistAliasCacheRecord, maxEntries: number): void;
  clear(): void;
}

export class InMemoryPlaybackSourceMetadataStore implements PlaybackSourceMetadataStore {
  private readonly tracks = new Map<string, TrackMetadataCacheRecord>();
  private readonly artists = new Map<string, ArtistAliasCacheRecord>();

  getTrack(cacheKey: string, nowMillis: number): TrackMetadataCacheRecord | null {
    const entry = this.tracks.get(cacheKey);
    if (!entry) return null;
    if (entry.expiresAt <= nowMillis) {
      this.tracks.delete(cacheKey);
      return null;
    }
    const touched: TrackMetadataCacheRecord = { ...entry, lastAccessedAt: nowMillis };
    this.tracks.delete(cacheKey);
    this.tracks.set(cacheKey, touched);
    return touched;
  }

  putTrack(record: TrackMetadataCacheRecord, maxEntries: number): void {
    this.tracks.delete(record.cacheKey);
    this.tracks.set(record.cacheKey, record);
    while (this.tracks.size > maxEntries) {
      const oldest = this.tracks.keys().next().value;
      if (!oldest) break;
      this.tracks.delete(oldest);
    }
  }

  getArtist(cacheKey: string, nowMillis: number): ArtistAliasCacheRecord | null {
    const entry = this.artists.get(cacheKey);
    if (!entry) return null;
    if (entry.expiresAt <= nowMillis) {
      this.artists.delete(cacheKey);
      return null;
    }
    const touched: ArtistAliasCacheRecord = { ...entry, lastAccessedAt: nowMillis };
    this.artists.delete(cacheKey);
    this.artists.set(cacheKey, touched);
    return touched;
  }

  putArtist(record: ArtistAliasCacheRecord, maxEntries: number): void {
    this.artists.delete(record.cacheKey);
    this.artists.set(record.cacheKey, record);
    while (this.artists.size > maxEntries) {
      const oldest = this.artists.keys().next().value;
      if (!oldest) break;
      this.artists.delete(oldest);
    }
  }

  clear(): void {
    this.tracks.clear();
    this.artists.clear();
  }
}

/**
 * 独立轻量 SQLite 元数据缓存（playback_source_metadata.db，schema v1）。
 * 异常自动降级到内存 LRU，不修改主库 schema，不阻断播放。
 */
export class SqlitePlaybackSourceMetadataStore implements PlaybackSourceMetadataStore {
  private db: DatabaseSync | null = null;
  private degraded = false;
  private readonly fallback = new InMemoryPlaybackSourceMetadataStore();

  private ensureDb(): DatabaseSync | null {
    if (this.degraded) return null;
    if (this.db) return this.db;
    try {
      const dbPath = path.join(path.dirname(getDatabasePath()), "playback_source_metadata.db");
      fs.mkdirSync(path.dirname(dbPath), { recursive: true });
      const db = new DatabaseSync(dbPath);
      db.exec(`
        PRAGMA journal_mode = WAL;
        PRAGMA synchronous = NORMAL;
        CREATE TABLE IF NOT EXISTS track_metadata_cache (
          cache_key TEXT PRIMARY KEY,
          payload_json TEXT NOT NULL,
          expires_at INTEGER NOT NULL,
          last_accessed_at INTEGER NOT NULL
        );
        CREATE INDEX IF NOT EXISTS idx_track_meta_lru ON track_metadata_cache (last_accessed_at ASC);
        CREATE TABLE IF NOT EXISTS artist_alias_cache (
          cache_key TEXT PRIMARY KEY,
          payload_json TEXT NOT NULL,
          expires_at INTEGER NOT NULL,
          last_accessed_at INTEGER NOT NULL
        );
        CREATE INDEX IF NOT EXISTS idx_artist_alias_lru ON artist_alias_cache (last_accessed_at ASC);
      `);
      this.db = db;
      return db;
    } catch {
      this.degraded = true;
      return null;
    }
  }

  getTrack(cacheKey: string, nowMillis: number): TrackMetadataCacheRecord | null {
    const db = this.ensureDb();
    if (!db) return this.fallback.getTrack(cacheKey, nowMillis);
    try {
      const row = db
        .prepare("SELECT payload_json, expires_at FROM track_metadata_cache WHERE cache_key = ?")
        .get(cacheKey) as { payload_json?: string; expires_at?: number } | undefined;
      if (!row || typeof row.payload_json !== "string" || typeof row.expires_at !== "number") {
        return null;
      }
      if (row.expires_at <= nowMillis) {
        db.prepare("DELETE FROM track_metadata_cache WHERE cache_key = ?").run(cacheKey);
        return null;
      }
      const metadata = JSON.parse(row.payload_json) as TrackMatchMetadata;
      db.prepare("UPDATE track_metadata_cache SET last_accessed_at = ? WHERE cache_key = ?").run(
        nowMillis,
        cacheKey,
      );
      return {
        cacheKey,
        metadata,
        expiresAt: row.expires_at,
        lastAccessedAt: nowMillis,
      };
    } catch {
      this.degraded = true;
      return this.fallback.getTrack(cacheKey, nowMillis);
    }
  }

  putTrack(record: TrackMetadataCacheRecord, maxEntries: number): void {
    const db = this.ensureDb();
    if (!db) {
      this.fallback.putTrack(record, maxEntries);
      return;
    }
    try {
      db.prepare(
        `INSERT OR REPLACE INTO track_metadata_cache (cache_key, payload_json, expires_at, last_accessed_at)
         VALUES (?, ?, ?, ?)`,
      ).run(record.cacheKey, JSON.stringify(record.metadata), record.expiresAt, record.lastAccessedAt);
      this.trimTable(db, "track_metadata_cache", record.lastAccessedAt, maxEntries);
    } catch {
      this.degraded = true;
      this.fallback.putTrack(record, maxEntries);
    }
  }

  getArtist(cacheKey: string, nowMillis: number): ArtistAliasCacheRecord | null {
    const db = this.ensureDb();
    if (!db) return this.fallback.getArtist(cacheKey, nowMillis);
    try {
      const row = db
        .prepare("SELECT payload_json, expires_at FROM artist_alias_cache WHERE cache_key = ?")
        .get(cacheKey) as { payload_json?: string; expires_at?: number } | undefined;
      if (!row || typeof row.payload_json !== "string" || typeof row.expires_at !== "number") {
        return null;
      }
      if (row.expires_at <= nowMillis) {
        db.prepare("DELETE FROM artist_alias_cache WHERE cache_key = ?").run(cacheKey);
        return null;
      }
      const result = JSON.parse(row.payload_json) as ArtistAliasResult;
      db.prepare("UPDATE artist_alias_cache SET last_accessed_at = ? WHERE cache_key = ?").run(
        nowMillis,
        cacheKey,
      );
      return {
        cacheKey,
        result,
        expiresAt: row.expires_at,
        lastAccessedAt: nowMillis,
      };
    } catch {
      this.degraded = true;
      return this.fallback.getArtist(cacheKey, nowMillis);
    }
  }

  putArtist(record: ArtistAliasCacheRecord, maxEntries: number): void {
    const db = this.ensureDb();
    if (!db) {
      this.fallback.putArtist(record, maxEntries);
      return;
    }
    try {
      db.prepare(
        `INSERT OR REPLACE INTO artist_alias_cache (cache_key, payload_json, expires_at, last_accessed_at)
         VALUES (?, ?, ?, ?)`,
      ).run(record.cacheKey, JSON.stringify(record.result), record.expiresAt, record.lastAccessedAt);
      this.trimTable(db, "artist_alias_cache", record.lastAccessedAt, maxEntries);
    } catch {
      this.degraded = true;
      this.fallback.putArtist(record, maxEntries);
    }
  }

  clear(): void {
    this.fallback.clear();
    const db = this.ensureDb();
    if (!db) return;
    try {
      db.exec("DELETE FROM track_metadata_cache; DELETE FROM artist_alias_cache;");
    } catch {
      this.degraded = true;
    }
  }

  private trimTable(db: DatabaseSync, table: string, nowMillis: number, maxEntries: number): void {
    db.prepare(`DELETE FROM ${table} WHERE expires_at <= ?`).run(nowMillis);
    const countRow = db.prepare(`SELECT COUNT(*) AS cnt FROM ${table}`).get() as { cnt?: number } | undefined;
    const count = Number(countRow?.cnt ?? 0);
    if (count > maxEntries) {
      const excess = count - maxEntries;
      db.prepare(
        `DELETE FROM ${table} WHERE cache_key IN (SELECT cache_key FROM ${table} ORDER BY last_accessed_at ASC LIMIT ?)`,
      ).run(excess);
    }
  }
}

export class PlaybackSourceMetadataCache {
  static readonly SCHEMA_VERSION = 2;
  static readonly MAX_TRACK_ENTRIES = 2048;
  static readonly MAX_ARTIST_ENTRIES = 1024;
  static readonly MAX_FAILURE_ENTRIES = 512;
  static readonly TRACK_TTL_MS = 7 * 24 * 60 * 60 * 1000;
  static readonly ARTIST_TTL_MS = 7 * 24 * 60 * 60 * 1000;
  static readonly FAILURE_TTL_MS = 60 * 1000;

  private readonly store: PlaybackSourceMetadataStore;
  private readonly failureCache = new Map<string, { reason: string; expiresAt: number }>();

  constructor(store: PlaybackSourceMetadataStore) {
    this.store = store;
  }

  readTrack(
    source: string,
    routeFingerprint: string,
    canonicalHash: string,
    accountScope = "anonymous",
    nowMillis = Date.now(),
  ): TrackMatchMetadata | null {
    const key = this.trackKey(source, routeFingerprint, canonicalHash, accountScope);
    return this.store.getTrack(key, nowMillis)?.metadata ?? null;
  }

  writeTrack(
    source: string,
    routeFingerprint: string,
    canonicalHash: string,
    metadata: TrackMatchMetadata,
    accountScope = "anonymous",
    nowMillis = Date.now(),
    ttlMs = PlaybackSourceMetadataCache.TRACK_TTL_MS,
  ): void {
    const key = this.trackKey(source, routeFingerprint, canonicalHash, accountScope);
    this.store.putTrack(
      {
        cacheKey: key,
        metadata,
        expiresAt: nowMillis + Math.max(1000, ttlMs),
        lastAccessedAt: nowMillis,
      },
      PlaybackSourceMetadataCache.MAX_TRACK_ENTRIES,
    );
  }

  readArtist(
    source: string,
    routeFingerprint: string,
    authorId: string,
    accountScope = "anonymous",
    nowMillis = Date.now(),
  ): ArtistAliasResult | null {
    const key = this.artistKey(source, routeFingerprint, authorId, accountScope);
    return this.store.getArtist(key, nowMillis)?.result ?? null;
  }

  writeArtist(
    source: string,
    routeFingerprint: string,
    authorId: string,
    result: ArtistAliasResult,
    accountScope = "anonymous",
    nowMillis = Date.now(),
    ttlMs = PlaybackSourceMetadataCache.ARTIST_TTL_MS,
  ): void {
    const key = this.artistKey(source, routeFingerprint, authorId, accountScope);
    this.store.putArtist(
      {
        cacheKey: key,
        result,
        expiresAt: nowMillis + Math.max(1000, ttlMs),
        lastAccessedAt: nowMillis,
      },
      PlaybackSourceMetadataCache.MAX_ARTIST_ENTRIES,
    );
  }

  readFailure(failureKey: string, nowMillis = Date.now()): string | null {
    const entry = this.failureCache.get(failureKey);
    if (!entry) return null;
    if (entry.expiresAt <= nowMillis) {
      this.failureCache.delete(failureKey);
      return null;
    }
    return entry.reason;
  }

  writeFailure(
    failureKey: string,
    reason: string,
    nowMillis = Date.now(),
    ttlMs = PlaybackSourceMetadataCache.FAILURE_TTL_MS,
  ): void {
    this.failureCache.delete(failureKey);
    this.failureCache.set(failureKey, {
      reason,
      expiresAt: nowMillis + Math.max(1000, ttlMs),
    });
    while (this.failureCache.size > PlaybackSourceMetadataCache.MAX_FAILURE_ENTRIES) {
      const oldest = this.failureCache.keys().next().value;
      if (!oldest) break;
      this.failureCache.delete(oldest);
    }
  }

  clear(): void {
    this.failureCache.clear();
    this.store.clear();
  }

  private trackKey(
    source: string,
    routeFingerprint: string,
    canonicalHash: string,
    accountScope: string,
  ): string {
    return `${PlaybackSourceMetadataCache.SCHEMA_VERSION}|${source.toLowerCase()}|${accountScope}|${routeFingerprint}|${canonicalHash.toLowerCase()}`;
  }

  private artistKey(
    source: string,
    routeFingerprint: string,
    authorId: string,
    accountScope: string,
  ): string {
    return `${PlaybackSourceMetadataCache.SCHEMA_VERSION}|${source.toLowerCase()}|${accountScope}|${routeFingerprint}|${authorId.trim()}`;
  }
}
