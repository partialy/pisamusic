import { getAppDatabase } from "../database";
import { recordDiagnostic } from "../clientLogs/capture";
import { diagnosticFetch } from "../clientLogs/diagnosticFetch";
import { normalizeLyricPath } from "../localLibrary/localLyricMatchService";
import { matchLyricsDirect } from "./native/operations";
import {readMatchedMedia} from "../localLibrary/matchedMediaStore";
import { resolveLocalLyricPriority } from "../localLibrary/localLyricPriority";
import { searchDirect, searchSuggestDirect, hotSearchDirect, playlistSearchDirect, playlistCategoriesDirect } from "./native/operations";
import { parseKgSuggest, parseKgHotSearch, nativePublicPlaylistDetail, nativePublicPlaylistTracks, nativePublicPlaylistList, nativeKgPublicNewSongs, nativeWyPublicRecommendations } from "./native/client";
import { prepareNativeDevice } from "./native/identity";
import { musicApiRouteTicket, resolveMusicApiRoute, resolveMusicApiRouteDecision, routeCacheSuffix, canFallbackSearch, requireMusicApiRouteCurrent, type MusicApiRouteTicket } from "./native/routePolicy";
import { getServiceDiscoverySnapshot } from "../system/serviceDiscovery";
import { publicRequestCache } from "../requestCache/cacheManager";
import { projectPublicGatewayPayload, isPublicKgPlaylist, isPublicWyPlaylist, projectWyTrackPage } from "../requestCache/publicGatewayPayload";
import { nativePersonalAccount, requireNativeAccountCurrent, type NativePersonalSession } from "./native/personalAccounts";
import { PLAYLIST_ACCOUNT_LOAD_FAILED } from "../../src/playlist/playlistLoadError";
import { readFile, stat } from "node:fs/promises";
import path from "node:path";
import { captureAccountLibrary } from "../account/accountLibraryContext";
import type { TrackSnapshot } from "../database/types";
import { reserveLocalPlayback } from "../download/localPlaybackReservation";
import { getGuestPlaybackQuota } from "./guestPlaybackQuota";
import {
  fetchKgLiteSongQualities,
  resolveKgLitePlaybackUrl,
  searchKgLiteSongs,
} from "./kgLiteClient";
import { requestPlaybackLink } from "./playbackLinkClient";
import { resolveLocalTrack } from "../localLibrary/localTrackAccess";
import {
  getCachedBootstrapSync,
  getRuntimeEndpointsCached,
  getStartupServiceState,
  requestSignedGateway,
  requestSystem,
} from "../system/systemClient";
import { pathToFileURL } from "url";
import { getUserCookie } from "../cookie/cookieService";
import { requestSignedGatewayWithCookie } from "../cookie/cookieRequest";
import { getCloudMusicLyricsUrl, getCloudMusicPlayUrl } from "../cloudMusic/cloudMusicClient";
import { LyricParser } from "../../src/utils/common/LyricParser";
import {
  canMusicSource,
  getKuwoRouteConfig,
  isTrialMusicSource,
  isMusicServiceSource,
  sanitizeMusicServiceExtra,
  type TrialMusicSource,
} from "../../src/musicQuality/musicSourceRuntime";
import {
  getMusicServiceUrl,
  resolveMusicServiceBaseUrl,
  getMusicServiceLyrics,
  getQQStructuredLyrics,
  searchMusicService,
  searchMusicServicePlaylists,
  getMusicServicePlaylistTracks,
  parseMusicServicePlaylist, getMusicServiceRecommendedPlaylists, getMusicServicePlaylistCategories, getMusicServiceCategoryPlaylists, type MusicServicePlaylist,
} from "./musicServiceClient";
import { parseMusicServicePlaylistLink } from "../../src/playlist/musicServicePlaylistLink";
import type { MusicServiceSource } from "../../src/musicQuality/musicSourceRuntime";
import { toSourceQualityParams } from "./quality";
import {
  normalizeMusicUrlParamsForCurrentAccount,
  normalizePlayableTrackForCurrentAccount,
  type CanonicalMusicUrlParams,
} from "./qualityAccess";
import type {
  DynamicCoverParams,
  MusicLyricParams,
  MusicLyricResult,
  MusicSearchParams,
  MusicSuggestParams,
  MusicUrlParams,
  PlayableTrackPayload,
  PlaylistDetailParams,
  PlaylistSearchParams,
  PlaylistTagsParams,
  PlaylistTracksParams,
  TopPlaylistParams,
  TopSongsParams,
  WyPersonalizedNewSongParams,
  WyPersonalizedPlaylistParams,
} from "./types";

const MS_AUTO_ORDER: Record<TrialMusicSource, readonly (string | null)[]> = {
  apple: ["preview"],
  jamendo: ["standard"],
  joox: ["standard"],
  qq: ["standard"],
  soda: ["high", "higher", "standard", "lossless", "hires", "spatial", "preview"],
  migu: ["high", "standard", "lossless", "hires", "spatial", "master", "low"],
  qianqian: ["high", "standard", "lossless", "low"],
  fivesing: ["high", "higher", "standard"],
  bilibili: ["high", "standard", "low"],
};

function currentRouteTicket(): MusicApiRouteTicket {
  return musicApiRouteTicket(getStartupServiceState().localMode ? undefined : getCachedBootstrapSync()?.musicSources);
}

function requireRouteCurrent(ticket: MusicApiRouteTicket) {
  requireMusicApiRouteCurrent(ticket, currentRouteTicket());
}

export async function searchMusic(params: MusicSearchParams) {
  const isNativeSearchSource = params.source === "kg" || params.source === "wy" || params.source === "qq" || params.source === "kg-lite";
  const bootstrap = getCachedBootstrapSync();
  const localMode = Boolean(getStartupServiceState().localMode);
  if (!canMusicSource(params.source, "search", bootstrap, localMode)) {
    throw new Error("当前音源搜索未启用");
  }

  const page = Math.max(1, params.page ?? 1);
  const pageSize = params.pageSize ?? 20;
  const ticket = currentRouteTicket();
  const route = resolveMusicApiRoute(ticket, params.source, "songSearch");
  if (isNativeSearchSource) {
    recordDiagnostic("music_api_route", "ok", { source: params.source, routeMode: ticket.mode, apiRoute: route, routeOperation: "songSearch" });
  }
  const guard = () => requireRouteCurrent(ticket);
  if (isNativeSearchSource && (route === "direct" || route === "direct-with-search-fallback")) {
    try {
      const result = await searchDirect(params.source as "kg" | "wy" | "qq" | "kg-lite", params.keywords, page, pageSize, routeCacheSuffix(ticket), guard);
      guard();
      return result;
    } catch (e) {
      guard();
      if (params.preview || route !== "direct-with-search-fallback" || !canFallbackSearch(e)) throw e;
      recordDiagnostic("music_api_route", "ok", { source: params.source, routeMode: ticket.mode, apiRoute: "proxy", routeOperation: "songSearch", routeReason: "search-fallback" });
    }
  }
  if (params.source === "kg-lite") {
    guard();
    const result = await searchKgLiteSongs(params.keywords, page, pageSize);
    guard();
    return result;
  }
  const endpoints = await getRuntimeEndpointsCached();

  switch (params.source) {
    case "kg": {
      guard();
      const result = await requestMusicGateway("kg", buildUrl(endpoints.kgServer, "/search", {
        keywords: params.keywords, page, pagesize: pageSize,
      }), { routeCacheSuffix: routeCacheSuffix(ticket), routeGuard: guard });
      guard();
      return result;
    }
    case "wy": {
      guard();
      const result = await requestMusicGateway("wy", buildUrl(endpoints.wyServer, "/cloudsearch", {
        keywords: params.keywords, offset: (page - 1) * pageSize, limit: pageSize, type: 1,
      }), { routeCacheSuffix: routeCacheSuffix(ticket), routeGuard: guard });
      guard();
      return result;
    }
    case "kw": {
      if (params.searchRoute === "music-service") {
        const items = await searchMusicService("kw", params.keywords, page, pageSize, params.preview);
        return {
          route: "music-service" as const,
          items,
          nextPage: page,
          hasMore: items.length > 0,
        };
      }
      if (!getKuwoRouteConfig(bootstrap).legacySearch) {
        throw new Error("酷我旧接口搜索未启用");
      }
      const query = new URLSearchParams({ keywords: params.keywords, offset: String((page - 1) * pageSize), limit: String(pageSize) });
      const namespace = (localMode ? "local" : "online") + "|kw|legacy|" + getServiceDiscoverySnapshot().apiBaseUrl;
      return publicRequestCache.load("songSearch", namespace, [params.keywords, page, pageSize],
        (value: { data: unknown[]; total: number; hasMore: boolean }) => value.data.length > 0,
        async () => {
          const response = await requestSystem<{ list: unknown[]; total: number; hasMore: boolean }>("/api/music/v2/kw/song/search?" + query.toString());
          if (!response.success || !response.data || !Array.isArray(response.data.list)) throw new Error(response.msg || "酷我搜索失败");
          return { data: response.data.list, total: response.data.total, hasMore: response.data.hasMore };
        }, value => ({ ...value, data: value.data.map(item => {
          const row = item as Record<string, unknown>;
          return Object.fromEntries(["id","name","artist","album","album_id","duration","cover"].map(key => [key, row[key]]));
        }) }), true, false, value => value.total === 0 && value.hasMore === false && value.data.length === 0);
    }
    case "cloud":
      throw new Error("云盘音乐不支持线上搜索");
    default: {
      if (!isTrialMusicSource(params.source)) {
        throw new Error("不支持的音源");
      }
      if (params.source === "qianqian") {
        return searchQianqianWithEmptyProbe(params.keywords, page, pageSize);
      }
      const finite = params.source === "jamendo" || params.source === "joox";
      const items = finite && page > 1 ? [] : await searchMusicService(params.source, params.keywords, page, pageSize, params.preview);
      return {
        route: "music-service" as const,
        items,
        nextPage: page,
        hasMore: !finite && items.length > 0,
      };
    }
  }
}

async function searchQianqianWithEmptyProbe(keywords: string, page: number, pageSize: number) {
  for (let probe = 0; probe < 3; probe += 1) {
    const currentPage = page + probe;
    const items = await searchMusicService("qianqian", keywords, currentPage, pageSize);
    if (items.length > 0) {
      return {
        route: "music-service" as const,
        items,
        nextPage: currentPage,
        hasMore: true,
      };
    }
  }
  return {
    route: "music-service" as const,
    items: [],
    nextPage: page + 2,
    hasMore: false,
  };
}

export async function searchSuggest(params: MusicSuggestParams): Promise<string[]> {
  const keywords = typeof params?.keywords === "string" ? params.keywords.trim() : "";
  if (!keywords) return [];
  const localMode = Boolean(getStartupServiceState().localMode);
  const bootstrap = getCachedBootstrapSync();
  if (!canMusicSource("kg", "search", bootstrap, localMode)) return [];
  const ticket = currentRouteTicket();
  const guard = () => requireRouteCurrent(ticket);
  const route = resolveMusicApiRoute(ticket, "kg", "suggest");
  recordDiagnostic("music_api_route", "ok", {source: "kg", routeMode: ticket.mode, apiRoute: route, routeOperation: "suggest"});
  const suffix = routeCacheSuffix(ticket);
  let result: string[];
  if (route === "proxy") {
    const endpoints = await getRuntimeEndpointsCached();
    guard();
    result = await publicRequestCache.load("suggest", "kg|proxy-v2|suggest|" + endpoints.kgServer + "|" + suffix,
      [keywords], (labels: string[]) => labels.length > 0, async () => {
        const labels = parseKgSuggest(await requestSignedGateway(buildUrl(endpoints.kgServer, "/search/suggest", { keywords })));
        guard();
        return labels;
      });
  } else {
    result = await searchSuggestDirect(keywords, suffix, guard);
  }
  guard();
  return result;
}

export async function getKgLiteSongQualities(params: import("../../src/types/kgLite").KgLiteSongQualitiesParams) {
  return fetchKgLiteSongQualities(params);
}

export async function resolveMusicUrl(params: MusicUrlParams) {
  const canonicalParams = normalizeMusicUrlParamsForCurrentAccount(params);
  return resolveCanonicalMusicUrl(canonicalParams);
}

async function resolveCanonicalMusicUrl(
  params: CanonicalMusicUrlParams,
  onQuality?: (key: string) => void,
  allowSameSourceFallback = true,
) {
  if (params.source === "cloud") {
    return getCloudMusicPlayUrl(params.id);
  }

  const bootstrap = getCachedBootstrapSync();
  const quality = toSourceQualityParams(params, bootstrap);

  switch (params.source) {
    case "kg":
      return requestPlaybackLink("/kg/song/url", { hash: params.id, quality: quality?.quality ?? "128" }, onQuality);
    case "kg-lite": {
      const url = await resolveKgLitePlaybackUrl({
        id: params.id,
        quality: quality?.quality,
        allowFallback: params.allowFallback ?? allowSameSourceFallback,
        durationMs: params.durationMs,
        extra: sanitizeMusicServiceExtra("kg-lite", params.musicServiceExtra),
        onQuality,
      });
      return { url };
    }
    case "wy": {
      const configuredRealIp = bootstrap?.playbackQuality?.wyRealIp;
      const realIp = typeof configuredRealIp === "string" ? configuredRealIp.trim() : WY_PLAYBACK_REAL_IP;
      const realIpParam: Record<string, string> = realIp ? { realIP: realIp } : {};
      return quality?.level
        ? requestPlaybackLink("/wy/song/url/v1", { id: params.id, level: quality.level, ...realIpParam }, onQuality)
        : requestPlaybackLink("/wy/song/url", { id: params.id, br: String(quality?.br ?? 128000), ...realIpParam }, onQuality);
    }
    case "kw":
      return {
        url: await getMusicServiceUrl("kw", params.id, quality?.quality ?? "standard", { capability: "play", onQuality }),
      };
    default: {
      if (isTrialMusicSource(params.source)) {
        const url = await resolveTrialMusicUrl(
          params.source,
          params.id,
          allowSameSourceFallback ? quality?.quality : (quality?.quality ?? "standard"),
          sanitizeMusicServiceExtra(params.source, params.musicServiceExtra),
          onQuality,
        );
        return { url };
      }
      return { url: "" };
    }
  }
}

export async function searchPlaylists(params: PlaylistSearchParams) {
  if (isMusicServiceSource(params.source)) {
    const source = params.source;
    const rows = (params.page ?? 1) === 1 ? await searchMusicServicePlaylists(source, params.keywords, params.pageSize ?? 20) : [];
    const items = rows.map(row => toCommonPlaylist(source, row));
    return { route: "music-service", items, hasMore: false };
  }
  const page = params.page ?? 1;
  const pageSize = params.pageSize ?? 30;
  const ticket = currentRouteTicket();
  const decision = resolveMusicApiRouteDecision(ticket, params.source, "playlistSearch");
  const guard = () => requireRouteCurrent(ticket);
  if (params.source === "kg" || params.source === "wy") {
    if (!canMusicSource(params.source, "playlist", getCachedBootstrapSync(), Boolean(getStartupServiceState().localMode))) throw new Error("歌单搜索未启用");
    recordDiagnostic("music_api_route", "ok", {source:params.source,protocolSource:decision.protocolSource,routeMode:ticket.mode,apiRoute:decision.route,routeOperation:"playlistSearch"});
    if (decision.route === "direct") {
      const result = await playlistSearchDirect(params.source,params.keywords,page,pageSize,decision.cacheNamespace,guard); guard(); return result;
    }
  }
  const endpoints = await getRuntimeEndpointsCached();
  switch (params.source) {
    case "kg":
      return requestMusicGateway(
        "kg",
        buildUrl(endpoints.kgServer, "/search", {
          keywords: params.keywords,
          page,
          pagesize: pageSize,
          type: "special",
        }), {anonymous:true,routeCacheSuffix:decision.cacheNamespace,routeGuard:guard}
      );
    case "wy":
      return requestMusicGateway(
        "wy",
        buildUrl(endpoints.wyServer, "/cloudsearch", {
          keywords: params.keywords,
          offset: (page - 1) * pageSize,
          limit: pageSize,
          type: 1000,
        }), {anonymous:true,routeCacheSuffix:decision.cacheNamespace,routeGuard:guard}
      );
  }
}

export async function getKgPlaylistTags() {
  return getPlaylistTags({ source: "kg" });
}

function toCommonPlaylist(source: MusicServiceSource, row: MusicServicePlaylist) {
  return { id: row.id!, source, name: row.name || row.id!, desc: row.description || "", cover: row.cover?.startsWith("//") ? "https:" + row.cover : row.cover || "", tags: [], song_count: row.track_count ?? undefined, play_count: row.play_count ?? undefined };
}
export async function parseOnlinePlaylist(params: { source: MusicServiceSource; link: string }) {
  const link = parseMusicServicePlaylistLink(params.link);
  if (!link || link.source !== params.source) throw new Error("无效歌单链接");
  const sessionKey = link.source === "qq" ? getPlaylistSessionKey("qq") : undefined;
  const parsed = await parseMusicServicePlaylist(link.source, link.link);
  if (link.source === "qq" && sessionKey !== getPlaylistSessionKey("qq")) throw new Error(PLAYLIST_ACCOUNT_LOAD_FAILED);
  return {
    playlist: { ...toCommonPlaylist(link.source, parsed.playlist), song_count: parsed.songs.length },
    songs: parsed.songs.map(track => ({ ...track, duration: track.durationMs })),
    sessionKey,
  };
}

export function getPlaylistSessionKey(source: "qq" | "wy"): string | null {
  if (source !== "qq" && source !== "wy") throw new Error("不支持的歌单音源");
  return nativePersonalAccount(source)?.revision ?? null;
}
export async function getPlaylistTags(params: PlaylistTagsParams) {
  if (isMusicServiceSource(params.source)) {
    const source = params.source;
    const bootstrap = getCachedBootstrapSync(), localMode = Boolean(getStartupServiceState().localMode);
    const recommended = canMusicSource(source, "playlistRecommended", bootstrap, localMode);
    const categorized = canMusicSource(source, "playlistCategories", bootstrap, localMode) && canMusicSource(source, "playlistCategory", bootstrap, localMode);
    return { items: categorized ? await getMusicServicePlaylistCategories(source).catch(error => { if (!recommended) throw error; return []; }) : [], recommended };
  }
  const bootstrap = getCachedBootstrapSync(), localMode = Boolean(getStartupServiceState().localMode);
  if (!canMusicSource(params.source, "playlistCategories", bootstrap, localMode) || !canMusicSource(params.source, "playlistCategory", bootstrap, localMode)) return {};
  const ticket = currentRouteTicket();
  const decision = resolveMusicApiRouteDecision(ticket,params.source,"playlistCategories");
  const guard = () => requireRouteCurrent(ticket);
  if (params.source === "kg" || params.source === "wy") {
    recordDiagnostic("music_api_route", "ok", {source:params.source,protocolSource:decision.protocolSource,routeMode:ticket.mode,apiRoute:decision.route,routeOperation:"playlistCategories"});
    if (decision.route === "direct") { const result = await playlistCategoriesDirect(params.source,decision.cacheNamespace,guard); guard(); return result; }
  }
  const endpoints = await getRuntimeEndpointsCached();
  switch (params.source) {
    case "kg":
      return requestMusicGateway("kg", buildUrl(endpoints.kgServer, "/playlist/tags", {}), {anonymous:true,routeCacheSuffix:decision.cacheNamespace,routeGuard:guard});
    case "wy":
      return requestMusicGateway("wy", buildUrl(endpoints.wyServer, "/playlist/catlist", {}), {anonymous:true,routeCacheSuffix:decision.cacheNamespace,routeGuard:guard});
  }
}

export async function getTopPlaylists(params: TopPlaylistParams) {
  if (isMusicServiceSource(params.source)) {
    const source = params.source;
    const page = params.page ?? 1, limit = params.pageSize ?? 30;
    const recommended = params.categoryId === "__recommended";
    const rows = recommended ? (page === 1 ? await getMusicServiceRecommendedPlaylists(source) : []) : await getMusicServiceCategoryPlaylists(source, String(params.categoryId ?? ""), limit, page);
    return { items: rows.map(row => toCommonPlaylist(source, row)), hasMore: !recommended && rows.length >= limit };
  }
  const categoryRequested = params.source === "kg" ? String(params.categoryId ?? 0) !== "0" : Boolean(params.cat && params.cat !== "全部");
  const bootstrap = getCachedBootstrapSync(), localMode = Boolean(getStartupServiceState().localMode);
  if (categoryRequested && (!canMusicSource(params.source, "playlistCategories", bootstrap, localMode) || !canMusicSource(params.source, "playlistCategory", bootstrap, localMode))) throw new Error("歌单分类未启用");
  const ticket=currentRouteTicket(),decision=resolveMusicApiRouteDecision(ticket,params.source,"playlistList"),guard=()=>requireRouteCurrent(ticket);
  const migrated=params.source==="wy"||(params.source==="kg"&&(categoryRequested||(params.page??1)===1||(params.pageSize??30)===30));
  if(migrated && !canMusicSource(params.source,"playlist",bootstrap,localMode))throw new Error("歌单未启用");
  if(migrated && decision.route==="direct" && (params.source==="kg"||params.source==="wy")){
    const source=params.source,category=source==="kg"?String(params.categoryId??0):params.cat??"全部",page=params.page??1,size=params.pageSize??(source==="kg"?30:24),order=params.order??"hot";
    const operation=source==="kg"&&category==="0"?"recommended":"categoryList";
    recordDiagnostic("music_api_route","ok",{source,protocolSource:decision.protocolSource,routeMode:ticket.mode,apiRoute:decision.route,routeOperation:decision.operation});
    prepareNativeDevice();const result=await publicRequestCache.load<any>(operation,"native-v4|"+decision.cacheNamespace,[category,page,size,order],r=>source==="kg"?Array.isArray(r?.data?.special_list)&&r.data.special_list.length>0:Array.isArray(r?.playlists)&&r.playlists.length>0,async()=>{const r=await nativePublicPlaylistList(source,category,page,size,order);guard();return r;},r=>projectPublicGatewayPayload(r,source,operation),true,params.forceRefresh===true);guard();return result;
  }
  const endpoints = await getRuntimeEndpointsCached();
  switch (params.source) {
    case "kg":
      return requestMusicGateway(
        "kg",
        buildUrl(endpoints.kgServer, "/top/playlist", {
          category_id: params.categoryId ?? 0,
          withsong: 0,
          withtag: 1,
          page: params.page ?? 1,
          pagesize: params.pageSize,
        }), { forceRefresh: params.forceRefresh, bypassCache: params.forceRefresh, ...(migrated?{anonymous:true,routeCacheSuffix:decision.cacheNamespace,routeGuard:guard}:{}) }
      );
    case "wy":
      return requestMusicGateway(
        "wy",
        buildUrl(endpoints.wyServer, "/top/playlist", {
          cat: params.cat ?? "全部",
          order: params.order ?? "hot",
          limit: params.pageSize ?? 24,
          offset: ((params.page ?? 1) - 1) * (params.pageSize ?? 24),
        }), { forceRefresh: params.forceRefresh, bypassCache: params.forceRefresh, ...(migrated?{anonymous:true,routeCacheSuffix:decision.cacheNamespace,routeGuard:guard}:{}) }
      );
  }
}

export async function getTopSongs(_params: TopSongsParams = { source: "kg" }) {
  if (!canMusicSource("kg","play",getCachedBootstrapSync(),Boolean(getStartupServiceState().localMode))) throw new Error("KG 新歌已停用");
  const ticket=currentRouteTicket(), decision=resolveMusicApiRouteDecision(ticket,"kg","home"), guard=()=>requireRouteCurrent(ticket);
  recordDiagnostic("music_api_route","ok",{source:"kg",protocolSource:decision.protocolSource,routeMode:ticket.mode,apiRoute:decision.route,routeOperation:decision.operation});
  if(decision.route==="direct"){prepareNativeDevice();const result=await publicRequestCache.load<any>("newSongs","native-v4|"+decision.cacheNamespace,[],r=>Array.isArray(r?.data)&&r.data.length>0,async()=>{const r=await nativeKgPublicNewSongs();guard();return r;},r=>projectPublicGatewayPayload(r,"kg","newSongs"));guard();return result;}
  const endpoints = await getRuntimeEndpointsCached();
  return requestMusicGateway("kg", buildUrl(endpoints.kgServer, "/top/song", {}),{anonymous:true,routeCacheSuffix:decision.cacheNamespace,routeGuard:guard});
}

export async function getKgHotSearch() {
  const bootstrap = getCachedBootstrapSync();
  if (!canMusicSource("kg", "search", bootstrap, Boolean(getStartupServiceState().localMode))) {
    throw new Error("当前音源搜索未启用");
  }
  const ticket = currentRouteTicket();
  const guard = () => requireRouteCurrent(ticket);
  const route = resolveMusicApiRoute(ticket, "kg", "hotSearch");
  const suffix = routeCacheSuffix(ticket);
  recordDiagnostic("music_api_route", "ok", {source: "kg", routeMode: ticket.mode, apiRoute: route, routeOperation: "hotSearch"});
  let result;
  if (route === "proxy") {
    const endpoints = await getRuntimeEndpointsCached();
    guard();
    result = parseKgHotSearch(await requestMusicGateway("kg", buildUrl(endpoints.kgServer, "/search/hot", {}),
      { routeCacheSuffix: suffix, routeGuard: guard }));
  } else {
    result = await hotSearchDirect(suffix, guard);
  }
  guard();
  return result;
}

export async function getWyPersonalizedPlaylists(params: WyPersonalizedPlaylistParams = {}) {
  const ticket=currentRouteTicket(),decision=resolveMusicApiRouteDecision(ticket,"wy","home");
  const anonymous=!getUserCookie("wy"),guard=()=>requireRouteCurrent(ticket);
  {
    if(!canMusicSource("wy","playlist",getCachedBootstrapSync(),Boolean(getStartupServiceState().localMode)))throw new Error("歌单未启用");
    recordDiagnostic("music_api_route","ok",{source:"wy",protocolSource:decision.protocolSource,routeMode:ticket.mode,apiRoute:decision.route,routeOperation:decision.operation});
    if(decision.route==="direct"){prepareNativeDevice();const result=await nativeWyPublicRecommendations(params.limit??24);guard();return result;}
  }
  const endpoints = await getRuntimeEndpointsCached();
  return requestMusicGateway(
    "wy",
    buildUrl(endpoints.wyServer, "/personalized", {
      limit: params.limit ?? 24,
    }), anonymous ? {anonymous:true,routeCacheSuffix:decision.cacheNamespace,routeGuard:guard} : {}
  );
}

export async function getWyPersonalizedNewSongs(params: WyPersonalizedNewSongParams = {}) {
  const ticket=currentRouteTicket(),decision=resolveMusicApiRouteDecision(ticket,"wy","home");
  const anonymous=!getUserCookie("wy"),guard=()=>requireRouteCurrent(ticket);
  {
    if(!canMusicSource("wy","play",getCachedBootstrapSync(),Boolean(getStartupServiceState().localMode)))throw new Error("新歌未启用");
    recordDiagnostic("music_api_route","ok",{source:"wy",protocolSource:decision.protocolSource,routeMode:ticket.mode,apiRoute:decision.route,routeOperation:decision.operation});
    if(decision.route==="direct"){prepareNativeDevice();const result=await nativeWyPublicRecommendations(params.limit??12,true);guard();return result;}
  }
  const endpoints = await getRuntimeEndpointsCached();
  return requestMusicGateway(
    "wy",
    buildUrl(endpoints.wyServer, "/personalized/newsong", {
      limit: params.limit ?? 12,
    }), anonymous ? {anonymous:true,routeCacheSuffix:decision.cacheNamespace,routeGuard:guard} : {}
  );
}

export async function getKgDailyRecommend(platform?: string) {
  const endpoints = await getRuntimeEndpointsCached();
  const url = buildUrl(endpoints.kgServer, "/everyday/recommend", { platform });
  try {
    const publicData = await requestMusicGateway<any>("kg", url, { anonymous: true });
    if (publicData?.status === 1 && publicData?.error_code === 0 && publicData?.data?.song_list?.length) return publicData;
    if (!getUserCookie("kg")) return publicData;
  } catch (error) {
    if (!getUserCookie("kg")) throw error;
  }
  // User-specific fallback remains live and never populates the public daily cache.
  return requestMusicGateway("kg", buildUrl(endpoints.kgServer, "/everyday/recommend", {
    platform, timestamp: Date.now(),
  }), { bypassCache: true, skipLocalCache: true });
}

export async function getHomeRecommendations(forceRefresh = false) {
  const [playlists, songs] = await Promise.all([
    getTopPlaylists({ source: "kg", categoryId: 0, forceRefresh }),
    getKgDailyRecommend(),
  ]);
  return { playlists, songs };
}

export async function getPlaylistDetail(params: PlaylistDetailParams) {
  const wySession = params.source === "wy" ? nativePersonalAccount("wy") : null;
  if (wySession) return requestWyPlaylist(wySession, "/playlist/detail", { id: params.id, s: 3 });
  const publicOnly=params.source==="wy"||params.publicOnly===true||!getUserCookie(params.source);
  const ticket=currentRouteTicket(),decision=resolveMusicApiRouteDecision(ticket,params.source,"playlistDetail"),guard=()=>requireRouteCurrent(ticket);
  if(publicOnly){
    if(!canMusicSource(params.source,"playlist",getCachedBootstrapSync(),Boolean(getStartupServiceState().localMode)))throw new Error("歌单未启用");
    recordDiagnostic("music_api_route","ok",{source:params.source,protocolSource:decision.protocolSource,routeMode:ticket.mode,apiRoute:decision.route,routeOperation:decision.operation});
    if(decision.route==="direct"){
      const source=params.source;prepareNativeDevice();
      const result=await publicRequestCache.load<any>("playlistDetail","native-v4|"+decision.cacheNamespace,[params.id],r=>source==="kg"?r?.data?.length===1&&isPublicKgPlaylist(r.data[0],params.id):isPublicWyPlaylist(r?.playlist,params.id),async()=>{const r=await nativePublicPlaylistDetail(source,params.id);guard();return r;},r=>projectPublicGatewayPayload(r,source,"playlistDetail"),true,params.forceRefresh===true);
      guard();return result;
    }
  }
  const endpoints = await getRuntimeEndpointsCached();
  switch (params.source) {
    case "kg":
      return requestMusicGateway(
        "kg",
        buildUrl(endpoints.kgServer, "/playlist/detail", {
          ids: params.id,
        }), { forceRefresh: params.forceRefresh, bypassCache: params.forceRefresh, ...(publicOnly ? {anonymous:true,routeCacheSuffix:decision.cacheNamespace,routeGuard:guard} : {}) }
      );
    case "wy":
      return requestMusicGateway(
        "wy",
        buildUrl(endpoints.wyServer, "/playlist/detail", {
          id: params.id,
          s: 3,
        }), { forceRefresh: params.forceRefresh, bypassCache: params.forceRefresh, ...(publicOnly ? {anonymous:true,routeCacheSuffix:decision.cacheNamespace,routeGuard:guard} : {}) }
      );
  }
}

export async function getPlaylistTracks(params: PlaylistTracksParams) {
  try {
    const expectedSessionKey = params.source === "wy" && params.expectedSessionKey === undefined
      ? getPlaylistSessionKey("wy")
      : params.expectedSessionKey;
    const checkSession = () => {
      if (params.source === "wy" && expectedSessionKey !== getPlaylistSessionKey("wy")) {
        throw new Error("网易云账号已变化");
      }
    };
    checkSession();
    const result = await fetchPlaylistTracks(params);
    checkSession();
    if (params.source === "wy" && (!Array.isArray(result?.songs) || (result.code != null && result.code !== 200))) {
      throw new Error("网易云歌单曲目响应无效");
    }
    return result;
  } catch (error) {
    if (params.source === "qq" || params.source === "wy") throw new Error(PLAYLIST_ACCOUNT_LOAD_FAILED);
    throw error;
  }
}

async function requestWyPlaylist(session: NativePersonalSession, path: string, params: Record<string, string | number>) {
  const endpoints = await getRuntimeEndpointsCached();
  requireNativeAccountCurrent(session);
  const response = await requestSignedGatewayWithCookie<any>(buildUrl(endpoints.wyServer, path, {
    ...params, timestamp: Date.now(),
  }), { cookie: session.cookie, privateRequest: true, bypassCache: true });
  requireNativeAccountCurrent(session);
  return response.data;
}

async function fetchPlaylistTracks(params: PlaylistTracksParams): Promise<any> {
  if (isMusicServiceSource(params.source)) {
    const tracks = await getMusicServicePlaylistTracks(params.source, params.id);
    return { route: "music-service", items: tracks.map(track => ({ ...track, duration: track.durationMs })), hasMore: false };
  }
  const page = params.page ?? 1;
  const pageSize = params.pageSize ?? 30;
  const offset = params.offset ?? pageSize * (page - 1);
  if(params.source==="kg"||params.source==="wy"){
    const wySession = params.source === "wy" ? nativePersonalAccount("wy") : null;
    if (wySession) return requestWyPlaylist(wySession, "/playlist/track/all", { id: params.id, limit: pageSize, offset });
    const publicOnly=params.source==="wy"||params.publicOnly===true||!getUserCookie(params.source);
    const ticket=currentRouteTicket(),decision=resolveMusicApiRouteDecision(ticket,params.source,"playlistTracks"),guard=()=>requireRouteCurrent(ticket);
    if(publicOnly){
      if(!canMusicSource(params.source,"playlist",getCachedBootstrapSync(),Boolean(getStartupServiceState().localMode)))throw new Error("歌单未启用");
      recordDiagnostic("music_api_route","ok",{source:params.source,protocolSource:decision.protocolSource,routeMode:ticket.mode,apiRoute:decision.route,routeOperation:decision.operation});
      if(decision.route==="direct"){
        const source=params.source;prepareNativeDevice();
        const proof=await getPlaylistDetail({source,id:params.id,publicOnly:true,forceRefresh:params.forceRefresh===true&&offset===0});
        guard();
        const result=await publicRequestCache.load<any>("playlistTracks","native-v4|"+decision.cacheNamespace,[params.id,offset,pageSize],r=>{
          if(source!=="kg")return Array.isArray(r?.songs)&&r.code===200&&r.songs.length>0;
          const rows=r?.data?.songs??r?.data?.info;
          if(r?.data?.begin_idx!==offset||!Array.isArray(rows)||rows.length===0)return false;
          const info=r?.data?.list_info;
          return offset>0?(!info?.global_collection_id||isPublicKgPlaylist(info,params.id)):isPublicKgPlaylist(info,params.id);
        },async()=>{const r=await nativePublicPlaylistTracks(source,params.id,offset,pageSize,proof);guard();return r;},r=>source==="kg"?projectPublicGatewayPayload(r,source,"playlistTracks"):projectWyTrackPage(r),true,params.forceRefresh===true);
        guard();return result;
      }
      const endpoints=await getRuntimeEndpointsCached();
      const result=await requestMusicGateway(params.source,params.source==="kg"?buildUrl(endpoints.kgServer,"/playlist/track/all",{id:params.id,page:params.page??Math.floor(offset/pageSize)+1,pagesize:pageSize}):buildUrl(endpoints.wyServer,"/playlist/track/all",{id:params.id,limit:pageSize,offset}),{anonymous:true,bypassCache:params.forceRefresh,forceRefresh:params.forceRefresh,routeCacheSuffix:decision.cacheNamespace,routeGuard:guard});guard();return result;
    }
  }
  const endpoints = await getRuntimeEndpointsCached();
  switch (params.source) {
    case "kg":
      return requestMusicGateway(
        "kg",
        buildUrl(endpoints.kgServer, "/playlist/track/all", {
          id: params.id,
          page: params.page ?? (Math.floor(offset / pageSize) + 1),
          pagesize: pageSize,
        }), { forceRefresh: params.forceRefresh, bypassCache: params.forceRefresh }
      );
  }
}

export async function getDynamicCover(params: DynamicCoverParams) {
  const endpoints = await getRuntimeEndpointsCached();
  return requestMusicGateway(
    "wy",
    buildUrl(endpoints.wyServer, "/song/dynamic/cover", {
      id: params.id,
    })
  );
}

export async function resolvePlayableUrl(track: PlayableTrackPayload, onQuality?: (key: string) => void) {
  if (String(track.id||'').startsWith('pc:') || String(track.urlParam||'').startsWith('pc:')) throw new Error('私人云盘必须使用专用播放入口');
  return resolveSingleSourcePlayableUrl(track, { allowSameSourceFallback: track.allowFallback !== false, onQuality });
}

export async function resolveSingleSourcePlayableUrl(
  track: PlayableTrackPayload,
  options: {
    allowSameSourceFallback?: boolean;
    onQuality?: (key: string) => void;
  } = {},
) {
  if (/^pc:(kg|wy):/.test(String(track.id||track.urlParam||''))) throw new Error('私人云盘必须使用专用播放入口');
  const onQuality = options.onQuality;
  const allowSameSourceFallback = options.allowSameSourceFallback !== false;
  if (track.source === "local") {
    const resolved = resolveLocalTrack(track as import("../database/types").TrackSnapshot, captureAccountLibrary().repo);
    if (resolved.playable !== true || !resolved.filePath) return "";
    const token = await reserveLocalPlayback(track as import("../database/types").TrackSnapshot, resolved.filePath);
    const url = pathToFileURL(resolved.filePath); url.searchParams.set("pisaPlayback", token);
    return url.toString();
  }

  const id = track.urlParam || track.id;
  if (!id) return "";

  if (track.source === "cloud") {
    const playInfo = await getCloudMusicPlayUrl(id);
    return playInfo.url || "";
  }

  const bootstrap = getCachedBootstrapSync();
  const localMode = Boolean(getStartupServiceState().localMode);
  if (!canMusicSource(track.source, "play", bootstrap, localMode)) {
    return "";
  }

  const canonicalTrack = normalizePlayableTrackForCurrentAccount(track);
  const durationMs =
    typeof track.durationMs === "number" && Number.isFinite(track.durationMs) && track.durationMs > 0
      ? Math.round(track.durationMs)
      : typeof track.duration === "number" && Number.isFinite(track.duration) && track.duration > 0
        ? Math.round(track.duration > 6000 ? track.duration : track.duration * 1000)
        : undefined;
  const response: any = await resolveCanonicalMusicUrl({
    source: canonicalTrack.source as MusicSearchParams["source"],
    id,
    qualityKey: canonicalTrack.qualityKey,
    quality: canonicalTrack.quality,
    br: canonicalTrack.br,
    level: canonicalTrack.level,
    durationMs,
    allowFallback: track.allowFallback ?? allowSameSourceFallback,
    musicServiceExtra: canonicalTrack.musicServiceExtra,
  }, onQuality, allowSameSourceFallback);

  switch (canonicalTrack.source) {
    case "cloud":
    case "kw":
    case "kg-lite":
      return typeof response?.url === "string" ? response.url : "";
    case "kg":
      return firstString(response?.data?.url) || firstString(response?.data?.backupUrl)
        || firstString(response?.url) || firstString(response?.backupUrl) || "";
    case "wy":
      return firstString(response?.data?.map((item: { url?: string }) => item.url)) || "";
    default:
      return typeof response?.url === "string" ? response.url : "";
  }
}

async function resolveTrialMusicUrl(
  source: TrialMusicSource,
  id: string,
  explicitQuality: string | undefined,
  songExtra?: Record<string, string>,
  onQuality?: (key: string) => void,
): Promise<string> {
  if (explicitQuality) {
    return getMusicServiceUrl(source, id, explicitQuality, {
      capability: "play",
      songExtra, onQuality,
    });
  }
  const order = MS_AUTO_ORDER[source] ?? [null];
  let lastError: unknown = null;
  for (const quality of order) {
    try {
      const url = await getMusicServiceUrl(source, id, quality, {
        capability: "play",
        songExtra, onQuality,
      });
      if (url) return url;
    } catch (error) {
      if (getGuestPlaybackQuota(error)) throw error;
      lastError = error;
    }
  }
  if (lastError) throw lastError;
  return "";
}

import { parseQQStructured, parseQQLegacy } from "../../src/utils/common/QQLyricParser";
import { normalizeQqLyricXml } from "./qqLyricXml";

const WY_PLAYBACK_REAL_IP = "116.25.146.177";

export async function fetchLyrics(params: MusicLyricParams): Promise<MusicLyricResult> {
  if (/^pc:(kg|wy):/.test(String(params.id||params.hash||''))) return emptyLyrics();
  if (params.source === "local") {
    return fetchLocalLyrics(params.id || params.hash || "");
  }
  if (params.source === "cloud") {
    return fetchCloudLyrics(params.id || params.hash || "");
  }
  const bootstrap = getCachedBootstrapSync();
  const localMode = Boolean(getStartupServiceState().localMode);
  if (!canMusicSource(params.source, "lyrics", bootstrap, localMode)) {
    return emptyLyrics();
  }
  const source = params.source;
  const isMigrated = source === "kg" || source === "kg-lite" || source === "wy" || source === "qq";
  const id = (source === "kg-lite" ? params.id || params.hash : source === "qq" ? params.musicServiceExtra?.songmid || params.hash || params.id : params.hash || params.id) || "";
  if (!id) return emptyLyrics();
  if (source === "kg-lite" && !/^[a-f0-9]{32}$/i.test(id)) return emptyLyrics();

  const lyricTicket = isMigrated ? currentRouteTicket() : undefined;
  const lyricDecision = lyricTicket ? resolveMusicApiRouteDecision(lyricTicket, source, "lyrics", Boolean(params.preview)) : undefined;
  const lyricGuard = () => { if (lyricTicket && !params.preview) requireRouteCurrent(lyricTicket); };
  if (lyricTicket && lyricDecision) {
    const ticket = lyricTicket;
    const decision = lyricDecision;
    recordDiagnostic("music_api_route", "ok", {
      source,
      protocolSource: decision.protocolSource,
      routeMode: ticket.mode,
      apiRoute: decision.route,
      routeOperation: "lyrics",
    });
    if (decision.route === "direct") {
      const result = await matchLyricsDirect(source as "kg" | "kg-lite" | "wy" | "qq", id, decision.cacheNamespace, lyricGuard);
      lyricGuard();
      return result;
    }
  }

  const endpoints = await getRuntimeEndpointsCached();
  const namespace = source === "kg" || source === "kg-lite" ? endpoints.kgServer : source === "wy" ? endpoints.wyServer :
    isMusicServiceSource(source) ? resolveMusicServiceBaseUrl(source, "lyrics") : null;
  if (!namespace) return emptyLyrics();
  const extra = isMusicServiceSource(source) ? sanitizeMusicServiceExtra(source, params.musicServiceExtra) : undefined;
  const result = await publicRequestCache.load<MusicLyricResult>("lyrics", source + "|" + namespace + (lyricDecision ? "|" + lyricDecision.cacheNamespace : ""),
    [id, extra ? Object.entries(extra).sort(([a], [b]) => a.localeCompare(b)) : null],
    result => Boolean(result.krc?.trim() || result.lrc?.trim()), async () => {
    const value = await (async (): Promise<MusicLyricResult> => {
    switch (params.source) {
      case "kg":
      case "kg-lite":
        return fetchKgLyrics(id, endpoints.kgServer, source === "kg-lite");
      case "wy":
        return fetchWyLyrics(params.id || params.hash || "");
      case "qq": {
        const qqId=params.hash || params.id || "";
        const tracks=await getQQStructuredLyrics(qqId,params.musicServiceExtra);
        return tracks?parseQQStructured(tracks):parseQQLegacy(await getMusicServiceLyrics("qq",qqId,params.musicServiceExtra));
      }
      default: {
        if (!isMusicServiceSource(params.source)) return emptyLyrics();
        const text = await getMusicServiceLyrics(params.source, params.hash || params.id || "", params.musicServiceExtra);
        if (/^\s*\[\d+,\d+\](?:<\d+,\d+,\d+>|\(\d+,\d+,\d+\))/m.test(text)) return { krc: text, lrc: "" };
        return { krc: "", lrc: text };
      }
    }
    })();
    lyricGuard();
    return value;
  });
  lyricGuard();
  return result;
}

const MAX_LOCAL_SIDE_LYRIC_BYTES = 2 * 1024 * 1024;
const LOCAL_SIDE_LYRIC_FORMATS = ["krc", "yrc", "lrc", "txt"] as const;

async function fetchLocalLyrics(id: string): Promise<MusicLyricResult> {
  if (!id) return emptyLyrics();
  try {
    const resolved = resolveLocalTrack({ source: "local", id } as TrackSnapshot, captureAccountLibrary().repo);
    const filePath = typeof resolved.filePath === "string" && resolved.filePath
      ? resolved.filePath
      : typeof resolved.urlParam === "string"
        ? resolved.urlParam
        : "";
    if (!resolved.playable || !filePath) return emptyLyrics();
    const manual = getAppDatabase().localLyricMatches.find("local:" + resolved.id, normalizeLyricPath(filePath));
    return await resolveLocalLyricPriority<MusicLyricResult>(manual, async () => {
    const parsed = path.parse(filePath);
    for (const ext of LOCAL_SIDE_LYRIC_FORMATS) {
      const candidatePath = path.join(parsed.dir, `${parsed.name}.${ext}`);
      try {
        const info = await stat(candidatePath);
        if (!info.isFile() || info.size <= 0 || info.size > MAX_LOCAL_SIDE_LYRIC_BYTES) continue;
        const text = (await readFile(candidatePath, "utf8")).trim();
        if (!text) continue;
        if (ext === "krc" || ext === "yrc") return { krc: text, lrc: "" };
        return { krc: "", lrc: text };
      } catch {
        // 不存在或不可读时继续尝试下一个扩展名
      }
    }
    return null;
    }, () => readMatchedMedia(filePath).lyrics, emptyLyrics);
  } catch {
    return emptyLyrics();
  }
}

async function fetchCloudLyrics(uuid: string): Promise<MusicLyricResult> {
  if (!uuid) return emptyLyrics();
  try {
    const lyricsInfo = await getCloudMusicLyricsUrl(uuid);
    let text = lyricsInfo.text;
    if (text === undefined) {
      if (!lyricsInfo.url) return emptyLyrics();
      const response = await diagnosticFetch(lyricsInfo.url);
      if (!response.ok) return emptyLyrics();
      text = await response.text();
    }
    if (/^\s*<(?:\?xml\b|QrcInfos?\b|Lyric_|LyricContent\b)/i.test(text)) {
      text = await normalizeQqLyricXml(text) || text;
    }
    const enhanced = LyricParser.parseEnhancedLrc(text);
    if (enhanced.length) {
      return {
        krc: LyricParser.toYrc(enhanced),
        lrc: LyricParser.toLrc(enhanced),
        tlyric: LyricParser.toLrc(enhanced, "translatedLyric"),
        romalrc: LyricParser.toLrc(enhanced, "romanLyric"),
      };
    }
    if (lyricsInfo.format === "krc" || lyricsInfo.format === "yrc") return { krc: text, lrc: "" };
    return { krc: "", lrc: text };
  } catch {
    return emptyLyrics();
  }
}

async function fetchKgLyrics(hash: string, baseUrl: string, anonymous: boolean): Promise<MusicLyricResult> {
  const options = anonymous ? { anonymous } : undefined;
  const searchResult: any = await requestMusicGateway(
    "kg",
    buildUrl(baseUrl, "/search/lyric", { hash }),
    options,
  );
  const candidate = searchResult?.candidates?.[0];
  if (!candidate?.id || !candidate?.accesskey) {
    return emptyLyrics();
  }

  const [krcResult, lrcResult]: any[] = await Promise.all([
    requestMusicGateway(
      "kg",
      buildUrl(baseUrl, "/lyric", {
        id: candidate.id,
        accesskey: candidate.accesskey,
        decode: "true",
        fmt: "krc",
      }),
      options,
    ).catch(() => null),
    requestMusicGateway(
      "kg",
      buildUrl(baseUrl, "/lyric", {
        id: candidate.id,
        accesskey: candidate.accesskey,
        decode: "true",
        fmt: "lrc",
      }),
      options,
    ).catch(() => null),
  ]);

  return {
    krc: krcResult?.decodeContent || "",
    lrc: lrcResult?.decodeContent || "",
  };
}

async function fetchWyLyrics(id: string): Promise<MusicLyricResult> {
  if (!id) return emptyLyrics();
  const endpoints = await getRuntimeEndpointsCached();
  const lyricResult: any = await requestMusicGateway(
    "wy",
    buildUrl(endpoints.wyServer, "/lyric/new", { id })
  );

  return {
    krc: lyricResult?.yrc?.lyric || "",
    lrc: lyricResult?.lrc?.lyric || "",
    tlyric: lyricResult?.tlyric?.lyric || "",
    romalrc: lyricResult?.romalrc?.lyric || "",
    ytlrc: lyricResult?.ytlrc?.lyric || "",
    yromalrc: lyricResult?.yromalrc?.lyric || "",
  };
}

type CookieMusicSource = "kg" | "wy";

type MusicGatewayOptions = {
  method?: "GET" | "POST";
  body?: unknown;
  bypassCache?: boolean;
  skipLocalCache?: boolean;
  anonymous?: boolean;
  forceRefresh?: boolean;
  routeCacheSuffix?: string;
  routeGuard?: () => void;
};

async function requestMusicGateway<T>(
  source: CookieMusicSource,
  url: string,
  options: MusicGatewayOptions = {}
) {
  const request = async () => {
    const { routeCacheSuffix: _suffix, routeGuard, ...gatewayOptions } = options;
    routeGuard?.();
    const cookie = options.anonymous ? undefined : getUserCookie(source);
    const result = cookie ? (await requestSignedGatewayWithCookie<T>(url, { ...gatewayOptions, cookie })).data
      : await requestSignedGateway<T>(url, gatewayOptions);
    routeGuard?.();
    return result;
  };
  if (options.skipLocalCache) return request();
  const parsed = new URL(url);
  const pathname = parsed.pathname;
  const isDaily = source === "kg" && pathname.endsWith("/everyday/recommend");
  const isSearch = source === "kg" && pathname.endsWith("/search") || source === "wy" && pathname.toLowerCase().endsWith("/cloudsearch");
  const isCategory = pathname.endsWith(source === "kg" ? "/playlist/tags" : "/playlist/catlist");
  const isList = pathname.endsWith("/top/playlist");
  const isDetail = pathname.endsWith("/playlist/detail");
  const isTracks = source === "kg" && pathname.endsWith("/playlist/track/all");
  const isHot = source === "kg" && pathname.endsWith("/search/hot");
  const isNewSongs = source === "kg" && pathname.endsWith("/top/song");
  if ((!isDaily && !isSearch && !isCategory && !isList && !isDetail && !isTracks && !isHot && !isNewSongs) || options.method && options.method !== "GET") return request();
  const capability = isCategory ? "playlistCategories" : isList || isDetail || isTracks ? "playlist" : isSearch && (parsed.searchParams.get("type") === "special" || parsed.searchParams.get("type") === "1000") ? "playlist" : isDaily || isNewSongs ? "play" : "search";
  if (!canMusicSource(source, capability, getCachedBootstrapSync(), Boolean(getStartupServiceState().localMode))) return request();
  const isRecommended = isList && (source === "kg" ? parsed.searchParams.get("category_id") === "0" : false);
  const operation = isDaily ? "daily" : isCategory ? "categories" : isList ? (isRecommended ? "recommended" : "categoryList") :
    isDetail ? "playlistDetail" : isTracks ? "playlistTracks" : isHot ? "hotSearch" : isNewSongs ? "newSongs" : capability === "playlist" ? "playlistSearch" : "songSearch";
  const project = (value: T): T => projectPublicGatewayPayload(value, source, operation) as T;
  const valid = (value: T): boolean => {
    if (!value || typeof value !== "object") return false;
    const v = value as Record<string, any>;
    if (source === "kg" && (v.status !== 1 || (isHot ? (v.errcode ?? v.error_code) !== 0 : v.error_code !== 0))) return false;
    if (source === "wy" && v.code !== 200) return false;
    if (isDetail) return source === "kg" ? Array.isArray(v.data) && v.data.length === 1 && isPublicKgPlaylist(v.data[0], parsed.searchParams.get("ids") ?? "")
      : isPublicWyPlaylist(v.playlist, parsed.searchParams.get("id") ?? "");
    if (isTracks) {
      const data = v.data;
      if (!isPublicKgPlaylist(data?.list_info, parsed.searchParams.get("id") ?? "")) return false;
      const page = Number(parsed.searchParams.get("page") ?? 1), size = Number(parsed.searchParams.get("pagesize") ?? 30);
      const tracks = data?.songs ?? data?.info;
      return Array.isArray(tracks) && tracks.length > 0 && tracks.length <= size &&
        (data.begin_idx ?? (data.page == null ? (page - 1) * size : (data.page - 1) * size)) === (page - 1) * size;
    }
    const rows = isDaily ? v.data?.song_list : isNewSongs ? v.data : isCategory ? (source === "kg" ? v.data : v.sub)
      : isList ? (source === "kg" ? v.data?.special_list : v.playlists) : isHot ? (v.data?.info ?? v.data?.list ?? v.info)
      : source === "kg" ? (v.data?.lists ?? v.data?.songs) : capability === "playlist" ? v.result?.playlists : v.result?.songs;
    return Array.isArray(rows) && rows.length > 0;
  };
  const negative = (value: T): boolean => {
    if (!isSearch || !value || typeof value !== "object") return false;
    const v = value as Record<string, any>;
    if (source === "kg") return v.status === 1 && v.error_code === 0 &&
      v.data?.total === 0 && Array.isArray(v.data?.lists) && v.data.lists.length === 0;
    const count = capability === "playlist" ? v.result?.playlistCount : v.result?.songCount;
    const rows = capability === "playlist" ? v.result?.playlists : v.result?.songs;
    return v.code === 200 && count === 0 && Array.isArray(rows) && rows.length === 0;
  };
  if (isDaily) parsed.searchParams.delete("timestamp");
  const query = Array.from(parsed.searchParams.entries()).sort(([a], [b]) => a.localeCompare(b));
  const result = await publicRequestCache.load(operation, [getStartupServiceState().localMode ? "local" : "online", source, parsed.origin, pathname, isDaily ? "public-daily" : "", ...(options.routeCacheSuffix ? [options.routeCacheSuffix] : [])].join("|"),
    query, valid, request, project, !isDetail && !isTracks, options.forceRefresh === true, negative);
  options.routeGuard?.();
  return result;
}

function buildUrl(baseUrl: string, path: string, params: Record<string, string | number | undefined>) {
  const normalizedBase = baseUrl.endsWith("/") ? baseUrl : `${baseUrl}/`;
  const url = new URL(path.replace(/^\//, ""), normalizedBase);
  Object.entries(params).forEach(([key, value]) => {
    if (value !== undefined) url.searchParams.set(key, String(value));
  });
  return url.toString();
}

function firstString(values: unknown) {
  if (!Array.isArray(values)) return "";
  const value = values.find((item) => typeof item === "string" && item.length > 0);
  return typeof value === "string" ? value : "";
}

function emptyLyrics(): MusicLyricResult {
  return { krc: "", lrc: "", tlyric: "", romalrc: "", ytlrc: "", yromalrc: "" };
}
