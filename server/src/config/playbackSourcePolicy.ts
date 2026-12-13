import { configManager, type RuntimeConfigManager } from "./configManager";
import type { ConfigJsonValue } from "./configTypes";

export const PLAYBACK_SOURCE_FALLBACK_POLICY_KEY = "songPlayback.sourceFallbackPolicy";

export type PlaybackSourceFallbackMode = "prefer" | "failure";
export type PlaybackFallbackOriginSource = "kg";
const PLAYBACK_CANDIDATES = ["kg-lite", "kw", "wy", "qq"] as const;
export type PlaybackFallbackCandidateSource = typeof PLAYBACK_CANDIDATES[number];

export type PlaybackSourceFallbackRule = {
  enabled: boolean;
  mode: PlaybackSourceFallbackMode;
  sources: PlaybackFallbackCandidateSource[];
  minMatchScore: number;
  maxDurationDiffSec: number;
  searchLimit: number;
  matchCacheTtlSec: number;
  negativeCacheTtlSec: number;
};

export type PlaybackSourceFallbackPolicy = {
  schemaVersion: 1;
  revision: number;
  rules: Record<PlaybackFallbackOriginSource, PlaybackSourceFallbackRule>;
};

export type PublicPlaybackSourceFallbackPolicy = Omit<PlaybackSourceFallbackPolicy, "rules"> & {
  rules: { kg: PlaybackSourceFallbackRule & { sourcesWithKgLite?: PlaybackFallbackCandidateSource[] } };
};

export function publicPlaybackSourceFallback(policy: PlaybackSourceFallbackPolicy): PublicPlaybackSourceFallbackPolicy {
  const rule = policy.rules.kg;
  if (!rule.sources.includes("kg-lite")) return policy;
  return {
    ...policy,
    rules: { kg: { ...rule, sources: rule.sources.filter(source => source !== "kg-lite"), sourcesWithKgLite: rule.sources } },
  };
}

export class PlaybackSourcePolicyValidationError extends Error {
  constructor(message: string) {
    super(message);
    this.name = "PlaybackSourcePolicyValidationError";
  }
}

const ALLOWED_ORIGINS = new Set<string>(["kg"]);
const ALLOWED_CANDIDATE_SOURCES = new Set<string>(PLAYBACK_CANDIDATES);
const ALLOWED_MODES = new Set<string>(["prefer", "failure"]);
const ALLOWED_TOP_KEYS = new Set<string>(["schemaVersion", "rules"]);
const ALLOWED_RULE_KEYS = new Set<string>([
  "enabled",
  "mode",
  "sources",
  "minMatchScore",
  "maxDurationDiffSec",
  "searchLimit",
  "matchCacheTtlSec",
  "negativeCacheTtlSec",
]);

function isPlainObject(value: unknown): value is Record<string, unknown> {
  return Boolean(value) && typeof value === "object" && !Array.isArray(value);
}

function clonePolicy(policy: PlaybackSourceFallbackPolicy): PlaybackSourceFallbackPolicy {
  return {
    schemaVersion: 1,
    revision: policy.revision,
    rules: {
      kg: {
        ...policy.rules.kg,
        sources: [...policy.rules.kg.sources],
      },
    },
  };
}

export function createDefaultPlaybackSourceFallbackPolicy(): PlaybackSourceFallbackPolicy {
  return {
    schemaVersion: 1,
    revision: 1,
    rules: {
      kg: {
        enabled: false,
        mode: "prefer",
        sources: [...PLAYBACK_CANDIDATES],
        minMatchScore: 0.85,
        maxDurationDiffSec: 5,
        searchLimit: 10,
        matchCacheTtlSec: 604800,
        negativeCacheTtlSec: 600,
      },
    },
  };
}

function validateIntegerInRange(value: unknown, min: number, max: number, label: string): number {
  if (typeof value !== "number" || !Number.isFinite(value) || !Number.isInteger(value) || value < min || value > max) {
    throw new PlaybackSourcePolicyValidationError(`${label}必须为 ${min}~${max} 的整数`);
  }
  return value;
}

function validateKgRule(rawRule: unknown): PlaybackSourceFallbackRule {
  if (!isPlainObject(rawRule)) {
    throw new PlaybackSourcePolicyValidationError("酷狗换源规则必须为对象");
  }
  for (const key of Object.keys(rawRule)) {
    if (!ALLOWED_RULE_KEYS.has(key)) {
      throw new PlaybackSourcePolicyValidationError(`换源规则包含未知字段: ${key}`);
    }
  }

  const {
    enabled,
    mode,
    sources,
    minMatchScore,
    maxDurationDiffSec,
    searchLimit,
    matchCacheTtlSec,
    negativeCacheTtlSec,
  } = rawRule;

  if (typeof enabled !== "boolean") {
    throw new PlaybackSourcePolicyValidationError("enabled 必须为布尔值");
  }
  if (typeof mode !== "string" || !ALLOWED_MODES.has(mode)) {
    throw new PlaybackSourcePolicyValidationError("mode 必须为 prefer 或 failure");
  }
  if (!Array.isArray(sources)) {
    throw new PlaybackSourcePolicyValidationError("候选音源列表必须为数组");
  }

  const normalizedSources: PlaybackFallbackCandidateSource[] = [];
  const seen = new Set<string>();
  for (const item of sources) {
    if (typeof item !== "string") {
      throw new PlaybackSourcePolicyValidationError("候选音源标识必须为字符串");
    }
    if (item === "kg") {
      throw new PlaybackSourcePolicyValidationError("候选音源列表禁止自引用原源 kg");
    }
    if (!ALLOWED_CANDIDATE_SOURCES.has(item)) {
      throw new PlaybackSourcePolicyValidationError(`不支持的候选音源: ${item}`);
    }
    if (seen.has(item)) {
      throw new PlaybackSourcePolicyValidationError(`候选音源存在重复项: ${item}`);
    }
    seen.add(item);
    normalizedSources.push(item as PlaybackFallbackCandidateSource);
  }

  if (enabled && normalizedSources.length === 0) {
    throw new PlaybackSourcePolicyValidationError("启用自动换源时至少保留一个候选音源");
  }

  if (typeof minMatchScore !== "number" || !Number.isFinite(minMatchScore) || minMatchScore < 0.7 || minMatchScore > 1.0) {
    throw new PlaybackSourcePolicyValidationError("最低匹配分数必须为 0.70~1.00 之间的有限数值");
  }
  const normalizedScore = Math.round(minMatchScore * 10000) / 10000;

  return {
    enabled,
    mode: mode as PlaybackSourceFallbackMode,
    sources: normalizedSources,
    minMatchScore: normalizedScore,
    maxDurationDiffSec: validateIntegerInRange(maxDurationDiffSec, 0, 15, "允许时长偏差"),
    searchLimit: validateIntegerInRange(searchLimit, 1, 20, "单音源搜索数量"),
    matchCacheTtlSec: validateIntegerInRange(matchCacheTtlSec, 60, 604800, "匹配缓存有效期"),
    negativeCacheTtlSec: validateIntegerInRange(negativeCacheTtlSec, 0, 3600, "未匹配缓存有效期"),
  };
}

/**
 * 校验管理端提交的自动换源策略更新负载，严格拒绝 revision 与未知字段。
 */
export function validatePlaybackSourceFallbackUpdate(raw: unknown): PlaybackSourceFallbackPolicy["rules"] {
  if (!isPlainObject(raw)) {
    throw new PlaybackSourcePolicyValidationError("请求体必须为对象");
  }
  for (const key of Object.keys(raw)) {
    if (key === "revision") {
      throw new PlaybackSourcePolicyValidationError("客户端不得指定 revision");
    }
    if (!ALLOWED_TOP_KEYS.has(key)) {
      throw new PlaybackSourcePolicyValidationError(`包含未知字段: ${key}`);
    }
  }
  if (raw.schemaVersion !== undefined && raw.schemaVersion !== 1) {
    throw new PlaybackSourcePolicyValidationError("不支持的 schemaVersion");
  }
  if (!isPlainObject(raw.rules)) {
    throw new PlaybackSourcePolicyValidationError("rules 必须为对象");
  }
  const originKeys = Object.keys(raw.rules);
  if (originKeys.length !== 1 || !ALLOWED_ORIGINS.has(originKeys[0] ?? "")) {
    throw new PlaybackSourcePolicyValidationError("rules 仅允许且必须包含 kg 规则");
  }

  return {
    kg: validateKgRule(raw.rules.kg),
  };
}

export function parseStoredPlaybackSourceFallbackPolicy(raw: unknown): PlaybackSourceFallbackPolicy {
  const fallback = createDefaultPlaybackSourceFallbackPolicy();
  if (!isPlainObject(raw)) return fallback;
  if (raw.schemaVersion !== 1) return fallback;
  const revision = raw.revision;
  if (typeof revision !== "number" || !Number.isFinite(revision) || !Number.isInteger(revision) || revision < 1) {
    return fallback;
  }
  try {
    const rules = validatePlaybackSourceFallbackUpdate({
      schemaVersion: raw.schemaVersion,
      rules: raw.rules,
    });
    if (raw.kgLiteOrderConfigured !== true && rules.kg.sources.join(",") === "kw,wy,qq") {
      rules.kg.sources = [...PLAYBACK_CANDIDATES];
    }
    return {
      schemaVersion: 1,
      revision,
      rules,
    };
  } catch {
    return fallback;
  }
}

export function validateStoredPlaybackSourceFallbackPolicy(value: ConfigJsonValue): string | null {
  if (!isPlainObject(value)) return "自动换源策略必须为对象";
  if (value.schemaVersion !== 1) return "不支持的 schemaVersion";
  if (
    typeof value.revision !== "number" ||
    !Number.isFinite(value.revision) ||
    !Number.isInteger(value.revision) ||
    value.revision < 1
  ) {
    return "revision 必须为正整数";
  }
  try {
    validatePlaybackSourceFallbackUpdate({
      schemaVersion: value.schemaVersion,
      rules: value.rules,
    });
    return null;
  } catch (error) {
    return error instanceof Error ? error.message : "自动换源策略格式无效";
  }
}

export function getPlaybackSourceFallbackPolicy(
  manager: RuntimeConfigManager = configManager,
): PlaybackSourceFallbackPolicy {
  const raw = manager.get<unknown>(PLAYBACK_SOURCE_FALLBACK_POLICY_KEY, createDefaultPlaybackSourceFallbackPolicy());
  return clonePolicy(parseStoredPlaybackSourceFallbackPolicy(raw));
}

export async function savePlaybackSourceFallbackPolicy(
  rawInput: unknown,
  manager: RuntimeConfigManager = configManager,
): Promise<PlaybackSourceFallbackPolicy> {
  const rules = validatePlaybackSourceFallbackUpdate(rawInput);
  const current = getPlaybackSourceFallbackPolicy(manager);
  if (JSON.stringify(current.rules) === JSON.stringify(rules)) {
    return clonePolicy(current);
  }
  const next: PlaybackSourceFallbackPolicy = {
    schemaVersion: 1,
    revision: current.revision + 1,
    rules,
  };
  await manager.set(PLAYBACK_SOURCE_FALLBACK_POLICY_KEY, { ...next, kgLiteOrderConfigured: true } as unknown as ConfigJsonValue);
  return clonePolicy(next);
}
