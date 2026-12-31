import { configManager, type RuntimeConfigManager } from "./configManager";
import type { ConfigJsonValue } from "./configTypes";

export const ACCESS_POLICY_DEFAULTS_KEY = "userPermission.defaults";
export const ACCESS_POLICY_VIP_KEY = "userPermission.vip";

export const PERMISSION_DENIED_MESSAGE = "该功能暂未开放";

export type PermissionMode = "inherit" | "allow" | "deny";

export const PERMISSION_PAGE_KEYS = [
  "cloud_music",
  "song_recognition",
  "firefly",
  "kl_auto",
  "contact_author",
  "custom_source",
  "listen_together",
] as const;

export const PERMISSION_FEATURE_KEYS = [
  "checkin",
  "redemption",
  "feedback",
  "qa_interaction",
  "music_share",
  "cloud_sync",
] as const;

export const PERMISSION_MODULE_KEYS = [
  ...PERMISSION_PAGE_KEYS,
  ...PERMISSION_FEATURE_KEYS,
] as const;

export type PermissionPageKey = (typeof PERMISSION_PAGE_KEYS)[number];
export type PermissionFeatureKey = (typeof PERMISSION_FEATURE_KEYS)[number];
export type PermissionModuleKey = (typeof PERMISSION_MODULE_KEYS)[number];
export type UserPermissionTargetKey = "play" | "download" | PermissionModuleKey;

const MODULE_KEY_SET = new Set<string>(PERMISSION_MODULE_KEYS);

export type AccessPolicyDefaultsCore = {
  play: boolean;
  download: boolean;
  nonVipFreePlaybackQuality: boolean;
};

export type AccessPolicyDefaults = {
  schemaVersion: 1;
  revision: number;
  core: AccessPolicyDefaultsCore;
  modules: Record<PermissionModuleKey, boolean>;
};

export type VipAccessPolicy = {
  schemaVersion: 1;
  revision: number;
  allowUnrestrictedPlaybackQuality: boolean;
  allowBypassPlaybackFallback: boolean;
  allowBypassDownloadFallback: boolean;
  allowBypassDailyHardLimit: boolean;
  allowBypassDeviceQuota: boolean;
  allowOverrideUserPlaybackDownloadDeny: boolean;
};

export const VIP_ACCESS_POLICY_FIELDS = [
  "allowUnrestrictedPlaybackQuality",
  "allowBypassPlaybackFallback",
  "allowBypassDownloadFallback",
  "allowBypassDailyHardLimit",
  "allowBypassDeviceQuota",
  "allowOverrideUserPlaybackDownloadDeny",
] as const;

export type VipAccessPolicyField = (typeof VIP_ACCESS_POLICY_FIELDS)[number];

export class AccessPolicyValidationError extends Error {
  readonly statusCode: number;

  constructor(message: string, statusCode = 400) {
    super(message);
    this.name = "AccessPolicyValidationError";
    this.statusCode = statusCode;
  }
}

function isPlainObject(value: unknown): value is Record<string, unknown> {
  return Boolean(value) && typeof value === "object" && !Array.isArray(value);
}

export function isPermissionModuleKey(value: unknown): value is PermissionModuleKey {
  return typeof value === "string" && MODULE_KEY_SET.has(value);
}

export function isUserPermissionTargetKey(value: unknown): value is UserPermissionTargetKey {
  return value === "play" || value === "download" || isPermissionModuleKey(value);
}

export function normalizePermissionMode(raw: unknown): PermissionMode | null {
  if (raw === "inherit" || raw === "allow" || raw === "deny") return raw;
  return null;
}

export function createDefaultAccessPolicyDefaults(): AccessPolicyDefaults {
  return {
    schemaVersion: 1,
    revision: 1,
    core: {
      play: true,
      download: true,
      nonVipFreePlaybackQuality: true,
    },
    modules: {
      cloud_music: true,
      song_recognition: true,
      firefly: true,
      kl_auto: false,
      contact_author: false,
      custom_source: true,
      listen_together: true,
      checkin: true,
      redemption: true,
      feedback: true,
      qa_interaction: true,
      music_share: true,
      cloud_sync: true,
    },
  };
}

export function createDefaultVipAccessPolicy(): VipAccessPolicy {
  return {
    schemaVersion: 1,
    revision: 1,
    allowUnrestrictedPlaybackQuality: false,
    allowBypassPlaybackFallback: false,
    allowBypassDownloadFallback: false,
    allowBypassDailyHardLimit: false,
    allowBypassDeviceQuota: false,
    allowOverrideUserPlaybackDownloadDeny: false,
  };
}

export function parseStoredAccessPolicyDefaults(raw: unknown): AccessPolicyDefaults {
  const fallback = createDefaultAccessPolicyDefaults();
  if (!isPlainObject(raw)) return fallback;
  const revision =
    typeof raw.revision === "number" && Number.isInteger(raw.revision) && raw.revision >= 1
      ? raw.revision
      : 1;
  const rawCore = isPlainObject(raw.core) ? raw.core : {};
  const rawModules = isPlainObject(raw.modules) ? raw.modules : {};
  const modules = { ...fallback.modules };
  for (const key of PERMISSION_MODULE_KEYS) {
    if (typeof rawModules[key] === "boolean") {
      modules[key] = rawModules[key] as boolean;
    }
  }
  return {
    schemaVersion: 1,
    revision,
    core: {
      play: typeof rawCore.play === "boolean" ? rawCore.play : fallback.core.play,
      download: typeof rawCore.download === "boolean" ? rawCore.download : fallback.core.download,
      nonVipFreePlaybackQuality:
        typeof rawCore.nonVipFreePlaybackQuality === "boolean"
          ? rawCore.nonVipFreePlaybackQuality
          : fallback.core.nonVipFreePlaybackQuality,
    },
    modules,
  };
}

export function validateStoredAccessPolicyDefaults(value: ConfigJsonValue): string | null {
  if (!isPlainObject(value)) return "基础默认权限配置必须为对象";
  if (value.schemaVersion !== 1) return "不支持的 schemaVersion";
  if (
    typeof value.revision !== "number" ||
    !Number.isInteger(value.revision) ||
    value.revision < 1
  ) {
    return "revision 必须为正整数";
  }
  if (!isPlainObject(value.core)) return "core 必须为对象";
  for (const k of ["play", "download", "nonVipFreePlaybackQuality"] as const) {
    if (typeof value.core[k] !== "boolean") return `core.${k} 必须为布尔值`;
  }
  if (!isPlainObject(value.modules)) return "modules 必须为对象";
  for (const [k, v] of Object.entries(value.modules)) {
    if (!MODULE_KEY_SET.has(k)) return `未知的权限模块: ${k}`;
    if (typeof v !== "boolean") return `modules.${k} 必须为布尔值`;
  }
  return null;
}

export function validateAccessPolicyDefaultsUpdate(raw: unknown): {
  core: AccessPolicyDefaultsCore;
  modules: Record<PermissionModuleKey, boolean>;
} {
  if (!isPlainObject(raw)) {
    throw new AccessPolicyValidationError("请求体必须为对象");
  }
  if (!isPlainObject(raw.core)) {
    throw new AccessPolicyValidationError("core 必须为对象");
  }
  if (!isPlainObject(raw.modules)) {
    throw new AccessPolicyValidationError("modules 必须为对象");
  }
  const core: AccessPolicyDefaultsCore = {
    play: Boolean(raw.core.play),
    download: Boolean(raw.core.download),
    nonVipFreePlaybackQuality: Boolean(raw.core.nonVipFreePlaybackQuality),
  };
  for (const k of ["play", "download", "nonVipFreePlaybackQuality"] as const) {
    if (typeof raw.core[k] !== "boolean") {
      throw new AccessPolicyValidationError(`core.${k} 必须为布尔值`);
    }
  }
  const fallback = createDefaultAccessPolicyDefaults().modules;
  const modules: Record<PermissionModuleKey, boolean> = { ...fallback };
  for (const [k, v] of Object.entries(raw.modules)) {
    if (!MODULE_KEY_SET.has(k)) {
      throw new AccessPolicyValidationError(`未知的权限模块: ${k}`);
    }
    if (typeof v !== "boolean") {
      throw new AccessPolicyValidationError(`modules.${k} 必须为布尔值`);
    }
    modules[k as PermissionModuleKey] = v;
  }
  return { core, modules };
}

export function parseStoredVipAccessPolicy(raw: unknown): VipAccessPolicy {
  const fallback = createDefaultVipAccessPolicy();
  if (!isPlainObject(raw)) return fallback;
  const revision =
    typeof raw.revision === "number" && Number.isInteger(raw.revision) && raw.revision >= 1
      ? raw.revision
      : 1;
  const result: VipAccessPolicy = { ...fallback, revision };
  for (const field of VIP_ACCESS_POLICY_FIELDS) {
    if (typeof raw[field] === "boolean") {
      result[field] = raw[field] as boolean;
    }
  }
  return result;
}

export function validateStoredVipAccessPolicy(value: ConfigJsonValue): string | null {
  if (!isPlainObject(value)) return "VIP 特权配置必须为对象";
  if (value.schemaVersion !== 1) return "不支持的 schemaVersion";
  if (
    typeof value.revision !== "number" ||
    !Number.isInteger(value.revision) ||
    value.revision < 1
  ) {
    return "revision 必须为正整数";
  }
  for (const field of VIP_ACCESS_POLICY_FIELDS) {
    if (typeof value[field] !== "boolean") return `${field} 必须为布尔值`;
  }
  return null;
}

export function validateVipAccessPolicyUpdate(raw: unknown): Omit<VipAccessPolicy, "schemaVersion" | "revision"> {
  if (!isPlainObject(raw)) {
    throw new AccessPolicyValidationError("请求体必须为对象");
  }
  const next = {} as Omit<VipAccessPolicy, "schemaVersion" | "revision">;
  for (const field of VIP_ACCESS_POLICY_FIELDS) {
    if (typeof raw[field] !== "boolean") {
      throw new AccessPolicyValidationError(`${field} 必须为布尔值`);
    }
    next[field] = raw[field] as boolean;
  }
  return next;
}

export function getAccessPolicyDefaults(manager: RuntimeConfigManager = configManager): AccessPolicyDefaults {
  const stored = manager.get<unknown>(ACCESS_POLICY_DEFAULTS_KEY, null);
  const parsed = parseStoredAccessPolicyDefaults(stored);
  if (stored === null) {
    // 兼容未显式写入 accessPolicy.defaults 的存量环境，继承旧配置键状态
    const legacyDownload = manager.get<boolean>("userPermission.downloadDefaultEnabled", true);
    const legacyLowestRoute = manager.get<boolean>("songPlayback.lowestQualityRouteEnabled", false);
    const legacyCheckin = manager.get<Record<string, unknown>>("checkin.config", {});
    parsed.core.download = Boolean(legacyDownload);
    parsed.core.nonVipFreePlaybackQuality = !Boolean(legacyLowestRoute);
    if (isPlainObject(legacyCheckin) && typeof legacyCheckin.enabled === "boolean") {
      parsed.modules.checkin = legacyCheckin.enabled;
    }
  }
  return parsed;
}

export async function saveAccessPolicyDefaults(
  rawInput: unknown,
  manager: RuntimeConfigManager = configManager,
): Promise<AccessPolicyDefaults> {
  const validated = validateAccessPolicyDefaultsUpdate(rawInput);
  const current = getAccessPolicyDefaults(manager);
  const next: AccessPolicyDefaults = {
    schemaVersion: 1,
    revision: current.revision + 1,
    core: validated.core,
    modules: validated.modules,
  };
  await manager.setMany([
    { key: ACCESS_POLICY_DEFAULTS_KEY, value: next as unknown as ConfigJsonValue },
    { key: "userPermission.downloadDefaultEnabled", value: next.core.download },
    { key: "songPlayback.lowestQualityRouteEnabled", value: !next.core.nonVipFreePlaybackQuality },
  ]);
  return next;
}

export function getVipAccessPolicy(manager: RuntimeConfigManager = configManager): VipAccessPolicy {
  const stored = manager.get<unknown>(ACCESS_POLICY_VIP_KEY, null);
  return parseStoredVipAccessPolicy(stored);
}

export async function saveVipAccessPolicy(
  rawInput: unknown,
  manager: RuntimeConfigManager = configManager,
): Promise<VipAccessPolicy> {
  const validated = validateVipAccessPolicyUpdate(rawInput);
  const current = getVipAccessPolicy(manager);
  const next: VipAccessPolicy = {
    schemaVersion: 1,
    revision: current.revision + 1,
    ...validated,
  };
  await manager.set(ACCESS_POLICY_VIP_KEY, next as unknown as ConfigJsonValue);
  return next;
}
