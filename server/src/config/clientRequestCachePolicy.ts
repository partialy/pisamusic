import type { RuntimeConfigManager } from "./configManager";
import type { ConfigDefinition } from "./configTypes";

export const REQUEST_CACHE_TIER_TTLS = {
  archive: 2592000,    // 30d
  static: 604800,      // 7d
  semiStatic: 86400,   // 24h
  dynamic: 7200,       // 2h
  volatile: 300,       // 5m
} as const;

export type RequestCacheTier = keyof typeof REQUEST_CACHE_TIER_TTLS;

export const REQUEST_CACHE_OP_TIERS = {
  songSearch: "semiStatic",
  playlistSearch: "semiStatic",
  categories: "static",
  categoryList: "semiStatic",
  hotSearch: "dynamic",
  suggest: "dynamic",
  newSongs: "dynamic",
  recommended: "dynamic",
  lyrics: "archive",
  metadata: "static",
  comments: "volatile",
  commentReplies: "volatile",
  playlistDetail: "semiStatic",
  playlistTracks: "semiStatic",
  fmCatalog: "semiStatic",
  discoverLayout: "dynamic",
  cloudSearch: "dynamic",
  cloudTrack: "dynamic",
} as const satisfies Record<string, RequestCacheTier>;

export type RequestCacheOpKey = keyof typeof REQUEST_CACHE_OP_TIERS;

/** 兼容既有导入：各业务键对应的默认 TTL（秒），源自所属档位默认值。 */
export const REQUEST_CACHE_TTLS: Record<RequestCacheOpKey, number> = Object.fromEntries(
  (Object.keys(REQUEST_CACHE_OP_TIERS) as RequestCacheOpKey[]).map((key) => [
    key,
    REQUEST_CACHE_TIER_TTLS[REQUEST_CACHE_OP_TIERS[key]],
  ]),
) as Record<RequestCacheOpKey, number>;

export type ClientRequestCachePolicy = {
  enabled: boolean;
  pmEnabled: boolean;
  yixiEnabled: boolean;
  dailyEnabled: boolean;
  staleOnError: boolean;
  epoch: number;
  pmDiskMb: number;
  yixiDiskMb: number;
  cleanupIntervalMin: number;
  tierTtlSec: Record<RequestCacheTier, number>;
  ttlSec: Record<string, number>;
  sourceTtlSec: Record<string, number>;
};

const prefix = "clientRequestCache.";
const group = "client_request_cache" as const;
const base = { group, groupLabel: "客户端请求缓存" };
type CacheDefinition<K extends string> = ConfigDefinition & { key: `clientRequestCache.${K}` };
const cacheKey = <K extends string>(key: K) => `${prefix}${key}` as const;

const toggle = <K extends string>(key: K, label: string): CacheDefinition<K> => ({
  ...base, key: cacheKey(key), label, type: "boolean", defaultValue: true,
});

const number = <K extends string>(
  key: K,
  label: string,
  value: number,
  min: number,
  max: number,
  unit?: string,
  description?: string,
): CacheDefinition<K> => ({
  ...base, key: cacheKey(key), label, type: "number", defaultValue: value, min, max, unit, description,
  parse: (v) => typeof v === "number" && Number.isSafeInteger(v) && v >= min && v <= max ? v : value,
});

const tierLabels: Record<RequestCacheTier, string> = {
  archive: "归档档位（archive，歌词等）",
  static: "静态档位（static，分类/元数据）",
  semiStatic: "半静态档位（semiStatic，搜索/歌单/FM 目录）",
  dynamic: "动态档位（dynamic，推荐/热搜/新歌/发现页/云盘）",
  volatile: "易变档位（volatile，评论/楼中楼）",
};

const labels: Record<RequestCacheOpKey, string> = {
  songSearch: "歌曲搜索",
  playlistSearch: "歌单搜索",
  categories: "歌单分类",
  categoryList: "分类歌单",
  hotSearch: "热搜",
  suggest: "搜索联想",
  newSongs: "热门新歌",
  recommended: "推荐歌单",
  lyrics: "歌词",
  metadata: "歌曲元数据",
  comments: "歌曲评论",
  commentReplies: "评论楼中楼",
  playlistDetail: "公开歌单详情",
  playlistTracks: "公开歌单曲目",
  fmCatalog: "FM 目录",
  discoverLayout: "发现页布局",
  cloudSearch: "云盘搜索",
  cloudTrack: "云盘曲目详情",
};

const sources = new Set([
  "kg", "kg-lite", "wy", "kw", "qq", "soda", "migu",
  "qianqian", "fivesing", "bilibili", "apple", "jamendo", "joox",
  "cloud", "system",
]);

export function parseRequestCacheSourceOverrides(value: unknown): Record<string, number> | null {
  if (!Array.isArray(value) || value.length > 200) return null;
  const result: Record<string, number> = {};
  for (const rule of value) {
    if (typeof rule !== "string") return null;
    const m = /^([a-z-]+)\.([A-Za-z]+)=(\d+)$/.exec(rule.trim());
    if (!m || !sources.has(m[1]) || (m[2] !== "daily" && !Object.hasOwn(REQUEST_CACHE_OP_TIERS, m[2]))) return null;
    const key = m[1] + "." + m[2], seconds = Number(m[3]);
    if (Object.hasOwn(result, key) || !Number.isSafeInteger(seconds) || seconds > 7776000 || (m[2] === "daily" && seconds > 1)) return null;
    result[key] = seconds;
  }
  return result;
}

const tierDef = <K extends RequestCacheTier>(key: K) =>
  number(
    `tier.${key}` as const,
    `${tierLabels[key]} TTL (0=禁用)`,
    REQUEST_CACHE_TIER_TTLS[key],
    0,
    7776000,
    "秒",
  );

const ttlOverride = <K extends RequestCacheOpKey>(key: K) =>
  number(
    `ttl.${key}` as const,
    `${labels[key]} 单项覆写（默认跟随 ${REQUEST_CACHE_OP_TIERS[key]}）`,
    -1,
    -1,
    7776000,
    "秒",
    "-1=跟随档位, 0=禁用",
  );

// 显式注册所有开关、档位 TTL 与单业务覆写键；新增键后，守卫会检查读取键是否已登记。
export const REQUEST_CACHE_DEFINITIONS: ConfigDefinition[] = [
  toggle("enabled", "全局启用"),
  toggle("pmEnabled", "PM 启用"),
  toggle("yixiEnabled", "Yixi 启用"),
  toggle("dailyEnabled", "每日推荐（北京时间00:00失效）"),
  toggle("staleOnError", "网络故障时允许过期公共缓存兜底"),
  {
    ...base,
    key: prefix + "sourceOverrides",
    type: "string[]",
    defaultValue: [],
    label: "音源单独覆盖",
    description: "每项格式 kg.songSearch=86400（秒），0=禁用；daily 仅支持 0/1，仍按北京时间零点刷新。",
    validate: (value) => parseRequestCacheSourceOverrides(value) === null ? "音源缓存规则格式无效或重复" : null,
  },
  number("epoch", "缓存失效版本", 1, 1, 2147483647),
  number("cleanupIntervalMin", "后台清理间隔", 120, 60, 1440, "分钟", "定期清理过期缓存，建议 60~120 分钟。"),
  number("pmDiskMb", "PM 磁盘上限", 50, 10, 500, "MB"),
  number("yixiDiskMb", "Yixi 磁盘上限", 200, 10, 2000, "MB"),
  tierDef("archive"),
  tierDef("static"),
  tierDef("semiStatic"),
  tierDef("dynamic"),
  tierDef("volatile"),
  ...(Object.keys(REQUEST_CACHE_OP_TIERS) as RequestCacheOpKey[]).map((key) => ttlOverride(key)),
];

export function getClientRequestCachePolicy(configManager: RuntimeConfigManager): ClientRequestCachePolicy {
  const tierTtlSec = Object.fromEntries(
    (Object.keys(REQUEST_CACHE_TIER_TTLS) as RequestCacheTier[]).map((tier) => [
      tier,
      configManager.get(`${prefix}tier.${tier}` as const, REQUEST_CACHE_TIER_TTLS[tier]),
    ]),
  ) as Record<RequestCacheTier, number>;

  const ttlSec: Record<string, number> = {};
  for (const key of Object.keys(REQUEST_CACHE_OP_TIERS) as RequestCacheOpKey[]) {
    const value = configManager.get(`${prefix}ttl.${key}` as const, -1);
    if (typeof value === "number" && Number.isSafeInteger(value) && value >= 0 && value <= 7776000) {
      ttlSec[key] = value;
    }
  }

  return {
    enabled: configManager.get(prefix + "enabled", true),
    pmEnabled: configManager.get(prefix + "pmEnabled", true),
    yixiEnabled: configManager.get(prefix + "yixiEnabled", true),
    dailyEnabled: configManager.get(prefix + "dailyEnabled", true),
    staleOnError: configManager.get(prefix + "staleOnError", true),
    epoch: configManager.get(prefix + "epoch", 1),
    pmDiskMb: configManager.get(prefix + "pmDiskMb", 50),
    yixiDiskMb: configManager.get(prefix + "yixiDiskMb", 200),
    cleanupIntervalMin: configManager.get(prefix + "cleanupIntervalMin", 120),
    tierTtlSec,
    ttlSec,
    sourceTtlSec: parseRequestCacheSourceOverrides(configManager.get(prefix + "sourceOverrides", [])) ?? {},
  };
}
