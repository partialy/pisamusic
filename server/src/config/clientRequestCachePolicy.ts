import type { RuntimeConfigManager } from "./configManager";
import type { ConfigDefinition } from "./configTypes";

export const REQUEST_CACHE_TTLS = {
  songSearch: 86400, playlistSearch: 86400, categories: 604800,
  categoryList: 43200, hotSearch: 1800, suggest: 7200, newSongs: 7200,
  recommended: 21600, lyrics: 2592000, metadata: 604800,
  comments: 300, commentReplies: 120,
  playlistDetail: 86400, playlistTracks: 43200,
} as const;
export type ClientRequestCachePolicy = {
  enabled: boolean; pmEnabled: boolean; yixiEnabled: boolean;
  dailyEnabled: boolean; staleOnError: boolean; epoch: number; pmDiskMb: number; yixiDiskMb: number;
  ttlSec: Record<string, number>;
  sourceTtlSec: Record<string, number>;
};
const prefix = "clientRequestCache.";
const group = "client_request_cache" as const;
const base = { group, groupLabel: "\u5ba2\u6237\u7aef\u8bf7\u6c42\u7f13\u5b58" };
type CacheDefinition<K extends string> = ConfigDefinition & { key: `clientRequestCache.${K}` };
const cacheKey = <K extends string>(key: K) => `${prefix}${key}` as const;
const toggle = <K extends string>(key: K, label: string): CacheDefinition<K> => ({
  ...base, key: cacheKey(key), label, type: "boolean", defaultValue: true,
});
const number = <K extends string>(key: K, label: string, value: number, min: number, max: number, unit?: string): CacheDefinition<K> => ({
  ...base, key: cacheKey(key), label, type: "number", defaultValue: value, min, max, unit,
  parse: v => typeof v === "number" && Number.isSafeInteger(v) && v >= min && v <= max ? v : value,
});
const labels: Record<keyof typeof REQUEST_CACHE_TTLS, string> = {
  songSearch: "\u6b4c\u66f2\u641c\u7d22", playlistSearch: "\u6b4c\u5355\u641c\u7d22", categories: "\u6b4c\u5355\u5206\u7c7b",
  categoryList: "\u5206\u7c7b\u6b4c\u5355", hotSearch: "\u70ed\u641c", suggest: "\u641c\u7d22\u8054\u60f3",
  newSongs: "\u70ed\u95e8\u65b0\u6b4c", recommended: "\u63a8\u8350\u6b4c\u5355", lyrics: "\u6b4c\u8bcd", metadata: "\u6b4c\u66f2\u5143\u6570\u636e",
  comments: "歌曲评论", commentReplies: "评论楼中楼",
  playlistDetail: "\u516c\u5f00\u6b4c\u5355\u8be6\u60c5", playlistTracks: "\u516c\u5f00\u6b4c\u5355\u66f2\u76ee",
};
const sources = new Set(["kg","kg-lite","wy","kw","qq","soda","migu","qianqian","fivesing","bilibili","apple","jamendo","joox"]);
function parseOverrides(value: unknown): Record<string, number> | null {
  if (!Array.isArray(value) || value.length > 200) return null;
  const result: Record<string, number> = {};
  for (const rule of value) {
    if (typeof rule !== "string") return null;
    const m = /^([a-z-]+)\.([A-Za-z]+)=(\d+)$/.exec(rule.trim());
    if (!m || !sources.has(m[1]) || (m[2] !== "daily" && !Object.hasOwn(REQUEST_CACHE_TTLS, m[2]))) return null;
    const key = m[1] + "." + m[2], seconds = Number(m[3]);
    if (Object.hasOwn(result, key) || !Number.isSafeInteger(seconds) || seconds > 7776000 || (m[2] === "daily" && seconds > 1)) return null;
    result[key] = seconds;
  }
  return result;
}
type CacheTtlKey = keyof typeof REQUEST_CACHE_TTLS;
const ttl = <K extends CacheTtlKey>(key: K) =>
  number(`ttl.${key}` as const, labels[key] + " TTL (0=禁用)", REQUEST_CACHE_TTLS[key], 0, 7776000, "秒");

// 显式注册所有 TTL 键；新增 TTL 后，守卫会检查读取键是否已登记。
export const REQUEST_CACHE_DEFINITIONS: ConfigDefinition[] = [
  toggle("enabled", "\u5168\u5c40\u542f\u7528"), toggle("pmEnabled", "PM \u542f\u7528"), toggle("yixiEnabled", "Yixi \u542f\u7528"),
  toggle("dailyEnabled", "\u6bcf\u65e5\u63a8\u8350\uff08\u5317\u4eac\u65f6\u95f400:00\u5931\u6548\uff09"),
  toggle("staleOnError", "网络故障时允许过期公共缓存兜底"),
  { ...base, key: prefix + "sourceOverrides", type: "string[]", defaultValue: [],
    label: "音源单独覆盖", description: "每项格式 kg.songSearch=86400（秒），0=禁用；daily 仅支持 0/1，仍按北京时间零点刷新。",
    validate: value => parseOverrides(value) === null ? "音源缓存规则格式无效或重复" : null,
  },
  number("epoch", "\u7f13\u5b58\u5931\u6548\u7248\u672c", 1, 1, 2147483647),
  number("pmDiskMb", "PM \u78c1\u76d8\u4e0a\u9650", 50, 10, 500, "MB"),
  number("yixiDiskMb", "Yixi \u78c1\u76d8\u4e0a\u9650", 200, 10, 2000, "MB"),
  ttl("songSearch"), ttl("playlistSearch"), ttl("categories"), ttl("categoryList"),
  ttl("hotSearch"), ttl("suggest"), ttl("newSongs"), ttl("recommended"),
  ttl("lyrics"), ttl("metadata"), ttl("comments"), ttl("commentReplies"),
  ttl("playlistDetail"), ttl("playlistTracks"),
];
export function getClientRequestCachePolicy(configManager: RuntimeConfigManager): ClientRequestCachePolicy {
  return {
    enabled: configManager.get(prefix + "enabled", true),
    pmEnabled: configManager.get(prefix + "pmEnabled", true),
    yixiEnabled: configManager.get(prefix + "yixiEnabled", true),
    dailyEnabled: configManager.get(prefix + "dailyEnabled", true),
    staleOnError: configManager.get(prefix + "staleOnError", true),
    epoch: configManager.get(prefix + "epoch", 1),
    pmDiskMb: configManager.get(prefix + "pmDiskMb", 50),
    yixiDiskMb: configManager.get(prefix + "yixiDiskMb", 200),
    sourceTtlSec: parseOverrides(configManager.get(prefix + "sourceOverrides", [])) ?? {},
    ttlSec: Object.fromEntries((Object.keys(REQUEST_CACHE_TTLS) as CacheTtlKey[]).map(key =>
      [key, configManager.get(`${prefix}ttl.${key}` as const, REQUEST_CACHE_TTLS[key])])),
  };
}
