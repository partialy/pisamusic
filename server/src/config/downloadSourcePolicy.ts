import { configManager, type RuntimeConfigManager } from "./configManager";
import type { ConfigJsonValue } from "./configTypes";
import { DOWNLOAD_FALLBACK_SOURCES, type DownloadFallbackSource } from "../services/musicLinks/downloadFallback/qualityPlanner";

export const DOWNLOAD_SOURCE_POLICY_KEY = "songDownload.sourceFallbackPolicy";

export type DownloadSourceFallbackRule = {
  enabled: boolean;
  mode: "prefer" | "failure";
  sources: DownloadFallbackSource[];
  allowQualityDowngrade: boolean;
  minMatchScore: number;
  maxDurationDiffSec: number;
  searchLimit: number;
  matchCacheTtlSec: number;
  negativeCacheTtlSec: number;
};
export type DownloadSourcePolicy = {
  schemaVersion: 1;
  revision: number;
  rules: { kg: DownloadSourceFallbackRule };
};

export class DownloadSourcePolicyValidationError extends Error {}

function isRecord(raw: unknown): raw is Record<string, unknown> {
  return raw !== null && typeof raw === "object" && !Array.isArray(raw);
}

function rejectUnknown(raw: Record<string, unknown>, keys: readonly string[]) {
  if (Object.keys(raw).some(key => !keys.includes(key))) throw new DownloadSourcePolicyValidationError("下载换源策略包含未知字段");
}

function integer(raw: unknown, min: number, max: number, label: string) {
  if (typeof raw !== "number" || !Number.isInteger(raw) || raw < min || raw > max) {
    throw new DownloadSourcePolicyValidationError(label + "超出允许范围");
  }
  return raw;
}

export function createDefaultDownloadSourcePolicy(): DownloadSourcePolicy {
  return { schemaVersion: 1, revision: 1, rules: { kg: {
    enabled: false, mode: "prefer", sources: [...DOWNLOAD_FALLBACK_SOURCES],
    allowQualityDowngrade: true, minMatchScore: .85, maxDurationDiffSec: 5,
    searchLimit: 10, matchCacheTtlSec: 604800, negativeCacheTtlSec: 60,
  } } };
}

export function validateDownloadSourcePolicyUpdate(raw: unknown): DownloadSourcePolicy["rules"] {
  if (!isRecord(raw)) throw new DownloadSourcePolicyValidationError("下载换源策略必须为对象");
  rejectUnknown(raw, ["schemaVersion", "rules"]);
  if (raw.schemaVersion !== undefined && raw.schemaVersion !== 1) throw new DownloadSourcePolicyValidationError("不支持的策略版本");
  if (!isRecord(raw.rules) || Object.keys(raw.rules).length !== 1 || !isRecord(raw.rules.kg)) {
    throw new DownloadSourcePolicyValidationError("仅支持 KG 下载换源规则");
  }
  const rule = raw.rules.kg;
  rejectUnknown(rule, Object.keys(createDefaultDownloadSourcePolicy().rules.kg));
  if (typeof rule.enabled !== "boolean" || typeof rule.allowQualityDowngrade !== "boolean" ||
      (rule.mode !== "prefer" && rule.mode !== "failure")) {
    throw new DownloadSourcePolicyValidationError("下载换源模式或开关无效");
  }
  const sources = rule.sources;
  if (!Array.isArray(sources) || sources.length < 1 || sources.length > DOWNLOAD_FALLBACK_SOURCES.length || sources.at(-1) !== "kg" ||
      new Set(sources).size !== sources.length ||
      !sources.every(source => typeof source === "string" && (DOWNLOAD_FALLBACK_SOURCES as readonly string[]).includes(source)) ||
      (rule.enabled && sources.length < 2)) {
    throw new DownloadSourcePolicyValidationError("候选音源不允许重复，KG 必须为最后的原源兜底");
  }
  if (typeof rule.minMatchScore !== "number" || !Number.isFinite(rule.minMatchScore) || rule.minMatchScore < .7 || rule.minMatchScore > 1) {
    throw new DownloadSourcePolicyValidationError("最低匹配分数必须在 0.70~1.00");
  }
  return { kg: {
    enabled: rule.enabled, mode: rule.mode, sources: [...sources] as DownloadFallbackSource[],
    allowQualityDowngrade: rule.allowQualityDowngrade, minMatchScore: Math.round(rule.minMatchScore * 10000) / 10000,
    maxDurationDiffSec: integer(rule.maxDurationDiffSec, 0, 15, "时长偏差"),
    searchLimit: integer(rule.searchLimit, 1, 20, "单源搜索数量"),
    matchCacheTtlSec: integer(rule.matchCacheTtlSec, 60, 604800, "正缓存有效期"),
    negativeCacheTtlSec: integer(rule.negativeCacheTtlSec, 0, 3600, "负缓存有效期"),
  } };
}

export function parseStoredDownloadSourcePolicy(raw: unknown): DownloadSourcePolicy {
  try {
    if (!isRecord(raw) || raw.schemaVersion !== 1) throw new DownloadSourcePolicyValidationError("策略版本无效");
    const revision = integer(raw.revision, 1, Number.MAX_SAFE_INTEGER, "策略 revision");
    const rules = validateDownloadSourcePolicyUpdate({ schemaVersion: 1, rules: raw.rules });
    if (raw.kgLiteOrderConfigured !== true && ["kw,wy,qq,kg", "wy,kw,qq,kg"].includes(rules.kg.sources.join(","))) {
      rules.kg.sources = [...DOWNLOAD_FALLBACK_SOURCES];
    }
    return { schemaVersion: 1, revision, rules };
  } catch { return createDefaultDownloadSourcePolicy(); }
}
export function validateStoredDownloadSourcePolicy(raw: ConfigJsonValue): string | null {
  try {
    if (!isRecord(raw) || raw.schemaVersion !== 1) throw new DownloadSourcePolicyValidationError("策略版本无效");
    integer(raw.revision, 1, Number.MAX_SAFE_INTEGER, "策略 revision");
    validateDownloadSourcePolicyUpdate({ schemaVersion: 1, rules: raw.rules });
    return null;
  } catch (error) { return error instanceof Error ? error.message : "下载换源策略无效"; }
}

export function getDownloadSourcePolicy(manager: RuntimeConfigManager = configManager): DownloadSourcePolicy {
  return parseStoredDownloadSourcePolicy(manager.get<unknown>(DOWNLOAD_SOURCE_POLICY_KEY, createDefaultDownloadSourcePolicy()));
}
export async function saveDownloadSourcePolicy(raw: unknown, manager: RuntimeConfigManager = configManager): Promise<DownloadSourcePolicy> {
  const rules = validateDownloadSourcePolicyUpdate(raw);
  const current = getDownloadSourcePolicy(manager);
  if (JSON.stringify(current.rules) === JSON.stringify(rules)) return current;
  const next: DownloadSourcePolicy = { schemaVersion: 1, revision: current.revision + 1, rules };
  await manager.set(DOWNLOAD_SOURCE_POLICY_KEY, { ...next, kgLiteOrderConfigured: true } as unknown as ConfigJsonValue);
  return next;
}
