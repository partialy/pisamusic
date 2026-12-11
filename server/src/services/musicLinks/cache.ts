import { randomUUID } from "node:crypto";
import { setTimeout as sleep } from "node:timers/promises";
import { createClient } from "redis";
import type { LinkOperationTrace } from "./trace";
import type { MusicLinkEntry } from "./types";
import type { MusicLinkCachePolicy } from "../../config/musicSources";

const PREFIX = "pisa:music-links:v1:";
const LOCK_MS = 20_000;
const REMOVE_IF_CURRENT = "if redis.call('GET',KEYS[1]) == ARGV[1] then return redis.call('DEL',KEYS[1]) else return 0 end";
type HotEntry = { entry: MusicLinkEntry; until: number; bytes: number };

const local = new Map<string, HotEntry>();
let maxEntries = 3000;
let maxBytes = 32 * 1024 * 1024;
let enabled = true;
let cleanupSeconds = 60;
let localBytes = 0;
let redisSoftMaxEntries = 0;
let redisAdmissionCount: number | undefined;
let redisAdmissionSampleAt = 0;
let redisAdmissionPending: Promise<void> | undefined;
let admissionRevision = 0;
let lastPurge = 0;
let cleanupTimer: ReturnType<typeof setInterval> | undefined;
const metrics = { expired: 0, evicted: 0, redisCommands: 0, redisErrors: 0, redisTimeouts: 0, redisLastLatencyMs: null as number | null, redisWrites: 0, redisWriteFailures: 0, redisAdmissionSkipped: 0, memoryHits: 0, redisHits: 0, dbHits: 0, origin: 0 };
export function recordCacheTier(tier: "memory" | "redis" | "db" | "origin") {
  if (tier === "origin") metrics.origin++;
  else if (tier === "memory") metrics.memoryHits++;
  else if (tier === "redis") metrics.redisHits++;
  else metrics.dbHits++;
}
function deleteLocal(key: string): boolean {
  const value = local.get(key);
  if (!value) return false;
  localBytes -= value.bytes;
  return local.delete(key);
}
export function purgeExpiredLocalMusicLinks(now = Date.now()): number {
  lastPurge = Date.now();
  let count = 0;
  for (const [key, value] of local) if (value.until <= now && deleteLocal(key)) count++;
  metrics.expired += count;
  return count;
}
function trimLocal() {
  while (local.size > maxEntries || localBytes > maxBytes) {
    const key = local.keys().next().value;
    if (key === undefined) break;
    deleteLocal(key);
    metrics.evicted++;
  }
}
export function configureLocalMusicLinks(policy: MusicLinkCachePolicy): void {
  const nextSoftLimit = policy.redisSoftMaxEntries ?? 0;
  if (redisSoftMaxEntries !== nextSoftLimit) {
    redisSoftMaxEntries = nextSoftLimit;
    redisAdmissionCount = undefined;
    redisAdmissionSampleAt = 0;
    admissionRevision++;
  }
  if (redisSoftMaxEntries > 0) refreshRedisAdmission();
  const nextSeconds = policy.memoryCleanupIntervalSeconds ?? 60;
  const nextEntries = policy.memoryMaxEntries ?? 3000;
  const nextBytes = (policy.memoryMaxSizeMB ?? 32) * 1024 * 1024;
  const nextEnabled = policy.memoryEnabled !== false;
  const changed = enabled !== nextEnabled || maxEntries !== nextEntries || maxBytes !== nextBytes;
  enabled = nextEnabled; maxEntries = nextEntries; maxBytes = nextBytes;
  if (!cleanupTimer || cleanupSeconds !== nextSeconds) {
    if (cleanupTimer) clearInterval(cleanupTimer);
    cleanupSeconds = nextSeconds;
    cleanupTimer = setInterval(purgeExpiredLocalMusicLinks, cleanupSeconds * 1000);
    cleanupTimer.unref();
  }
  if (!enabled) clearLocalMusicLinks();
  else if (changed) { purgeExpiredLocalMusicLinks(); trimLocal(); }
}
export function localMusicLinkRuntime() {
  const now = Date.now();
  let expired = 0;
  for (const item of local.values()) if (item.until <= now) expired++;
  return { size: local.size, capacity: maxEntries, enabled, valid: local.size - expired, expired,
    estimatedBytes: localBytes, maxEstimatedBytes: maxBytes, cleanupSeconds,
    instance: process.pid, process: process.memoryUsage(), counters: { ...metrics } };
}
const active = new Map<string, { work: Promise<unknown>; trace?: LinkOperationTrace }>();
let redis: ReturnType<typeof createClient> | undefined;
let lastRedisError = 0;

function redisUnavailable() {
  if (Date.now() - lastRedisError < 60_000) return;
  lastRedisError = Date.now();
  console.warn("[music-link] Redis 不可用，启用本地缓存");
}

export function startMusicLinkCache(): void {
  if (redis || !process.env.MUSIC_LINK_REDIS_URL) return;
  let client: ReturnType<typeof createClient>;
  try {
    client = createClient({
      url: process.env.MUSIC_LINK_REDIS_URL,
      disableOfflineQueue: true,
      commandsQueueMaxLength: 256,
      socket: { connectTimeout: 1500 },
    });
  } catch {
    redisUnavailable();
    return;
  }
  client.on("error", redisUnavailable);
  redis = client;
  void client.connect().catch(redisUnavailable);
}

export function stopMusicLinkCache(): void {
  if (redis?.isOpen) redis.destroy();
  redis = undefined;
  redisAdmissionCount = undefined;
  redisAdmissionSampleAt = 0;
  admissionRevision++;
  if (cleanupTimer) clearInterval(cleanupTimer);
  cleanupTimer = undefined;
}

async function redisCommand<T>(run: (client: ReturnType<typeof createClient>) => Promise<T>): Promise<T | undefined> {
  const client = redis;
  if (!client?.isReady) return;
  const started = Date.now();
  metrics.redisCommands++;
  let timer: ReturnType<typeof setTimeout> | undefined;
  const timedOut = new Promise<undefined>(resolve => {
    timer = setTimeout(() => {
      metrics.redisTimeouts++;
      redisUnavailable();
      resolve(undefined);
    }, 700);
    timer.unref();
  });
  try {
    return await Promise.race([run(client), timedOut]);
  } catch {
    metrics.redisErrors++;
    redisUnavailable();
    return;
  } finally {
    metrics.redisLastLatencyMs = Date.now() - started;
    clearTimeout(timer);
  }
}

export function readSharedCacheValue(key: string) {
  return redisCommand(client => client.get(key));
}

export async function writeSharedCacheValue(key: string, value: string, ttlMs: number): Promise<void> {
  const result = await redisCommand(client => client.set(key, value, { expiration: { type: "PX", value: ttlMs } }));
  if (result === "OK") metrics.redisWrites++;
  else if (redis) metrics.redisWriteFailures++;
}

export function populateLocalMusicLink(key: string, entry: MusicLinkEntry, ttlMs: number): void {
  if (!enabled || ttlMs <= 0) return;
  deleteLocal(key);
  // 序列化字节数是预算估算，不等同于 V8 对象真实堆占用。
  const bytes = Buffer.byteLength(key) + Buffer.byteLength(JSON.stringify(entry)) + 128;
  if (bytes > maxBytes) return;
  local.set(key, { entry, until: Date.now() + ttlMs, bytes });
  localBytes += bytes;
  if (local.size > maxEntries || localBytes > maxBytes) {
    if (Date.now() - lastPurge >= 1000) purgeExpiredLocalMusicLinks();
    trimLocal();
  }
}

export async function readHotMusicLink(key: string, onHit?: (tier: "redis" | "memory") => void): Promise<MusicLinkEntry | undefined> {
  const remote = await readSharedCacheValue(PREFIX + key);
  if (typeof remote === "string") {
    try { const entry=JSON.parse(remote) as MusicLinkEntry; onHit?.("redis"); return entry; }
    catch { return; }
  }
  // Redis 正常返回未命中包括其他实例已失效的情况。
  if (remote === null) return;
  const cached = local.get(key);
  if (cached && cached.until > Date.now()) {
    local.delete(key); local.set(key, cached); // LRU，不延长 TTL
    onHit?.("memory"); return cached.entry;
  }
  if (cached && deleteLocal(key)) metrics.expired++;
}

export async function writeHotMusicLink(key: string, entry: MusicLinkEntry, ttlMs: number): Promise<void> {
  if (ttlMs <= 0) return;
  populateLocalMusicLink(key, entry, ttlMs);
  const value = JSON.stringify(entry);
  if (!redisSoftMaxEntries || !redis?.isReady) {
    await writeSharedCacheValue(PREFIX + key, value, ttlMs);
    return;
  }
  // 仅取链业务键受软上限约束，不改 Redis 全局配置或其他模块的键。
  refreshRedisAdmission();
  const limit = redisSoftMaxEntries;
  const full = redisAdmissionCount !== undefined && redisAdmissionCount >= limit;
  if (!full) {
    const inserted = await redisCommand(client => client.set(PREFIX + key, value, { condition: "NX", expiration: { type: "PX", value: ttlMs } }));
    if (inserted === "OK") {
      if (redisAdmissionCount !== undefined) redisAdmissionCount++;
      metrics.redisWrites++; return;
    }
    if (inserted === undefined) { metrics.redisWriteFailures++; return; }
  }
  const updated = await redisCommand(client => client.set(PREFIX + key, value, { condition: "XX", expiration: { type: "PX", value: ttlMs } }));
  if (updated === "OK") metrics.redisWrites++;
  else if (updated === null && full) metrics.redisAdmissionSkipped++;
  else if (updated === null) {
    // NX 与 XX 之间发生过期，普通写入兜底；软上限允许短时偏差。
    await writeSharedCacheValue(PREFIX + key, value, ttlMs);
    if (redisAdmissionCount !== undefined) redisAdmissionCount++;
  } else metrics.redisWriteFailures++;
}

export async function removeHotMusicLink(key: string, entry: MusicLinkEntry): Promise<void> {
  if (local.get(key)?.entry.version === entry.version) deleteLocal(key);
  await redisCommand(client => client.eval(REMOVE_IF_CURRENT, {
    keys: [PREFIX + key], arguments: [JSON.stringify(entry)],
  }));
}

export async function combineMusicLinkRequests<T>(key: string, action: () => Promise<T>, trace?: LinkOperationTrace, onComplete?: (trace: LinkOperationTrace, joined: boolean) => void): Promise<T> {
  const pending = active.get(key);
  if (pending) {
    try { return await pending.work as T; }
    finally { if (pending.trace) onComplete?.(pending.trace,true); }
  }
  const work = action();
  active.set(key, {work,trace});
  try {
    return await work;
  } finally {
    active.delete(key);
    if (trace) onComplete?.(trace,false);
  }
}

export async function withMusicLinkRefreshLock<T>(key: string, action: () => Promise<T>): Promise<T> {
  const lockKey = PREFIX + "lock:" + key;
  const token = randomUUID();
  const deadline = Date.now() + 5000;
  do {
    const locked = await redisCommand(client => client.set(lockKey, token, {
      condition: "NX", expiration: { type: "PX", value: LOCK_MS },
    }));
    if (locked === undefined) return action();
    if (locked === "OK") {
      try {
        return await action();
      } finally {
        await redisCommand(client => client.eval(REMOVE_IF_CURRENT, { keys: [lockKey], arguments: [token] }));
      }
    }
    await sleep(100);
  } while (Date.now() < deadline);
  throw new Error("取链正在刷新");
}

export type LocalMusicLinkSnapshot = { key: string; entry: MusicLinkEntry; until: number };

/** 后台排查用：返回当前进程内存缓存的浅快照，过期条目也保留，由调用方标记状态。 */
export function snapshotLocalMusicLinks(): LocalMusicLinkSnapshot[] {
  return [...local.entries()].map(([key, value]) => ({ key, entry: value.entry, until: value.until }));
}

export function localMusicLinkCapacity(): number {
  return maxEntries;
}

export function deleteLocalMusicLinks(keys: readonly string[]): number {
  let removed = 0;
  for (const key of keys) if (deleteLocal(key)) removed += 1;
  return removed;
}

export function deleteLocalMusicLinksBySource(source: string): number {
  let removed = 0;
  for (const [key, value] of local) {
    if (value.entry.source === source && deleteLocal(key)) removed += 1;
  }
  return removed;
}

export function clearLocalMusicLinks(): number {
  const size = local.size;
  local.clear();
  localBytes = 0;
  return size;
}

export function sharedMusicCacheReady(): boolean {
  return Boolean(redis?.isReady);
}

async function deleteSharedKeys(keys: readonly string[]): Promise<number> {
  let deleted = 0;
  for (let index = 0; index < keys.length; index += 200) {
    const chunk = keys.slice(index, index + 200).map(key => PREFIX + key);
    const count = await redisCommand(client => client.del(chunk));
    deleted += Number(count ?? 0);
  }
  if (deleted > 0 && redisAdmissionCount !== undefined) redisAdmissionCount = Math.max(0, redisAdmissionCount - deleted);
  return deleted;
}

/** 删除指定缓存键（含 Redis 共享层），返回实际删除的键数量。 */
export function deleteSharedMusicLinks(keys: readonly string[]): Promise<number> {
  return deleteSharedKeys(keys);
}

/** 分批 SCAN 共享缓存键；达到上限即停止，避免大库阻塞 Redis。 */
export async function scanSharedMusicLinkKeys(maxKeys: number): Promise<{ keys: string[]; truncated: boolean }> {
  if (!redis?.isReady) return { keys: [], truncated: false };
  const keys = new Set<string>();
  let cursor = "0";
  let rounds = 0;
  do {
    const page = await redisCommand(client => client.scan(cursor, { MATCH: PREFIX + "*", COUNT: 500 }));
    if (!page) return { keys: [...keys], truncated: true };
    cursor = page.cursor;
    for (const key of page.keys) {
      if (/^[a-f0-9]{64}$/.test(key.slice(PREFIX.length))) keys.add(key.slice(PREFIX.length));
      if (keys.size >= maxKeys) return { keys: [...keys], truncated: true };
    }
    rounds += 1;
  } while (cursor !== "0" && rounds < 200);
  return { keys: [...keys], truncated: cursor !== "0" };
}

/** 共享层键数量概览，同样受扫描上限保护。 */
export async function countSharedMusicLinkKeys(maxKeys: number): Promise<{ keys: number; truncated: boolean }> {
  if (!redis?.isReady) return { keys: 0, truncated: false };
  const scanned = await scanSharedMusicLinkKeys(maxKeys);
  return { keys: scanned.keys.length, truncated: scanned.truncated };
}

/** 清空共享层缓存，返回删除数量；未配置 Redis 时返回 0。 */
export async function clearSharedMusicLinks(maxKeys = 20000): Promise<{ deleted: number; truncated: boolean }> {
  if (!redis?.isReady) return { deleted: 0, truncated: false };
  let deleted = 0;
  let cursor = "0";
  let rounds = 0;
  let truncated = false;
  do {
    const page = await redisCommand(client => client.scan(cursor, { MATCH: PREFIX + "*", COUNT: 500 }));
    if (!page) { if (redisAdmissionCount !== undefined) redisAdmissionCount = Math.max(0, redisAdmissionCount - deleted); return { deleted, truncated: true }; }
    cursor = page.cursor;
    const keys = page.keys.filter(key => /^[a-f0-9]{64}$/.test(key.slice(PREFIX.length)));
    if (keys.length) {
      const count = await redisCommand(client => client.del(keys));
      deleted += Number(count ?? 0);
    }
    rounds += 1;
    if (deleted >= maxKeys) {
      truncated = true;
      break;
    }
  } while (cursor !== "0" && rounds < 200);
  if (redisAdmissionCount !== undefined) redisAdmissionCount = Math.max(0, redisAdmissionCount - deleted);
  return { deleted, truncated: truncated || cursor !== "0" };
}

/** 只读 Redis 实例级内存及有界业务键抽样；不修改共享实例配置。 */
export async function sharedMusicLinkRuntime(keys: readonly string[]) {
  const configured = Boolean(process.env.MUSIC_LINK_REDIS_URL);
  const ready = sharedMusicCacheReady();
  const admission = { softMaxEntries: redisSoftMaxEntries, observedEntries: redisAdmissionCount ?? null };
  if (!ready) return { ...admission, configured, ready, usedMemory: null, maxMemory: null, policy: null, sampledKeys: 0, estimatedBytes: null };
  const info = await redisCommand(client => client.info("memory"));
  const fields = new Map(info?.split(/\r?\n/).filter(line => line.includes(":")).map(line => {
    const index = line.indexOf(":"); return [line.slice(0, index), line.slice(index + 1)] as const;
  }) ?? []);
  const numberField = (key: string) => fields.has(key) ? Number(fields.get(key)) : null;
  const sample = keys.slice(0, 32);
  const sizes = await Promise.all(sample.map(key => redisCommand<unknown>(client => client.sendCommand(["MEMORY", "USAGE", PREFIX + key]))));
  const valid = sizes.filter((size): size is number => typeof size === "number" && Number.isFinite(size));
  return { ...admission, configured, ready, usedMemory: numberField("used_memory"), maxMemory: numberField("maxmemory"),
    policy: fields.get("maxmemory_policy") ?? null, sampledKeys: valid.length,
    estimatedBytes: valid.length ? Math.round(valid.reduce((a,b) => a+b, 0) / valid.length * keys.length) : keys.length === 0 ? 0 : null };
}

/** 单实例近似准入：有界 SCAN，不在每次请求中扫描；TTL 释放后重新开放新键。 */
function refreshRedisAdmission(): void {
  if (!redisSoftMaxEntries || !redis?.isReady || redisAdmissionPending || Date.now() - redisAdmissionSampleAt < 60_000) return;
  const revision = admissionRevision;
  const limit = redisSoftMaxEntries;
  redisAdmissionSampleAt = Date.now();
  redisAdmissionPending = scanSharedMusicLinkKeys(limit).then(scanned => {
    if (revision !== admissionRevision) return;
    if (!scanned.truncated || scanned.keys.length >= limit) redisAdmissionCount = scanned.keys.length;
    else redisAdmissionCount = undefined; // 部分扫描不能当成精确值
  }).catch(() => { if (revision === admissionRevision) redisAdmissionCount = undefined; }).finally(() => { redisAdmissionPending = undefined; });
}
