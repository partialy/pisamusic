import type { MusicLinkCachePolicy } from "../../config/musicSources";
import type { LinkSource, MusicLinkEntry } from "./types";

const MINUTE = 60_000;
const DAY = 1440 * MINUTE;

/** 酷狗所有缓存层使用同一刷新周期；持久化开关只决定是否读写数据库。 */
export function musicLinkTtl(source: LinkSource, policy: MusicLinkCachePolicy): number {
  return source === "kg" ? policy.kgRefreshDays * DAY
    : (policy.sourceMinutes[source] ?? policy.defaultMinutes) * MINUTE;
}

/** 从首次取链计算绝对截止时间，回填不延长有效期；预留上游过期缓冲。 */
export function remainingMusicLinkTtl(entry: MusicLinkEntry, ttl: number, now = Date.now()): number {
  return Math.min(entry.fetchedAt + ttl, entry.expiresAt ? entry.expiresAt - 5000 : Infinity) - now;
}
