import type { BootstrapConfig } from "../db/system/systemConfigStore";
import { readAppConfig, shouldBlock } from "../db/configStore";
import { resolveUserPermissions } from "../db/userPermissionStore";
import { applyUserPermissionsToBootstrap } from "./userPermissionService";

export class H5BootstrapUnavailableError extends Error {}

/** 显式投影公开字段，禁止直接返回原生 bootstrap 的网关签名、内部端点和其他未来新增字段。 */
export function projectH5Bootstrap(config: BootstrapConfig) {
  const sources = Object.entries(config.musicSources?.sources ?? {});
  return {
    version: config.version,
    updatedAt: config.updatedAt,
    musicSources: {
      sources: Object.fromEntries(sources.map(([id, source]) => [id, {
        enabled: source.enabled, trial: source.trial, trialLabel: source.trialLabel, capabilities: [...source.capabilities],
      }])),
      qualities: Object.fromEntries(sources.map(([id]) => [
        id, (config.musicSources?.qualities[id as keyof NonNullable<BootstrapConfig["musicSources"]>["qualities"]] ?? [])
          .map(({ key, label }) => ({ key, label })),
      ])),
    },
    ...(config.userPermissions ? { userPermissions: { downloadEnabled: config.userPermissions.downloadEnabled } } : {}),
  };
}
export async function getH5Bootstrap() {
  const config = await readAppConfig();
  const state = shouldBlock(config);
  if (state.blocked) throw new H5BootstrapUnavailableError(state.reason);
  const permissions = await resolveUserPermissions(null);
  return projectH5Bootstrap(applyUserPermissionsToBootstrap(config.bootstrap, permissions));
}
