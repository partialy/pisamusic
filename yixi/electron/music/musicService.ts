import { captureAccountLibrary } from "../account/accountLibraryContext";
import { reserveLocalPlayback } from "../download/localPlaybackReservation";
import { resolveLocalTrack } from "../localLibrary/localTrackAccess";
import { getRuntimeEndpointsCached, requestSignedGateway } from "../system/systemClient";
import { pathToFileURL } from "url";
import { getUserCookie } from "../cookie/cookieService";
import { requestSignedGatewayWithCookie } from "../cookie/cookieRequest";
import { getCloudMusicLyricsUrl, getCloudMusicPlayUrl } from "../cloudMusic/cloudMusicClient";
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

export async function searchMusic(params: MusicSearchParams) {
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
    case "kw":
      return requestSignedGateway(
        buildUrl(endpoints.kwServer, "/search", {
          keywords: params.keywords,
          page,
          pagesize: pageSize,
        })
      );
  }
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
    const playInfo = await getCloudMusicPlayUrl(params.id);
    return { url: playInfo.url };
  }

  const endpoints = await getRuntimeEndpointsCached();
  const quality = toSourceQualityParams(params);

  switch (params.source) {
    case "kg":
      return resolveKgMusicUrl(endpoints, params.id, quality?.quality);
    case "wy":
      return resolveWyMusicUrl(endpoints, params.id, quality || {});
    case "kw":
      return requestSignedGateway(
        buildUrl(endpoints.kwProxy, "/song/url", {
          id: params.id,
          quality: quality?.quality ?? "standard",
        })
      );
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
    const playInfo = await getCloudMusicPlayUrl(id);
    return playInfo.url || "";
  }

  const canonicalTrack = normalizePlayableTrackForCurrentAccount(track);
  const response: any = await resolveCanonicalMusicUrl({
    source: canonicalTrack.source as "kg" | "wy" | "kw" | "cloud",
    id,
    qualityKey: canonicalTrack.qualityKey!,
    quality: canonicalTrack.quality,
    br: canonicalTrack.br,
    level: canonicalTrack.level,
  });

  switch (canonicalTrack.source) {
    case "cloud":
      return typeof response?.url === "string" ? response.url : "";
    case "kg":
      return firstString(response?.url) || firstString(response?.backupUrl) || "";
    case "wy":
      return firstString(response?.data?.map((item: { url?: string }) => item.url)) || "";
    case "kw":
      return typeof response?.url === "string" ? response.url : "";
  }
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

async function resolveWyMusicUrl(
  endpoints: Awaited<ReturnType<typeof getRuntimeEndpointsCached>>,
  id: string,
  quality: { br?: number; level?: string }
) {
  const endpoint = quality.level ? "/song/url/v1" : "/song/url";
  const params = quality.level
    ? { id, level: quality.level, realIP: "116.25.146.177" }
    : { id, br: quality.br ?? 128000, realIP: "116.25.146.177" };
  return requestSignedGateway(buildUrl(endpoints.wyProxy, endpoint, params));
}

export async function fetchLyrics(params: MusicLyricParams): Promise<MusicLyricResult> {
  switch (params.source) {
    case "cloud":
      return fetchCloudLyrics(params.id || params.hash || "");
    case "kg":
      return fetchKgLyrics(params.hash || params.id || "");
    case "wy":
      return fetchWyLyrics(params.id || params.hash || "");
    case "kw":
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
