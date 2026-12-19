import { publicRequestCache } from "../requestCache/cacheManager";
import {
  getCachedBootstrapSync,
  getStartupServiceState,
  requestSignedGateway,
} from "../system/systemClient";
import {
  canMusicSource,
  getKuwoRouteConfig,
  getMusicServiceBaseUrl,
  sanitizeMusicServiceExtra,
  type MusicCapability,
  type MusicServiceSource,
} from "../../src/musicQuality/musicSourceRuntime";
import { recordDiagnostic } from "../clientLogs/capture";
import { requestMusicProxy } from "./playbackLinkClient";
import { mapQqSearchTrack, mapQqSearchPlaylist, unwrapQqSearchData, unwrapQqData, loadQqPlaylistPages } from "./qqSearchAdapter";
import { parseMusicServicePlaylistLink } from "../../src/playlist/musicServicePlaylistLink";
import { qqAccountRead } from "../cookie/qqAccountClient";
import { nativePersonalAccount, requireNativeAccountCurrent, type NativePersonalSession } from "./native/personalAccounts";
import { nativeQqPlaylistSearch, nativeQqRecommendedPlaylists, nativeQqPlaylistDetailPage, nativeQqPlaylistCategories, nativeQqCategoryPlaylists } from "./native/qq/qqClient";
import { musicApiRouteTicket, resolveMusicApiRouteDecision, requireMusicApiRouteCurrent, type MusicApiOperation } from "./native/routePolicy";
import { normalizeQqLyricXml } from "./qqLyricXml";

import { parseQQStructured, type QQStructuredLyrics } from "../../src/utils/common/QQLyricParser";

const MUSIC_SERVICE_WIRE_SOURCES: Record<MusicServiceSource, string> = {
  kw: "kuwo",
  qq: "qq",
  soda: "soda",
  migu: "migu",
  qianqian: "qianqian",
  fivesing: "fivesing",
  bilibili: "bilibili",
  apple: "apple",
  jamendo: "jamendo",
  joox: "joox",
};

const FIVESING_SONG_ID = /^([1-9][0-9]*)\|([a-z]+)$/;
const BILIBILI_SONG_ID = /^(BV[a-zA-Z0-9]{10})\|([1-9][0-9]*)$/;
const FIVESING_COVER_CONCURRENCY = 3;
const FIVESING_COVER_TIMEOUT_MS = 3500;

type MusicServiceSong = {
  id?: string | null;
  source?: string | null;
  name?: string | null;
  artist?: string | null;
  album?: string | null;
  cover?: string | null;
  duration?: number | null;
  extra?: Record<string, string | undefined> | null;
  album_id?: string | null;
};

type MusicServiceResponse<T> = {
  code?: number | null;
  success?: boolean | null;
  data?: T | null;
  msg?: string | null;
};

export type CanonicalMusicServiceTrack = {
  id: string;
  source: MusicServiceSource;
  urlParam: string;
  name: string;
  singer: string;
  album: string;
  cover: string;
  duration: number;
  durationMs: number;
  playable: true;
  showKuwoMusicServiceLabel?: boolean;
  musicServiceExtra?: Record<string, string>;
  artists?: import("../../src/types/artist").ArtistRef[];
};

export function fivesingSongFields(id: string): Record<string, string> | null {
  const match = FIVESING_SONG_ID.exec(id.trim());
  if (!match) return null;
  return { songid: match[1], songtype: match[2] };
}

export function bilibiliSongFields(id: string): Record<string, string> | null {
  const match = BILIBILI_SONG_ID.exec(id.trim());
  if (!match) return null;
  return { bvid: match[1], cid: match[2] };
}

export function resolveMusicServiceBaseUrl(
  source: MusicServiceSource,
  capability: MusicCapability,
  acceptedDownload = false,
): string | null {
  const localMode = Boolean(getStartupServiceState().localMode);
  const bootstrap = getCachedBootstrapSync();
  const queuedDownload = acceptedDownload && capability === "download";
  if (localMode || (!queuedDownload && !canMusicSource(source, capability, bootstrap, localMode))) {
    return null;
  }
  if (source === "kw" && capability === "search" && !getKuwoRouteConfig(bootstrap).musicServiceSearch) {
    return null;
  }
  return getMusicServiceBaseUrl(source, bootstrap);
}

export async function searchMusicService(
  source: MusicServiceSource,
  keywords: string,
  page = 1,
  limit = 20,
  preview = false,
): Promise<CanonicalMusicServiceTrack[]> {
  const trimmedKeyword = keywords.trim();
  if (!trimmedKeyword) return [];
  const baseUrl = resolveMusicServiceBaseUrl(source, "search");
  if (!baseUrl) {
    throw new Error("当前音源搜索未启用");
  }

  return publicRequestCache.load("songSearch", "music-service|" + source + "|" + baseUrl,
    [trimmedKeyword, page, limit, preview], (rows: CanonicalMusicServiceTrack[]) => rows.length > 0, async () => {
    if (source === "qq") {
      const url = buildServiceUrl(baseUrl, "qq/search/search_by_type", {
        keyword: trimmedKeyword, search_type: 0, page, num: limit, highlight: "false",
      });
      const response = await requestSignedGateway<unknown>(url);
      const rows = unwrapQqSearchData(response, "song");
      const tracks = rows.flatMap(item => {
        const track = mapQqSearchTrack(item);
        return track ? [track] : [];
      });
      if (rows.length && !tracks.length) throw new Error("QQ 歌曲搜索数据格式无效");
      return tracks;
    }
    const searchUrl = buildServiceUrl(baseUrl, "api/v1/lib/song/search", {
      platform: source,
      keyword: trimmedKeyword,
      page,
      limit,
    });
    const response = await requestSignedGateway<MusicServiceResponse<MusicServiceSong[]>>(searchUrl);
    const songs = unwrapMusicServiceData(response) ?? [];
    const mapped: Array<{
      track: CanonicalMusicServiceTrack;
      fivesingFields?: Record<string, string>;
    }> = [];

    for (const item of songs) {
      const row = toCanonicalTrack(source, item);
      if (row) mapped.push(row);
    }
    if (songs.length > 0 && mapped.length === 0) {
      throw new Error("music-service 歌曲数据格式无效");
    }

    if (source === "fivesing" && !preview) {
      await resolveFivesingCovers(baseUrl, mapped);
    }
    return mapped.map((entry) => entry.track);
  });
}

export async function getMusicServiceUrl(
  source: MusicServiceSource,
  songId: string,
  quality?: string | null,
  options: {
    capability?: MusicCapability;
    acceptedDownload?: boolean;
    songExtra?: Record<string, string>;
    onQuality?: (key: string) => void;
  } = {},
): Promise<string> {
  const trimmedId = songId.trim();
  if (!trimmedId) {
    throw new Error("歌曲 ID 不能为空");
  }
  const capability = options.capability ?? "play";
  if (capability !== "play") throw new Error("下载必须使用 Server 下载预检及取链接口");
  const baseUrl = resolveMusicServiceBaseUrl(source, capability);
  if (!baseUrl) {
    throw new Error("当前音源服务未启用");
  }

  const extra = buildUrlRequestExtra(source, trimmedId, options.songExtra);
  const requestedQuality = quality?.trim() || undefined;
  const result = await requestMusicProxy<MusicServiceResponse<string>>(`/${source}/song/url`, "play", {
    body: { id: trimmedId, quality: requestedQuality, extra },
  });
  const effective = result.headers.get("x-pm-playback-quality");
  if (!effective && requestedQuality) throw new Error("服务端未返回播放音质标识");
  const response = result.payload;

  const rawUrl = unwrapMusicServiceData(response);
  if (typeof rawUrl !== "string" || !rawUrl.trim()) {
    throw new Error("music-service 未返回有效播放地址");
  }
  let parsed: URL;
  try {
    parsed = new URL(rawUrl.trim());
  } catch {
    throw new Error("music-service 未返回有效播放地址");
  }
  if (parsed.protocol !== "http:" && parsed.protocol !== "https:") {
    throw new Error("music-service 未返回有效播放地址");
  }
  if (source === "soda" && parsed.hash.startsWith("#auth=")) {
    throw new Error("汽水该档位未返回可直接播放的音频");
  }
  if (effective) options.onQuality?.(effective);
  return parsed.toString();
}

export async function getQQStructuredLyrics(id: string, songExtra?: Record<string,string>): Promise<QQStructuredLyrics | null> {
  const baseUrl = resolveMusicServiceBaseUrl("qq", "lyrics");
  if (!baseUrl || !id.trim()) return null;
  const extra = sanitizeMusicServiceExtra("qq", songExtra);
  const rawId = id.trim();
  let mid = extra?.songmid || rawId;
  const validMid = (s: string) => /^[A-Za-z0-9]{1,32}$/.test(s) && !/^\d+$/.test(s);
  const songType = extra?.song_type;
  if (!validMid(mid)) {
    if (!/^\d{1,20}$/.test(rawId)) return null;
    const data = unwrapQqData(await requestSignedGateway<unknown>(buildServiceUrl(baseUrl, "qq/song/query_song", { value: rawId, song_type: songType })));
    const rows = Array.isArray(data.tracks) ? data.tracks : [];
    const row = rows.find(value => value && String(value.id) === rawId);
    mid = typeof row?.mid === "string" ? row.mid : "";
    if (!validMid(mid)) return null;
  }
  for (const format of ["qrc", "lrc"] as const) {
    const data = unwrapQqData(await requestSignedGateway<unknown>(buildServiceUrl(baseUrl, "qq/song/" + mid + "/lyric", {
      qrc: format === "qrc" ? "true" : "false", trans: "true", roma: "true", song_type: songType,
    })));
    const [original, translation, romanization] = await Promise.all([data.lyric, data.trans, data.roma].map(normalizeQqLyricXml));
    const result: QQStructuredLyrics = { format, original, translation, romanization };
    try { parseQQStructured(result); return result; } catch { /* try line lyrics when word lyrics are absent */ }
  }
  return null;
}
export async function getMusicServiceLyrics(source: MusicServiceSource, id: string, songExtra?: Record<string, string>): Promise<string> {
  const baseUrl = resolveMusicServiceBaseUrl(source, "lyrics");
  if (!baseUrl || !id.trim()) return "";
  const extra = source === "kw" ? { rid: id } : buildUrlRequestExtra(source, id, songExtra);
  const response = await requestSignedGateway<MusicServiceResponse<string>>(buildServiceUrl(baseUrl, "api/v1/lib/song/lyric"), {
    method: "POST", body: { platform: source, song: { id, source: MUSIC_SERVICE_WIRE_SOURCES[source], extra } },
  });
  const text = unwrapMusicServiceData(response);
  return typeof text === "string" && text.length <= 2 * 1024 * 1024 ? text.trim() : "";
}

function buildUrlRequestExtra(
  source: MusicServiceSource,
  songId: string,
  songExtra?: Record<string, string>,
): Record<string, string> | undefined {
  switch (source) {
    case "qq":
      return { ...sanitizeMusicServiceExtra("qq", songExtra), songmid: songId };
    case "jamendo":
      return { track_id: songId };
    case "joox":
      return { songid: songId };
    case "soda":
      return { track_id: songId };
    case "migu":
      return sanitizeMusicServiceExtra("migu", songExtra);
    case "qianqian":
      return { tsid: songId };
    case "fivesing": {
      const fields = fivesingSongFields(songId);
      if (!fields) throw new Error("5sing 歌曲标识无效");
      return fields;
    }
    case "bilibili": {
      const fields = bilibiliSongFields(songId);
      if (!fields) throw new Error("B站歌曲标识无效");
      return fields;
    }
    case "kw":
    case "apple":
      return undefined;
  }
}

function toCanonicalTrack(
  source: MusicServiceSource,
  item: MusicServiceSong,
): { track: CanonicalMusicServiceTrack; fivesingFields?: Record<string, string> } | null {
  const wireSource = MUSIC_SERVICE_WIRE_SOURCES[source];
  const name = typeof item.name === "string" ? item.name.trim() : "";
  if (item.source !== wireSource || !name) return null;

  const extra = item.extra ?? undefined;
  let sourceId: string | undefined;
  switch (source) {
    case "kw":
      sourceId = extra?.rid;
      break;
    case "qq":
      sourceId = extra?.songmid;
      break;
    case "soda":
      sourceId = extra?.track_id;
      break;
    case "jamendo":
      sourceId = extra?.track_id;
      break;
    case "joox":
      sourceId = extra?.songid;
      break;
    case "qianqian":
      sourceId = extra?.tsid;
      break;
    case "migu":
    case "fivesing":
    case "bilibili":
    case "apple":
      sourceId = item.id ?? undefined;
      break;
  }

  const trimmedSourceId = typeof sourceId === "string" ? sourceId.trim() : "";
  const trimmedFallbackId = typeof item.id === "string" ? item.id.trim() : "";
  const playId = (trimmedSourceId && trimmedSourceId !== "0" ? trimmedSourceId : "")
    || (trimmedFallbackId && trimmedFallbackId !== "0" && (source !== "qq" || !/^\d+$/.test(trimmedFallbackId))
      ? trimmedFallbackId
      : "");
  if (!playId) return null;

  if (source === "bilibili" && !bilibiliSongFields(playId)) return null;
  let fivesingFields: Record<string, string> | undefined;
  if (source === "fivesing") {
    const parsed = fivesingSongFields(playId);
    if (!parsed) return null;
    fivesingFields = parsed;
  }

  let miguExtra: Record<string, string> | undefined;
  if (source === "migu") {
    const merged: Record<string, unknown> = { ...(extra ?? {}) };
    const albumId = typeof item.album_id === "string" ? item.album_id.trim() : "";
    if (albumId && !merged.album_id) {
      merged.album_id = albumId;
    }
    miguExtra = sanitizeMusicServiceExtra("migu", merged);
  }

  const durationSec = typeof item.duration === "number" && Number.isFinite(item.duration) && item.duration > 0
    ? item.duration
    : 0;
  const durationMs = durationSec > 0 ? Math.round(durationSec * 1000) : 0;

  return {
    track: {
      id: playId,
      source,
      urlParam: playId,
      name,
      singer: typeof item.artist === "string" ? item.artist.trim() : "",
      album: typeof item.album === "string" ? item.album.trim() : "",
      cover: normalizeRemoteCover(item.cover),
      duration: durationMs,
      durationMs,
      playable: true,
      ...(source === "kw" ? { showKuwoMusicServiceLabel: true } : {}),
      ...(miguExtra ? { musicServiceExtra: miguExtra } : {}),
    },
    ...(fivesingFields ? { fivesingFields } : {}),
  };
}

async function resolveFivesingCovers(
  baseUrl: string,
  entries: Array<{ track: CanonicalMusicServiceTrack; fivesingFields?: Record<string, string> }>,
) {
  const targets = entries.filter((entry) => !entry.track.cover && entry.fivesingFields);
  if (!targets.length) return;

  const deadline = Date.now() + FIVESING_COVER_TIMEOUT_MS;
  let cursor = 0;

  async function worker() {
    while (cursor < targets.length && Date.now() < deadline) {
      const entry = targets[cursor++];
      const fields = entry?.fivesingFields;
      if (!entry || !fields) continue;
      const link = `https://5sing.kugou.com/${fields.songtype}/${fields.songid}.html`;
      try {
        const parseUrl = buildServiceUrl(baseUrl, "api/v1/lib/song/parse", {
          platform: "fivesing",
          link,
        });
        const response = await requestSignedGateway<MusicServiceResponse<MusicServiceSong>>(parseUrl);
        if (response?.code !== 0 || response.success !== true || !response.data) continue;
        const detail = response.data;
        if (detail.source === "fivesing" && detail.id === entry.track.id) {
          const cover = normalizeRemoteCover(detail.cover);
          if (cover) entry.track.cover = cover;
        }
      } catch {
        // 封面补充失败不影响主搜索结果
      }
    }
  }

  const workers = Array.from(
    { length: Math.min(FIVESING_COVER_CONCURRENCY, targets.length) },
    () => worker(),
  );
  await Promise.race([
    Promise.all(workers),
    new Promise<void>((resolve) => setTimeout(resolve, FIVESING_COVER_TIMEOUT_MS)),
  ]);
}

function normalizeRemoteCover(raw: string | null | undefined): string {
  const trimmed = typeof raw === "string" ? raw.trim() : "";
  if (!trimmed) return "";
  return trimmed.startsWith("//") ? `https:${trimmed}` : trimmed;
}

function unwrapMusicServiceData<T>(response: MusicServiceResponse<T> | null | undefined): T | null {
  if (!response || response.code !== 0 || response.success !== true) {
    throw Object.assign(new Error(response?.msg || `music-service 请求失败（${response?.code ?? "响应格式无效"}）`), { code: response?.code });
  }
  return response.data ?? null;
}

function buildServiceUrl(
  baseUrl: string,
  path: string,
  params?: Record<string, string | number | undefined>,
) {
  const normalizedBase = baseUrl.endsWith("/") ? baseUrl : `${baseUrl}/`;
  const url = new URL(path.replace(/^\/+/, ""), normalizedBase);
  if (params) {
    Object.entries(params).forEach(([key, value]) => {
      if (value !== undefined) url.searchParams.set(key, String(value));
    });
  }
  return url.toString();
}


export type MusicServicePlaylist = {
  id?: string | null; source?: string | null; name?: string | null;
  cover?: string | null; creator?: string | null; description?: string | null; link?: string | null;
  track_count?: number | null; play_count?: number | null; extra?: Record<string, string> | null;
};
export type MusicServicePlaylistCategory = {
  id?: string | null; name?: string | null; group?: string | null; source?: string | null;
  count?: number | null; hot?: boolean | null; extra?: Record<string, string> | null;
};
type MusicServiceParsedPlaylist = { playlist?: MusicServicePlaylist | null; songs?: MusicServiceSong[] | null };
type OnlinePlaylistCapability = Extract<MusicCapability, `playlist${string}`> extends infer T ? Exclude<T, "playlist"> : never;

async function requestOnlinePlaylist<T>(
  source: MusicServiceSource, capability: OnlinePlaylistCapability, route: string,
  params: Record<string, string | number> = {},
): Promise<T> {
  const baseUrl = resolveMusicServiceBaseUrl(source, capability);
  if (!baseUrl) throw new Error("在线歌单能力未启用");
  const response = await requestSignedGateway<MusicServiceResponse<T>>(
    buildServiceUrl(baseUrl, "api/v1/lib/playlist/" + route, { ...params, platform: source }),
  );
  const data = unwrapMusicServiceData(response);
  if (data === null) throw new Error("在线歌单响应无效");
  return data;
}

function validPlaylistRows<T extends { id?: string | null; source?: string | null }>(source: MusicServiceSource, rows: T[]): T[] {
  if (!Array.isArray(rows)) throw new Error("在线歌单列表格式无效");
  return rows.filter(row => row && row.source === MUSIC_SERVICE_WIRE_SOURCES[source] && typeof row.id === "string" && row.id.trim());
}

function mapPlaylistTracks(source: MusicServiceSource, rows: MusicServiceSong[]): CanonicalMusicServiceTrack[] {
  if (!Array.isArray(rows)) throw new Error("歌单曲目响应无效");
  const items = rows.flatMap(row => { const mapped = row && toCanonicalTrack(source, row); return mapped ? [mapped.track] : []; });
  if (rows.length && !items.length) throw new Error("歌单曲目格式无效");
  return items;
}

function qqPlaylistRoute(operation: MusicApiOperation, capability: OnlinePlaylistCapability) {
  const current=()=>musicApiRouteTicket(getStartupServiceState().localMode?undefined:getCachedBootstrapSync()?.musicSources);
  if(!canMusicSource("qq",capability,getCachedBootstrapSync(),Boolean(getStartupServiceState().localMode)))throw new Error("在线歌单能力未启用");
  const ticket=current(), decision=resolveMusicApiRouteDecision(ticket,"qq",operation);
  recordDiagnostic("music_api_route","ok",{source:"qq",protocolSource:decision.protocolSource,routeMode:ticket.mode,apiRoute:decision.route,routeOperation:operation});
  return {decision,guard:()=>requireMusicApiRouteCurrent(ticket,current())};
}

export async function searchMusicServicePlaylists(source: MusicServiceSource, keyword: string, limit = 20) {
  const route=source==="qq"?qqPlaylistRoute("playlistSearch","playlistSearch"):undefined;
  if(route?.decision.route==="direct"){
    const result=await publicRequestCache.load<MusicServicePlaylist[]>("playlistSearch","native-v4|"+route.decision.cacheNamespace,[keyword.trim(),limit],rows=>rows.length>0,async()=>{const rows=await nativeQqPlaylistSearch(keyword.trim(),1,limit);route.guard();return rows;},rows=>rows.map(({extra:_extra,link:_link,...row})=>row));
    route.guard();return result;
  }
  const baseUrl = resolveMusicServiceBaseUrl(source, "playlistSearch");
  if (!baseUrl) throw new Error("Playlist search unavailable");
  const result = await publicRequestCache.load("playlistSearch", "ms|" + source + "|" + baseUrl + (route?"|"+route.decision.cacheNamespace:""), [keyword.trim(), limit],
    (rows: MusicServicePlaylist[]) => rows.length > 0, async () => {
    if (source === "qq") {
      if (!baseUrl) throw new Error("在线歌单能力未启用");
      const response = await requestSignedGateway<unknown>(buildServiceUrl(baseUrl, "qq/search/search_by_type", {
        keyword: keyword.trim(), search_type: 3, page: 1, num: limit, highlight: "false",
      }));
      const rows = unwrapQqSearchData(response, "songlist");
      const playlists = rows.flatMap(item => {
        const playlist = mapQqSearchPlaylist(item);
        return playlist ? [playlist] : [];
      });
      if (rows.length && !playlists.length) throw new Error("QQ 歌单搜索数据格式无效");
      route?.guard();return playlists;
    }
    return validPlaylistRows(source, await requestOnlinePlaylist<MusicServicePlaylist[]>(source, "playlistSearch", "search", { keyword: keyword.trim(), page: 1, limit }));
  }, rows => rows.map(({ extra: _extra, link: _link, ...row }) => row));
  route?.guard();return result;

}
export async function getMusicServicePlaylistTracks(source: MusicServiceSource, id: string) {
  if (source === "qq") {
    const route=qqPlaylistRoute("playlistTracks","playlistTracks");
    const session = nativePersonalAccount("qq");
    if(route.decision.route==="direct"){
      const result = await loadQqPlaylistPages(id, async (page, num) => {
        route.guard();
        if (session) requireNativeAccountCurrent(session);
        const data = await nativeQqPlaylistDetailPage(id, page, num, session?.cookie ?? "");
        if (session) requireNativeAccountCurrent(session);
        route.guard();
        return data;
      });
      route.guard();return result.songs;
    }
    const result=await getNativeQqPlaylist(id,"playlistTracks",session);route.guard();return result.songs;
  }
  return mapPlaylistTracks(source, await requestOnlinePlaylist<MusicServiceSong[]>(source, "playlistTracks", "tracks", { id }));
}
export async function parseMusicServicePlaylist(source: MusicServiceSource, link: string) {
  if (source === "qq") {
    const parsed = parseMusicServicePlaylistLink(link);
    const id = parsed?.source === "qq" ? new URL(parsed.link).pathname.split("/").filter(Boolean).pop() : undefined;
    if (!id) throw new Error("QQ 歌单链接无效");
    return getNativeQqPlaylist(id, "playlistParse", nativePersonalAccount("qq"));
  }
  const result = await requestOnlinePlaylist<MusicServiceParsedPlaylist>(source, "playlistParse", "parse", { link });
  const playlist = validPlaylistRows(source, result.playlist ? [result.playlist] : [])[0];
  if (!playlist || !result.songs) throw new Error("歌单解析响应无效");
  return { playlist, songs: mapPlaylistTracks(source, result.songs) };
}
async function getNativeQqPlaylist(id: string, capability: OnlinePlaylistCapability, session: NativePersonalSession | null) {
  if (!/^[1-9][0-9]{0,19}$/.test(id)) throw new Error("QQ 歌单编号无效");
  const baseUrl = resolveMusicServiceBaseUrl("qq", capability);
  if (!baseUrl) throw new Error("在线歌单能力未启用");
  const path = "qq/songlist/" + id + "/detail";
  return loadQqPlaylistPages(id, async (page, num) => {
    if (!session) return unwrapQqData(await requestSignedGateway<unknown>(buildServiceUrl(baseUrl, path, { page, num })));
    requireNativeAccountCurrent(session);
    const response = await qqAccountRead(path, session, { page, num });
    requireNativeAccountCurrent(session);
    return unwrapQqData(response);
  });
}
export async function getMusicServiceRecommendedPlaylists(source: MusicServiceSource) {
  const route=source==="qq"?qqPlaylistRoute("playlistList","playlistRecommended"):undefined;
  if(route?.decision.route==="direct"){
    const result=await publicRequestCache.load<MusicServicePlaylist[]>("recommended","native-v4|"+route.decision.cacheNamespace,[],rows=>rows.length>0,async()=>{const rows=await nativeQqRecommendedPlaylists();route.guard();return rows;},rows=>rows.map(({extra:_extra,link:_link,...row})=>row));
    route.guard();return result;
  }
  const baseUrl = resolveMusicServiceBaseUrl(source, "playlistRecommended");
  if (!baseUrl) throw new Error("Playlist capability unavailable");
  const result = await publicRequestCache.load("recommended", "ms|" + source + "|" + baseUrl + (route?"|"+route.decision.cacheNamespace:""), [],
    (rows: MusicServicePlaylist[]) => rows.length > 0,
    async () => {
      if (source === "qq") {
        const data = unwrapQqData(await requestSignedGateway<unknown>(buildServiceUrl(baseUrl, "qq/recommend/get_recommend_songlist", { page: 1, num: 20 })));
        if (!Array.isArray(data.songlists)) throw new Error("QQ 推荐歌单响应无效");
        route?.guard();return data.songlists.flatMap(row => { const mapped = mapQqSearchPlaylist(row); return mapped ? [mapped] : []; });
      }
      return validPlaylistRows(source, await requestOnlinePlaylist<MusicServicePlaylist[]>(source, "playlistRecommended", "recommended"));
    }, rows => rows.map(({ extra: _extra, link: _link, ...row }) => row));
  route?.guard();return result;
}
export async function getMusicServicePlaylistCategories(source: MusicServiceSource) {
  const route=source==="qq"?qqPlaylistRoute("playlistCategories","playlistCategories"):undefined;
  if(route?.decision.route==="direct"){
    const rows=await publicRequestCache.load<MusicServicePlaylistCategory[]>("categories","native-v4|"+route.decision.cacheNamespace,[],rows=>rows.length>0,async()=>{const result=await nativeQqPlaylistCategories();route.guard();return result;});
    route.guard();return rows;
  }
  const baseUrl = resolveMusicServiceBaseUrl(source, "playlistCategories");
  if (!baseUrl) throw new Error("Playlist capability unavailable");
  return publicRequestCache.load("categories", "ms|" + source + "|" + baseUrl, [],
    (rows: MusicServicePlaylistCategory[]) => rows.length > 0,
    async () => validPlaylistRows(source, await requestOnlinePlaylist<MusicServicePlaylistCategory[]>(source, "playlistCategories", "categories")), rows => rows.map(({ extra: _extra, ...row }) => row));
}
export async function getMusicServiceCategoryPlaylists(source: MusicServiceSource, categoryId: string, limit = 20, page = 1) {
  const route=source==="qq"?qqPlaylistRoute("playlistList","playlistCategory"):undefined;
  if(route?.decision.route==="direct"){
    const rows=await publicRequestCache.load<MusicServicePlaylist[]>("categoryList","native-v4|"+route.decision.cacheNamespace,[categoryId,limit,page],rows=>rows.length>0,async()=>{const result=await nativeQqCategoryPlaylists(categoryId,page,limit);route.guard();return result;},rows=>rows.map(({extra:_extra,link:_link,...row})=>row));
    route.guard();return rows;
  }
  const baseUrl = resolveMusicServiceBaseUrl(source, "playlistCategory");
  if (!baseUrl) throw new Error("Playlist capability unavailable");
  return publicRequestCache.load("categoryList", "ms|" + source + "|" + baseUrl, [categoryId, limit, page],
    (rows: MusicServicePlaylist[]) => rows.length > 0,
    async () => validPlaylistRows(source, await requestOnlinePlaylist<MusicServicePlaylist[]>(source, "playlistCategory", "category/playlists", { categoryId, page, limit })), rows => rows.map(({ extra: _extra, link: _link, ...row }) => row));
}
