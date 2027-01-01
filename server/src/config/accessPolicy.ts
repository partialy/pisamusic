import { configManager, type RuntimeConfigManager } from "./configManager";
import type { ConfigJsonValue } from "./configTypes";
import {
  ACCESS_POLICY_DEFAULTS_KEY,
  ACCESS_POLICY_VIP_KEY,
  isPlainObject,
  parseStoredAccessPolicyDefaults,
  parseStoredVipAccessPolicy,
  usesLegacyAccessPolicyDefaults,
  validateAccessPolicyDefaultsUpdate,
  validateVipAccessPolicyUpdate,
  type AccessPolicyDefaults,
  type VipAccessPolicy,
} from "./accessPolicySchema";

export * from "./accessPolicySchema";

export function getAccessPolicyDefaults(manager: RuntimeConfigManager = configManager): AccessPolicyDefaults {
  const stored = manager.get<unknown>(ACCESS_POLICY_DEFAULTS_KEY, null);
  const parsed = parseStoredAccessPolicyDefaults(stored);
  if (usesLegacyAccessPolicyDefaults(parsed)) {
    // 初始化会写入修订号 1，首次显式保存后才停止继承旧配置。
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
