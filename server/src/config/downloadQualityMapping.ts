import { configManager, type RuntimeConfigManager } from "./configManager";
import type { ConfigJsonValue } from "./configTypes";
import { defaultDownloadQualityMapping, validateDownloadQualityMapping, type DownloadQualityMapping } from "../services/musicLinks/downloadFallback/qualityPlanner";

export const DOWNLOAD_QUALITY_MAPPING_KEY = "songDownload.qualityMapping";
export type DownloadQualityMappingConfig = { schemaVersion: 1; revision: number; mapping: DownloadQualityMapping };
export function createDefaultDownloadQualityMappingConfig(): DownloadQualityMappingConfig {
  return { schemaVersion: 1, revision: 1, mapping: defaultDownloadQualityMapping() };
}
function parse(raw: unknown): DownloadQualityMappingConfig {
  if (!raw || typeof raw !== "object" || Array.isArray(raw)) throw new Error("下载音质配置必须为对象");
  const value = raw as Partial<DownloadQualityMappingConfig>;
  if (value.schemaVersion !== 1 || !Number.isSafeInteger(value.revision) || value.revision! < 1) {
    throw new Error("下载音质配置版本无效");
  }
  return { schemaVersion: 1, revision: value.revision!, mapping: validateDownloadQualityMapping(value.mapping) };
}
export function parseStoredDownloadQualityMappingConfig(raw: unknown): DownloadQualityMappingConfig {
  try { return parse(raw); } catch { return createDefaultDownloadQualityMappingConfig(); }
}
export function validateStoredDownloadQualityMappingConfig(raw: ConfigJsonValue): string | null {
  try { parse(raw); return null; } catch (error) { return error instanceof Error ? error.message : "下载音质映射无效"; }
}
export function getDownloadQualityMappingConfig(manager: RuntimeConfigManager = configManager): DownloadQualityMappingConfig {
  return parseStoredDownloadQualityMappingConfig(manager.get<unknown>(DOWNLOAD_QUALITY_MAPPING_KEY, createDefaultDownloadQualityMappingConfig()));
}
export async function saveDownloadQualityMappingConfig(rawMapping: unknown, manager: RuntimeConfigManager = configManager): Promise<DownloadQualityMappingConfig> {
  const mapping = validateDownloadQualityMapping(rawMapping);
  const current = getDownloadQualityMappingConfig(manager);
  if (JSON.stringify(current.mapping) === JSON.stringify(mapping)) return current;
  const next: DownloadQualityMappingConfig = { schemaVersion: 1, revision: current.revision + 1, mapping };
  await manager.set(DOWNLOAD_QUALITY_MAPPING_KEY, next as unknown as ConfigJsonValue);
  return next;
}
