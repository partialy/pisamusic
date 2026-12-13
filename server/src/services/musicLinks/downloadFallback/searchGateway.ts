import { createHash } from "node:crypto";
import type { BootstrapConfig } from "../../../db/configStore";
import { requestProxyJson } from "../../musicProxy/request";
import { objectValue } from "../adapter";
import { isValidKgLiteHash, resolveKgLiteServiceBase, sanitizeKgLiteExtra } from "../kgLiteProtocol";
import { isValidQqSongMid, sanitizeQqExtra, resolveQqServiceBase } from "../qq";
import { MusicLinkError } from "../types";
import type { FallbackCandidateSource, PlaybackMatchCandidate } from "./types";

let inFlight = 0;
const MAX_SEARCH_IN_FLIGHT = 8;
const str = (v: unknown) => typeof v === "string" ? v.trim().replace(/<\/?em>/gi,"") : typeof v === "number" && Number.isSafeInteger(v) ? String(v) : "";
const arr = (v: unknown): unknown[] => Array.isArray(v) ? v : [];
const duration = (v: unknown, scale: number) => {
  const n = Number(v) * scale;
  return Number.isFinite(n) && n > 0 && n < 86400000 ? Math.round(n) : null;
};

function endpoint(base: string | undefined, path: string, query: Record<string,string|number>): URL {
  if (!base || !URL.canParse(base)) throw new MusicLinkError(503,"音源搜索未配置");
  const url = new URL(base);
  if (url.protocol !== "https:" || url.username || url.password || url.search || url.hash) throw new MusicLinkError(503,"音源搜索端点无效");
  if (!url.pathname.endsWith("/")) url.pathname += "/";
  const target = new URL(path,url);
  for (const [k,v] of Object.entries(query)) target.searchParams.set(k,String(v));
  return target;
}
export function sourceRouteFingerprint(bootstrap: BootstrapConfig, source: "kg"|FallbackCandidateSource): string {
  const url = source === "kg" || source === "wy" ? bootstrap.endpoints[source+"BaseUrl"]
    : bootstrap.musicSources?.sources[source].serviceBaseUrl;
  return createHash("sha256").update(JSON.stringify([source,url,source==="kw"?bootstrap.musicSources?.kuwo.musicServiceSearch:undefined])).digest("hex");
}

async function getJson(bootstrap: BootstrapConfig, target: URL, signal: AbortSignal): Promise<unknown> {
  if (signal.aborted) throw signal.reason;
  if (!bootstrap.gatewaySign?.secret || inFlight >= MAX_SEARCH_IN_FLIGHT) throw new MusicLinkError(503,"音源搜索繁忙或未配置");
  inFlight++;
  try {
    const result = await requestProxyJson(target,bootstrap.gatewaySign,{signal:AbortSignal.any([signal,AbortSignal.timeout(3000)]),sendUpstreamKey:false});
    if (result.status < 200 || result.status >= 300) throw new MusicLinkError(502,"音源搜索失败");
    return result.body;
  } finally { inFlight--; }
}

export async function searchKgForIdentity(bootstrap: BootstrapConfig, keyword: string, limit: number, signal: AbortSignal) {
  const body = objectValue(await getJson(bootstrap,endpoint(bootstrap.endpoints.kgBaseUrl,"search",{keywords:keyword,page:1,pagesize:limit}),signal));
  if (Number(body.error_code ?? 0) !== 0 || !Array.isArray(objectValue(body.data).lists)) throw new MusicLinkError(502,"KG 搜索响应无效");
  return arr(objectValue(body.data).lists);
}

export async function fetchKgArtist(bootstrap: BootstrapConfig, authorId: string, signal: AbortSignal) {
  if (!/^[0-9]{1,24}$/.test(authorId)) return null;
  return getJson(bootstrap,endpoint(bootstrap.endpoints.kgBaseUrl,"artist/detail",{id:authorId}),signal);
}

export function canDownloadSearch(bootstrap: BootstrapConfig, source: FallbackCandidateSource) {
  const config = bootstrap.musicSources?.sources[source];
  return !!config?.capabilities.includes("search") && config.capabilities.includes("download") &&
    (source !== "kw" || bootstrap.musicSources?.kuwo.musicServiceSearch === true);
}

export function parseSearchCandidates(source: FallbackCandidateSource, body: unknown, routeIdentity: string, limit: number): PlaybackMatchCandidate[] {
  const root = objectValue(body);
  let rows: unknown[];
  if (source === "wy") {
    if (Number(root.code) !== 200 || !Array.isArray(objectValue(root.result).songs)) throw new MusicLinkError(502,"WY 搜索响应无效");
    rows = arr(objectValue(root.result).songs);
  } else if (source === "kw") {
    if (root.code !== 0 || root.success !== true || !Array.isArray(root.data)) throw new MusicLinkError(502,"KW 搜索响应无效");
    rows = arr(root.data);
  } else if (source === "kg-lite") {
    const data = objectValue(root.data);
    const list = data.lists ?? data.songs;
    if (root.status !== 1 || root.error_code !== 0 || !Array.isArray(list)) throw new MusicLinkError(502, "KL 搜索响应无效");
    rows = list;
  } else {
    if (root.code !== 0 || !Array.isArray(objectValue(root.data).song)) throw new MusicLinkError(502,"QQ 搜索响应无效");
    rows = arr(objectValue(root.data).song);
  }
  const results: PlaybackMatchCandidate[] = [];
  for (const [searchIndex,value] of rows.slice(0,limit).entries()) {
    const item = objectValue(value);
    let id = "", title = "", artists: string[] = [], album = "", durationMs: number | null = null;
    let extra: Record<string,string>|undefined;
    if (source === "wy") {
      id = str(item.id); title = str(item.name);
      artists = arr(item.ar ?? item.artists).map(x=>str(objectValue(x).name)).filter(Boolean);
      album = str(objectValue(item.al ?? item.album).name);
      durationMs = duration(item.dt ?? item.duration,1);
      if (!/^\d{1,19}$/.test(id)) continue;
    } else if (source === "kw") {
      if (item.source !== "kuwo") continue;
      id = str(objectValue(item.extra).rid) || str(item.id);
      title = str(item.name); artists = [str(item.artist)].filter(Boolean); album = str(item.album);
      durationMs = duration(item.duration,1000);
      if (!/^[a-zA-Z0-9_:.|\-]{1,191}$/.test(id) || id === "0") continue;
    } else if (source === "kg-lite") {
      id = str(item.FileHash);
      if (!isValidKgLiteHash(id)) continue;
      const originalTitle = str(item.OriSongName);
      title = originalTitle ? originalTitle + str(item.Suffix) : str(item.SongName);
      artists = arr(item.Singers).map(row => str(objectValue(row).name) || str(objectValue(row).author_name)).filter(Boolean);
      if (!artists.length) artists = str(item.SingerName).split(/[、/]/).map(name => name.trim()).filter(Boolean);
      album = str(item.AlbumName);
      durationMs = duration(item.Duration, Number(item.Duration) > 6000 ? 1 : 1000);
      extra = sanitizeKgLiteExtra({ album_id: item.AlbumID, album_audio_id: item.MixSongID });
    } else {
      id = str(item.mid); title = str(item.name)||str(item.title);
      if (!isValidQqSongMid(id)) continue;
      artists = arr(item.singer).map(x=>str(objectValue(x).name)).filter(Boolean);
      const alb = objectValue(item.album); album = str(alb.name)||str(alb.title);
      durationMs = duration(item.interval,1000);
      extra = sanitizeQqExtra({songmid:id,song_id:item.id,media_mid:objectValue(item.file).media_mid,song_type:item.type,album_mid:alb.mid});
    }
    // 跨源下载严格要求可比对时长及歌手，缺失时宁可原源兜底。
    if (!title || !artists.length || durationMs === null) continue;
    results.push({stableId:source+"_"+id, source, playRef:id,title,artist:artists.join(" / "),
      ...(source!=="kw"?{structuredArtists:artists}:{}), album,durationMs,durationSec:Math.round(durationMs/1000),
      musicServiceExtra:extra,routeIdentity,searchIndex});
  }
  return results;
}

export async function searchDownloadSource(bootstrap:BootstrapConfig,source:FallbackCandidateSource,keyword:string,limit:number,signal:AbortSignal) {
  if (!canDownloadSearch(bootstrap,source)) return [];
  const base = source === "wy" ? bootstrap.endpoints.wyBaseUrl : source === "qq" ? resolveQqServiceBase(bootstrap).href
    : source === "kg-lite" ? resolveKgLiteServiceBase(bootstrap).href : bootstrap.musicSources?.sources.kw.serviceBaseUrl;
  const target = source === "wy" ? endpoint(base,"cloudsearch",{keywords:keyword,offset:0,limit,type:1})
    : source === "kw" ? endpoint(base,"api/v1/lib/song/search",{platform:"kw",keyword,page:1,limit})
      : source === "kg-lite" ? endpoint(base, "search", { keywords: keyword, type: "song", page: 1, pagesize: limit })
        : endpoint(base,"qq/search/search_by_type",{keyword,search_type:0,page:1,num:limit,highlight:"false"});
  return parseSearchCandidates(source,await getJson(bootstrap,target,signal),sourceRouteFingerprint(bootstrap,source),limit);
}
