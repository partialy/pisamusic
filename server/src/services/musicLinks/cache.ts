import { randomUUID } from "node:crypto";
import { AsyncLocalStorage } from "node:async_hooks";
const refreshLease = new AsyncLocalStorage<{key:string;token:string;lost:()=>boolean}>();
import { MusicLinkError } from "./types";
import { setTimeout as sleep } from "node:timers/promises";
import type { LinkOperationTrace } from "./trace";
import type { MusicLinkEntry } from "./types";
import type { MusicLinkCachePolicy } from "../../config/musicSources";

const PREFIX = "pisa:music-links:v1:";
const LOCK_MS = 20_000;
const RENEW_IF_CURRENT = "if redis.call('GET',KEYS[1]) == ARGV[1] then return redis.call('PEXPIRE',KEYS[1],ARGV[2]) else return 0 end";
const REMOVE_IF_CURRENT = "if redis.call('GET',KEYS[1]) == ARGV[1] then return redis.call('DEL',KEYS[1]) else return 0 end";
type HotEntry = { entry: MusicLinkEntry; until: number; bytes: number; epoch?: string; revision: number };

const local = new Map<string, HotEntry>();
let maxEntries = 3000;
let maxBytes = 32 * 1024 * 1024;
let policyMemoryEnabled = true;
let enabled = true;
let localRevision = 1;
let cleanupSeconds = 60;
let localBytes = 0;

function currentRole(): "standalone" | "master" | "worker" {
  return process.env.SERVER_ROLE === "master"
    ? "master"
    : process.env.SERVER_ROLE === "worker"
      ? "worker"
      : "standalone";
}
function isWorkerRole(): boolean {
  return process.env.SERVER_ROLE === "worker";
}
function isClusterRole(): boolean {
  return process.env.SERVER_ROLE === "master" || process.env.SERVER_ROLE === "worker";
}
export function getLocalMusicLinkRevision(): number {
  return localRevision;
}
export function bumpLocalMusicLinkRevision(): number {
  localRevision += 1;
  return localRevision;
}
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
  policyMemoryEnabled = policy.memoryEnabled !== false;
  const nextEnabled = policyMemoryEnabled && !isWorkerRole();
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
  const role = currentRole();
  const disabledReason = enabled ? null : (isWorkerRole() ? "worker_role" : "policy_disabled");
  return { size: local.size, capacity: maxEntries, enabled, role, disabledReason, valid: local.size - expired, expired,
    estimatedBytes: localBytes, maxEstimatedBytes: maxBytes, cleanupSeconds,
    instance: process.pid, process: process.memoryUsage(), counters: { ...metrics } };
}
const active = new Map<string, { work: Promise<unknown>; trace?: LinkOperationTrace }>();
type MusicLinkRedis = ReturnType<typeof import("redis").createClient>;
let redis: MusicLinkRedis | undefined;
const lastRedisErrors = new Map<string,number>();
export function classifyMusicLinkRedisError(error:unknown,phase:string):string{
  const e=error as {name?:string;code?:string;message?:string}|undefined;
  const value=[e?.name,e?.code,e?.message].join(" ");
  if(/WRONGPASS|NOAUTH|AUTH failed|invalid username-password|wrong number of arguments for ['"]?auth|AUTH.*password|authentication/i.test(value))return "认证失败";
  if(/NOPERM|permission denied/i.test(value))return "权限不足";
  if(/timeout|timed out|ETIMEDOUT|超时|超过 700 ms/i.test(value))return phase==="连接"?"连接超时":"命令超时";
  if(/ECONNREFUSED/i.test(value))return "连接被拒绝";
  if(/ENOTFOUND|EAI_AGAIN/i.test(value))return "DNS 解析失败";
  if(/ECONNRESET|socket closed|EPIPE|connection closed/i.test(value))return "连接中断";
  if(/OOM|out of memory/i.test(value))return "Redis 内存不足";
  if(/READONLY/i.test(value))return "Redis 只读";
  if(/invalid url|invalid protocol|ERR_INVALID_URL/i.test(value))return "连接配置错误";
  if(/unknown command/i.test(value))return "命令不受支持";
  if(/CLUSTERDOWN|LOADING|BUSY|MASTERDOWN/i.test(value))return "Redis 服务未就绪";
  return phase==="执行命令"?"命令执行失败":phase==="创建客户端"?"客户端初始化失败":"连接失败";
}
function redisUnavailable(error?: unknown, phase = "连接") {
  const category=classifyMusicLinkRedisError(error,phase);
  const key=phase+":"+category;
  const now=Date.now();
  if(now-(lastRedisErrors.get(key)??0)<60_000)return;
  lastRedisErrors.set(key,now);
  const raw=error instanceof Error?error.message:"";
  const reason=raw.replace(/rediss?:\/\/[^\s]+/gi,"[Redis URL]").replace(/[\r\n]+/g," ").slice(0,240);
  console.warn(`[music-link] Redis ${category}`,process.env.SERVER_ROLE==="master"||process.env.SERVER_ROLE==="worker"?"多机模式停止回源":"单机模式使用本地缓存",`阶段=${phase}`,reason||"未知原因");
}

export function startMusicLinkCache(): void {
  if (redis || !process.env.MUSIC_LINK_REDIS_URL) return;
  let client: MusicLinkRedis;
  try {
    const { createClient }: typeof import("redis") = require("redis");
    client = createClient({
      url: process.env.MUSIC_LINK_REDIS_URL,
      disableOfflineQueue: true,
      commandsQueueMaxLength: 256,
      socket: { connectTimeout: 1500 },
    });
  } catch (error) {
    redisUnavailable(error, "创建客户端");
    return;
  }
  client.on("error", error => redisUnavailable(error, "连接"));
  client.on("ready", () => { lastRedisErrors.clear(); console.info("[music-link] Redis 已连接"); });
  redis = client;
  void client.connect().catch(error => redisUnavailable(error, "连接"));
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

async function redisCommand<T>(run: (client: MusicLinkRedis) => Promise<T>): Promise<T | undefined> {
  const client = redis;
  if (!client?.isReady) return;
  const started = Date.now();
  metrics.redisCommands++;
  let timer: ReturnType<typeof setTimeout> | undefined;
  const timedOut = new Promise<undefined>(resolve => {
    timer = setTimeout(() => {
      metrics.redisTimeouts++;
      redisUnavailable(new Error("命令超过 700 ms"), "命令超时");
      resolve(undefined);
    }, 700);
    timer.unref();
  });
  try {
    return await Promise.race([run(client), timedOut]);
  } catch (error) {
    metrics.redisErrors++;
    redisUnavailable(error, "执行命令");
    return;
  } finally {
    metrics.redisLastLatencyMs = Date.now() - started;
    clearTimeout(timer);
  }
}

export async function nextSharedCredentialIndex(source:string, size:number):Promise<number>{
  const value=await redisCommand(client=>client.incr("pisa:music-links:credential-cursor:v1:"+source));
  if(typeof value!=="number")throw new MusicLinkError(503,"共享凭据轮询暂不可用");
  return (value-1)%size;
}
export async function writeSharedControlValue(key:string,value:string):Promise<void>{
  if(await redisCommand(client=>client.set(key,value))!=="OK")throw new MusicLinkError(503,"共享 Redis 控制状态写入失败");
}
export function readSharedCacheValue(key: string) {
  return redisCommand(client => client.get(key));
}

export async function writeSharedCacheValue(key: string, value: string, ttlMs: number): Promise<void> {
  const result = await redisCommand(client => client.set(key, value, { expiration: { type: "PX", value: ttlMs } }));
  if (result === "OK") metrics.redisWrites++;
  else if (redis) metrics.redisWriteFailures++;
}

export function populateLocalMusicLink(key: string, entry: MusicLinkEntry, ttlMs: number, epoch?: string, expectedRevision?: number): void {
  if (!enabled || ttlMs <= 0 || isWorkerRole()) return;
  if (expectedRevision !== undefined && expectedRevision !== localRevision) return;
  deleteLocal(key);
  // 序列化字节数是预算估算，不等同于 V8 对象真实堆占用。
  const bytes = Buffer.byteLength(key) + Buffer.byteLength(JSON.stringify(entry)) + 128;
  if (bytes > maxBytes) return;
  local.set(key, { entry, until: Date.now() + ttlMs, bytes, epoch, revision: localRevision });
  localBytes += bytes;
  if (local.size > maxEntries || localBytes > maxBytes) {
    if (Date.now() - lastPurge >= 1000) purgeExpiredLocalMusicLinks();
    trimLocal();
  }
}

export async function readHotMusicLink(
  key: string,
  onHit?: (tier: "redis" | "memory") => void,
  options?: { epoch?: string; populateTtl?: (entry: MusicLinkEntry) => number },
): Promise<MusicLinkEntry | undefined> {
  if (isClusterRole() && !sharedMusicCacheReady()) {
    throw new MusicLinkError(503, "共享 Redis 不可用");
  }
  // 步骤 1：查 L1 内存缓存（校验 TTL + 本地失效代次 + 控制面 epoch）
  if (enabled && !isWorkerRole()) {
    const now = Date.now();
    const cached = local.get(key);
    if (cached) {
      const expired = cached.until <= now;
      const staleRevision = cached.revision !== localRevision;
      const staleEpoch = options?.epoch !== undefined && cached.epoch !== options.epoch;
      if (expired || staleRevision || staleEpoch) {
        if (deleteLocal(key) && expired) metrics.expired++;
      } else {
        local.delete(key); local.set(key, cached); // LRU，不延长 TTL
        onHit?.("memory");
        return cached.entry;
      }
    }
  }
  // 步骤 2：未命中查 Redis 共享缓存，命中后按需回填 L1
  const readRevision = localRevision;
  const remote = await readSharedCacheValue(PREFIX + key);
  if (typeof remote === "string") {
    try {
      const entry = JSON.parse(remote) as MusicLinkEntry;
      if (enabled && !isWorkerRole() && options?.populateTtl) {
        const fillTtl = options.populateTtl(entry);
        if (fillTtl > 0) populateLocalMusicLink(key, entry, fillTtl, options.epoch, readRevision);
      }
      onHit?.("redis");
      return entry;
    } catch { return; }
  }
  // Redis 正常返回未命中
  if (remote === null) return;
  if (isClusterRole()) throw new MusicLinkError(503, "共享 Redis 不可用");
}

export async function writeHotMusicLink(
  key: string,
  entry: MusicLinkEntry,
  ttlMs: number,
  options?: { epoch?: string; revision?: number },
): Promise<void> {
  if (ttlMs <= 0) return;
  await assertMusicLinkRefreshLease();
  const value = JSON.stringify(entry);
  const lease = refreshLease.getStore();
  if (isClusterRole()) {
    if (lease) {
      // Lua 同时校验所有权并写入，避免过期持有者覆盖新缓存。
      refreshRedisAdmission();
      const full = redisSoftMaxEntries > 0 && redisAdmissionCount !== undefined && redisAdmissionCount >= redisSoftMaxEntries;
      const result = await redisCommand(client => client.eval("if redis.call('GET',KEYS[1])~=ARGV[1] then return -1 end local exists=redis.call('EXISTS',KEYS[2]) if ARGV[4]=='1' and exists==0 then return 0 end redis.call('SET',KEYS[2],ARGV[2],'PX',ARGV[3]) if exists==0 then return 2 end return 1", { keys: [lease.key, PREFIX + key], arguments: [lease.token, value, String(ttlMs), full ? "1" : "0"] }));
      if (result === 1 || result === 2) {
        if (result === 2 && redisAdmissionCount !== undefined) redisAdmissionCount++;
        metrics.redisWrites++;
        populateLocalMusicLink(key, entry, ttlMs, options?.epoch, options?.revision);
        return;
      }
      if (result === 0) {
        metrics.redisAdmissionSkipped++;
        return;
      }
      metrics.redisWriteFailures++;
      throw new MusicLinkError(503, "共享缓存刷新锁失效或 Redis 不可用");
    }
    // 无租约写路径（如单测或非锁回填）：仍必须确认 Redis 写入成功后再写 L1。
    if (!redis?.isReady) {
      metrics.redisWriteFailures++;
      throw new MusicLinkError(503, "共享 Redis 不可用");
    }
    if (!redisSoftMaxEntries) {
      const result = await redisCommand(client => client.set(PREFIX + key, value, { expiration: { type: "PX", value: ttlMs } }));
      if (result !== "OK") {
        metrics.redisWriteFailures++;
        throw new MusicLinkError(503, "共享缓存写入失败或 Redis 不可用");
      }
      metrics.redisWrites++;
      populateLocalMusicLink(key, entry, ttlMs, options?.epoch, options?.revision);
      return;
    }
    refreshRedisAdmission();
    const limit = redisSoftMaxEntries;
    const full = redisAdmissionCount !== undefined && redisAdmissionCount >= limit;
    if (!full) {
      const inserted = await redisCommand(client => client.set(PREFIX + key, value, { condition: "NX", expiration: { type: "PX", value: ttlMs } }));
      if (inserted === "OK") {
        if (redisAdmissionCount !== undefined) redisAdmissionCount++;
        metrics.redisWrites++;
        populateLocalMusicLink(key, entry, ttlMs, options?.epoch, options?.revision);
        return;
      }
      if (inserted === undefined) {
        metrics.redisWriteFailures++;
        throw new MusicLinkError(503, "共享缓存写入失败或 Redis 不可用");
      }
    }
    const updated = await redisCommand(client => client.set(PREFIX + key, value, { condition: "XX", expiration: { type: "PX", value: ttlMs } }));
    if (updated === "OK") {
      metrics.redisWrites++;
      populateLocalMusicLink(key, entry, ttlMs, options?.epoch, options?.revision);
      return;
    }
    if (updated === null && full) {
      metrics.redisAdmissionSkipped++;
      return;
    }
    if (updated === null) {
      const fallback = await redisCommand(client => client.set(PREFIX + key, value, { expiration: { type: "PX", value: ttlMs } }));
      if (fallback !== "OK") {
        metrics.redisWriteFailures++;
        throw new MusicLinkError(503, "共享缓存写入失败或 Redis 不可用");
      }
      if (redisAdmissionCount !== undefined) redisAdmissionCount++;
      metrics.redisWrites++;
      populateLocalMusicLink(key, entry, ttlMs, options?.epoch, options?.revision);
      return;
    }
    metrics.redisWriteFailures++;
    throw new MusicLinkError(503, "共享缓存写入失败或 Redis 不可用");
  }
  // 单机模式：无 Redis 或未连接时使用本地缓存兜底；软上限跳过写 Redis 时不写 L1。
  if (!redis || !redis.isReady) {
    populateLocalMusicLink(key, entry, ttlMs, undefined, options?.revision);
    return;
  }
  if (!redisSoftMaxEntries) {
    await writeSharedCacheValue(PREFIX + key, value, ttlMs);
    populateLocalMusicLink(key, entry, ttlMs, undefined, options?.revision);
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
      metrics.redisWrites++;
      populateLocalMusicLink(key, entry, ttlMs, undefined, options?.revision);
      return;
    }
    if (inserted === undefined) {
      metrics.redisWriteFailures++;
      populateLocalMusicLink(key, entry, ttlMs, undefined, options?.revision);
      return;
    }
  }
  const updated = await redisCommand(client => client.set(PREFIX + key, value, { condition: "XX", expiration: { type: "PX", value: ttlMs } }));
  if (updated === "OK") {
    metrics.redisWrites++;
    populateLocalMusicLink(key, entry, ttlMs, undefined, options?.revision);
  } else if (updated === null && full) {
    metrics.redisAdmissionSkipped++;
  } else if (updated === null) {
    // NX 与 XX 之间发生过期，普通写入兜底；软上限允许短时偏差。
    await writeSharedCacheValue(PREFIX + key, value, ttlMs);
    if (redisAdmissionCount !== undefined) redisAdmissionCount++;
    populateLocalMusicLink(key, entry, ttlMs, undefined, options?.revision);
  } else {
    metrics.redisWriteFailures++;
    populateLocalMusicLink(key, entry, ttlMs, undefined, options?.revision);
  }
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

export async function assertMusicLinkRefreshLease():Promise<void>{
  const lease=refreshLease.getStore();
  if(!lease || (process.env.SERVER_ROLE!=="master"&&process.env.SERVER_ROLE!=="worker"))return;
  if(lease.lost()||await readSharedCacheValue(lease.key)!==lease.token)throw new MusicLinkError(503,"取链刷新锁已失效");
}
export async function withMusicLinkRefreshLock<T>(key: string, action: () => Promise<T>): Promise<T> {
  const lockKey = PREFIX + "lock:" + key;
  const token = randomUUID();
  const deadline = Date.now() + 5000;
  do {
    const locked = await redisCommand(client => client.set(lockKey, token, {
      condition: "NX", expiration: { type: "PX", value: LOCK_MS },
    }));
    if (locked === undefined) {
      if(process.env.SERVER_ROLE==="master"||process.env.SERVER_ROLE==="worker") throw new MusicLinkError(503,"共享 Redis 不可用");
      return action();
    }
    if (locked === "OK") {
      let lost=false, renewing=false;
      const renew=setInterval(async()=>{
        if(renewing||lost)return;renewing=true;
        try{const result=await redisCommand(client=>client.eval(RENEW_IF_CURRENT,{keys:[lockKey],arguments:[token,String(LOCK_MS)]}));if(Number(result)!==1)lost=true;}
        finally{renewing=false;}
      },Math.floor(LOCK_MS/3));
      renew.unref();
      try {
        const result=await refreshLease.run({key:lockKey,token,lost:()=>lost},action);
        if(lost&&(process.env.SERVER_ROLE==="master"||process.env.SERVER_ROLE==="worker"))throw new MusicLinkError(503,"取链刷新锁已失效");
        return result;
      } finally {
        clearInterval(renew);
        await redisCommand(client => client.eval(REMOVE_IF_CURRENT, { keys: [lockKey], arguments: [token] }));
      }
    }
    await sleep(100);
  } while (Date.now() < deadline);
  throw new MusicLinkError(503,"取链正在刷新");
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
  localRevision += 1;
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
    if(count===undefined && process.env.SERVER_ROLE==="master")throw new MusicLinkError(503,"共享 Redis 删除失败");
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
  if (!redis?.isReady) {
    if(process.env.SERVER_ROLE==="master")throw new MusicLinkError(503,"共享 Redis 不可用");
    return {deleted:0,truncated:false};
  }
  let deleted = 0;
  let cursor = "0";
  let rounds = 0;
  let truncated = false;
  do {
    const page = await redisCommand(client => client.scan(cursor, { MATCH: PREFIX + "*", COUNT: 500 }));
    if (!page && process.env.SERVER_ROLE==="master")throw new MusicLinkError(503,"共享 Redis 扫描失败");
    if (!page) { if (redisAdmissionCount !== undefined) redisAdmissionCount = Math.max(0, redisAdmissionCount - deleted); return { deleted, truncated: true }; }
    cursor = page.cursor;
    const keys = page.keys.filter(key => /^[a-f0-9]{64}$/.test(key.slice(PREFIX.length)));
    if (keys.length) {
      const count = await redisCommand(client => client.del(keys));
      if(count===undefined && process.env.SERVER_ROLE==="master")throw new MusicLinkError(503,"共享 Redis 清理失败");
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
