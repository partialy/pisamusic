import type { ClientRequestCachePolicy } from "../system/types";
import { statSync, renameSync, unlinkSync } from "node:fs";
import { createHash } from "node:crypto";
import { DatabaseSync } from "node:sqlite";
import { getDatabasePath } from "../core/appPaths";
import { nativePersonalRevision } from "../music/native/personalAccounts";

const HOUR = 3600000, DAY = HOUR * 24;
export const publicCacheTtl = { songSearch: DAY, playlistSearch: DAY, categories: 7 * DAY,
  categoryList: 12 * HOUR, daily: DAY, hotSearch: HOUR / 2, newSongs: 2 * HOUR, suggest: 2 * HOUR,
  recommended: 6 * HOUR, lyrics: 30 * DAY, metadata: 7 * DAY, comments: 5 * 60000, commentReplies: 2 * 60000, playlistDetail: DAY, playlistTracks: 12 * HOUR } as const;
export type Operation = keyof typeof publicCacheTtl;
const maxAge: Record<Operation, number> = { songSearch: 7*DAY, playlistSearch: 7*DAY, categories: 30*DAY, categoryList: 7*DAY, daily: 2*DAY, hotSearch: DAY, newSongs: DAY, suggest: DAY, recommended: 3*DAY, lyrics: 90*DAY, metadata: 30*DAY, comments: 5*60000, commentReplies: 2*60000, playlistDetail: 7*DAY, playlistTracks: 7*DAY };
function transientError(error: unknown): boolean {
  if (!error || typeof error !== "object") return false;
  const e = error as { status?: number; code?: string; cause?: { code?: string } };
  return [502, 503, 504].includes(e.status ?? 0) || ["ECONNREFUSED", "ECONNRESET", "ETIMEDOUT", "ENOTFOUND", "EAI_AGAIN", "ENETUNREACH", "EHOSTUNREACH", "UND_ERR_CONNECT_TIMEOUT", "UND_ERR_SOCKET"].includes(e.cause?.code ?? e.code ?? "");
}
type Entry = { payload: string; created: number; expires: number; lastTouched?: number };
export function cacheExpiry(operation: Operation, now: number): number {
  return operation === "daily" ? (Math.floor((now + 8 * HOUR) / DAY) + 1) * DAY - 8 * HOUR : now + publicCacheTtl[operation];
}
export class PublicRequestCache {
  private db?: DatabaseSync;
  private lastMaintenance = 0;
  private recoveryAttempted = false;
  private diskBytes() {
    const file = this.filename();
    if (file === ":memory:") return 0;
    return ["", "-wal", "-shm"].reduce((sum, suffix) => { try { return sum + statSync(file + suffix).size; } catch { return sum; } }, 0);
  }
  private budget() { return Math.min(2000, Math.max(10, this.policy.yixiDiskMb ?? 200)) * 1024 * 1024; }
  private maintain(db: DatabaseSync, force = false) {
    const now = this.clock();
    if (!force && this.lastMaintenance && now - this.lastMaintenance < 60000) return;
    this.lastMaintenance = now;
    db.exec("PRAGMA wal_checkpoint(TRUNCATE)");
    const free = Number(db.prepare("PRAGMA freelist_count").get()?.freelist_count ?? 0);
    const page = Number(db.prepare("PRAGMA page_size").get()?.page_size ?? 4096);
    if (free * page >= 1024 * 1024 || force || this.diskBytes() > this.budget()) {
      db.exec("VACUUM; PRAGMA wal_checkpoint(TRUNCATE)");
    }
    while (this.diskBytes() > this.budget()) {
      const result = db.prepare("DELETE FROM entries WHERE k IN (SELECT k FROM entries ORDER BY accessed LIMIT 100)").run();
      if (!result.changes) break;
      db.exec("VACUUM; PRAGMA wal_checkpoint(TRUNCATE)");
    }
  }
  private policy: ClientRequestCachePolicy = {};
  private generation = 0;
  private sequence = 0;
  private latestWrite = new Map<string, number>();
  private localEnabled: boolean | undefined;
  private hits = 0;
  private misses = 0;
  private coalesced = 0;
  private staleHits = 0;
  onStaleHit?: (operation: Operation) => void;
  private countersLoaded = false;
  private loadCounters() {
    if (this.countersLoaded) return;
    this.countersLoaded = true;
    try {
      const row = this.database().prepare("SELECT value FROM settings WHERE k='counters'").get();
      const data = JSON.parse(String(row?.value ?? "{}"));
      for (const key of ["hits", "misses", "coalesced", "staleHits"] as const) if (Number.isSafeInteger(data[key]) && data[key] >= 0) this[key] = data[key];
    } catch { /* Optional counters. */ }
  }
  private persistCounters() {
    try { this.database().prepare("INSERT OR REPLACE INTO settings VALUES('counters',?)").run(JSON.stringify({ hits: this.hits, misses: this.misses, coalesced: this.coalesced, staleHits: this.staleHits })); } catch { /* Optional counters. */ }
  }
  private localSetting() {
    if (this.localEnabled === undefined) {
      try { this.localEnabled = this.database().prepare("SELECT value FROM settings WHERE k='enabled'").get()?.value !== '0'; }
      catch { this.localEnabled = true; }
    }
    return this.localEnabled;
  }
  setEnabled(enabled: boolean) {
    this.database().prepare("INSERT OR REPLACE INTO settings VALUES('enabled',?)").run(enabled ? '1' : '0');
    this.localEnabled = enabled;
    this.generation++;
    return this.status();
  }
  status() {
    this.loadCounters();
    const localEnabled = this.localSetting();
    let bytes = 0, entries = 0;
    try {
      const row = this.database().prepare("SELECT COALESCE(SUM(bytes),0) AS bytes, COUNT(*) AS entries FROM entries").get();
      bytes = Number(row?.bytes ?? 0); entries = Number(row?.entries ?? 0);
    } catch { /* status remains available without disk */ }
    return { localEnabled, enabled: localEnabled && this.policy.enabled !== false && this.policy.yixiEnabled !== false,
      bytes: this.filename() === ":memory:" ? bytes : this.diskBytes(), entries, hits: this.hits, misses: this.misses, coalesced: this.coalesced, staleHits: this.staleHits };
  }
  configure(policy?: ClientRequestCachePolicy) {
    const next = policy ?? {};
    if (JSON.stringify(this.policy) !== JSON.stringify(next)) {
      this.generation++;
      this.policy = next;
    }
  }
  private source(namespace: string) {
    const parts = namespace.split("|", 3);
    return ["true","false","ms","music-service","local","online"].includes(parts[0]) ? parts[1] : parts[0];
  }
  private ttl(operation: Operation, namespace: string) {
    const seconds = this.policy.sourceTtlSec?.[this.source(namespace) + "." + operation] ?? this.policy.ttlSec?.[operation];
    return operation !== "daily" && typeof seconds === "number" && Number.isSafeInteger(seconds) && seconds >= 0 && seconds <= 7776000
      ? seconds * 1000 : publicCacheTtl[operation];
  }
  private allowed(operation: Operation, namespace: string) {
    return this.localSetting() && this.policy.enabled !== false && this.policy.yixiEnabled !== false &&
      (operation === "daily" ? this.policy.dailyEnabled !== false && this.policy.sourceTtlSec?.[this.source(namespace) + ".daily"] !== 0 : this.ttl(operation, namespace) > 0);
  }
  canCache(operation: Operation, namespace: string) { return this.allowed(operation, namespace); }
  private expiry(operation: Operation, created: number, namespace: string) {
    return operation === "daily" ? cacheExpiry(operation, created) : created + this.ttl(operation, namespace);
  }
  private resourceEpochs = new Map<string,string>();
  resourceEpoch(scope: string): string {
    const value = this.resourceEpochs.get(scope);
    if(value!==undefined)return value;
    try{return String(this.database().prepare("SELECT value FROM settings WHERE k=?").get("resource-epoch:"+scope)?.value??"0");}
    catch{return "unavailable";}
  }
  bumpResourceEpoch(scope:string, epoch:string): void {
    this.resourceEpochs.set(scope,epoch);
    try{this.database().prepare("INSERT OR REPLACE INTO settings VALUES(?,?)").run("resource-epoch:"+scope,epoch);}
    catch{/* Keep this process on a new epoch even if disk is unavailable. */}
    if(this.resourceEpochs.size>2048)this.resourceEpochs.delete(this.resourceEpochs.keys().next().value!);
  }
  clear(operation?: Operation) {
    this.generation++;
    if (operation) {
      if (!Object.hasOwn(publicCacheTtl, operation)) throw new Error("Invalid cache category");
      const prefix = operation + "|";
      for (const [key, entry] of this.memory) if (key.startsWith(prefix)) {
        this.bytes -= Buffer.byteLength(entry.payload); this.memory.delete(key);
      }
      this.database().prepare("DELETE FROM entries WHERE k LIKE ?").run(prefix + "%");
    } else {
      this.memory.clear(); this.bytes = 0;
      this.database().exec("DELETE FROM entries");
    }
    this.maintain(this.database(), true);
  }
  operationBytes(operation: Operation) {
    const row = this.database().prepare("SELECT COALESCE(SUM(bytes),0) AS bytes FROM entries WHERE k LIKE ?").get(operation + "|%");
    return Number(row?.bytes ?? 0);
  }
  clearNonLyric() {
    this.generation++;
    for (const [key, entry] of this.memory) if (!key.startsWith("lyrics|")) {
      this.bytes -= Buffer.byteLength(entry.payload); this.memory.delete(key);
    }
    this.database().exec("DELETE FROM entries WHERE k NOT LIKE 'lyrics|%'");
    this.maintain(this.database(), true);
  }
  clearAll() { this.clear(); }
  private memory = new Map<string, Entry>();
  private bytes = 0;
  private flights = new Map<string, Promise<unknown>>();
  private readonly filename: () => string;
  private readonly clock: () => number;
  constructor(filename: () => string = () => getDatabasePath("request_cache.db"), clock: () => number = Date.now) {
    this.filename = filename;
    this.clock = clock;
  }
  private database() {
    if (!this.db) {
      const open = () => {
        const db = new DatabaseSync(this.filename());
        try {
          db.exec("PRAGMA journal_mode=WAL; PRAGMA wal_autocheckpoint=128; CREATE TABLE IF NOT EXISTS entries(k TEXT PRIMARY KEY,payload TEXT NOT NULL,created INTEGER NOT NULL,expires INTEGER NOT NULL,accessed INTEGER NOT NULL,bytes INTEGER NOT NULL); CREATE INDEX IF NOT EXISTS cache_accessed ON entries(accessed); CREATE TABLE IF NOT EXISTS settings(k TEXT PRIMARY KEY,value TEXT NOT NULL)");
          return db;
        } catch (error) { db.close(); throw error; }
      };
      try { this.db = open(); }
      catch (error) {
        const e = error as { errcode?: number; message?: string };
        // Never remove a database for ordinary locking, permissions or disk-full errors.
        if (this.recoveryAttempted || this.filename() === ":memory:" || !([11, 26].includes((e.errcode ?? 0) & 255) || /database disk image is malformed|file is not a database/i.test(e.message ?? ""))) throw error;
        this.recoveryAttempted = true;
        const file = this.filename();
        const quarantine = file + ".corrupt-" + Date.now();
        renameSync(file, quarantine);
        for (const suffix of ["-wal", "-shm"]) { try { unlinkSync(file + suffix); } catch {} }
        this.db = open();
        // Disposable cache: do not retain a potentially huge corrupt copy.
        try { unlinkSync(quarantine); } catch {}
      }
    }
    return this.db;
  }
  private remember(key: string, entry: Entry) {
    this.bytes -= Buffer.byteLength(this.memory.get(key)?.payload ?? "");
    this.memory.delete(key);
    this.memory.set(key, entry);
    this.bytes += Buffer.byteLength(entry.payload);
    while (this.bytes > 32 * 1024 * 1024 || this.memory.size > 20000) {
      const oldest = this.memory.entries().next().value;
      if (!oldest) break;
      this.bytes -= Buffer.byteLength(oldest[1].payload);
      this.memory.delete(oldest[0]);
    }
  }
  async load<T>(operation: Operation, namespace: string, params: readonly unknown[],
                valid: (value: T) => boolean, loader: () => Promise<T>, project: (value: T) => T = value => value, coalesce = true, forceRefresh = false, negative: (value: T) => boolean = () => false): Promise<T> {
    const revision = nativePersonalRevision();
    const guard=()=>{if(nativePersonalRevision()!==revision)throw Error("Music source account changed");};
    if (revision!=="[]" || !this.allowed(operation, namespace)) {const result=await loader();guard();return result;}
    this.loadCounters();
    const generation = this.generation;
    const key = operation + "|" + createHash("sha256").update(JSON.stringify([3, this.policy.epoch ?? 1, operation, namespace, params])).digest("hex");
    const now = this.clock();
    let entry = this.memory.get(key);
    if (!entry) {
      try {
        entry = this.database().prepare("SELECT payload,created,expires FROM entries WHERE k=?").get(key) as Entry | undefined;

      } catch { /* Disk failures must not block music requests. */ }
    }
    if (entry && (entry.lastTouched === undefined || now - entry.lastTouched >= 60000)) {
      entry.lastTouched = now;
      try { this.database().prepare("UPDATE entries SET accessed=? WHERE k=?").run(now, key); } catch { /* best effort */ }
    }
    if ((!forceRefresh || operation === "daily") && entry && now >= entry.created && now < this.expiry(operation, entry.created, namespace)) {
      try {
        const value = JSON.parse(entry.payload) as T;
        if (valid(value) || (negative(value) && now < Math.min(entry.expires, entry.created + 120000))) { guard(); this.hits++; this.persistCounters(); this.remember(key, entry); return value; }
      } catch { /* Invalid cached payload is a miss. */ }
    }
    const flightKey = key + "|" + generation + (forceRefresh && operation !== "daily" ? "|refresh" : "") + (operation === "daily" ? "|" + cacheExpiry(operation, now) : "") + (coalesce ? "" : "|private-probe|" + ++this.sequence);
    this.misses++; this.persistCounters();
    const flight = this.flights.get(flightKey);
    if (flight) { this.coalesced++; this.persistCounters(); const value=await (flight as Promise<T>);guard();return value; }
    const refreshPrefix = key + "|" + generation + "|refresh";
    const refreshInProgress = operation !== "daily" && !forceRefresh &&
      [...this.flights.keys()].some(key => key === refreshPrefix || key.startsWith(refreshPrefix + "|"));
    const refresh = refreshInProgress && coalesce ? this.flights.get(refreshPrefix) : undefined;
    if (refresh) { this.coalesced++; this.persistCounters(); const value=await (refresh as Promise<T>);guard();return value; }
    const writeId = ++this.sequence;
    if (!refreshInProgress) this.latestWrite.set(key, writeId);
    const pending = Promise.resolve().then(()=>{guard();return loader();}).then(value => {
      guard();
      try {
        const completed = this.clock();
        if (nativePersonalRevision()===revision && generation === this.generation && this.latestWrite.get(key) === writeId && this.allowed(operation, namespace) && (operation !== "daily" || completed < cacheExpiry(operation, now))) {
          if (!valid(value) && !negative(value)) {
            if (forceRefresh && (operation === "playlistDetail" || operation === "playlistTracks")) {
              const previous = this.memory.get(key);
              if (previous) this.bytes -= Buffer.byteLength(previous.payload);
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
          if (bytes <= 5 * 1024 * 1024) {
            const next = { payload, created: completed, lastTouched: completed, expires: isNegative ? completed + Math.min(120000, this.ttl(operation, namespace)) : this.expiry(operation, completed, namespace) };
            this.remember(key, next);
            const db = this.database();
            db.prepare("INSERT OR REPLACE INTO entries VALUES(?,?,?,?,?,?)").run(key, payload, completed, next.expires, completed, bytes);
            db.prepare("DELETE FROM entries WHERE created<=?").run(completed - 90 * DAY);
            db.exec("DELETE FROM entries WHERE k IN (SELECT k FROM entries ORDER BY accessed DESC LIMIT -1 OFFSET 20000)");
            while (Number(db.prepare("SELECT COALESCE(SUM(bytes),0) AS total FROM entries").get()?.total ?? 0) > this.budget()) {
              db.exec("DELETE FROM entries WHERE k IN (SELECT k FROM entries ORDER BY accessed LIMIT 100)");
            }
            this.maintain(db, this.diskBytes() > this.budget());
          }
        }
      } catch { /* Preserve successful network result when caching fails. */ }
      return value;
    }).catch(error => {
      const time = this.clock();
      if (!forceRefresh && generation === this.generation && this.allowed(operation, namespace) && this.policy.staleOnError !== false &&
        !["daily", "playlistDetail", "playlistTracks", "comments", "commentReplies"].includes(operation) && transientError(error) &&
        entry && time >= entry.created && time < entry.created + Math.max(maxAge[operation], this.ttl(operation, namespace))) {
        try {
          const value = JSON.parse(entry.payload) as T;
          if (valid(value)) { this.staleHits++; this.persistCounters(); try { this.onStaleHit?.(operation); } catch { /* Optional notification */ } return value; }
        } catch { /* preserve original error */ }
      }
      throw error;
    }).finally(() => {
      this.flights.delete(flightKey);
      if (![...this.flights.keys()].some(flight => flight.startsWith(key + "|"))) this.latestWrite.delete(key);
    });
    this.flights.set(flightKey, pending);
    const result=await pending;guard();return result;
  }
  close() { this.db?.close(); this.db = undefined; }
}
export const publicRequestCache = new PublicRequestCache();
