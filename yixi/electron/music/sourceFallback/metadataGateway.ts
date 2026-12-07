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
    return requestSignedGateway<any>(url);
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
    return requestSignedGateway<any>(url);
  }
}
