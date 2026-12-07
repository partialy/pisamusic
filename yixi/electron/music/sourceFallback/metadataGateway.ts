import { publicRequestCache } from "../../requestCache/cacheManager";
import {
  getRuntimeEndpointsCached,
  getStartupServiceState,
  requestSignedGateway,
} from "../../system/systemClient";
import { sha256Hex } from "./policy";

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
    return !getStartupServiceState().localMode;
  }

  routeFingerprint(source: string): string {
    return sha256Hex(`metadata|${source}|kgServer`);
  }

  async fetchKrmAudio(mixSongId: string): Promise<any> {
    const { kgServer } = await getRuntimeEndpointsCached();
    const url = buildGatewayUrl(kgServer, "/krm/audio", {
      album_audio_id: mixSongId,
      fields: "album_info,base,authors.base,audio_info,extra",
    });
    const loader = () => requestSignedGateway<any>(url);
    if (!this.canFetchMetadata("kg")) return loader();
    return publicRequestCache.load("metadata", "kg|krm|" + kgServer, [mixSongId],
      value => value?.status === 1 && value?.error_code === 0 && Array.isArray(value?.data) &&
        value.data.some((item: any) => item?.__status === 1 && String(item?.base?.album_audio_id ?? "") === mixSongId), loader,
      value => ({ status: value.status, error_code: value.error_code, data: value.data.map(projectKrm) }));
  }

  async searchKgForHash(keyword: string, limit: number): Promise<any[]> {
    const { kgServer } = await getRuntimeEndpointsCached();
    const url = buildGatewayUrl(kgServer, "/search", {
      keywords: keyword,
      page: 1,
      pagesize: limit,
      type: "song",
    });
    const resp = await requestSignedGateway<any>(url);
    return Array.isArray(resp?.data?.lists) ? resp.data.lists : [];
  }

  async fetchArtistDetail(authorId: string): Promise<any> {
    const { kgServer } = await getRuntimeEndpointsCached();
    const url = buildGatewayUrl(kgServer, "/artist/detail", { id: authorId });
    const loader = () => requestSignedGateway<any>(url);
    if (!this.canFetchMetadata("kg")) return loader();
    return publicRequestCache.load("metadata", "kg|artist|" + kgServer, [authorId],
      value => value?.status === 1 && value?.error_code === 0 && String(value?.data?.author_id ?? "") === authorId, loader,
      value => ({ status: value.status, error_code: value.error_code, data: {
        ...pick(value.data, ["author_id","author_name"]),
        long_intro: Array.isArray(value.data.long_intro) ? value.data.long_intro.map((row: unknown) => pick(row, ["title","content"])) : [],
      } }));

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
