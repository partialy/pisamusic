import { withCacheMutation } from "../nodes/drain";
import { clearPersistentMusicLinks, deletePersistentMusicLinks } from "../../db/musicLinkCacheStore";
import { readMusicLinkStatsMeta } from "../../db/musicLinkStatsStore";
import {
  clearLocalMusicLinks, clearSharedMusicLinks, scanSharedMusicLinkKeys, deleteLocalMusicLinks,
  localMusicLinkRuntime, sharedMusicLinkRuntime, purgeExpiredLocalMusicLinks,
  deleteSharedMusicLinks, sharedMusicCacheReady, snapshotLocalMusicLinks,
} from "./cache";

const MAX_DELETE_KEYS = 500;
const REDIS_SCAN_LIMIT = 5000;
const CACHE_KEY_PATTERN = /^[a-f0-9]{64}$/;

export class MusicCacheRequestError extends Error {}

export type MusicCacheEntryItem = {
  key: string;
  source: string;
  songId: string;
  variant: string;
  quality: string;
  requests: number;
  hits: number;
  hitRate: number | null;
  fetchedAt: number;
  expiresAt: number | null;
  remainingMs: number;
  mediaUrl: string;
  host: string;
};

function hostOf(url: string): string {
  try {
    return new URL(url).host;
  } catch {
    return "—";
  }
}

const SHARED_SUMMARY_TTL = 60_000;
type SharedSummary = Omit<Awaited<ReturnType<typeof sharedMusicLinkRuntime>>, "estimatedBytes"> & { estimatedBytes: number | null; keys: number; truncated: boolean; sampledAt: number };
let sharedSummaryCache: { at: number; value: SharedSummary } | undefined;
let sharedSummaryPending: Promise<SharedSummary> | undefined;
let summaryGeneration = 0;
function invalidateSharedSummary() { sharedSummaryCache = undefined; summaryGeneration++; }


/** Redis 键数量概览需要扫描，按 60 秒缓存，避免频繁刷新页面时反复 SCAN。 */
async function sharedSummary() {
  if (sharedSummaryCache && sharedSummaryCache.value.ready === sharedMusicCacheReady() && Date.now() - sharedSummaryCache.at < SHARED_SUMMARY_TTL) return sharedSummaryCache.value;
  if (sharedSummaryPending) return sharedSummaryPending;
  const generation = summaryGeneration;
  sharedSummaryPending = (async () => {
    const scanned = await scanSharedMusicLinkKeys(REDIS_SCAN_LIMIT);
    const runtime = await sharedMusicLinkRuntime(scanned.keys);
    const value = { ...runtime, estimatedBytes: scanned.truncated && !runtime.sampledKeys ? null : runtime.estimatedBytes, keys: scanned.keys.length, truncated: scanned.truncated, sampledAt: Date.now() };
    if (generation === summaryGeneration) sharedSummaryCache = { at: Date.now(), value };
    return value;
  })().finally(() => { sharedSummaryPending = undefined; });
  return sharedSummaryPending;
}

/**
 * 列出当前进程内存中的全部取链缓存，含尚未命中的新写入条目。
 * 缓存键是哈希，歌曲信息通过累计统计表反查，音源可回退到缓存记录。
 */
export async function musicCacheRuntime() {
  const redis = await sharedSummary();
  return { memory: localMusicLinkRuntime(), redis, generatedAt: Date.now() };
}
export async function listMusicCacheEntries(options?: { offset: number; limit: number; keyword: string; status: string }) {
  const now = Date.now();
  const snapshot = snapshotLocalMusicLinks().filter(item =>
    !options?.status || options.status === "all" || (options.status === "expired" ? item.until <= now : item.until > now)
  ).sort((a,b) => b.entry.fetchedAt - a.entry.fetchedAt || a.key.localeCompare(b.key));
  const keyword = options?.keyword.trim().toLowerCase();
  const selected = options && !keyword ? snapshot.slice(options.offset, options.offset + options.limit) : snapshot;
  const meta = await readMusicLinkStatsMeta(selected.map(item => item.key));
  const metaMap = new Map(meta.map(row => [row.cache_key, row]));
  const list: MusicCacheEntryItem[] = selected.map(({ key, entry, until }) => {
    const stat = metaMap.get(key);
    const requests = Number(stat?.requests ?? 0);
    const hits = Number(stat?.hits ?? 0);
    return {
      key,
      source: stat?.source ?? entry.source ?? "unknown",
      songId: stat?.song_id ?? "",
      variant: stat?.variant ?? "",
      quality: stat?.quality ?? "",
      requests,
      hits,
      hitRate: requests > 0 ? hits / requests : null,
      fetchedAt: Number(entry.fetchedAt ?? 0),
      expiresAt: entry.expiresAt ?? null,
      remainingMs: Math.max(0, until - now),
      mediaUrl: entry.mediaUrl ?? "",
      host: hostOf(entry.mediaUrl ?? ""),
    };
  }).sort((left, right) => right.fetchedAt - left.fetchedAt);
  const filtered = keyword ? list.filter(item => [item.key, item.source, item.songId, item.quality, item.host, item.mediaUrl].some(value => value.toLowerCase().includes(keyword))) : list;
  const total = options && !keyword ? snapshot.length : filtered.length;
  const page = options && keyword ? filtered.slice(options.offset, options.offset + options.limit) : filtered;
  return {
    list: page, total,
    ...(options ? { offset: options.offset, limit: options.limit, hasMore: options.offset + page.length < total } : {}),
    memory: localMusicLinkRuntime(),
    redis: await sharedSummary(),
    generatedAt: now,
  };
}

function normalizeKeys(raw: unknown): string[] {
  if (!Array.isArray(raw)) throw new MusicCacheRequestError("缓存键必须是数组");
  const keys = [...new Set(raw.filter((key): key is string => typeof key === "string" && CACHE_KEY_PATTERN.test(key)))];
  if (keys.length === 0) throw new MusicCacheRequestError("请选择要删除的缓存条目");
  if (keys.length > MAX_DELETE_KEYS) throw new MusicCacheRequestError(`单次最多删除 ${MAX_DELETE_KEYS} 条缓存`);
  return keys;
}

/** 三层同时失效：进程内存、Redis 共享层、数据库持久层，避免删除后立即被旧值填回。 */
export async function deleteMusicCacheEntries(rawKeys: unknown) {
  const keys = normalizeKeys(rawKeys);
  return withCacheMutation(async()=>{
    const memory=deleteLocalMusicLinks(keys);
    const persistent=await deletePersistentMusicLinks(keys);
    const shared=await deleteSharedMusicLinks(keys);
    invalidateSharedSummary();
    return {requested:keys.length,memory,shared,persistent};
  });
}

export async function clearMusicCache() {
  return withCacheMutation(async()=>{
    const memory=clearLocalMusicLinks();
    const persistent=await clearPersistentMusicLinks();
    let shared=await clearSharedMusicLinks(),deleted=shared.deleted;
    if(process.env.SERVER_ROLE==="master"){
      for(let i=0;shared.truncated&&i<20;i++){shared=await clearSharedMusicLinks();deleted+=shared.deleted;}
      if(shared.truncated)throw new MusicCacheRequestError("共享缓存未全部清理，请重试");
    }
    invalidateSharedSummary();
    return {memory,shared:deleted,sharedTruncated:shared.truncated,persistent};
  });
}

/** 单层操作不删除持久记录；共享层正常未命中仍不会回退旧本地值。 */
export async function clearMusicCacheLayer(layer: unknown) {
  if (layer === "expired") return { removed: purgeExpiredLocalMusicLinks(), truncated: false };
  if (layer === "memory") return { removed: clearLocalMusicLinks(), truncated: false };
  if (layer === "redis") {
    if (!sharedMusicCacheReady()) throw new MusicCacheRequestError("Redis 当前未连接");
    return withCacheMutation(async () => {
      // 排空后同步清空主节点 L1（递增失效代次）与 Redis 业务键，防止在途写入把旧值填回 L1。
      clearLocalMusicLinks();
      const result = await clearSharedMusicLinks();
      invalidateSharedSummary();
      return { removed: result.deleted, truncated: result.truncated };
    });
  }
  throw new MusicCacheRequestError("无效缓存层");
}
