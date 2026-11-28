import { readFile, stat } from "node:fs/promises";
import path from "node:path";
import { captureAccountLibrary } from "../account/accountLibraryContext";
import type { TrackSnapshot } from "../database/types";
import { reserveLocalPlayback } from "../download/localPlaybackReservation";
import { requestMusicProxy, requestPlaybackLink } from "./playbackLinkClient";
import { resolveLocalTrack } from "../localLibrary/localTrackAccess";
import {
  getCachedBootstrapSync,
  getRuntimeEndpointsCached,
  getStartupServiceState,
  requestSignedGateway,
} from "../system/systemClient";
import { pathToFileURL } from "url";
import { getUserCookie } from "../cookie/cookieService";
import { requestSignedGatewayWithCookie } from "../cookie/cookieRequest";
import { getCloudMusicLyricsUrl, getCloudMusicPlayUrl } from "../cloudMusic/cloudMusicClient";
import {
  canMusicSource,
  getKuwoRouteConfig,
  isTrialMusicSource,
  sanitizeMusicServiceExtra,
  type TrialMusicSource,
} from "../../src/musicQuality/musicSourceRuntime";
import {
  getMusicServiceUrl,
  searchMusicService,
} from "./musicServiceClient";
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
  qq: ["standard", null],
  soda: ["high", "higher", "standard", "lossless", "hires", "spatial", "preview", null],
  migu: ["high", "standard", "lossless", "hires", "spatial", "master", "low", null],
  qianqian: ["high", "standard", "lossless", "low", null],
  fivesing: ["high", "higher", "standard", null],
  bilibili: ["high", "standard", "low", null],
};

const KW_LEGACY_PAGE_SIZE = 10;

export async function searchMusic(params: MusicSearchParams) {
  const endpoints = await getRuntimeEndpointsCached();
  const bootstrap = getCachedBootstrapSync();
  const localMode = Boolean(getStartupServiceState().localMode);
  if (!canMusicSource(params.source, "search", bootstrap, localMode)) {
    throw new Error("当前音源搜索未启用");
  }

  const page = Math.max(1, params.page ?? 1);
  const pageSize = params.pageSize ?? 20;

  switch (params.source) {
    case "kg":
      return requestMusicGateway(
        "kg",
        buildUrl(endpoints.kgServer, "/search", {
          keywords: params.keywords,
          page,
          pagesize: pageSize,
        })
      );
    case "wy":
      return requestMusicGateway(
        "wy",
        buildUrl(endpoints.wyServer, "/cloudsearch", {
          keywords: params.keywords,
          offset: (page - 1) * pageSize,
          limit: pageSize,
          type: 1,
        })
      );
    case "kw": {
      if (params.searchRoute === "music-service") {
        const items = await searchMusicService("kw", params.keywords, page, pageSize);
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
      return searchKwLegacyMerged(endpoints.kwServer, params.keywords, page);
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
      const items = await searchMusicService(params.source, params.keywords, page, pageSize);
      return {
        route: "music-service" as const,
        items,
        nextPage: page,
        hasMore: items.length > 0,
      };
    }
  }
}

async function searchKwLegacyMerged(kwServer: string, keywords: string, page: number) {
  const legacyPage1 = (page - 1) * 2 + 1;
  const firstRes: any = await requestSignedGateway(
    buildUrl(kwServer, "/search", {
      keywords,
      page: legacyPage1,
      pagesize: KW_LEGACY_PAGE_SIZE,
    })
  );
  const firstList = Array.isArray(firstRes?.data) ? firstRes.data : [];
  if (firstList.length < KW_LEGACY_PAGE_SIZE) {
    return {
      ...(firstRes && typeof firstRes === "object" ? firstRes : {}),
      data: dedupeKwLegacyItems(firstList),
      hasMore: false,
    };
  }
  const secondRes: any = await requestSignedGateway(
    buildUrl(kwServer, "/search", {
      keywords,
      page: legacyPage1 + 1,
      pagesize: KW_LEGACY_PAGE_SIZE,
    })
  ).catch(() => null);
  const secondList = Array.isArray(secondRes?.data) ? secondRes.data : [];
  return {
    ...(firstRes && typeof firstRes === "object" ? firstRes : {}),
    data: dedupeKwLegacyItems([...firstList, ...secondList]),
    hasMore: secondList.length >= KW_LEGACY_PAGE_SIZE,
  };
}

function dedupeKwLegacyItems(items: any[]) {
  const seen = new Set<string>();
  const result: any[] = [];
  for (const item of items) {
    const rid = String(item?.rid ?? item?.id ?? "").trim();
    if (rid) {
      if (seen.has(rid)) continue;
      seen.add(rid);
    }
    result.push(item);
  }
  return result;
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

export async function searchSuggest(params: MusicSuggestParams) {
  const endpoints = await getRuntimeEndpointsCached();
  return requestMusicGateway(
    "wy",
    buildUrl(endpoints.wyServer, "/search/suggest", {
      keywords: params.keywords,
    })
  );
}

export async function resolveMusicUrl(params: MusicUrlParams) {
  const canonicalParams = normalizeMusicUrlParamsForCurrentAccount(params);
  return resolveCanonicalMusicUrl(canonicalParams);
}

async function resolveCanonicalMusicUrl(params: CanonicalMusicUrlParams) {
  if (params.source === "cloud") {
    if (getCachedBootstrapSync()?.musicLinkProxy?.desktop?.includes("cloud")) {
      return (await requestMusicProxy<{ url: string }>("/cloud/song/url", "play", { body: { id: params.id } })).payload;
    }
    const playInfo = await getCloudMusicPlayUrl(params.id);
    return { url: playInfo.url };
  }

  const endpoints = await getRuntimeEndpointsCached();
  const bootstrap = getCachedBootstrapSync();
  const quality = toSourceQualityParams(params, bootstrap);

  switch (params.source) {
    case "kg":
      if (bootstrap?.musicLinkProxy?.desktop?.includes("kg")) {
        return requestPlaybackLink("/kg/song/url", { hash: params.id, quality: quality?.quality ?? "128" });
      }
      return resolveKgMusicUrl(endpoints, params.id, quality?.quality);
    case "wy":
      if (bootstrap?.musicLinkProxy?.desktop?.includes("wy")) {
        return quality?.level
          ? requestPlaybackLink("/wy/song/url/v1", { id: params.id, level: quality.level, realIP: WY_PLAYBACK_REAL_IP })
          : requestPlaybackLink("/wy/song/url", { id: params.id, br: String(quality?.br ?? 128000), realIP: WY_PLAYBACK_REAL_IP });
      }
      return resolveWyMusicUrl(endpoints, params.id, quality || {});
    case "kw":
      return {
        url: await getMusicServiceUrl("kw", params.id, quality?.quality ?? null, { capability: "play" }),
      };
    default: {
      if (isTrialMusicSource(params.source)) {
        const url = await resolveTrialMusicUrl(
          params.source,
          params.id,
          quality?.quality,
          sanitizeMusicServiceExtra(params.source, params.musicServiceExtra),
        );
        return { url };
      }
      return { url: "" };
    }
  }
}

export async function searchPlaylists(params: PlaylistSearchParams) {
  const endpoints = await getRuntimeEndpointsCached();
  const page = params.page ?? 1;
  const pageSize = params.pageSize ?? 30;

  switch (params.source) {
    case "kg":
      return requestMusicGateway(
        "kg",
        buildUrl(endpoints.kgServer, "/search", {
          keywords: params.keywords,
          page,
          pagesize: pageSize,
          type: "special",
        })
      );
    case "wy":
      return requestMusicGateway(
        "wy",
        buildUrl(endpoints.wyServer, "/cloudsearch", {
          keywords: params.keywords,
          offset: (page - 1) * pageSize,
          limit: pageSize,
          type: 1000,
        })
      );
  }
}

export async function getKgPlaylistTags() {
  return getPlaylistTags({ source: "kg" });
}

export async function getPlaylistTags(params: PlaylistTagsParams) {
  const endpoints = await getRuntimeEndpointsCached();
  switch (params.source) {
    case "kg":
      return requestMusicGateway("kg", buildUrl(endpoints.kgServer, "/playlist/tags", {}));
    case "wy":
      return requestMusicGateway("wy", buildUrl(endpoints.wyServer, "/playlist/catlist", {}));
  }
}

export async function getTopPlaylists(params: TopPlaylistParams) {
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
        })
      );
    case "wy":
      return requestMusicGateway(
        "wy",
        buildUrl(endpoints.wyServer, "/top/playlist", {
          cat: params.cat ?? "全部",
          order: params.order ?? "hot",
          limit: params.pageSize ?? 24,
          offset: ((params.page ?? 1) - 1) * (params.pageSize ?? 24),
        })
      );
  }
}

export async function getTopSongs(_params: TopSongsParams = { source: "kg" }) {
  const endpoints = await getRuntimeEndpointsCached();
  return requestMusicGateway("kg", buildUrl(endpoints.kgServer, "/top/song", {}));
}

export async function getWyPersonalizedPlaylists(params: WyPersonalizedPlaylistParams = {}) {
  const endpoints = await getRuntimeEndpointsCached();
  return requestMusicGateway(
    "wy",
    buildUrl(endpoints.wyServer, "/personalized", {
      limit: params.limit ?? 24,
    })
  );
}

export async function getWyPersonalizedNewSongs(params: WyPersonalizedNewSongParams = {}) {
  const endpoints = await getRuntimeEndpointsCached();
  return requestMusicGateway(
    "wy",
    buildUrl(endpoints.wyServer, "/personalized/newsong", {
      limit: params.limit ?? 12,
    })
  );
}

export async function getKgDailyRecommend(platform?: string) {
  const endpoints = await getRuntimeEndpointsCached();
  return requestMusicGateway(
    "kg",
    buildUrl(endpoints.kgServer, "/everyday/recommend", {
      platform,
    })
  );
}

export async function getHomeRecommendations() {
  const [playlists, songs] = await Promise.all([
    getTopPlaylists({ source: "kg", categoryId: 0 }),
    getKgDailyRecommend(),
  ]);
  return { playlists, songs };
}

export async function getPlaylistDetail(params: PlaylistDetailParams) {
  const endpoints = await getRuntimeEndpointsCached();
  switch (params.source) {
    case "kg":
      return requestMusicGateway(
        "kg",
        buildUrl(endpoints.kgServer, "/playlist/detail", {
          ids: params.id,
        })
      );
    case "wy":
      return requestMusicGateway(
        "wy",
        buildUrl(endpoints.wyServer, "/playlist/detail", {
          id: params.id,
          s: 3,
        })
      );
  }
}

export async function getPlaylistTracks(params: PlaylistTracksParams) {
  const endpoints = await getRuntimeEndpointsCached();
  const page = params.page ?? 1;
  const pageSize = params.pageSize ?? 30;
  const offset = params.offset ?? pageSize * (page - 1);

  switch (params.source) {
    case "kg":
      return requestMusicGateway(
        "kg",
        buildUrl(endpoints.kgServer, "/playlist/track/all", {
          id: params.id,
          page: params.page ?? (Math.floor(offset / pageSize) + 1),
          pagesize: pageSize,
        })
      );
    case "wy":
      return requestMusicGateway(
        "wy",
        buildUrl(endpoints.wyServer, "/playlist/track/all", {
          id: params.id,
          limit: pageSize,
          offset,
        })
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

export async function resolvePlayableUrl(track: PlayableTrackPayload) {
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
    const playInfo = getCachedBootstrapSync()?.musicLinkProxy?.desktop?.includes("cloud")
      ? (await requestMusicProxy<{ url: string }>("/cloud/song/url", "play", { body: { id } })).payload
      : await getCloudMusicPlayUrl(id);
    return playInfo.url || "";
  }

  const bootstrap = getCachedBootstrapSync();
  const localMode = Boolean(getStartupServiceState().localMode);
  if (!canMusicSource(track.source, "play", bootstrap, localMode)) {
    return "";
  }

  const canonicalTrack = normalizePlayableTrackForCurrentAccount(track);
  const response: any = await resolveCanonicalMusicUrl({
    source: canonicalTrack.source as MusicSearchParams["source"],
    id,
    qualityKey: canonicalTrack.qualityKey,
    quality: canonicalTrack.quality,
    br: canonicalTrack.br,
    level: canonicalTrack.level,
    musicServiceExtra: canonicalTrack.musicServiceExtra,
  });

  switch (canonicalTrack.source) {
    case "cloud":
    case "kw":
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
): Promise<string> {
  if (explicitQuality) {
    return getMusicServiceUrl(source, id, explicitQuality, {
      capability: "play",
      songExtra,
    });
  }
  const order = MS_AUTO_ORDER[source] ?? [null];
  let lastError: unknown = null;
  for (const quality of order) {
    try {
      const url = await getMusicServiceUrl(source, id, quality, {
        capability: "play",
        songExtra,
      });
      if (url) return url;
    } catch (error) {
      lastError = error;
    }
  }
  if (lastError) throw lastError;
  return "";
}

async function resolveKgMusicUrl(
  endpoints: Awaited<ReturnType<typeof getRuntimeEndpointsCached>>,
  id: string,
  quality = "128"
) {
  const proxyUrl = buildUrl(endpoints.kgProxy, "/song/url", {
    hash: id,
    quality,
  });
  return requestSignedGateway(proxyUrl);
}

const WY_PLAYBACK_REAL_IP = "116.25.146.177";

async function resolveWyMusicUrl(
  endpoints: Awaited<ReturnType<typeof getRuntimeEndpointsCached>>,
  id: string,
  quality: { br?: number; level?: string }
) {
  const endpoint = quality.level ? "/song/url/v1" : "/song/url";
  const params = quality.level
    ? { id, level: quality.level, realIP: WY_PLAYBACK_REAL_IP }
    : { id, br: quality.br ?? 128000, realIP: WY_PLAYBACK_REAL_IP };
  return requestSignedGateway(buildUrl(endpoints.wyProxy, endpoint, params));
}

export async function fetchLyrics(params: MusicLyricParams): Promise<MusicLyricResult> {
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
  switch (params.source) {
    case "kg":
      return fetchKgLyrics(params.hash || params.id || "");
    case "wy":
      return fetchWyLyrics(params.id || params.hash || "");
    default:
      return emptyLyrics();
  }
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
    return emptyLyrics();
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
      const response = await fetch(lyricsInfo.url);
      if (!response.ok) return emptyLyrics();
      text = await response.text();
    }
    if (lyricsInfo.format === "krc" || lyricsInfo.format === "yrc") return { krc: text, lrc: "" };
    return { krc: "", lrc: text };
  } catch {
    return emptyLyrics();
  }
}

async function fetchKgLyrics(hash: string): Promise<MusicLyricResult> {
  if (!hash) return emptyLyrics();
  const endpoints = await getRuntimeEndpointsCached();
  const searchResult: any = await requestMusicGateway(
    "kg",
    buildUrl(endpoints.kgServer, "/search/lyric", { hash })
  );
  const candidate = searchResult?.candidates?.[0];
  if (!candidate?.id || !candidate?.accesskey) {
    return emptyLyrics();
  }

  const [krcResult, lrcResult]: any[] = await Promise.all([
    requestMusicGateway(
      "kg",
      buildUrl(endpoints.kgServer, "/lyric", {
        id: candidate.id,
        accesskey: candidate.accesskey,
        decode: "true",
        fmt: "krc",
      })
    ).catch(() => null),
    requestMusicGateway(
      "kg",
      buildUrl(endpoints.kgServer, "/lyric", {
        id: candidate.id,
        accesskey: candidate.accesskey,
        decode: "true",
        fmt: "lrc",
      })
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
};

async function requestMusicGateway<T>(
  source: CookieMusicSource,
  url: string,
  options: MusicGatewayOptions = {}
) {
  const cookie = getUserCookie(source);
  if (cookie) {
    return (await requestSignedGatewayWithCookie<T>(url, { ...options, cookie })).data;
  }
  return requestSignedGateway<T>(url, options);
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
