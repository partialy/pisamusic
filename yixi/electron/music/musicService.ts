import { readFile, stat } from "node:fs/promises";
import path from "node:path";
import { captureAccountLibrary } from "../account/accountLibraryContext";
import type { TrackSnapshot } from "../database/types";
import { reserveLocalPlayback } from "../download/localPlaybackReservation";
import { getGuestPlaybackQuota } from "./guestPlaybackQuota";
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
      const query = new URLSearchParams({ keywords: params.keywords, offset: String((page - 1) * pageSize), limit: String(pageSize) });
      const response = await requestSystem<{ list: unknown[]; total: number; hasMore: boolean }>("/api/music/v2/kw/song/search?" + query.toString());
      if (!response.success || !response.data || !Array.isArray(response.data.list)) throw new Error(response.msg || "酷我搜索失败");
      return { data: response.data.list, total: response.data.total, hasMore: response.data.hasMore };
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
      const items = finite && page > 1 ? [] : await searchMusicService(params.source, params.keywords, page, pageSize);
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

type KgSearchSuggestResponse = {
  status: number;
  error_code: number;
  data?: {
    LableName?: string;
    RecordDatas?: { HintInfo?: string }[];
  }[] | {
    lists?: { SongName?: string; songname_suffix?: string }[];
  };
};

export async function searchSuggest(params: MusicSuggestParams): Promise<string[]> {
  const keywords = typeof params?.keywords === "string" ? params.keywords.trim() : "";
  const localMode = Boolean(getStartupServiceState().localMode);
  if (!keywords || !canMusicSource("kg", "search", getCachedBootstrapSync(), localMode)) return [];

  const endpoints = await getRuntimeEndpointsCached();
  const response = await requestSignedGateway<KgSearchSuggestResponse>(
    buildUrl(endpoints.kgServer, "/search/suggest", { keywords })
  );
  if (response?.status !== 1 || response.error_code !== 0) throw new Error("酷狗搜索联想请求失败");

  const data = response.data;
  const labels = Array.isArray(data)
    ? data.filter(group => !group?.LableName?.trim())
      .flatMap(group => (group?.RecordDatas ?? []).map(item => item?.HintInfo ?? ""))
    : (data?.lists ?? []).map(song => song?.SongName ? song.SongName + (song.songname_suffix?.trim() ?? "") : "");
  return [...new Set(labels.map(label => label.trim()).filter(Boolean))];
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

function toCommonPlaylist(source: MusicServiceSource, row: MusicServicePlaylist) {
  return { id: row.id!, source, name: row.name || row.id!, desc: row.description || "", cover: row.cover?.startsWith("//") ? "https:" + row.cover : row.cover || "", tags: [], song_count: row.track_count ?? undefined, play_count: row.play_count ?? undefined };
}
export async function parseOnlinePlaylist(params: { source: MusicServiceSource; link: string }) {
  const link = parseMusicServicePlaylistLink(params.link);
  if (!link || link.source !== params.source) throw new Error("无效歌单链接");
  const parsed = await parseMusicServicePlaylist(link.source, link.link);
  return { playlist: { ...toCommonPlaylist(link.source, parsed.playlist), song_count: parsed.songs.length }, songs: parsed.songs.map(track => ({ ...track, duration: track.durationMs })) };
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
  const endpoints = await getRuntimeEndpointsCached();
  switch (params.source) {
    case "kg":
      return requestMusicGateway("kg", buildUrl(endpoints.kgServer, "/playlist/tags", {}));
    case "wy":
      return requestMusicGateway("wy", buildUrl(endpoints.wyServer, "/playlist/catlist", {}));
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

export async function getKgHotSearch() {
  const endpoints = await getRuntimeEndpointsCached();
  return requestMusicGateway("kg", buildUrl(endpoints.kgServer, "/search/hot", {}));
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
  const hasCookie = Boolean(getUserCookie("kg"));
  return requestMusicGateway(
    "kg",
    buildUrl(endpoints.kgServer, "/everyday/recommend", {
      platform,
      ...(hasCookie ? { timestamp: Date.now() } : {}),
    }),
    hasCookie ? { bypassCache: true } : {}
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
  if (isMusicServiceSource(params.source)) {
    const tracks = await getMusicServicePlaylistTracks(params.source, params.id);
    return { route: "music-service", items: tracks.map(track => ({ ...track, duration: track.durationMs })), hasMore: false };
  }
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

export async function resolvePlayableUrl(track: PlayableTrackPayload, onQuality?: (key: string) => void) {
  return resolveSingleSourcePlayableUrl(track, { allowSameSourceFallback: true, onQuality });
}

export async function resolveSingleSourcePlayableUrl(
  track: PlayableTrackPayload,
  options: {
    allowSameSourceFallback?: boolean;
    onQuality?: (key: string) => void;
  } = {},
) {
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
  const response: any = await resolveCanonicalMusicUrl({
    source: canonicalTrack.source as MusicSearchParams["source"],
    id,
    qualityKey: canonicalTrack.qualityKey,
    quality: canonicalTrack.quality,
    br: canonicalTrack.br,
    level: canonicalTrack.level,
    musicServiceExtra: canonicalTrack.musicServiceExtra,
  }, onQuality, allowSameSourceFallback);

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

const WY_PLAYBACK_REAL_IP = "116.25.146.177";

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
    case "qq": {
      const id=params.hash || params.id || "";
      const tracks=await getQQStructuredLyrics(id,params.musicServiceExtra);
      return tracks?parseQQStructured(tracks):parseQQLegacy(await getMusicServiceLyrics("qq",id,params.musicServiceExtra));
    }
    default: {
      if (!isMusicServiceSource(params.source)) return emptyLyrics();
      const text = await getMusicServiceLyrics(params.source, params.hash || params.id || "", params.musicServiceExtra);
      if (/^\s*\[\d+,\d+\](?:<\d+,\d+,\d+>|\(\d+,\d+,\d+\))/m.test(text)) return { krc: text, lrc: "" };
      return { krc: "", lrc: text };
    }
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
  bypassCache?: boolean;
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
