import { randomUUID } from "node:crypto";
import { setTimeout as sleep } from "node:timers/promises";
import { createClient } from "redis";
import type { LinkOperationTrace } from "./trace";
import type { MusicLinkEntry } from "./types";

const PREFIX = "pisa:music-links:v1:";
const LOCK_MS = 20_000;
const HOT_LIMIT = 3000;
const REMOVE_IF_CURRENT = "if redis.call('GET',KEYS[1]) == ARGV[1] then return redis.call('DEL',KEYS[1]) else return 0 end";
type HotEntry = { entry: MusicLinkEntry; until: number };

const local = new Map<string, HotEntry>();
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
}

async function redisCommand<T>(run: (client: ReturnType<typeof createClient>) => Promise<T>): Promise<T | undefined> {
  const client = redis;
  if (!client?.isReady) return;
  let timer: ReturnType<typeof setTimeout> | undefined;
  const timedOut = new Promise<undefined>(resolve => {
    timer = setTimeout(() => {
      redisUnavailable();
      resolve(undefined);
    }, 700);
    timer.unref();
  });
  try {
    return await Promise.race([run(client), timedOut]);
  } catch {
    redisUnavailable();
    return;
  } finally {
    clearTimeout(timer);
  }
}

export function readSharedCacheValue(key: string) {
  return redisCommand(client => client.get(key));
}

export async function writeSharedCacheValue(key: string, value: string, ttlMs: number): Promise<void> {
  await redisCommand(client => client.set(key, value, { expiration: { type: "PX", value: ttlMs } }));
}

export function populateLocalMusicLink(key: string, entry: MusicLinkEntry, ttlMs: number): void {
  if (ttlMs <= 0) return;
  local.delete(key);
  if (local.size >= HOT_LIMIT) {
    const oldest = local.keys().next().value;
    if (oldest !== undefined) local.delete(oldest);
  }
  local.set(key, { entry, until: Date.now() + ttlMs });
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
  if (cached && cached.until > Date.now()) { onHit?.("memory"); return cached.entry; }
  local.delete(key);
}

export async function writeHotMusicLink(key: string, entry: MusicLinkEntry, ttlMs: number): Promise<void> {
  if (ttlMs <= 0) return;
  populateLocalMusicLink(key, entry, ttlMs);
  await writeSharedCacheValue(PREFIX + key, JSON.stringify(entry), ttlMs);
}

export async function removeHotMusicLink(key: string, entry: MusicLinkEntry): Promise<void> {
  if (local.get(key)?.entry.version === entry.version) local.delete(key);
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
  return HOT_LIMIT;
}

export function deleteLocalMusicLinks(keys: readonly string[]): number {
  let removed = 0;
  for (const key of keys) if (local.delete(key)) removed += 1;
  return removed;
}

export function clearLocalMusicLinks(): number {
  const size = local.size;
  local.clear();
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
  return deleted;
}

/** 删除指定缓存键（含 Redis 共享层），返回实际删除的键数量。 */
export function deleteSharedMusicLinks(keys: readonly string[]): Promise<number> {
  return deleteSharedKeys(keys);
}

/** 分批 SCAN 共享缓存键；达到上限即停止，避免大库阻塞 Redis。 */
export async function scanSharedMusicLinkKeys(maxKeys: number): Promise<{ keys: string[]; truncated: boolean }> {
  if (!redis?.isReady) return { keys: [], truncated: false };
  const keys: string[] = [];
  let cursor = "0";
  let rounds = 0;
  do {
    const page = await redisCommand(client => client.scan(cursor, { MATCH: PREFIX + "*", COUNT: 500 }));
    if (!page) return { keys, truncated: true };
    cursor = page.cursor;
    for (const key of page.keys) {
      if (!key.startsWith(PREFIX + "lock:")) keys.push(key.slice(PREFIX.length));
      if (keys.length >= maxKeys) return { keys, truncated: true };
    }
    rounds += 1;
  } while (cursor !== "0" && rounds < 200);
  return { keys, truncated: cursor !== "0" };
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
    if (!page) return { deleted, truncated: true };
    cursor = page.cursor;
    const keys = page.keys.filter(key => !key.startsWith(PREFIX + "lock:"));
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
  return { deleted, truncated };
}
