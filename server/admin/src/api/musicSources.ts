import { fetchWithAuth, parseJson } from "./client";
import type { MusicSourcesConfig, MusicSourcesResponse } from "../types/musicSources";

export class MusicSourcesConflictError extends Error {}

export async function requestMusicSources(init?: RequestInit): Promise<MusicSourcesResponse> {
  const response = await fetchWithAuth("/api/admin/music-sources", init);
  const result = await parseJson<MusicSourcesResponse>(response);
  if (!response.ok || !result.success || result.data == null) {
    if (response.status === 409) throw new MusicSourcesConflictError(result.msg || "音源配置版本已变化");
    throw new Error(result.msg || `HTTP ${response.status}`);
  }
  return result.data;
}

export function saveMusicSources(config: MusicSourcesConfig, revision: string) {
  return requestMusicSources({ method: "PUT", body: JSON.stringify({ config, revision }) });
}
