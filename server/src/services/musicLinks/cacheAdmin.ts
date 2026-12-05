import { clearPersistentMusicLinks, deletePersistentMusicLinks } from "../../db/musicLinkCacheStore";
import { readMusicLinkStatsMeta } from "../../db/musicLinkStatsStore";
import {
  clearLocalMusicLinks, clearSharedMusicLinks, countSharedMusicLinkKeys, deleteLocalMusicLinks,
  deleteSharedMusicLinks, localMusicLinkCapacity, sharedMusicCacheReady, snapshotLocalMusicLinks,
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
let sharedSummaryCache: { at: number; value: { ready: boolean; keys: number; truncated: boolean } } | undefined;

/** Redis 键数量概览需要扫描，按 60 秒缓存，避免频繁刷新页面时反复 SCAN。 */
async function sharedSummary() {
  if (sharedSummaryCache && Date.now() - sharedSummaryCache.at < SHARED_SUMMARY_TTL) return sharedSummaryCache.value;
  const scanned = await countSharedMusicLinkKeys(REDIS_SCAN_LIMIT);
  const value = { ready: sharedMusicCacheReady(), keys: scanned.keys, truncated: scanned.truncated };
  sharedSummaryCache = { at: Date.now(), value };
  return value;
}

/**
 * 列出当前进程内存中的全部取链缓存，含尚未命中的新写入条目。
 * 缓存键是哈希，歌曲信息通过累计统计表反查，音源可回退到缓存记录。
 */
export async function listMusicCacheEntries() {
  const snapshot = snapshotLocalMusicLinks();
  const meta = await readMusicLinkStatsMeta(snapshot.map(item => item.key));
  const metaMap = new Map(meta.map(row => [row.cache_key, row]));
  const now = Date.now();
  const list: MusicCacheEntryItem[] = snapshot.map(({ key, entry, until }) => {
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
  const sharedKeys = await sharedSummary();
  return {
    list,
    total: list.length,
    memory: { size: list.length, capacity: localMusicLinkCapacity() },
    redis: sharedKeys,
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
  const memory = deleteLocalMusicLinks(keys);
  const shared = await deleteSharedMusicLinks(keys);
  const persistent = await deletePersistentMusicLinks(keys);
  sharedSummaryCache = undefined;
  return { requested: keys.length, memory, shared, persistent };
}

export async function clearMusicCache() {
  const memory = clearLocalMusicLinks();
  const shared = await clearSharedMusicLinks();
  const persistent = await clearPersistentMusicLinks();
  sharedSummaryCache = undefined;
  return { memory, shared: shared.deleted, sharedTruncated: shared.truncated, persistent };
}
