import type { PublicMusicSources } from "../config/musicSources";
import { readAppConfig, type BootstrapConfig } from "../db/configStore";
import { sendTemplatedNotification } from "./notificationService";
import {
  batchSetUserDownloadPermissions,
  getGlobalDownloadDefaultEnabled,
  getUserPermissionStats,
  listAdminUserPermissions,
  normalizeDownloadPermissionMode,
  resolveUserPermissions,
  setGlobalDownloadDefaultEnabled,
  setUserDownloadPermission,
  type DownloadPermissionMode,
  type PublicUserPermissions,
  type UserPermissionGlobalSummary,
} from "../db/userPermissionStore";

export class UserPermissionValidationError extends Error {
  readonly statusCode: number;

  constructor(message: string, statusCode = 400) {
    super(message);
    this.name = "UserPermissionValidationError";
    this.statusCode = statusCode;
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

function parseModeRequired(value: unknown): DownloadPermissionMode {
  const mode = normalizeDownloadPermissionMode(value);
  if (!mode) {
    throw new UserPermissionValidationError("downloadMode 必须是 inherit、allow 或 deny");
  }
  return mode;
}

/**
 * 将用户级权限投影到启动配置副本，绝不修改传入的共享对象。
 * 禁用下载时剥离全部第三方音源的 download 能力；网盘与客户端本地判断结合 userPermissions.downloadEnabled 生效。
 */
export function applyUserPermissionsToBootstrap(
  bootstrap: BootstrapConfig,
  permissions: PublicUserPermissions,
): BootstrapConfig {
  if (permissions.downloadEnabled || !bootstrap.musicSources) {
    return {
      ...bootstrap,
      userPermissions: permissions,
    };
  }
  const sources = Object.fromEntries(
    Object.entries(bootstrap.musicSources.sources).map(([id, source]) => [
      id,
      {
        ...source,
        capabilities: source.capabilities.filter((cap) => cap !== "download"),
      },
    ]),
  ) as PublicMusicSources["sources"];

  return {
    ...bootstrap,
    musicSources: {
      ...bootstrap.musicSources,
      sources,
    },
    userPermissions: permissions,
  };
}

export async function getPublicUserPermissionsPayload(userId: string | null): Promise<{
  downloadEnabled: boolean;
  playbackQuality?: BootstrapConfig["playbackQuality"];
  musicSources?: PublicMusicSources;
}> {
  const [cfg, permissions] = await Promise.all([readAppConfig(), resolveUserPermissions(userId)]);
  const projected = applyUserPermissionsToBootstrap(cfg.bootstrap, permissions);
  return {
    downloadEnabled: permissions.downloadEnabled,
    playbackQuality: projected.playbackQuality,
    ...(projected.musicSources ? { musicSources: projected.musicSources } : {}),
  };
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

  return listAdminUserPermissions({
    keyword,
    mode,
    effective,
    offset: query.offset,
    limit: query.limit,
  });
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
