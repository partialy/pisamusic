import { fetchWithAuth, parseJson } from "./client";

export type DownloadSource = "kg-lite" | "kw" | "wy" | "qq" | "kg";
export type DownloadSourceRule = {
  enabled: boolean; mode: "prefer" | "failure"; sources: DownloadSource[];
  allowQualityDowngrade: boolean; minMatchScore: number; maxDurationDiffSec: number;
  searchLimit: number; matchCacheTtlSec: number; negativeCacheTtlSec: number;
};
export type DownloadSourcePolicy = { schemaVersion: 1; revision: number; rules: { kg: DownloadSourceRule } };
export type MappingKeys = Partial<Record<DownloadSource, string[]>>;
export type DownloadQualityMapping = {
  bands: { id: string; keys: MappingKeys }[];
  special: Record<string, { equivalents: MappingKeys; downgradeTo?: string }>;
};
export type DownloadQualityMappingConfig = { schemaVersion: 1; revision: number; mapping: DownloadQualityMapping; catalog?: Partial<Record<DownloadSource,{key:string;label:string}[]>> };

async function request<T>(path: string, payload?: unknown): Promise<T> {
  const res = await fetchWithAuth("/api/admin/song-downloads/" + path,
    payload === undefined ? undefined : { method: "PUT", body: JSON.stringify(payload) });
  const body = await parseJson<T>(res);
  if (!res.ok || !body.success || !body.data) throw new Error(body.msg || "下载换源配置请求失败");
  return body.data;
}
export const fetchDownloadSourcePolicy = () => request<DownloadSourcePolicy>("source-fallback-policy");
export const saveDownloadSourcePolicy = (policy: DownloadSourcePolicy) =>
  request<DownloadSourcePolicy>("source-fallback-policy", { rules: policy.rules });
export const fetchDownloadQualityMapping = () => request<DownloadQualityMappingConfig>("quality-mapping");
export const saveDownloadQualityMapping = (config: DownloadQualityMappingConfig) =>
  request<DownloadQualityMappingConfig>("quality-mapping", { mapping: config.mapping });
