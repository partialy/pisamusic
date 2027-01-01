import {
  AccessPolicyValidationError,
  getAccessPolicyDefaults,
  getVipAccessPolicy,
  isPermissionModuleKey,
  isUserPermissionTargetKey,
  normalizePermissionMode,
  PERMISSION_DENIED_MESSAGE,
  saveAccessPolicyDefaults,
  saveVipAccessPolicy,
  type AccessPolicyDefaults,
  type PermissionMode,
  type PermissionModuleKey,
  type UserPermissionTargetKey,
  type VipAccessPolicy,
} from "../config/accessPolicy";
import type { PublicMusicSources } from "../config/musicSources";
import { readAppConfig, type BootstrapConfig } from "../db/configStore";
import { getUserSockets, listRooms } from "../db/listenTogetherStore";
import { disconnectImUserSockets } from "../realtime/im/imPublisher";
import { disconnectAccountSockets } from "../realtime/listenTogether/listenTogetherPublisher";
import { sendTemplatedNotification } from "./notificationService";
import {
  batchSetUserDownloadPermissions,
  batchSetUserPermissionTarget,
  getGlobalDownloadDefaultEnabled,
  getUserPermissionStats,
  listAdminUserPermissions,
  normalizeDownloadPermissionMode,
  readAdminUserPermissionDetail,
  resolveUserPermissions,
  saveUserPermissionBundle,
  setGlobalDownloadDefaultEnabled,
  setUserDownloadPermission,
  type AdminUserPermissionDetail,
  type DownloadPermissionMode,
  type PublicUserPermissions,
  type ResolvedUserPermissions,
  type UserPermissionGlobalSummary,
  type UserPermissionStats,
} from "../db/userPermissionStore";

export class UserPermissionValidationError extends Error {
  readonly statusCode: number;

  constructor(message: string, statusCode = 400) {
    super(message);
    this.name = "UserPermissionValidationError";
    this.statusCode = statusCode;
  }
}

export class PermissionDeniedError extends Error {
  readonly statusCode = 403;
  readonly errorCode = "PERMISSION_DENIED";

  constructor(
    public readonly permissionKey: UserPermissionTargetKey,
    message = PERMISSION_DENIED_MESSAGE,
  ) {
    super(message);
    this.name = "PermissionDeniedError";
  }
}

function isRecord(value: unknown): value is Record<string, unknown> {
  return Boolean(value && typeof value === "object" && !Array.isArray(value));
}

function normalizeRemark(value: unknown): string {
  if (value === undefined || value === null) return "";
  if (typeof value !== "string") {
    throw new UserPermissionValidationError("备注必须是字符串");
  }
  const trimmed = value.trim();
  if (trimmed.length > 120 || /[\x00-\x1F\x7F]/.test(trimmed)) {
    throw new UserPermissionValidationError("备注须为不超过 120 个字符的单行文本");
  }
  return trimmed;
}

function parseModeRequired(value: unknown, fieldLabel = "downloadMode"): DownloadPermissionMode {
  const mode = normalizeDownloadPermissionMode(value);
  if (!mode) {
    throw new UserPermissionValidationError(`${fieldLabel} 必须是 inherit、allow 或 deny`);
  }
  return mode;
}

/**
 * 校验用户是否具备指定模块权限；无权抛出统一 403 错误「该功能暂未开放」。
 */
export async function assertUserModuleAccess(
  userId: string | null,
  moduleKey: PermissionModuleKey,
): Promise<ResolvedUserPermissions> {
  const resolved = await resolveUserPermissions(userId);
  if (!resolved.modules[moduleKey]) {
    throw new PermissionDeniedError(moduleKey, PERMISSION_DENIED_MESSAGE);
  }
  return resolved;
}

/**
 * 将用户级权限 + VIP 动态特权投影到启动配置副本，绝不修改传入的共享冻结对象。
 */
export function applyUserPermissionsToBootstrap(
  bootstrap: BootstrapConfig,
  permissions: PublicUserPermissions,
): BootstrapConfig {
  const playEnabled = permissions.playEnabled ?? true;
  const downloadEnabled = permissions.downloadEnabled;
  const vip = permissions.vipPrivileges;

  let nextMusicSources = bootstrap.musicSources;
  if (nextMusicSources && (!playEnabled || !downloadEnabled)) {
    const sources = Object.fromEntries(
      Object.entries(nextMusicSources.sources).map(([id, source]) => [
        id,
        {
          ...source,
          capabilities: source.capabilities.filter((cap) => {
            if (!downloadEnabled && cap === "download") return false;
            if (!playEnabled && cap === "play") return false;
            return true;
          }),
        },
      ]),
    ) as PublicMusicSources["sources"];
    nextMusicSources = {
      ...nextMusicSources,
      sources,
    };
  }

  let nextPlaybackQuality = bootstrap.playbackQuality;
  if (nextPlaybackQuality) {
    const routeLowest = !getAccessPolicyDefaults().core.nonVipFreePlaybackQuality && !(vip?.unrestrictedPlaybackQuality ?? false);
    nextPlaybackQuality = {
      ...nextPlaybackQuality,
      lowestQualityRouteEnabled: routeLowest,
    };
  }

  let nextPlaybackSourceFallback = bootstrap.playbackSourceFallback;
  if (nextPlaybackSourceFallback && vip?.bypassPlaybackFallback && nextPlaybackSourceFallback.rules?.kg) {
    nextPlaybackSourceFallback = {
      ...nextPlaybackSourceFallback,
      rules: {
        ...nextPlaybackSourceFallback.rules,
        kg: {
          ...nextPlaybackSourceFallback.rules.kg,
          enabled: false,
        },
      },
    };
  }

  return {
    ...bootstrap,
    ...(nextMusicSources ? { musicSources: nextMusicSources } : {}),
    ...(nextPlaybackQuality ? { playbackQuality: nextPlaybackQuality } : {}),
    ...(nextPlaybackSourceFallback ? { playbackSourceFallback: nextPlaybackSourceFallback } : {}),
    userPermissions: permissions,
  };
}

export async function getPublicUserPermissionsPayload(userId: string | null): Promise<{
  policyRevision: number;
  playEnabled: boolean;
  downloadEnabled: boolean;
  modules: Record<PermissionModuleKey, boolean>;
  vipPrivileges: NonNullable<PublicUserPermissions["vipPrivileges"]>;
  playbackQuality?: BootstrapConfig["playbackQuality"];
  playbackSourceFallback?: BootstrapConfig["playbackSourceFallback"];
  musicSources?: PublicMusicSources;
}> {
  const [cfg, permissions] = await Promise.all([readAppConfig(), resolveUserPermissions(userId)]);
  const projected = applyUserPermissionsToBootstrap(cfg.bootstrap, permissions);
  return {
    policyRevision: permissions.policyRevision,
    playEnabled: permissions.playEnabled,
    downloadEnabled: permissions.downloadEnabled,
    modules: permissions.modules,
    vipPrivileges: permissions.vipPrivileges,
    playbackQuality: projected.playbackQuality,
    playbackSourceFallback: projected.playbackSourceFallback,
    ...(projected.musicSources ? { musicSources: projected.musicSources } : {}),
  };
}

export async function getAdminPermissionPolicies(): Promise<{
  defaults: AccessPolicyDefaults;
  vip: VipAccessPolicy;
  stats: UserPermissionStats;
}> {
  return {
    defaults: getAccessPolicyDefaults(),
    vip: getVipAccessPolicy(),
    stats: await getUserPermissionStats(),
  };
}

export async function saveAdminPermissionDefaults(body: unknown) {
  try {
    const wasListeningEnabled = getAccessPolicyDefaults().modules.listen_together;
    const defaults = await saveAccessPolicyDefaults(body);
    if (wasListeningEnabled && !defaults.modules.listen_together) {
      const members = new Set(listRooms().flatMap((room) => room.members.map((member) => member.userId)));
      for (const userId of members) {
        if (getUserSockets(userId).length && !(await resolveUserPermissions(userId)).modules.listen_together) {
          disconnectAccountSockets(userId);
        }
      }
    }
    return {
      defaults,
      vip: getVipAccessPolicy(),
      stats: await getUserPermissionStats(),
    };
  } catch (error) {
    if (error instanceof AccessPolicyValidationError) {
      throw new UserPermissionValidationError(error.message, error.statusCode);
    }
    throw error;
  }
}

export async function saveAdminPermissionVip(body: unknown) {
  try {
    const vip = await saveVipAccessPolicy(body);
    return {
      defaults: getAccessPolicyDefaults(),
      vip,
      stats: await getUserPermissionStats(),
    };
  } catch (error) {
    if (error instanceof AccessPolicyValidationError) {
      throw new UserPermissionValidationError(error.message, error.statusCode);
    }
    throw error;
  }
}

export async function getAdminUserPermissionsGlobal(): Promise<UserPermissionGlobalSummary> {
  return {
    downloadDefaultEnabled: getGlobalDownloadDefaultEnabled(),
    stats: await getUserPermissionStats(),
  };
}

export async function saveAdminUserPermissionsGlobal(body: unknown): Promise<UserPermissionGlobalSummary> {
  if (!isRecord(body) || typeof body.downloadDefaultEnabled !== "boolean") {
    throw new UserPermissionValidationError("downloadDefaultEnabled 必须是布尔值");
  }
  const downloadDefaultEnabled = await setGlobalDownloadDefaultEnabled(body.downloadDefaultEnabled);
  return {
    downloadDefaultEnabled,
    stats: await getUserPermissionStats(),
  };
}

export async function getAdminUserPermissionsPage(query: Record<string, unknown>) {
  const keyword = typeof query.keyword === "string" ? query.keyword.trim() : undefined;
  const rawMode = typeof query.mode === "string" ? query.mode.trim() : "all";
  const mode = (["all", "override", "allow", "deny", "inherit"] as const).includes(
    rawMode as "all" | "override" | "allow" | "deny" | "inherit",
  )
    ? (rawMode as "all" | "override" | "allow" | "deny" | "inherit")
    : "all";
  const rawEffective = typeof query.effective === "string" ? query.effective.trim() : "all";
  const effective = (["all", "enabled", "disabled"] as const).includes(
    rawEffective as "all" | "enabled" | "disabled",
  )
    ? (rawEffective as "all" | "enabled" | "disabled")
    : "all";
  const rawScope = typeof query.scope === "string" ? query.scope.trim() : "all";
  const scope = (["all", "override", "allow", "deny", "banned"] as const).includes(
    rawScope as "all" | "override" | "allow" | "deny" | "banned",
  )
    ? (rawScope as "all" | "override" | "allow" | "deny" | "banned")
    : "all";
  const rawTargetKey = typeof query.targetKey === "string" ? query.targetKey.trim() : "all";
  const targetKey =
    rawTargetKey === "all" || isUserPermissionTargetKey(rawTargetKey)
      ? (rawTargetKey as "all" | UserPermissionTargetKey)
      : "all";

  return listAdminUserPermissions({
    keyword,
    mode,
    effective,
    scope,
    targetKey,
    offset: query.offset,
    limit: query.limit,
  });
}

export async function getAdminUserPermissionDetail(userId: string): Promise<AdminUserPermissionDetail> {
  const cleanUserId = String(userId ?? "").trim();
  if (!cleanUserId) {
    throw new UserPermissionValidationError("userId 不能为空");
  }
  const detail = await readAdminUserPermissionDetail(cleanUserId);
  if (!detail) {
    throw new UserPermissionValidationError("用户不存在", 404);
  }
  return detail;
}

export async function saveAdminUserPermissionBundle(userId: string, body: unknown) {
  const cleanUserId = String(userId ?? "").trim();
  if (!cleanUserId) {
    throw new UserPermissionValidationError("userId 不能为空");
  }
  if (!isRecord(body)) {
    throw new UserPermissionValidationError("请求体必须是对象");
  }
  const playMode = body.playMode === undefined ? "inherit" : parseModeRequired(body.playMode, "playMode");
  const downloadMode = body.downloadMode === undefined ? "inherit" : parseModeRequired(body.downloadMode, "downloadMode");
  const remark = normalizeRemark(body.remark);

  const moduleModes: Partial<Record<PermissionModuleKey, Exclude<PermissionMode, "inherit">>> = {};
  if (body.moduleModes !== undefined) {
    if (!isRecord(body.moduleModes)) {
      throw new UserPermissionValidationError("moduleModes 必须是对象");
    }
    for (const [key, val] of Object.entries(body.moduleModes)) {
      if (!isPermissionModuleKey(key)) {
        throw new UserPermissionValidationError(`未知的权限模块: ${key}`);
      }
      const mode = normalizePermissionMode(val);
      if (!mode) {
        throw new UserPermissionValidationError(`moduleModes.${key} 必须是 inherit、allow 或 deny`);
      }
      if (mode !== "inherit") {
        moduleModes[key] = mode;
      }
    }
  }

  const found = await saveUserPermissionBundle({
    userId: cleanUserId,
    playMode,
    downloadMode,
    moduleModes,
    remark,
  });
  if (!found) {
    throw new UserPermissionValidationError("用户不存在", 404);
  }

  const after = await resolveUserPermissions(cleanUserId);
  if (!after.modules.contact_author) {
    disconnectImUserSockets(cleanUserId);
  }
  if (!after.modules.listen_together) {
    disconnectAccountSockets(cleanUserId);
  }

  return getAdminUserPermissionDetail(cleanUserId);
}

export async function saveAdminBatchPermissionTarget(body: unknown) {
  if (!isRecord(body)) {
    throw new UserPermissionValidationError("请求体必须是对象");
  }
  if (!Array.isArray(body.userIds) || body.userIds.length === 0 || body.userIds.length > 500) {
    throw new UserPermissionValidationError("userIds 必须为 1 到 500 条非空数组");
  }
  const userIds = body.userIds.map((id) => (typeof id === "string" ? id.trim() : "")).filter(Boolean);
  if (!userIds.length) {
    throw new UserPermissionValidationError("userIds 不能为空");
  }
  if (!isUserPermissionTargetKey(body.targetKey)) {
    throw new UserPermissionValidationError("targetKey 不受支持");
  }
  const mode = parseModeRequired(body.mode, "mode");
  const remark = normalizeRemark(body.remark);

  const result = await batchSetUserPermissionTarget({
    userIds,
    targetKey: body.targetKey,
    mode,
    remark,
  });

  if ((body.targetKey === "contact_author" || body.targetKey === "listen_together") &&
    (mode === "deny" || (mode === "inherit" && !getAccessPolicyDefaults().modules[body.targetKey]))) {
    const skipped = new Set(result.skippedIds);
    for (const uid of [...new Set(userIds)]) {
      if (skipped.has(uid)) continue;
      if (body.targetKey === "contact_author") disconnectImUserSockets(uid);
      if (body.targetKey === "listen_together") disconnectAccountSockets(uid);
    }
  }

  return {
    ...result,
    stats: await getUserPermissionStats(),
  };
}

function formatDownloadModeLabel(mode: DownloadPermissionMode): string {
  if (mode === "deny") return "已暂停歌曲下载权限";
  if (mode === "allow") return "已单独开放歌曲下载权限";
  return "已恢复跟随系统默认下载策略";
}

export async function saveAdminUserPermission(userId: string, body: unknown) {
  const cleanUserId = String(userId ?? "").trim();
  if (!cleanUserId) {
    throw new UserPermissionValidationError("userId 不能为空");
  }
  if (!isRecord(body)) {
    throw new UserPermissionValidationError("请求体必须是对象");
  }
  const downloadMode = parseModeRequired(body.downloadMode);
  const remark = normalizeRemark(body.remark);

  const found = await setUserDownloadPermission({
    userId: cleanUserId,
    downloadMode,
    remark,
  });
  if (!found) {
    throw new UserPermissionValidationError("用户不存在", 404);
  }
  await sendTemplatedNotification({
    userId: cleanUserId,
    templateCode: "download_permission_changed",
    dedupeKey: `dl-perm:${cleanUserId}:${downloadMode}:${Date.now()}`,
    variables: {
      modeLabel: formatDownloadModeLabel(downloadMode),
      remark: remark || "管理员调整",
    },
  }).catch(() => undefined);
  return getAdminUserPermissionsGlobal();
}

export async function saveAdminBatchUserPermissions(body: unknown) {
  if (!isRecord(body)) {
    throw new UserPermissionValidationError("请求体必须是对象");
  }
  if (!Array.isArray(body.userIds) || body.userIds.length === 0 || body.userIds.length > 500) {
    throw new UserPermissionValidationError("userIds 必须为 1 到 500 条非空数组");
  }
  const userIds = body.userIds.map((id) => (typeof id === "string" ? id.trim() : "")).filter(Boolean);
  if (!userIds.length) {
    throw new UserPermissionValidationError("userIds 不能为空");
  }
  const downloadMode = parseModeRequired(body.downloadMode);
  const remark = normalizeRemark(body.remark);

  const result = await batchSetUserDownloadPermissions({
    userIds,
    downloadMode,
    remark,
  });
  const batchTs = Date.now();
  const modeLabel = formatDownloadModeLabel(downloadMode);
  const cleanRemark = remark || "管理员批量调整";
  const skipped = new Set(result.skippedIds);
  const effectiveIds = [...new Set(userIds)].filter((uid) => !skipped.has(uid));
  for (const uid of effectiveIds) {
    await sendTemplatedNotification({
      userId: uid,
      templateCode: "download_permission_changed",
      dedupeKey: `dl-perm-batch:${uid}:${downloadMode}:${batchTs}`,
      variables: {
        modeLabel,
        remark: cleanRemark,
      },
    }).catch(() => undefined);
  }
  return {
    ...result,
    global: await getAdminUserPermissionsGlobal(),
  };
}
