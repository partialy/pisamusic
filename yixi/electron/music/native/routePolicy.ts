import type { BootstrapMusicSources } from "../../system/types";

export type MusicApiOperation = "songSearch" | "suggest" | "hotSearch" | "match" | "personalCloud" | "playbackLink" | "downloadLink" | "system"
  | "comments" | "qualityInfo" | "hotRank" | "playlist" | "playlistSearch" | "playlistCategories" | "playlistDetail" | "playlistTracks" | "playlistList" | "accountPlaylist" | "daily" | "artist" | "album"
  | "metadata" | "metadataAux" | "lyrics" | "favorite" | "account" | "refresh" | "login" | "shareParse" | "home";
export type MusicApiRoute = "direct" | "proxy" | "direct-with-search-fallback" | "legacy" | "server";
export type MusicApiRouteTicket = { mode: "direct" | "proxy"; revision: number };
export type MusicApiRouteDecision = {
  source: string;
  protocolSource: string;
  operation: MusicApiOperation;
  route: MusicApiRoute;
  revision: number;
  allowFallback: boolean;
  cacheNamespace: string;
};
export const plannedMusicSources = new Set(["kg", "kg-lite", "wy", "kw", "qq", "migu"]);
const kgProtocolOperationsForKl = new Set<MusicApiOperation>(["comments", "lyrics", "suggest", "hotSearch"]);
const migrated: Partial<Record<MusicApiOperation, ReadonlySet<string>>> = {
  songSearch: new Set(["kg", "wy", "qq", "kg-lite"]),
  suggest: new Set(["kg"]),
  hotSearch: new Set(["kg"]),
  comments: new Set(["kg", "wy", "qq", "kg-lite"]),
  lyrics: new Set(["kg", "wy", "qq", "kg-lite"]),
  qualityInfo: new Set(["kg", "wy", "qq", "kg-lite"]),
  playlistSearch: new Set(["kg", "wy", "qq"]),
  playlistCategories: new Set(["kg", "wy", "qq"]),
  metadata: new Set(["wy", "qq"]),
  metadataAux: new Set(["kg"]),
  playlistDetail: new Set(["kg","wy"]),
  playlistTracks: new Set(["kg","wy","qq"]),
  playlistList: new Set(["kg","wy","qq"]),
  home: new Set(["kg","wy"]),
  artist: new Set(["kg","wy","qq"]),
  album: new Set(["kg","wy","qq"]),
};
export function protocolMusicSource(source: string, operation: MusicApiOperation): string {
  return source === "kg-lite" && kgProtocolOperationsForKl.has(operation) ? "kg" : source;
}
export function musicApiRouteTicket(sources?: BootstrapMusicSources): MusicApiRouteTicket {
  const revision = sources?.apiRouteRevision;
  return { mode: sources?.apiRouteMode === "proxy" ? "proxy" : "direct",
    revision: typeof revision === "number" && Number.isSafeInteger(revision) && revision >= 0 ? revision : 0 };
}
export const routeCacheSuffix = (ticket: MusicApiRouteTicket) => ticket.mode + "|" + ticket.revision;
export function resolveMusicApiRoute(ticket: MusicApiRouteTicket, source: string, operation: MusicApiOperation, directOnly = false): MusicApiRoute {
  if (["playbackLink", "downloadLink", "system"].includes(operation)) return "server";
  if (operation === "match") return source === "kg" || source === "wy" || source === "qq" ? "direct" : "legacy";
  if (operation === "personalCloud") return source === "kg" || source === "wy" ? "direct" : "legacy";
  if (!plannedMusicSources.has(source) || !migrated[operation]?.has(source)) return "legacy";
  if (directOnly) return "direct";
  if (ticket.mode === "proxy") return "proxy";
  return operation === "songSearch" ? "direct-with-search-fallback" : "direct";
}
export function resolveMusicApiRouteDecision(
  ticket: MusicApiRouteTicket,
  source: string,
  operation: MusicApiOperation,
  directOnly = false,
): MusicApiRouteDecision {
  const route = resolveMusicApiRoute(ticket, source, operation, directOnly);
  const protocolSource = protocolMusicSource(source, operation);
  return {
    source,
    protocolSource,
    operation,
    route,
    revision: ticket.revision,
    allowFallback: route === "direct-with-search-fallback",
    cacheNamespace: `${source}|${protocolSource}|${route}|${routeCacheSuffix(ticket)}`,
  };
}
export function requireMusicApiRouteCurrent(ticket: MusicApiRouteTicket, current: MusicApiRouteTicket): void {
  if (routeCacheSuffix(ticket) !== routeCacheSuffix(current)) {
    throw Object.assign(new Error("音乐接口路由已切换"), { name: "MusicApiRouteChanged" });
  }
}
export function canFallbackSearch(error: unknown): boolean {
  const e = error as { status?: number; name?: string } | undefined;
  if (e?.name === "AbortError" || e?.name === "MusicApiRouteChanged") return false;
  const status = e?.status;
  return typeof status === "number" && (status === 408 || status >= 500 && status <= 599);
}
