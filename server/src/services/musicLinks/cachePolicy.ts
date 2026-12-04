import { PERSISTENT_MUSIC_LINK_DEFAULT_MINUTES, type MusicLinkCachePolicy } from "../../config/musicSources";
import type { LinkSource, MusicLinkEntry } from "./types";

const MINUTE = 60_000;
const PERSISTENT_SOURCES: ReadonlySet<LinkSource> = new Set(["kg", "soda", "migu", "fivesing"]);

export function musicLinkUsesPersistentCache(source: LinkSource): boolean {
  return PERSISTENT_SOURCES.has(source);
}

export function musicLinkTtl(source: LinkSource, policy: MusicLinkCachePolicy): number {
  if (source === "kg") return policy.kgRefreshMinutes * MINUTE;
  const defaultMinutes = musicLinkUsesPersistentCache(source)
    ? PERSISTENT_MUSIC_LINK_DEFAULT_MINUTES
    : policy.defaultMinutes;
  return (policy.sourceMinutes[source] ?? defaultMinutes) * MINUTE;
}

/** 从首次取链计算绝对截止时间，回填不延长有效期；预留上游过期缓冲。 */
export function remainingMusicLinkTtl(entry: MusicLinkEntry, ttl: number, now = Date.now()): number {
  return Math.min(entry.fetchedAt + ttl, entry.expiresAt ? entry.expiresAt - 5000 : Infinity) - now;
}
