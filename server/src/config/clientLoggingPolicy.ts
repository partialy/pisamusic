import { configManager, type RuntimeConfigManager } from "./configManager";
import type { ConfigJsonValue } from "./configTypes";

export const CLIENT_LOGGING_POLICY_KEY = "clientLogging.policy";
export const CLIENT_LOGGING_POLICY_HISTORY_KEY = "clientLogging.policyHistory";

export const CLIENT_LOG_CATEGORIES = [
  "playback",
  "download",
  "search",
  "network",
  "source_match",
  "crash",
  "system",
  "webview",
] as const;

export type ClientLogCategory = (typeof CLIENT_LOG_CATEGORIES)[number];

export const CLIENT_LOG_LEVELS = ["DEBUG", "INFO", "WARN", "ERROR", "FATAL"] as const;
export type ClientLogLevel = (typeof CLIENT_LOG_LEVELS)[number];

const LEVEL_PRIORITY: Record<ClientLogLevel, number> = {
  DEBUG: 10,
  INFO: 20,
  WARN: 30,
  ERROR: 40,
  FATAL: 50,
};

export type ClientLogModulePolicy = {
  enabled: boolean;
  captureMinLevel: ClientLogLevel;
  manualUploadEnabled: boolean;
  autoUploadEnabled: boolean;
  autoUploadMinLevel: ClientLogLevel;
  trigger: "error_and_periodic" | "periodic" | "next_launch_and_periodic";
  localRetentionDays: number;
  serverRetentionDays: number;
  sampleRate: number;
  includeRelatedContext: boolean;
  detail?: "summary" | "headers_only";
};

export type ClientLoggingPolicy = {
  schemaVersion: 1;
  revision: number;
  issuedAt: number;
  expiresAt: number;
  enabled: boolean;
  manualUploadEnabled: boolean;
  autoUploadEnabled: boolean;
  localStorage: {
    softLimitMiB: number;
    errorRetentionDays: number;
  };
  upload: {
    mode: "error_and_periodic" | "error_only" | "periodic";
    intervalMinutes: number;
    network: "wifi_only" | "any";
    requireBatteryNotLow: boolean;
    batchMaxEvents: number;
    batchMaxBytes: number;
    dailyMaxEvents: number;
    dailyMaxBytes: number;
  };
  modules: Record<ClientLogCategory, ClientLogModulePolicy>;
};

export type ClientLoggingPublicModulePolicy = Omit<ClientLogModulePolicy, "serverRetentionDays">;

export type ClientLoggingPublicPolicy = Omit<ClientLoggingPolicy, "modules"> & {
  modules: Record<ClientLogCategory, ClientLoggingPublicModulePolicy>;
};

export type ClientLoggingPolicyHistoryItem = {
  revision: number;
  savedAt: number;
  savedBy: string;
  policy: ClientLoggingPolicy;
};

export class ClientLoggingPolicyValidationError extends Error {
  constructor(message: string) {
    super(message);
    this.name = "ClientLoggingPolicyValidationError";
  }
}

export function createDefaultClientLoggingPolicy(now = Date.now()): ClientLoggingPolicy {
  return {
    schemaVersion: 1,
    revision: 1,
    issuedAt: now,
    expiresAt: now + 7 * 24 * 60 * 60 * 1000,
    enabled: true,
    manualUploadEnabled: true,
    autoUploadEnabled: false,
    localStorage: {
      softLimitMiB: 50,
      errorRetentionDays: 30,
    },
    upload: {
      mode: "error_and_periodic",
      intervalMinutes: 60,
      network: "wifi_only",
      requireBatteryNotLow: true,
      batchMaxEvents: 100,
      batchMaxBytes: 524288,
      dailyMaxEvents: 500,
      dailyMaxBytes: 2097152,
    },
    modules: {
      playback: {
        enabled: true,
        captureMinLevel: "ERROR",
        manualUploadEnabled: true,
        autoUploadEnabled: true,
        autoUploadMinLevel: "ERROR",
        trigger: "error_and_periodic",
        localRetentionDays: 7,
        serverRetentionDays: 30,
        sampleRate: 1,
        includeRelatedContext: false,
      },
      download: {
        enabled: true,
        captureMinLevel: "ERROR",
        manualUploadEnabled: true,
        autoUploadEnabled: true,
        autoUploadMinLevel: "ERROR",
        trigger: "error_and_periodic",
        localRetentionDays: 7,
        serverRetentionDays: 30,
        sampleRate: 1,
        includeRelatedContext: false,
      },
      search: {
        enabled: true,
        captureMinLevel: "ERROR",
        manualUploadEnabled: true,
        autoUploadEnabled: true,
        autoUploadMinLevel: "ERROR",
        trigger: "error_and_periodic",
        localRetentionDays: 7,
        serverRetentionDays: 30,
        sampleRate: 1,
        includeRelatedContext: false,
      },
      network: {
        enabled: true,
        captureMinLevel: "ERROR",
        manualUploadEnabled: true,
        autoUploadEnabled: false,
        autoUploadMinLevel: "ERROR",
        trigger: "periodic",
        localRetentionDays: 7,
        serverRetentionDays: 7,
        sampleRate: 1,
        includeRelatedContext: false,
        detail: "summary",
      },
      source_match: {
        enabled: true,
        captureMinLevel: "ERROR",
        manualUploadEnabled: true,
        autoUploadEnabled: true,
        autoUploadMinLevel: "ERROR",
        trigger: "periodic",
        localRetentionDays: 7,
        serverRetentionDays: 30,
        sampleRate: 1,
        includeRelatedContext: false,
      },
      crash: {
        enabled: true,
        captureMinLevel: "ERROR",
        manualUploadEnabled: true,
        autoUploadEnabled: true,
        autoUploadMinLevel: "ERROR",
        trigger: "next_launch_and_periodic",
        localRetentionDays: 30,
        serverRetentionDays: 90,
        sampleRate: 1,
        includeRelatedContext: false,
      },
      system: {
        enabled: true,
        captureMinLevel: "WARN",
        manualUploadEnabled: true,
        autoUploadEnabled: false,
        autoUploadMinLevel: "ERROR",
        trigger: "periodic",
        localRetentionDays: 7,
        serverRetentionDays: 14,
        sampleRate: 1,
        includeRelatedContext: false,
      },
      webview: {
        enabled: true,
        captureMinLevel: "WARN",
        manualUploadEnabled: true,
        autoUploadEnabled: false,
        autoUploadMinLevel: "ERROR",
        trigger: "periodic",
        localRetentionDays: 7,
        serverRetentionDays: 14,
        sampleRate: 1,
        includeRelatedContext: false,
      },
    },
  };
}

function intInRange(value: unknown, min: number, max: number, label: string): number {
  if (typeof value !== "number" || !Number.isInteger(value) || value < min || value > max) {
    throw new ClientLoggingPolicyValidationError(`${label}必须为 ${min}~${max} 的整数`);
  }
  return value;
}

function numInRange(value: unknown, min: number, max: number, label: string): number {
  if (typeof value !== "number" || !Number.isFinite(value) || value < min || value > max) {
    throw new ClientLoggingPolicyValidationError(`${label}必须为 ${min}~${max} 的数值`);
  }
  return value;
}

function boolVal(value: unknown, label: string): boolean {
  if (typeof value !== "boolean") {
    throw new ClientLoggingPolicyValidationError(`${label}必须为布尔值`);
  }
  return value;
}

function asLevel(value: unknown, label: string): ClientLogLevel {
  if (typeof value !== "string" || !(CLIENT_LOG_LEVELS as readonly string[]).includes(value)) {
    throw new ClientLoggingPolicyValidationError(`${label}等级无效`);
  }
  return value as ClientLogLevel;
}

export function validateClientLoggingPolicyInput(
  raw: unknown,
  nextRevision: number,
  now = Date.now(),
): ClientLoggingPolicy {
  if (!raw || typeof raw !== "object" || Array.isArray(raw)) {
    throw new ClientLoggingPolicyValidationError("日志策略必须为 JSON 对象");
  }
  const obj = raw as Record<string, unknown>;
  const ls = (obj.localStorage ?? {}) as Record<string, unknown>;
  const up = (obj.upload ?? {}) as Record<string, unknown>;
  const mods = (obj.modules ?? {}) as Record<string, unknown>;

  const uploadMode = up.mode;
  if (uploadMode !== "error_and_periodic" && uploadMode !== "error_only" && uploadMode !== "periodic") {
    throw new ClientLoggingPolicyValidationError("上报模式无效");
  }
  const networkMode = up.network;
  if (networkMode !== "wifi_only" && networkMode !== "any") {
    throw new ClientLoggingPolicyValidationError("网络条件无效");
  }

  const defaults = createDefaultClientLoggingPolicy(now);
  const modules = {} as Record<ClientLogCategory, ClientLogModulePolicy>;
  for (const cat of CLIENT_LOG_CATEGORIES) {
    const rawMod = (mods[cat] ?? defaults.modules[cat]) as Record<string, unknown>;
    const captureMinLevel = asLevel(rawMod.captureMinLevel, `${cat}.captureMinLevel`);
    const autoUploadMinLevel = asLevel(rawMod.autoUploadMinLevel, `${cat}.autoUploadMinLevel`);
    if (LEVEL_PRIORITY[autoUploadMinLevel] < LEVEL_PRIORITY[captureMinLevel]) {
      throw new ClientLoggingPolicyValidationError(`模块 ${cat} 的自动上报等级不能低于本地采集等级`);
    }
    const trigger = rawMod.trigger;
    if (trigger !== "error_and_periodic" && trigger !== "periodic" && trigger !== "next_launch_and_periodic") {
      throw new ClientLoggingPolicyValidationError(`模块 ${cat} 的自动触发方式无效`);
    }
    const detail = cat === "network" ? (rawMod.detail === "headers_only" ? "headers_only" : "summary") : undefined;
    modules[cat] = {
      enabled: boolVal(rawMod.enabled, `${cat}.enabled`),
      captureMinLevel,
      manualUploadEnabled: boolVal(rawMod.manualUploadEnabled, `${cat}.manualUploadEnabled`),
      autoUploadEnabled: boolVal(rawMod.autoUploadEnabled, `${cat}.autoUploadEnabled`),
      autoUploadMinLevel,
      trigger,
      localRetentionDays: intInRange(rawMod.localRetentionDays, 1, 90, `${cat}.localRetentionDays`),
      serverRetentionDays: intInRange(rawMod.serverRetentionDays, 1, 365, `${cat}.serverRetentionDays`),
      sampleRate: numInRange(rawMod.sampleRate ?? 1, 0, 1, `${cat}.sampleRate`),
      includeRelatedContext: boolVal(rawMod.includeRelatedContext ?? false, `${cat}.includeRelatedContext`),
      ...(detail ? { detail } : {}),
    };
  }

  return {
    schemaVersion: 1,
    revision: nextRevision,
    issuedAt: now,
    expiresAt: now + 7 * 24 * 60 * 60 * 1000,
    enabled: boolVal(obj.enabled, "enabled"),
    manualUploadEnabled: boolVal(obj.manualUploadEnabled, "manualUploadEnabled"),
    autoUploadEnabled: boolVal(obj.autoUploadEnabled, "autoUploadEnabled"),
    localStorage: {
      softLimitMiB: intInRange(ls.softLimitMiB, 10, 50, "localStorage.softLimitMiB"),
      errorRetentionDays: intInRange(ls.errorRetentionDays, 1, 90, "localStorage.errorRetentionDays"),
    },
    upload: {
      mode: uploadMode,
      intervalMinutes: intInRange(up.intervalMinutes, 15, 1440, "upload.intervalMinutes"),
      network: networkMode,
      requireBatteryNotLow: boolVal(up.requireBatteryNotLow ?? true, "upload.requireBatteryNotLow"),
      batchMaxEvents: intInRange(up.batchMaxEvents, 1, 100, "upload.batchMaxEvents"),
      batchMaxBytes: intInRange(up.batchMaxBytes, 4096, 524288, "upload.batchMaxBytes"),
      dailyMaxEvents: intInRange(up.dailyMaxEvents, 10, 5000, "upload.dailyMaxEvents"),
      dailyMaxBytes: intInRange(up.dailyMaxBytes, 16384, 20971520, "upload.dailyMaxBytes"),
    },
    modules,
  };
}

export function parseStoredClientLoggingPolicy(raw: unknown): ClientLoggingPolicy {
  const now = Date.now();
  if (!raw || typeof raw !== "object" || Array.isArray(raw)) {
    return createDefaultClientLoggingPolicy(now);
  }
  const record = raw as Record<string, unknown>;
  try {
    const rev = typeof record.revision === "number" && Number.isInteger(record.revision) && record.revision >= 1
      ? record.revision
      : 1;
    const validated = validateClientLoggingPolicyInput(raw, rev, now);
    const storedIssuedAt = typeof record.issuedAt === "number" && Number.isFinite(record.issuedAt) && record.issuedAt > 0
      ? Math.floor(record.issuedAt)
      : now;
    const storedExpiresAt = typeof record.expiresAt === "number" && Number.isFinite(record.expiresAt) && record.expiresAt > storedIssuedAt
      ? Math.floor(record.expiresAt)
      : storedIssuedAt + 7 * 24 * 60 * 60 * 1000;
    return {
      ...validated,
      issuedAt: storedIssuedAt,
      expiresAt: storedExpiresAt,
    };
  } catch {
    return createDefaultClientLoggingPolicy(now);
  }
}

export function validateStoredClientLoggingPolicy(value: ConfigJsonValue): string | null {
  if (!value || typeof value !== "object" || Array.isArray(value)) {
    return "日志策略必须为对象";
  }
  const record = value as Record<string, unknown>;
  const rev = typeof record.revision === "number" && Number.isInteger(record.revision) && record.revision >= 1
    ? record.revision
    : 1;
  try {
    validateClientLoggingPolicyInput(value, rev);
    return null;
  } catch (err) {
    return err instanceof Error ? err.message : "日志策略格式无效";
  }
}

export function parseStoredClientLoggingPolicyHistory(raw: unknown): ClientLoggingPolicyHistoryItem[] {
  if (!Array.isArray(raw)) return [];
  return raw
    .filter((item): item is ClientLoggingPolicyHistoryItem => Boolean(item && typeof item === "object" && !Array.isArray(item)))
    .slice(0, 20);
}

export function validateStoredClientLoggingPolicyHistory(value: ConfigJsonValue): string | null {
  return Array.isArray(value) ? null : "日志策略历史必须为数组";
}

export function getClientLoggingPolicy(manager: RuntimeConfigManager = configManager): ClientLoggingPolicy {
  const stored = manager.get<unknown>(CLIENT_LOGGING_POLICY_KEY, null);
  return parseStoredClientLoggingPolicy(stored);
}

export function toPublicClientLoggingPolicy(
  policy: ClientLoggingPolicy,
  now = Date.now(),
): ClientLoggingPublicPolicy {
  const publicModules = {} as Record<ClientLogCategory, ClientLoggingPublicModulePolicy>;
  for (const cat of CLIENT_LOG_CATEGORIES) {
    const { serverRetentionDays: _omit, ...rest } = policy.modules[cat];
    publicModules[cat] = rest;
  }
  const effectiveExpiresAt = Math.max(policy.expiresAt, now + 7 * 24 * 60 * 60 * 1000);
  return {
    schemaVersion: policy.schemaVersion,
    revision: policy.revision,
    issuedAt: policy.issuedAt,
    expiresAt: effectiveExpiresAt,
    enabled: policy.enabled,
    manualUploadEnabled: policy.manualUploadEnabled,
    autoUploadEnabled: policy.autoUploadEnabled,
    localStorage: policy.localStorage,
    upload: policy.upload,
    modules: publicModules,
  };
}

export function getPublicClientLoggingPolicy(manager: RuntimeConfigManager = configManager): ClientLoggingPublicPolicy {
  return toPublicClientLoggingPolicy(getClientLoggingPolicy(manager));
}

export function getClientLoggingPolicyHistory(
  manager: RuntimeConfigManager = configManager,
): ClientLoggingPolicyHistoryItem[] {
  const raw = manager.get<unknown>(CLIENT_LOGGING_POLICY_HISTORY_KEY, []);
  if (!Array.isArray(raw)) return [];
  return raw.filter((item): item is ClientLoggingPolicyHistoryItem => Boolean(item && typeof item === "object"));
}

export async function saveClientLoggingPolicy(
  raw: unknown,
  adminUsername: string,
  manager: RuntimeConfigManager = configManager,
): Promise<ClientLoggingPolicy> {
  const current = getClientLoggingPolicy(manager);
  const nextRevision = Math.max(1, current.revision + 1);
  const validated = validateClientLoggingPolicyInput(raw, nextRevision);
  const history = getClientLoggingPolicyHistory(manager);
  const nextHistory: ClientLoggingPolicyHistoryItem[] = [
    { revision: validated.revision, savedAt: Date.now(), savedBy: adminUsername, policy: validated },
    ...history.filter((h) => h.revision !== validated.revision),
  ].slice(0, 20);

  await manager.setMany([
    { key: CLIENT_LOGGING_POLICY_KEY, value: validated as unknown as ConfigJsonValue },
    { key: CLIENT_LOGGING_POLICY_HISTORY_KEY, value: nextHistory as unknown as ConfigJsonValue },
  ]);
  return validated;
}

export async function rollbackClientLoggingPolicy(
  targetRevision: number,
  adminUsername: string,
  manager: RuntimeConfigManager = configManager,
): Promise<ClientLoggingPolicy> {
  const history = getClientLoggingPolicyHistory(manager);
  const target = history.find((item) => item.revision === targetRevision);
  if (!target) {
    throw new ClientLoggingPolicyValidationError(`未找到历史版本 revision=${targetRevision}`);
  }
  return saveClientLoggingPolicy(target.policy, adminUsername, manager);
}
