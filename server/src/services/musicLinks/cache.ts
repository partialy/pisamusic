import { randomUUID } from "node:crypto";
import { setTimeout as sleep } from "node:timers/promises";
import { createClient } from "redis";
import type { MusicLinkEntry } from "./types";

const PREFIX = "pisa:music-links:v1:";
const LOCK_MS = 20_000;
const HOT_LIMIT = 3000;
const REMOVE_IF_CURRENT = "if redis.call('GET',KEYS[1]) == ARGV[1] then return redis.call('DEL',KEYS[1]) else return 0 end";
type HotEntry = { entry: MusicLinkEntry; until: number };

const local = new Map<string, HotEntry>();
const active = new Map<string, Promise<unknown>>();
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

export async function readHotMusicLink(key: string): Promise<MusicLinkEntry | undefined> {
  const remote = await readSharedCacheValue(PREFIX + key);
  if (typeof remote === "string") {
    try { return JSON.parse(remote) as MusicLinkEntry; }
    catch { return; }
  }
  // Redis 正常返回未命中包括其他实例已失效的情况。
  if (remote === null) return;
  const cached = local.get(key);
  if (cached && cached.until > Date.now()) return cached.entry;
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

export async function combineMusicLinkRequests<T>(key: string, action: () => Promise<T>): Promise<T> {
  const pending = active.get(key);
  if (pending) return pending as Promise<T>;
  const work = action();
  active.set(key, work);
  try {
    return await work;
  } finally {
    active.delete(key);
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
