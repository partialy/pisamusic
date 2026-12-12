import type { BootstrapMusicSources } from "../../system/types";

export type MusicApiOperation = "songSearch" | "suggest" | "hotSearch" | "match" | "personalCloud" | "playbackLink" | "downloadLink" | "system"
  | "comments" | "qualityInfo" | "hotRank" | "playlist" | "playlistSearch" | "accountPlaylist" | "daily" | "artist" | "album"
  | "metadata" | "lyrics" | "favorite" | "account" | "refresh" | "login" | "shareParse" | "home";
export type MusicApiRoute = "direct" | "proxy" | "direct-with-search-fallback" | "legacy" | "server";
export type MusicApiRouteTicket = { mode: "direct" | "proxy"; revision: number };
export const plannedMusicSources = new Set(["kg", "kg-lite", "wy", "kw", "qq", "migu"]);
const migrated: Partial<Record<MusicApiOperation, ReadonlySet<string>>> = {
  songSearch: new Set(["kg", "wy"]),
  suggest: new Set(["kg"]),
  hotSearch: new Set(["kg"]),
};
export function musicApiRouteTicket(sources?: BootstrapMusicSources): MusicApiRouteTicket {
  const revision = sources?.apiRouteRevision;
  return { mode: sources?.apiRouteMode === "proxy" ? "proxy" : "direct",
    revision: typeof revision === "number" && Number.isSafeInteger(revision) && revision >= 0 ? revision : 0 };
}
export const routeCacheSuffix = (ticket: MusicApiRouteTicket) => ticket.mode + "|" + ticket.revision;
export function resolveMusicApiRoute(ticket: MusicApiRouteTicket, source: string, operation: MusicApiOperation, directOnly = false): MusicApiRoute {
  if (["playbackLink", "downloadLink", "system"].includes(operation)) return "server";
  if (operation === "match" || operation === "personalCloud") return source === "kg" || source === "wy" ? "direct" : "legacy";
  if (!plannedMusicSources.has(source) || !migrated[operation]?.has(source)) return "legacy";
  if (directOnly) return "direct";
  if (ticket.mode === "proxy") return "proxy";
  return operation === "songSearch" ? "direct-with-search-fallback" : "direct";
}
export function canFallbackSearch(error: unknown): boolean {
  const e = error as { status?: number; name?: string } | undefined;
  if (e?.name === "AbortError" || e?.name === "MusicApiRouteChanged") return false;
  const status = e?.status;
  return status === undefined || status === 408 || status >= 500 && status <= 599;
}
