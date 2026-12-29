import type { ClientRequestCachePolicy } from "../system/types";
import { statSync, renameSync, unlinkSync } from "node:fs";
import { createHash } from "node:crypto";
import { DatabaseSync } from "node:sqlite";
import { getDatabasePath } from "../core/appPaths";
import {
  CACHE_OPERATION_SPECS,
  MAX_NEGATIVE_CACHE_MS,
  cacheExpiry,
  isCacheAllowed,
  isStaleAllowed,
  publicCacheTtl,
  resolveCleanupIntervalMs,
  resolveExpiryMs,
  resolveSource,
  resolveStaleUntilMs,
  resolveTtlMs,
  type Operation,
} from "./policy";

export { publicCacheTtl, cacheExpiry, type Operation };

const DB_SCHEMA_VERSION = 2;
const MAX_MEMORY_BYTES = 32 * 1024 * 1024;
const MAX_MEMORY_ENTRIES = 20_000;
const MAX_DISK_ENTRIES = 20_000;
const MAX_ENTRY_BYTES = 5 * 1024 * 1024;
const HOT_PRELOAD_MAX_ENTRIES = 80;
const HOT_PRELOAD_MAX_BYTES = 4 * 1024 * 1024;
const FLUSH_DEBOUNCE_MS = 30_000;
const STARTUP_WARMUP_DELAY_MS = 2_000;
const STARTUP_CLEANUP_DELAY_MS = 5_000;

function transientError(error: unknown): boolean {
  if (!error || typeof error !== "object") return false;
  const e = error as { status?: number; code?: string; cause?: { code?: string } };
  return [502, 503, 504].includes(e.status ?? 0) || [
    "ECONNREFUSED", "ECONNRESET", "ETIMEDOUT", "ENOTFOUND", "EAI_AGAIN",
    "ENETUNREACH", "EHOSTUNREACH", "UND_ERR_CONNECT_TIMEOUT", "UND_ERR_SOCKET",
  ].includes(e.cause?.code ?? e.code ?? "");
}

type MemoryEntry = {
  key: string;
  opKey: Operation;
  source: string;
  payload: string;
  bytes: number;
  created: number;
  expires: number;
  stale: number;
  preloadable: boolean;
  lastTouched: number;
  pendingHits: number;
};

type DiskRow = {
  k: string;
  op_key: string;
  source: string;
  payload: string;
  bytes: number;
  created: number;
  expires: number;
  stale: number;
  accessed: number;
  preloadable: number;
};

export class PublicRequestCache {
  private db?: DatabaseSync;
  private recoveryAttempted = false;
  private policy: ClientRequestCachePolicy = {};
  private generation = 0;
  private sequence = 0;
  private latestWrite = new Map<string, number>();
  private localEnabled: boolean | undefined;
  private hits = 0;
  private misses = 0;
  private coalesced = 0;
  private staleHits = 0;
  private countersLoaded = false;
  private flushTimer?: ReturnType<typeof setTimeout>;
  private warmupTimer?: ReturnType<typeof setTimeout>;
  private startupCleanupTimer?: ReturnType<typeof setTimeout>;
  private cleanupIntervalTimer?: ReturnType<typeof setInterval>;
  private scheduledIntervalMs = 0;
  private lifecycleActive = false;

  private memory = new Map<string, MemoryEntry>();
  private memoryBytes = 0;
  private flights = new Map<string, Promise<unknown>>();
  private resourceEpochs = new Map<string, string>();

  onStaleHit?: (operation: Operation) => void;

  private readonly filename: () => string;
  private readonly clock: () => number;

  constructor(
    filename: () => string = () => getDatabasePath("request_cache.db"),
    clock: () => number = Date.now,
  ) {
    this.filename = filename;
    this.clock = clock;
  }

  private diskBytes(): number {
    const file = this.filename();
    if (file === ":memory:") return 0;
    return ["", "-wal", "-shm"].reduce((sum, suffix) => {
      try {
        return sum + statSync(file + suffix).size;
      } catch {
        return sum;
      }
    }, 0);
  }

  private budget(): number {
    return Math.min(2000, Math.max(10, this.policy.yixiDiskMb ?? 200)) * 1024 * 1024;
  }

  private database(): DatabaseSync {
    if (!this.db) {
      const open = () => {
        const db = new DatabaseSync(this.filename());
        try {
          db.exec("PRAGMA journal_mode=WAL; PRAGMA wal_autocheckpoint=128;");
          try {
            db.exec("PRAGMA auto_vacuum=INCREMENTAL;");
          } catch {
            /* best effort */
          }
          db.exec("CREATE TABLE IF NOT EXISTS settings(k TEXT PRIMARY KEY, value TEXT NOT NULL)");
          const version = Number(db.prepare("PRAGMA user_version").get()?.user_version ?? 0);
          if (version < DB_SCHEMA_VERSION) {
            // 请求缓存为可再生公共数据，升级 V2 时安全重建 entries，保留 settings 不丢失。
            db.exec("DROP TABLE IF EXISTS entries");
            this.createEntriesSchema(db);
            db.exec(`PRAGMA user_version = ${DB_SCHEMA_VERSION}`);
          } else {
            this.createEntriesSchema(db);
          }
          return db;
        } catch (error) {
          db.close();
          throw error;
        }
      };

      try {
        this.db = open();
      } catch (error) {
        const e = error as { errcode?: number; message?: string };
        // Never remove a database for ordinary locking, permissions or disk-full errors.
        if (
          this.recoveryAttempted ||
          this.filename() === ":memory:" ||
          !(
            [11, 26].includes((e.errcode ?? 0) & 255) ||
            /database disk image is malformed|file is not a database/i.test(e.message ?? "")
          )
        ) {
          throw error;
        }
        this.recoveryAttempted = true;
        const file = this.filename();
        const quarantine = file + ".corrupt-" + Date.now();
        renameSync(file, quarantine);
        for (const suffix of ["-wal", "-shm"]) {
          try { unlinkSync(file + suffix); } catch { /* ignore */ }
        }
        this.db = open();
        try { unlinkSync(quarantine); } catch { /* ignore */ }
      }
    }
    return this.db;
  }

  private createEntriesSchema(db: DatabaseSync): void {
    db.exec(`
      CREATE TABLE IF NOT EXISTS entries(
        k TEXT PRIMARY KEY,
        op_key TEXT NOT NULL,
        source TEXT NOT NULL,
        payload TEXT NOT NULL,
        created INTEGER NOT NULL,
        expires INTEGER NOT NULL,
        stale INTEGER NOT NULL,
        accessed INTEGER NOT NULL,
        hit_count INTEGER NOT NULL DEFAULT 1,
        preloadable INTEGER NOT NULL DEFAULT 0,
        bytes INTEGER NOT NULL
      );
      CREATE INDEX IF NOT EXISTS idx_entries_accessed ON entries(accessed);
      CREATE INDEX IF NOT EXISTS idx_entries_stale ON entries(stale);
      CREATE INDEX IF NOT EXISTS idx_entries_op_source ON entries(op_key, source);
      CREATE INDEX IF NOT EXISTS idx_entries_hot ON entries(preloadable, hit_count DESC, accessed DESC);
    `);
  }

  private loadCounters(): void {
    if (this.countersLoaded) return;
    this.countersLoaded = true;
    try {
      const row = this.database().prepare("SELECT value FROM settings WHERE k='counters'").get();
      const data = JSON.parse(String(row?.value ?? "{}"));
      for (const key of ["hits", "misses", "coalesced", "staleHits"] as const) {
        if (Number.isSafeInteger(data[key]) && data[key] >= 0) this[key] = data[key];
      }
    } catch {
      /* Optional counters. */
    }
  }

  private scheduleFlush(): void {
    if (this.flushTimer) return;
    this.flushTimer = setTimeout(() => {
      this.flushTimer = undefined;
      this.flushPendingMetadata();
    }, FLUSH_DEBOUNCE_MS);
    this.flushTimer.unref?.();
  }

  flushPendingMetadata(): void {
    if (this.flushTimer) {
      clearTimeout(this.flushTimer);
      this.flushTimer = undefined;
    }
    if (!this.db && !this.countersLoaded) return;
    try {
      const db = this.database();
      if (this.countersLoaded) {
        db.prepare("INSERT OR REPLACE INTO settings VALUES('counters',?)").run(
          JSON.stringify({
            hits: this.hits,
            misses: this.misses,
            coalesced: this.coalesced,
            staleHits: this.staleHits,
          }),
        );
      }
      const updates: Array<{ key: string; lastTouched: number; delta: number }> = [];
      for (const entry of this.memory.values()) {
        if (entry.pendingHits > 0) {
          updates.push({ key: entry.key, lastTouched: entry.lastTouched, delta: entry.pendingHits });
          entry.pendingHits = 0;
        }
      }
      if (updates.length > 0) {
        const stmt = db.prepare(
          "UPDATE entries SET accessed = MAX(accessed, ?), hit_count = hit_count + ? WHERE k = ?",
        );
        db.exec("BEGIN");
        try {
          for (const u of updates) stmt.run(u.lastTouched, u.delta, u.key);
          db.exec("COMMIT");
        } catch (err) {
          try { db.exec("ROLLBACK"); } catch { /* ignore */ }
          throw err;
        }
      }
    } catch {
      /* Best effort metadata flush. */
    }
  }

  private localSetting(): boolean {
    if (this.localEnabled === undefined) {
      try {
        this.localEnabled = this.database().prepare("SELECT value FROM settings WHERE k='enabled'").get()?.value !== "0";
      } catch {
        this.localEnabled = true;
      }
    }
    return this.localEnabled;
  }

  setEnabled(enabled: boolean) {
    this.database().prepare("INSERT OR REPLACE INTO settings VALUES('enabled',?)").run(enabled ? "1" : "0");
    this.localEnabled = enabled;
    this.generation++;
    return this.status();
  }

  status() {
    this.loadCounters();
    this.flushPendingMetadata();
    const localEnabled = this.localSetting();
    let bytes = 0;
    let entries = 0;
    try {
      const row = this.database().prepare("SELECT COALESCE(SUM(bytes),0) AS bytes, COUNT(*) AS entries FROM entries").get();
      bytes = Number(row?.bytes ?? 0);
      entries = Number(row?.entries ?? 0);
    } catch {
      /* status remains available without disk */
    }
    return {
      localEnabled,
      enabled: localEnabled && this.policy.enabled !== false && this.policy.yixiEnabled !== false,
      bytes: this.filename() === ":memory:" ? bytes : this.diskBytes(),
      entries,
      hits: this.hits,
      misses: this.misses,
      coalesced: this.coalesced,
      staleHits: this.staleHits,
    };
  }

  configure(policy?: ClientRequestCachePolicy): void {
    const next = policy ?? {};
    if (JSON.stringify(this.policy) !== JSON.stringify(next)) {
      this.generation++;
      this.policy = next;
      if (this.lifecycleActive) {
        this.rescheduleCleanupInterval();
      }
    }
  }

  canCache(operation: Operation, namespace: string, explicitSource?: string): boolean {
    return isCacheAllowed(operation, this.policy, this.localSetting(), namespace, explicitSource);
  }

  resourceEpoch(scope: string): string {
    const value = this.resourceEpochs.get(scope);
    if (value !== undefined) return value;
    try {
      return String(
        this.database().prepare("SELECT value FROM settings WHERE k=?").get("resource-epoch:" + scope)?.value ?? "0",
      );
    } catch {
      return "unavailable";
    }
  }

  bumpResourceEpoch(scope: string, epoch: string): void {
    this.resourceEpochs.set(scope, epoch);
    try {
      this.database().prepare("INSERT OR REPLACE INTO settings VALUES(?,?)").run("resource-epoch:" + scope, epoch);
    } catch {
      /* Keep this process on a new epoch even if disk is unavailable. */
    }
    if (this.resourceEpochs.size > 2048) {
      this.resourceEpochs.delete(this.resourceEpochs.keys().next().value!);
    }
  }

  private maintain(db: DatabaseSync, force = false): void {
    try {
      db.exec("PRAGMA wal_checkpoint(PASSIVE)");
    } catch {
      /* ignore */
    }
    const budget = this.budget();
    if (force || this.diskBytes() > budget) {
      try {
        db.exec("VACUUM; PRAGMA wal_checkpoint(TRUNCATE)");
      } catch {
        /* ignore */
      }
    } else {
      try {
        db.exec("PRAGMA incremental_vacuum(256)");
      } catch {
        /* ignore */
      }
    }
    while (this.diskBytes() > budget) {
      const result = db.prepare("DELETE FROM entries WHERE k IN (SELECT k FROM entries ORDER BY accessed ASC LIMIT 100)").run();
      if (!result.changes) break;
      try {
        db.exec("VACUUM; PRAGMA wal_checkpoint(TRUNCATE)");
      } catch {
        /* ignore */
      }
    }
  }

  clear(operation?: Operation): void {
    this.generation++;
    if (operation) {
      if (!Object.hasOwn(CACHE_OPERATION_SPECS, operation)) throw new Error("Invalid cache category");
      for (const [key, entry] of this.memory) {
        if (entry.opKey === operation) {
          this.memoryBytes -= entry.bytes;
          this.memory.delete(key);
        }
      }
      this.database().prepare("DELETE FROM entries WHERE op_key = ?").run(operation);
    } else {
      this.memory.clear();
      this.memoryBytes = 0;
      this.database().exec("DELETE FROM entries");
    }
    this.flushPendingMetadata();
    this.maintain(this.database(), true);
  }

  operationBytes(operation: Operation): number {
    const row = this.database().prepare("SELECT COALESCE(SUM(bytes),0) AS bytes FROM entries WHERE op_key = ?").get(operation);
    return Number(row?.bytes ?? 0);
  }

  clearNonLyric(): void {
    this.generation++;
    for (const [key, entry] of this.memory) {
      if (entry.opKey !== "lyrics") {
        this.memoryBytes -= entry.bytes;
        this.memory.delete(key);
      }
    }
    this.database().exec("DELETE FROM entries WHERE op_key != 'lyrics'");
    this.flushPendingMetadata();
    this.maintain(this.database(), true);
  }

  clearAll(): void {
    this.clear();
  }

  /**
   * 启动时从 L2 异步加载热点条目填充 L1（不覆盖已存在的运行期新条目）。
   */
  warmupHotEntries(): number {
    if (!this.localSetting() || this.policy.enabled === false || this.policy.yixiEnabled === false) {
      return 0;
    }
    try {
      const now = this.clock();
      const rows = this.database()
        .prepare(
          `SELECT k, op_key, source, payload, bytes, created, expires, stale, accessed, preloadable
           FROM entries
           WHERE preloadable = 1 AND expires > ?
           ORDER BY hit_count DESC, accessed DESC
           LIMIT ?`,
        )
        .all(now, HOT_PRELOAD_MAX_ENTRIES) as unknown as DiskRow[];

      let loaded = 0;
      let totalBytes = 0;
      for (const row of rows) {
        if (!Object.hasOwn(CACHE_OPERATION_SPECS, row.op_key)) continue;
        if (loaded > 0 && totalBytes + row.bytes > HOT_PRELOAD_MAX_BYTES) break;
        if (this.memory.has(row.k)) continue;
        const entry = this.rowToEntry(row);
        this.remember(entry);
        totalBytes += entry.bytes;
        loaded++;
      }
      return loaded;
    } catch {
      return 0;
    }
  }

  /**
   * 清理 L1 内存与 L2 SQLite 中已过期的数据，并执行配额裁剪与增量页回收。
   * 非 force 模式下按 cleanupIntervalMin（默认 120 分钟）节流。
   */
  runMaintenance(force = false): void {
    try {
      const now = this.clock();
      const db = this.database();
      const intervalMs = resolveCleanupIntervalMs(this.policy);
      const lastCleanup = Number(
        db.prepare("SELECT value FROM settings WHERE k='last_cleanup_at'").get()?.value ?? 0,
      );
      if (!force && lastCleanup > 0 && now >= lastCleanup && now - lastCleanup < intervalMs) {
        return;
      }

      this.flushPendingMetadata();

      // 清理 L1 内存过期条目
      for (const [key, entry] of this.memory) {
        const dead = isStaleAllowed(entry.opKey, this.policy)
          ? entry.stale <= now
          : entry.expires <= now;
        if (dead) {
          this.memoryBytes -= entry.bytes;
          this.memory.delete(key);
        }
      }

      // 清理 L2 过期行与超额 LRU 条目
      db.prepare("DELETE FROM entries WHERE stale <= ?").run(now);
      db.prepare("DELETE FROM entries WHERE k IN (SELECT k FROM entries ORDER BY accessed DESC LIMIT -1 OFFSET ?)").run(
        MAX_DISK_ENTRIES,
      );
      const budget = this.budget();
      while (Number(db.prepare("SELECT COALESCE(SUM(bytes),0) AS total FROM entries").get()?.total ?? 0) > budget) {
        const deleted = db.prepare("DELETE FROM entries WHERE k IN (SELECT k FROM entries ORDER BY accessed ASC LIMIT 100)").run();
        if (!deleted.changes) break;
      }
      this.maintain(db, force);
      db.prepare("INSERT OR REPLACE INTO settings VALUES('last_cleanup_at',?)").run(String(now));
    } catch {
      /* Maintenance is best-effort. */
    }
  }

  startLifecycleMaintenance(): void {
    if (this.lifecycleActive) return;
    this.lifecycleActive = true;
    this.warmupTimer = setTimeout(() => {
      this.warmupTimer = undefined;
      this.warmupHotEntries();
    }, STARTUP_WARMUP_DELAY_MS);
    this.warmupTimer.unref?.();

    this.startupCleanupTimer = setTimeout(() => {
      this.startupCleanupTimer = undefined;
      this.runMaintenance(false);
    }, STARTUP_CLEANUP_DELAY_MS);
    this.startupCleanupTimer.unref?.();

    this.rescheduleCleanupInterval();
  }

  stopLifecycleMaintenance(): void {
    this.lifecycleActive = false;
    if (this.warmupTimer) {
      clearTimeout(this.warmupTimer);
      this.warmupTimer = undefined;
    }
    if (this.startupCleanupTimer) {
      clearTimeout(this.startupCleanupTimer);
      this.startupCleanupTimer = undefined;
    }
    if (this.cleanupIntervalTimer) {
      clearInterval(this.cleanupIntervalTimer);
      this.cleanupIntervalTimer = undefined;
    }
    this.scheduledIntervalMs = 0;
  }

  private rescheduleCleanupInterval(): void {
    const intervalMs = resolveCleanupIntervalMs(this.policy);
    if (this.cleanupIntervalTimer && this.scheduledIntervalMs === intervalMs) return;
    if (this.cleanupIntervalTimer) clearInterval(this.cleanupIntervalTimer);
    this.scheduledIntervalMs = intervalMs;
    this.cleanupIntervalTimer = setInterval(() => {
      this.runMaintenance(false);
    }, intervalMs);
    this.cleanupIntervalTimer.unref?.();
  }

  private remember(entry: MemoryEntry): void {
    const existing = this.memory.get(entry.key);
    if (existing) this.memoryBytes -= existing.bytes;
    this.memory.delete(entry.key);
    this.memory.set(entry.key, entry);
    this.memoryBytes += entry.bytes;
    while (this.memoryBytes > MAX_MEMORY_BYTES || this.memory.size > MAX_MEMORY_ENTRIES) {
      const oldest = this.memory.entries().next().value;
      if (!oldest) break;
      this.memoryBytes -= oldest[1].bytes;
      this.memory.delete(oldest[0]);
    }
  }

  private rowToEntry(row: DiskRow): MemoryEntry {
    return {
      key: row.k,
      opKey: row.op_key as Operation,
      source: row.source,
      payload: row.payload,
      bytes: row.bytes,
      created: row.created,
      expires: row.expires,
      stale: row.stale,
      preloadable: row.preloadable !== 0,
      lastTouched: row.accessed,
      pendingHits: 0,
    };
  }

  private readTwoLevel(key: string, now: number): MemoryEntry | undefined {
    const mem = this.memory.get(key);
    if (mem) {
      mem.lastTouched = now;
      mem.pendingHits += 1;
      // 刷新 LRU 顺序
      this.memory.delete(key);
      this.memory.set(key, mem);
      return mem;
    }
    try {
      const row = this.database()
        .prepare(
          "SELECT k, op_key, source, payload, bytes, created, expires, stale, accessed, preloadable FROM entries WHERE k = ?",
        )
        .get(key) as unknown as DiskRow | undefined;
      if (!row || !Object.hasOwn(CACHE_OPERATION_SPECS, row.op_key)) return undefined;
      const entry = this.rowToEntry(row);
      entry.lastTouched = now;
      entry.pendingHits = 1;
      this.remember(entry);
      return entry;
    } catch {
      return undefined;
    }
  }

  async load<T>(
    operation: Operation,
    namespace: string,
    params: readonly unknown[],
    valid: (value: T) => boolean,
    loader: () => Promise<T>,
    project: (value: T) => T = (value) => value,
    coalesce = true,
    forceRefresh = false,
    negative: (value: T) => boolean = () => false,
    explicitSource?: string,
  ): Promise<T> {
    if (!isCacheAllowed(operation, this.policy, this.localSetting(), namespace, explicitSource)) {
      return loader();
    }
    this.loadCounters();
    const generation = this.generation;
    const source = resolveSource(namespace, explicitSource);
    const key =
      operation +
      "|" +
      createHash("sha256")
        .update(JSON.stringify([3, this.policy.epoch ?? 1, operation, namespace, params]))
        .digest("hex");
    const now = this.clock();
    const entry = this.readTwoLevel(key, now);

    if (
      (!forceRefresh || operation === "daily") &&
      entry &&
      now >= entry.created &&
      now < resolveExpiryMs(operation, entry.created, this.policy, namespace, source)
    ) {
      try {
        const value = JSON.parse(entry.payload) as T;
        if (
          valid(value) ||
          (negative(value) && now < Math.min(entry.expires, entry.created + MAX_NEGATIVE_CACHE_MS))
        ) {
          this.hits++;
          this.scheduleFlush();
          return value;
        }
      } catch {
        /* Invalid cached payload is a miss. */
      }
    }

    const flightKey =
      key +
      "|" +
      generation +
      (forceRefresh && operation !== "daily" ? "|refresh" : "") +
      (operation === "daily" ? "|" + cacheExpiry(operation, now) : "") +
      (coalesce ? "" : "|private-probe|" + ++this.sequence);
    this.misses++;
    this.scheduleFlush();

    const flight = this.flights.get(flightKey);
    if (flight) {
      this.coalesced++;
      return flight as Promise<T>;
    }
    const refreshPrefix = key + "|" + generation + "|refresh";
    const refreshInProgress =
      operation !== "daily" &&
      !forceRefresh &&
      [...this.flights.keys()].some((k) => k === refreshPrefix || k.startsWith(refreshPrefix + "|"));
    const refresh = refreshInProgress && coalesce ? this.flights.get(refreshPrefix) : undefined;
    if (refresh) {
      this.coalesced++;
      return refresh as Promise<T>;
    }

    const writeId = ++this.sequence;
    if (!refreshInProgress) this.latestWrite.set(key, writeId);

    const pending = Promise.resolve()
      .then(loader)
      .then((value) => {
        try {
          const completed = this.clock();
          if (
            generation === this.generation &&
            this.latestWrite.get(key) === writeId &&
            isCacheAllowed(operation, this.policy, this.localSetting(), namespace, source) &&
            (operation !== "daily" || completed < cacheExpiry(operation, now))
          ) {
            if (!valid(value) && !negative(value)) {
              if (forceRefresh && (operation === "playlistDetail" || operation === "playlistTracks")) {
                const previous = this.memory.get(key);
                if (previous) this.memoryBytes -= previous.bytes;
                this.memory.delete(key);
                this.database().prepare("DELETE FROM entries WHERE k=?").run(key);
              }
              return value;
            }
            const projected = project(value);
            const isNegative = !valid(projected) && negative(projected);
            if (!valid(projected) && !isNegative) return value;
            const payload = JSON.stringify(projected);
            const bytes = Buffer.byteLength(payload);
            if (bytes <= MAX_ENTRY_BYTES) {
              const ttlMs = resolveTtlMs(operation, this.policy, namespace, source);
              const expires = isNegative
                ? completed + Math.min(MAX_NEGATIVE_CACHE_MS, ttlMs)
                : resolveExpiryMs(operation, completed, this.policy, namespace, source);
              const stale = isNegative
                ? expires
                : resolveStaleUntilMs(operation, completed, this.policy, namespace, source);
              const preloadable = CACHE_OPERATION_SPECS[operation].preloadable && !isNegative;
              const next: MemoryEntry = {
                key,
                opKey: operation,
                source,
                payload,
                bytes,
                created: completed,
                expires,
                stale,
                preloadable,
                lastTouched: completed,
                pendingHits: 0,
              };
              this.remember(next);
              this.database()
                .prepare(
                  `INSERT INTO entries(k, op_key, source, payload, created, expires, stale, accessed, hit_count, preloadable, bytes)
                   VALUES(?,?,?,?,?,?,?,?,1,?,?)
                   ON CONFLICT(k) DO UPDATE SET
                     op_key = excluded.op_key,
                     source = excluded.source,
                     payload = excluded.payload,
                     created = excluded.created,
                     expires = excluded.expires,
                     stale = excluded.stale,
                     accessed = excluded.accessed,
                     hit_count = hit_count + 1,
                     preloadable = excluded.preloadable,
                     bytes = excluded.bytes`,
                )
                .run(key, operation, source, payload, completed, expires, stale, completed, preloadable ? 1 : 0, bytes);
            }
          }
        } catch {
          /* Preserve successful network result when caching fails. */
        }
        return value;
      })
      .catch((error) => {
        const time = this.clock();
        if (
          !forceRefresh &&
          generation === this.generation &&
          isCacheAllowed(operation, this.policy, this.localSetting(), namespace, source) &&
          isStaleAllowed(operation, this.policy) &&
          transientError(error) &&
          entry &&
          time >= entry.created &&
          time < Math.min(entry.stale, resolveStaleUntilMs(operation, entry.created, this.policy, namespace, source))
        ) {
          try {
            const value = JSON.parse(entry.payload) as T;
            if (valid(value)) {
              this.staleHits++;
              this.scheduleFlush();
              try {
                this.onStaleHit?.(operation);
              } catch {
                /* Optional notification */
              }
              return value;
            }
          } catch {
            /* preserve original error */
          }
        }
        throw error;
      })
      .finally(() => {
        this.flights.delete(flightKey);
        if (![...this.flights.keys()].some((f) => f.startsWith(key + "|"))) {
          this.latestWrite.delete(key);
        }
      });

    this.flights.set(flightKey, pending);
    return pending;
  }

  close(): void {
    this.stopLifecycleMaintenance();
    this.flushPendingMetadata();
    this.db?.close();
    this.db = undefined;
  }
}

export const publicRequestCache = new PublicRequestCache();
