import { fetchWithAuth, parseJson } from "./client";
import type {
  MusicCacheClearResult, MusicCacheDeleteResult, MusicCacheEntryResponse, MusicCacheOverview, MusicCacheRangeDays, MusicCacheRuntime,
} from "../types/musicCache";

async function requestJson<T>(url: string, init?: RequestInit): Promise<T> {
  const response = await fetchWithAuth(url, init);
  const result = await parseJson<T>(response);
  if (!response.ok || !result.success || result.data == null) {
    throw new Error(result.msg || `HTTP ${response.status}`);
  }
  return result.data;
}

export function requestMusicCacheOverview(days: MusicCacheRangeDays, signal?: AbortSignal) {
  return requestJson<MusicCacheOverview>(`/api/admin/music-sources/cache-overview?days=${days}`, { signal });
}

export function requestMusicCacheEntries(offset: number, limit: number, keyword: string, status: string, signal?: AbortSignal) {
  const params = new URLSearchParams({ offset: String(offset), limit: String(limit), keyword, status });
  return requestJson<MusicCacheEntryResponse>("/api/admin/music-sources/cache-entries/v2?" + params, { signal });
}
export function requestMusicCacheRuntime(signal?: AbortSignal) {
  return requestJson<MusicCacheRuntime>("/api/admin/music-sources/cache-runtime", { signal });
}
export function clearMusicCacheLayer(layer: "expired" | "memory" | "redis") {
  return requestJson<{ removed: number; truncated: boolean }>("/api/admin/music-sources/cache-entries/clear-layer", { method: "POST", body: JSON.stringify({ layer }) });
}

export function deleteMusicCacheEntries(keys: string[]) {
  return requestJson<MusicCacheDeleteResult>("/api/admin/music-sources/cache-entries/delete", {
    method: "POST",
    body: JSON.stringify({ keys }),
  });
}

export function clearMusicCache() {
  return requestJson<MusicCacheClearResult>("/api/admin/music-sources/cache-entries/clear", { method: "POST" });
}
