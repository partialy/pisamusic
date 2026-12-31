import { configManager } from "../config/configManager";
import {
  getAccessPolicyDefaults,
  getVipAccessPolicy,
  isPermissionModuleKey,
  normalizePermissionMode,
  PERMISSION_MODULE_KEYS,
  type AccessPolicyDefaults,
  type PermissionMode,
  type PermissionModuleKey,
  type UserPermissionTargetKey,
  type VipAccessPolicy,
} from "../config/accessPolicy";
import { isAccountBanned } from "../services/userAccountPolicy";
import type { PaginatedListData } from "../types/response";
import { buildPaginatedList, normalizePagination } from "../utils/pagination";
import { getAppDb } from "./appDb";
import type { DbClient, DbTransaction } from "./core/types";

export type DownloadPermissionMode = PermissionMode;

export type PublicVipPrivileges = {
  unrestrictedPlaybackQuality: boolean;
  bypassPlaybackFallback: boolean;
  bypassDownloadFallback: boolean;
  bypassDailyHardLimit: boolean;
  bypassDeviceQuota: boolean;
};

export type PublicUserPermissions = {
  policyRevision?: number;
  playEnabled?: boolean;
  downloadEnabled: boolean;
  modules?: Record<PermissionModuleKey, boolean>;
  vipPrivileges?: PublicVipPrivileges;
};

export type ResolvedUserPermissions = {
  policyRevision: number;
  playEnabled: boolean;
  downloadEnabled: boolean;
  modules: Record<PermissionModuleKey, boolean>;
  vipPrivileges: PublicVipPrivileges;
};

export type UserPermissionStats = {
  totalUsers: number;
  overrideCount: number;
  allowCount: number;
  denyCount: number;
  bannedCount?: number;
};

export type UserPermissionGlobalSummary = {
  downloadDefaultEnabled: boolean;
  stats: UserPermissionStats;
};

export type PermissionEffectiveSource = "banned" | "vip" | "allow" | "deny" | "default";

export type PermissionEffectiveState = {
  allowed: boolean;
  source: PermissionEffectiveSource;
};

export type StoredUserPermissionOverrides = {
  playMode: PermissionMode;
  downloadMode: PermissionMode;
  moduleModes: Partial<Record<PermissionModuleKey, Exclude<PermissionMode, "inherit">>>;
  remark: string;
  updatedAt: number | null;
};

export type AdminUserPermissionItem = {
  userId: string;
  username: string;
  nickname: string;
  email: string;
  phone: string | null;
  accountStatus: "active" | "banned";
  banExpiresAt: number | null;
  vipActive: boolean;
  vipLevel: number;
  playMode: PermissionMode;
  downloadMode: DownloadPermissionMode;
  moduleModes: Partial<Record<PermissionModuleKey, Exclude<PermissionMode, "inherit">>>;
  effectivePlay: PermissionEffectiveState;
  effectiveDownload: PermissionEffectiveState;
  effectiveDownloadEnabled: boolean;
  remark: string;
  updatedAt: number | null;
};

export type AdminUserPermissionDetail = AdminUserPermissionItem & {
  vipExpiresAt: number | null;
  effectiveModules: Record<PermissionModuleKey, PermissionEffectiveState>;
  imMuted: boolean;
  imMutedUntil: number | null;
  quotaOverrideEnabled: boolean;
};

export type ListAdminUserPermissionsParams = {
  keyword?: string;
  mode?: "all" | "override" | "allow" | "deny" | "inherit";
  effective?: "all" | "enabled" | "disabled";
  scope?: "all" | "override" | "allow" | "deny" | "banned";
  targetKey?: "all" | UserPermissionTargetKey;
  offset?: unknown;
  limit?: unknown;
};

const GLOBAL_DOWNLOAD_DEFAULT_KEY = "userPermission.downloadDefaultEnabled";

export function getGlobalDownloadDefaultEnabled(): boolean {
  return getAccessPolicyDefaults().core.download;
}

export async function setGlobalDownloadDefaultEnabled(enabled: boolean): Promise<boolean> {
  const defaults = getAccessPolicyDefaults();
  const next = {
    ...defaults,
    revision: defaults.revision + 1,
    core: { ...defaults.core, download: enabled },
  };
  await configManager.setMany([
    { key: "userPermission.defaults", value: next },
    { key: GLOBAL_DOWNLOAD_DEFAULT_KEY, value: enabled },
  ]);
  return getGlobalDownloadDefaultEnabled();
}

export function normalizeDownloadPermissionMode(raw: unknown): DownloadPermissionMode | null {
  return normalizePermissionMode(raw);
}

export function parseModuleModesJson(
  raw: string | null | undefined,
): Partial<Record<PermissionModuleKey, Exclude<PermissionMode, "inherit">>> {
  if (!raw || !raw.trim()) return {};
  try {
    const parsed = JSON.parse(raw) as unknown;
    if (!parsed || typeof parsed !== "object" || Array.isArray(parsed)) return {};
    const out: Partial<Record<PermissionModuleKey, Exclude<PermissionMode, "inherit">>> = {};
    for (const [key, val] of Object.entries(parsed as Record<string, unknown>)) {
      if (isPermissionModuleKey(key) && (val === "allow" || val === "deny")) {
        out[key] = val;
      }
    }
    return out;
  } catch {
    return {};
  }
}

export function computeEffectiveDownloadEnabled(
  mode: DownloadPermissionMode,
  globalDefault: boolean = getGlobalDownloadDefaultEnabled(),
  vipActive = false,
  vipPolicy: VipAccessPolicy = getVipAccessPolicy(),
): boolean {
  const base = mode === "allow" ? true : mode === "deny" ? false : globalDefault;
  return base || (vipActive && vipPolicy.allowOverrideUserPlaybackDownloadDeny);
}

function computeCoreEffective(
  banned: boolean,
  mode: PermissionMode,
  globalDefault: boolean,
  vipActive: boolean,
  vipPolicy: VipAccessPolicy,
): PermissionEffectiveState {
  if (banned) return { allowed: false, source: "banned" };
  const base = mode === "allow" ? true : mode === "deny" ? false : globalDefault;
  if (!base && vipActive && vipPolicy.allowOverrideUserPlaybackDownloadDeny) {
    return { allowed: true, source: "vip" };
  }
  return {
    allowed: base,
    source: mode === "inherit" ? "default" : mode,
  };
}

function computeModuleEffective(
  banned: boolean,
  mode: PermissionMode,
  globalDefault: boolean,
): PermissionEffectiveState {
  if (banned) return { allowed: false, source: "banned" };
  const allowed = mode === "allow" ? true : mode === "deny" ? false : globalDefault;
  return {
    allowed,
    source: mode === "inherit" ? "default" : mode,
  };
}

export function computeResolvedUserPermissions(params: {
  banned: boolean;
  vipActive: boolean;
  playMode: PermissionMode;
  downloadMode: PermissionMode;
  moduleModes: Partial<Record<PermissionModuleKey, Exclude<PermissionMode, "inherit">>>;
  defaults?: AccessPolicyDefaults;
  vipPolicy?: VipAccessPolicy;
}): ResolvedUserPermissions {
  const defaults = params.defaults ?? getAccessPolicyDefaults();
  const vipPolicy = params.vipPolicy ?? getVipAccessPolicy();
  const activeVip = !params.banned && params.vipActive;

  const playEff = computeCoreEffective(params.banned, params.playMode, defaults.core.play, activeVip, vipPolicy);
  const downloadEff = computeCoreEffective(
    params.banned,
    params.downloadMode,
    defaults.core.download,
    activeVip,
    vipPolicy,
  );

  const modules = {} as Record<PermissionModuleKey, boolean>;
  for (const key of PERMISSION_MODULE_KEYS) {
    const mode = params.moduleModes[key] ?? "inherit";
    modules[key] = computeModuleEffective(params.banned, mode, defaults.modules[key]).allowed;
  }

  return {
    policyRevision: defaults.revision + vipPolicy.revision,
    playEnabled: playEff.allowed,
    downloadEnabled: downloadEff.allowed,
    modules,
    vipPrivileges: {
      unrestrictedPlaybackQuality: activeVip && vipPolicy.allowUnrestrictedPlaybackQuality,
      bypassPlaybackFallback: activeVip && vipPolicy.allowBypassPlaybackFallback,
      bypassDownloadFallback: activeVip && vipPolicy.allowBypassDownloadFallback,
      bypassDailyHardLimit: activeVip && vipPolicy.allowBypassDailyHardLimit,
      bypassDeviceQuota: activeVip && vipPolicy.allowBypassDeviceQuota,
    },
  };
}

export async function readUserDownloadMode(
  userId: string,
  db: DbClient | DbTransaction = getAppDb(),
): Promise<DownloadPermissionMode> {
  const row = await db.queryOne<{ download_mode: string }>(
    "SELECT download_mode FROM user_permissions WHERE user_id = ?",
    [userId],
  );
  return normalizeDownloadPermissionMode(row?.download_mode) ?? "inherit";
}

export async function readUserPermissionOverrides(
  userId: string,
  db: DbClient | DbTransaction = getAppDb(),
): Promise<StoredUserPermissionOverrides> {
  const row = await db.queryOne<{
    play_mode: string | null;
    download_mode: string | null;
    module_modes_json: string | null;
    remark: string | null;
    updated_at: number | null;
  }>(
    "SELECT play_mode, download_mode, module_modes_json, remark, updated_at FROM user_permissions WHERE user_id = ?",
    [userId],
  );
  if (!row) {
    return {
      playMode: "inherit",
      downloadMode: "inherit",
      moduleModes: {},
      remark: "",
      updatedAt: null,
    };
  }
  return {
    playMode: normalizePermissionMode(row.play_mode) ?? "inherit",
    downloadMode: normalizePermissionMode(row.download_mode) ?? "inherit",
    moduleModes: parseModuleModesJson(row.module_modes_json),
    remark: row.remark ?? "",
    updatedAt: row.updated_at === null ? null : Number(row.updated_at),
  };
}

export async function resolveUserPermissions(
  userId: string | null,
  db: DbClient | DbTransaction = getAppDb(),
  nowMs = Date.now(),
): Promise<ResolvedUserPermissions> {
  const defaults = getAccessPolicyDefaults();
  const vipPolicy = getVipAccessPolicy();
  if (!userId) {
    return computeResolvedUserPermissions({
      banned: false,
      vipActive: false,
      playMode: "inherit",
      downloadMode: "inherit",
      moduleModes: {},
      defaults,
      vipPolicy,
    });
  }
  const row = await db.queryOne<{
    account_status: string | null;
    ban_expires_at: number | null;
    vip_enabled: number;
    vip_expires_at: number | null;
    play_mode: string | null;
    download_mode: string | null;
    module_modes_json: string | null;
  }>(
    `SELECT
       u.account_status,
       u.ban_expires_at,
       u.vip_enabled,
       u.vip_expires_at,
       p.play_mode,
       p.download_mode,
       p.module_modes_json
     FROM users u
     LEFT JOIN user_permissions p ON p.user_id = u.id
     WHERE u.id = ?`,
    [userId],
  );
  if (!row) {
    return computeResolvedUserPermissions({
      banned: false,
      vipActive: false,
      playMode: "inherit",
      downloadMode: "inherit",
      moduleModes: {},
      defaults,
      vipPolicy,
    });
  }
  const accountStatus = row.account_status === "banned" ? "banned" : "active";
  const banExpiresAt = row.ban_expires_at === null ? null : Number(row.ban_expires_at);
  const banned = isAccountBanned({ accountStatus, banExpiresAt }, nowMs);
  const vipExpiresAt = row.vip_expires_at === null ? null : Number(row.vip_expires_at);
  const vipActive = Boolean(Number(row.vip_enabled)) && vipExpiresAt !== null && vipExpiresAt > nowMs;

  return computeResolvedUserPermissions({
    banned,
    vipActive,
    playMode: normalizePermissionMode(row.play_mode) ?? "inherit",
    downloadMode: normalizePermissionMode(row.download_mode) ?? "inherit",
    moduleModes: parseModuleModesJson(row.module_modes_json),
    defaults,
    vipPolicy,
  });
}

export async function getUserPermissionStats(
  db: DbClient | DbTransaction = getAppDb(),
): Promise<UserPermissionStats> {
  const nowMs = Date.now();
  const [userRow, bannedRow, permRows] = await Promise.all([
    db.queryOne<{ total_users: number }>("SELECT COUNT(*) AS total_users FROM users"),
    db.queryOne<{ banned_count: number }>(
      "SELECT COUNT(*) AS banned_count FROM users WHERE account_status = 'banned' AND (ban_expires_at IS NULL OR ban_expires_at > ?)",
      [nowMs],
    ),
    db.query<{ play_mode: string; download_mode: string; module_modes_json: string }>(
      "SELECT play_mode, download_mode, module_modes_json FROM user_permissions",
    ),
  ]);
  let overrideCount = 0;
  let allowCount = 0;
  let denyCount = 0;
  for (const row of permRows) {
    const play = normalizePermissionMode(row.play_mode) ?? "inherit";
    const download = normalizePermissionMode(row.download_mode) ?? "inherit";
    const modules = parseModuleModesJson(row.module_modes_json);
    const allModes: PermissionMode[] = [play, download, ...Object.values(modules)];
    const hasOverride = allModes.some((m) => m !== "inherit");
    if (hasOverride) overrideCount += 1;
    for (const m of allModes) {
      if (m === "allow") allowCount += 1;
      else if (m === "deny") denyCount += 1;
    }
  }
  return {
    totalUsers: Number(userRow?.total_users) || 0,
    overrideCount,
    allowCount,
    denyCount,
    bannedCount: Number(bannedRow?.banned_count) || 0,
  };
}

type AdminPermissionJoinRow = {
  user_id: string;
  username: string;
  display_name: string | null;
  email: string;
  phone: string | null;
  account_status: string | null;
  ban_expires_at: number | null;
  vip_enabled: number;
  vip_expires_at: number | null;
  vip_level: number;
  play_mode: string | null;
  download_mode: string | null;
  module_modes_json: string | null;
  remark: string | null;
  updated_at: number | null;
};

function mapJoinRowToItem(
  row: AdminPermissionJoinRow,
  defaults: AccessPolicyDefaults,
  vipPolicy: VipAccessPolicy,
  nowMs: number,
): AdminUserPermissionItem {
  const accountStatus = row.account_status === "banned" ? "banned" : "active";
  const banExpiresAt = row.ban_expires_at === null ? null : Number(row.ban_expires_at);
  const banned = isAccountBanned({ accountStatus, banExpiresAt }, nowMs);
  const vipExpiresAt = row.vip_expires_at === null ? null : Number(row.vip_expires_at);
  const vipActive = Boolean(Number(row.vip_enabled)) && vipExpiresAt !== null && vipExpiresAt > nowMs;
  const playMode = normalizePermissionMode(row.play_mode) ?? "inherit";
  const downloadMode = normalizePermissionMode(row.download_mode) ?? "inherit";
  const moduleModes = parseModuleModesJson(row.module_modes_json);
  const hasAnyOverride = playMode !== "inherit" || downloadMode !== "inherit" || Object.keys(moduleModes).length > 0;

  const effectivePlay = computeCoreEffective(banned, playMode, defaults.core.play, !banned && vipActive, vipPolicy);
  const effectiveDownload = computeCoreEffective(
    banned,
    downloadMode,
    defaults.core.download,
    !banned && vipActive,
    vipPolicy,
  );

  return {
    userId: row.user_id,
    username: row.username,
    nickname: row.display_name?.trim() || row.username,
    email: row.email,
    phone: row.phone ?? null,
    accountStatus: banned ? "banned" : "active",
    banExpiresAt: banned ? banExpiresAt : null,
    vipActive,
    vipLevel: Math.max(1, Number(row.vip_level) || 1),
    playMode,
    downloadMode,
    moduleModes,
    effectivePlay,
    effectiveDownload,
    effectiveDownloadEnabled: effectiveDownload.allowed,
    remark: hasAnyOverride ? (row.remark ?? "") : "",
    updatedAt: hasAnyOverride && row.updated_at !== null ? Number(row.updated_at) : null,
  };
}

function matchesTargetMode(item: AdminUserPermissionItem, key: UserPermissionTargetKey): PermissionMode {
  if (key === "play") return item.playMode;
  if (key === "download") return item.downloadMode;
  return item.moduleModes[key] ?? "inherit";
}

export async function listAdminUserPermissions(
  params: ListAdminUserPermissionsParams,
  db: DbClient | DbTransaction = getAppDb(),
): Promise<PaginatedListData<AdminUserPermissionItem>> {
  const { offset, limit } = normalizePagination(params.offset, params.limit, {
    defaultLimit: 20,
    maxLimit: 100,
  });
  const defaults = getAccessPolicyDefaults();
  const vipPolicy = getVipAccessPolicy();
  const nowMs = Date.now();
  const where: string[] = [];
  const args: Array<string | number> = [];

  const keyword = params.keyword?.trim();
  if (keyword) {
    const like = `%${keyword}%`;
    where.push(
      "(u.id LIKE ? OR u.username LIKE ? OR COALESCE(u.display_name, '') LIKE ? OR u.email LIKE ? OR COALESCE(u.phone, '') LIKE ?)",
    );
    args.push(like, like, like, like, like);
  }

  if (params.scope === "banned") {
    where.push("u.account_status = 'banned' AND (u.ban_expires_at IS NULL OR u.ban_expires_at > ?)");
    args.push(nowMs);
  } else if (params.scope === "override") {
    where.push("p.user_id IS NOT NULL");
  }

  const whereClause = where.length ? `WHERE ${where.join(" AND ")}` : "";
  const fromClause = "FROM users u LEFT JOIN user_permissions p ON p.user_id = u.id";
  const rows = await db.query<AdminPermissionJoinRow>(
    `SELECT
       u.id AS user_id,
       u.username,
       u.display_name,
       u.email,
       u.phone,
       u.account_status,
       u.ban_expires_at,
       u.vip_enabled,
       u.vip_expires_at,
       u.vip_level,
       p.play_mode,
       p.download_mode,
       p.module_modes_json,
       p.remark,
       p.updated_at
     ${fromClause}
     ${whereClause}
     ORDER BY CASE WHEN p.user_id IS NOT NULL THEN 0 ELSE 1 END ASC,
              COALESCE(p.updated_at, 0) DESC,
              u.created_at DESC`,
    args,
  );

  let mapped = rows.map((row) => mapJoinRowToItem(row, defaults, vipPolicy, nowMs));

  // 兼容旧版下载权限筛选参数
  if (params.mode && params.mode !== "all") {
    mapped = mapped.filter((item) => {
      if (params.mode === "override") return item.downloadMode !== "inherit";
      return item.downloadMode === params.mode;
    });
  }
  if (params.effective === "enabled") {
    mapped = mapped.filter((item) => item.effectiveDownloadEnabled);
  } else if (params.effective === "disabled") {
    mapped = mapped.filter((item) => !item.effectiveDownloadEnabled);
  }

  // 新版多维筛选
  if (params.scope === "allow") {
    mapped = mapped.filter(
      (item) =>
        item.playMode === "allow" ||
        item.downloadMode === "allow" ||
        Object.values(item.moduleModes).includes("allow"),
    );
  } else if (params.scope === "deny") {
    mapped = mapped.filter(
      (item) =>
        item.playMode === "deny" ||
        item.downloadMode === "deny" ||
        Object.values(item.moduleModes).includes("deny"),
    );
  } else if (params.scope === "override") {
    mapped = mapped.filter(
      (item) =>
        item.playMode !== "inherit" ||
        item.downloadMode !== "inherit" ||
        Object.keys(item.moduleModes).length > 0,
    );
  }

  if (params.targetKey && params.targetKey !== "all") {
    const key = params.targetKey;
    mapped = mapped.filter((item) => matchesTargetMode(item, key) !== "inherit");
  }

  const total = mapped.length;
  const pageItems = mapped.slice(offset, offset + limit);
  return buildPaginatedList(pageItems, total, offset, limit);
}

export async function readAdminUserPermissionDetail(
  userId: string,
  db: DbClient | DbTransaction = getAppDb(),
): Promise<AdminUserPermissionDetail | null> {
  const nowMs = Date.now();
  const row = await db.queryOne<AdminPermissionJoinRow>(
    `SELECT
       u.id AS user_id,
       u.username,
       u.display_name,
       u.email,
       u.phone,
       u.account_status,
       u.ban_expires_at,
       u.vip_enabled,
       u.vip_expires_at,
       u.vip_level,
       p.play_mode,
       p.download_mode,
       p.module_modes_json,
       p.remark,
       p.updated_at
     FROM users u
     LEFT JOIN user_permissions p ON p.user_id = u.id
     WHERE u.id = ?`,
    [userId],
  );
  if (!row) return null;

  const defaults = getAccessPolicyDefaults();
  const vipPolicy = getVipAccessPolicy();
  const base = mapJoinRowToItem(row, defaults, vipPolicy, nowMs);
  const banned = base.accountStatus === "banned";

  const effectiveModules = {} as Record<PermissionModuleKey, PermissionEffectiveState>;
  for (const key of PERMISSION_MODULE_KEYS) {
    const mode = base.moduleModes[key] ?? "inherit";
    effectiveModules[key] = computeModuleEffective(banned, mode, defaults.modules[key]);
  }

  const [muteRow, quotaRow] = await Promise.all([
    db
      .queryOne<{ muted_until: number | null }>(
        "SELECT muted_until FROM im_user_mutes WHERE user_id = ?",
        [userId],
      )
      .catch(() => null),
    db
      .queryOne<{ override_enabled: number }>(
        "SELECT override_enabled FROM song_download_quota_states WHERE subject_type = 'user' AND subject_key = ?",
        [userId],
      )
      .catch(() => null),
  ]);

  const imMutedUntil = muteRow ? (muteRow.muted_until === null ? null : Number(muteRow.muted_until)) : null;
  const imMuted = Boolean(muteRow && (imMutedUntil === null || imMutedUntil > nowMs));

  return {
    ...base,
    vipExpiresAt: row.vip_expires_at === null ? null : Number(row.vip_expires_at),
    effectiveModules,
    imMuted,
    imMutedUntil: imMuted ? imMutedUntil : null,
    quotaOverrideEnabled: Boolean(quotaRow && Number(quotaRow.override_enabled)),
  };
}

async function applyUserPermissionBundleInTx(
  tx: DbTransaction,
  params: {
    userId: string;
    playMode: PermissionMode;
    downloadMode: PermissionMode;
    moduleModes: Partial<Record<PermissionModuleKey, Exclude<PermissionMode, "inherit">>>;
    remark: string;
    nowMs: number;
  },
): Promise<void> {
  const cleanModules: Partial<Record<PermissionModuleKey, Exclude<PermissionMode, "inherit">>> = {};
  for (const key of PERMISSION_MODULE_KEYS) {
    const val = params.moduleModes[key];
    if (val === "allow" || val === "deny") {
      cleanModules[key] = val;
    }
  }
  const hasAnyOverride =
    params.playMode !== "inherit" ||
    params.downloadMode !== "inherit" ||
    Object.keys(cleanModules).length > 0;

  if (!hasAnyOverride) {
    await tx.execute("DELETE FROM user_permissions WHERE user_id = ?", [params.userId]);
    return;
  }

  const moduleJson = JSON.stringify(cleanModules);
  const sql =
    tx.dialect === "mysql"
      ? `INSERT INTO user_permissions (user_id, download_mode, play_mode, module_modes_json, remark, updated_at)
         VALUES (?, ?, ?, ?, ?, ?)
         ON DUPLICATE KEY UPDATE
           download_mode = VALUES(download_mode),
           play_mode = VALUES(play_mode),
           module_modes_json = VALUES(module_modes_json),
           remark = VALUES(remark),
           updated_at = VALUES(updated_at)`
      : `INSERT INTO user_permissions (user_id, download_mode, play_mode, module_modes_json, remark, updated_at)
         VALUES (?, ?, ?, ?, ?, ?)
         ON CONFLICT(user_id) DO UPDATE SET
           download_mode = excluded.download_mode,
           play_mode = excluded.play_mode,
           module_modes_json = excluded.module_modes_json,
           remark = excluded.remark,
           updated_at = excluded.updated_at`;
  await tx.execute(sql, [
    params.userId,
    params.downloadMode,
    params.playMode,
    moduleJson,
    params.remark,
    params.nowMs,
  ]);
}

export async function saveUserPermissionBundle(params: {
  userId: string;
  playMode: PermissionMode;
  downloadMode: PermissionMode;
  moduleModes: Partial<Record<PermissionModuleKey, Exclude<PermissionMode, "inherit">>>;
  remark?: string;
}): Promise<boolean> {
  const nowMs = Date.now();
  return getAppDb().transaction(async (tx) => {
    const user = await tx.queryOne<{ id: string }>("SELECT id FROM users WHERE id = ?", [params.userId]);
    if (!user) return false;
    await applyUserPermissionBundleInTx(tx, {
      userId: params.userId,
      playMode: params.playMode,
      downloadMode: params.downloadMode,
      moduleModes: params.moduleModes,
      remark: params.remark ?? "",
      nowMs,
    });
    return true;
  });
}

export async function setUserDownloadPermission(params: {
  userId: string;
  downloadMode: DownloadPermissionMode;
  remark?: string;
}): Promise<boolean> {
  const nowMs = Date.now();
  return getAppDb().transaction(async (tx) => {
    const user = await tx.queryOne<{ id: string }>("SELECT id FROM users WHERE id = ?", [params.userId]);
    if (!user) return false;
    const current = await readUserPermissionOverrides(params.userId, tx);
    await applyUserPermissionBundleInTx(tx, {
      userId: params.userId,
      playMode: current.playMode,
      downloadMode: params.downloadMode,
      moduleModes: current.moduleModes,
      remark: params.remark !== undefined ? params.remark : current.remark,
      nowMs,
    });
    return true;
  });
}

export async function batchSetUserPermissionTarget(params: {
  userIds: string[];
  targetKey: UserPermissionTargetKey;
  mode: PermissionMode;
  remark?: string;
}): Promise<{ updatedCount: number; skippedIds: string[] }> {
  const uniqueIds = [...new Set(params.userIds.map((id) => id.trim()).filter(Boolean))];
  if (!uniqueIds.length) {
    return { updatedCount: 0, skippedIds: [] };
  }
  const nowMs = Date.now();
  return getAppDb().transaction(async (tx) => {
    const placeholders = uniqueIds.map(() => "?").join(", ");
    const existingRows = await tx.query<{ id: string }>(
      `SELECT id FROM users WHERE id IN (${placeholders})`,
      uniqueIds,
    );
    const existingSet = new Set(existingRows.map((row) => row.id));
    const skippedIds: string[] = [];
    let updatedCount = 0;

    for (const id of uniqueIds) {
      if (!existingSet.has(id)) {
        skippedIds.push(id);
        continue;
      }
      const current = await readUserPermissionOverrides(id, tx);
      let playMode = current.playMode;
      let downloadMode = current.downloadMode;
      const moduleModes = { ...current.moduleModes };

      if (params.targetKey === "play") {
        playMode = params.mode;
      } else if (params.targetKey === "download") {
        downloadMode = params.mode;
      } else if (params.mode === "inherit") {
        delete moduleModes[params.targetKey];
      } else {
        moduleModes[params.targetKey] = params.mode;
      }

      await applyUserPermissionBundleInTx(tx, {
        userId: id,
        playMode,
        downloadMode,
        moduleModes,
        remark: params.remark !== undefined && params.remark !== "" ? params.remark : current.remark,
        nowMs,
      });
      updatedCount += 1;
    }
    return { updatedCount, skippedIds };
  });
}

export async function batchSetUserDownloadPermissions(params: {
  userIds: string[];
  downloadMode: DownloadPermissionMode;
  remark?: string;
}): Promise<{ updatedCount: number; skippedIds: string[] }> {
  return batchSetUserPermissionTarget({
    userIds: params.userIds,
    targetKey: "download",
    mode: params.downloadMode,
    remark: params.remark,
  });
}

export async function deleteUserPermissionInTx(tx: DbTransaction, userId: string): Promise<void> {
  await tx.execute("DELETE FROM user_permissions WHERE user_id = ?", [userId]);
}
