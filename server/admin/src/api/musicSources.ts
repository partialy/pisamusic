import { fetchWithAuth, parseJson } from "./client";
import type { MusicLinkCacheStats, MusicSourcesConfig, MusicSourcesResponse } from "../types/musicSources";

export async function requestMusicSources(init?: RequestInit): Promise<MusicSourcesResponse> {
  const response = await fetchWithAuth("/api/admin/music-sources", init);
  const result = await parseJson<MusicSourcesResponse>(response);
  if (!response.ok || !result.success || result.data == null) {
    throw new Error(result.msg || `HTTP ${response.status}`);
  }
  return result.data;
}

export function saveMusicSources(config: MusicSourcesConfig, revision: string) {
  return requestMusicSources({ method: "PUT", body: JSON.stringify({ config, revision }) });
}

export async function requestMusicLinkCacheStats(signal?: AbortSignal): Promise<MusicLinkCacheStats> {
  const response = await fetchWithAuth("/api/admin/music-sources/cache-stats", { signal });
  const result = await parseJson<MusicLinkCacheStats>(response);
  if (!response.ok || !result.success || result.data == null) {
    throw new Error(result.msg || `HTTP ${response.status}`);
  }
  return result.data;
}
