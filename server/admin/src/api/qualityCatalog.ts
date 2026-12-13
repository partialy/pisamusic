import { fetchWithAuth, parseJson } from "./client";

export type QualityQueryMode = "native_dynamic" | "server_catalog" | "preview_only" | "disabled";

export type QualityCatalogTierOverview = {
  key: string;
  value: string;
  label: string;
  configuredLabel?: string;
  shortLabel: string;
  rank: number;
  downloadable: boolean;
  category: "basic" | "lossless" | "master_effect" | "preview";
  upstreamField?: string;
  format?: string;
  spatial?: boolean;
  inBootstrapCatalog: boolean;
  customOverride: boolean;
  note?: string;
};

export type QualityCatalogSourceOverview = {
  id: string;
  name: string;
  shortTag: string;
  enabled: boolean;
  downloadEnabled: boolean;
  queryMode: QualityQueryMode;
  queryEndpoint: string;
  notes: string;
  tiers: QualityCatalogTierOverview[];
};

export type QualityCatalogOverviewResponse = {
  updatedAt: number;
  summary: {
    totalSources: number;
    dynamicSources: number;
    totalTiers: number;
    downloadableTiers: number;
  };
  sources: QualityCatalogSourceOverview[];
};

export async function fetchQualityCatalogOverview(): Promise<QualityCatalogOverviewResponse> {
  const response = await fetchWithAuth("/api/admin/music-sources/quality-catalog");
  const result = await parseJson<QualityCatalogOverviewResponse>(response);
  if (!response.ok || !result.success || result.data == null) {
    throw new Error(result.msg || `HTTP ${response.status}`);
  }
  return result.data;
}
