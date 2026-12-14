import { publicRequestCache } from "../../requestCache/cacheManager";
import {
  getRuntimeEndpointsCached,
  getCachedBootstrapSync,
  getStartupServiceState,
  requestSignedGateway,
} from "../../system/systemClient";
import { sha256Hex } from "./policy";
import { canMusicSource } from "../../../src/musicQuality/musicSourceRuntime";
import { nativeKgMixMetadata, nativeKgArtistMetadata, nativeSearchRaw } from "../native/client";
import { prepareNativeDevice } from "../native/identity";
import { musicApiRouteTicket, resolveMusicApiRouteDecision, requireMusicApiRouteCurrent } from "../native/routePolicy";
import { recordDiagnostic } from "../../clientLogs/capture";

function currentTicket() { return musicApiRouteTicket(getStartupServiceState().localMode ? undefined : getCachedBootstrapSync()?.musicSources); }
function metadataContext() {
  const ticket = currentTicket();
  const decision = resolveMusicApiRouteDecision(ticket, "kg", "metadataAux");
  const guard = () => requireMusicApiRouteCurrent(ticket, currentTicket());
  recordDiagnostic("music_api_route", "ok", {source:"kg",protocolSource:decision.protocolSource,routeMode:ticket.mode,apiRoute:decision.route,routeOperation:decision.operation});
  return {decision,guard};
}

export interface PlaybackSourceMetadataGateway {
  canFetchMetadata(source: string): boolean;
  routeFingerprint(source: string): string;
  fetchKrmAudio(mixSongId: string): Promise<any>;
  searchKgForHash(keyword: string, limit: number): Promise<any[]>;
  fetchArtistDetail(authorId: string): Promise<any>;
}

function buildGatewayUrl(baseUrl: string, pathStr: string, query: Record<string, string | number>): string {
  const normalizedBase = baseUrl.endsWith("/") ? baseUrl.slice(0, -1) : baseUrl;
  const url = new URL(`${normalizedBase}${pathStr}`);
  for (const [k, v] of Object.entries(query)) {
    url.searchParams.set(k, String(v));
  }
  return url.toString();
}

export class DefaultPlaybackSourceMetadataGateway implements PlaybackSourceMetadataGateway {
  canFetchMetadata(source: string): boolean {
    if (source !== "kg") return false;
    return !getStartupServiceState().localMode && canMusicSource("kg","search",getCachedBootstrapSync(),false);
  }

  routeFingerprint(source: string): string {
    const ticket = currentTicket();
    return sha256Hex(`metadata|${source}|kgServer|${ticket.mode}|${ticket.revision}`);
  }

  async fetchKrmAudio(mixSongId: string): Promise<any> {
    if (!this.canFetchMetadata("kg")) throw new Error("KG 元数据不可用");
    const {decision,guard} = metadataContext();
    const kgServer = decision.route === "direct" ? "" : (await getRuntimeEndpointsCached()).kgServer;
    const loader = async () => {
      prepareNativeDevice();
      const result = decision.route === "direct" ? await nativeKgMixMetadata(mixSongId) : await requestSignedGateway<any>(buildGatewayUrl(kgServer, "/krm/audio", {album_audio_id:mixSongId,fields:"album_info,base,authors.base,audio_info,extra"}));
      guard(); return result;
    };
    const result = await publicRequestCache.load("metadata", "kg|krm|" + kgServer + "|" + decision.cacheNamespace, [mixSongId],
      value => value?.status === 1 && value?.error_code === 0 && Array.isArray(value?.data) &&
        value.data.some((item: any) => item?.__status === 1 && String(item?.base?.album_audio_id ?? "") === mixSongId), loader,
      value => ({ status: value.status, error_code: value.error_code, data: value.data.map(projectKrm) }));
    guard(); return result;
  }

  async searchKgForHash(keyword: string, limit: number): Promise<any[]> {
    if (!this.canFetchMetadata("kg")) throw new Error("KG 元数据不可用");
    const {decision,guard} = metadataContext();
    prepareNativeDevice();
    const resp = decision.route === "direct" ? await nativeSearchRaw("kg",keyword,1,limit) : await requestSignedGateway<any>(buildGatewayUrl((await getRuntimeEndpointsCached()).kgServer,"/search",{keywords:keyword,page:1,pagesize:limit,type:"song"}));
    guard();
    return Array.isArray(resp?.data?.lists) ? resp.data.lists : [];
  }

  async fetchArtistDetail(authorId: string): Promise<any> {
    if (!this.canFetchMetadata("kg")) throw new Error("KG 元数据不可用");
    const {decision,guard} = metadataContext();
    const kgServer = decision.route === "direct" ? "" : (await getRuntimeEndpointsCached()).kgServer;
    const loader = async () => {
      prepareNativeDevice();
      const result = decision.route === "direct" ? await nativeKgArtistMetadata(authorId) : await requestSignedGateway<any>(buildGatewayUrl(kgServer,"/artist/detail",{id:authorId}));
      guard(); return result;
    };
    const result = await publicRequestCache.load("metadata", "kg|artist|" + kgServer + "|" + decision.cacheNamespace, [authorId],
      value => value?.status === 1 && value?.error_code === 0 && String(value?.data?.author_id ?? "") === authorId, loader,
      value => ({ status: value.status, error_code: value.error_code, data: {
        ...pick(value.data, ["author_id","author_name"]),
        long_intro: Array.isArray(value.data.long_intro) ? value.data.long_intro.map((row: unknown) => pick(row, ["title","content"])) : [],
      } }));
    guard(); return result;
  }
}

function pick(value: unknown, keys: string[]) {
  const row = value && typeof value === "object" ? value as Record<string, unknown> : {};
  return Object.fromEntries(keys.filter(key => ["string", "number", "boolean"].includes(typeof row[key])).map(key => [key, row[key]]));
}
function projectKrm(row: any) {
  return { ...pick(row, ["__status"]),
    base: pick(row?.base, ["album_audio_id","audio_id","audio_group_id","album_id","songname","author_name","album_name","language","publish_date"]),
    extra: pick(row?.extra, ["ori_audio_name","translated_name","suffix_audio_name","remark"]),
    audio_info: pick(row?.audio_info, ["timelength","hash","hash_320","hash_flac","hash_high","hash_super"]),
    album_info: pick(row?.album_info, ["album_id","album_name"]),
    authors: Array.isArray(row?.authors) ? row.authors.map((author: any) => ({base: pick(author?.base, ["author_id","author_name"])})) : [],
  };
}
