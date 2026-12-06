import { configManager } from "../config/configManager";
import type { PaginatedListData } from "../types/response";
import { buildPaginatedList, normalizePagination } from "../utils/pagination";
import { getAppDb } from "./appDb";
import type { DbClient, DbTransaction } from "./core/types";

export type DownloadPermissionMode = "inherit" | "allow" | "deny";

export type PublicUserPermissions = {
  downloadEnabled: boolean;
};

export type UserPermissionStats = {
  totalUsers: number;
  overrideCount: number;
  allowCount: number;
  denyCount: number;
};

export type UserPermissionGlobalSummary = {
  downloadDefaultEnabled: boolean;
  stats: UserPermissionStats;
};

export type AdminUserPermissionItem = {
  userId: string;
  username: string;
  email: string;
  phone: string | null;
  vipActive: boolean;
  vipLevel: number;
  downloadMode: DownloadPermissionMode;
  effectiveDownloadEnabled: boolean;
  remark: string;
  updatedAt: number | null;
};

export type ListAdminUserPermissionsParams = {
  keyword?: string;
  mode?: "all" | "override" | "allow" | "deny" | "inherit";
  effective?: "all" | "enabled" | "disabled";
  offset?: unknown;
  limit?: unknown;
};

const GLOBAL_DOWNLOAD_DEFAULT_KEY = "userPermission.downloadDefaultEnabled";

export function getGlobalDownloadDefaultEnabled(): boolean {
  return configManager.get<boolean>(GLOBAL_DOWNLOAD_DEFAULT_KEY, true);
}

export async function setGlobalDownloadDefaultEnabled(enabled: boolean): Promise<boolean> {
  await configManager.set(GLOBAL_DOWNLOAD_DEFAULT_KEY, enabled);
  return getGlobalDownloadDefaultEnabled();
}

export function normalizeDownloadPermissionMode(raw: unknown): DownloadPermissionMode | null {
  if (raw === "inherit" || raw === "allow" || raw === "deny") return raw;
  return null;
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

export function computeEffectiveDownloadEnabled(
  mode: DownloadPermissionMode,
  globalDefault: boolean = getGlobalDownloadDefaultEnabled(),
): boolean {
  if (mode === "allow") return true;
  if (mode === "deny") return false;
  return globalDefault;
}

export async function resolveUserPermissions(
  userId: string | null,
  db: DbClient | DbTransaction = getAppDb(),
): Promise<PublicUserPermissions> {
  const globalDefault = getGlobalDownloadDefaultEnabled();
  if (!userId) {
    return { downloadEnabled: globalDefault };
  }
  const mode = await readUserDownloadMode(userId, db);
  return {
    downloadEnabled: computeEffectiveDownloadEnabled(mode, globalDefault),
  };
}

export async function getUserPermissionStats(
  db: DbClient | DbTransaction = getAppDb(),
): Promise<UserPermissionStats> {
  const [userRow, permRow] = await Promise.all([
    db.queryOne<{ total_users: number }>("SELECT COUNT(*) AS total_users FROM users"),
    db.queryOne<{ allow_count: number; deny_count: number }>(
      `SELECT
         SUM(CASE WHEN download_mode = 'allow' THEN 1 ELSE 0 END) AS allow_count,
         SUM(CASE WHEN download_mode = 'deny' THEN 1 ELSE 0 END) AS deny_count
       FROM user_permissions
       WHERE download_mode IN ('allow', 'deny')`,
    ),
  ]);
  const allowCount = Number(permRow?.allow_count) || 0;
  const denyCount = Number(permRow?.deny_count) || 0;
  return {
    totalUsers: Number(userRow?.total_users) || 0,
    overrideCount: allowCount + denyCount,
    allowCount,
    denyCount,
  };
}

type AdminPermissionJoinRow = {
  user_id: string;
  username: string;
  email: string;
  phone: string | null;
  vip_enabled: number;
  vip_expires_at: number | null;
  vip_level: number;
  download_mode: string | null;
  remark: string | null;
  updated_at: number | null;
};

export async function listAdminUserPermissions(
  params: ListAdminUserPermissionsParams,
  db: DbClient | DbTransaction = getAppDb(),
): Promise<PaginatedListData<AdminUserPermissionItem>> {
  const { offset, limit } = normalizePagination(params.offset, params.limit, {
    defaultLimit: 20,
    maxLimit: 100,
  });
  const globalDefault = getGlobalDownloadDefaultEnabled();
  const where: string[] = [];
  const args: Array<string | number> = [];

  const keyword = params.keyword?.trim();
  if (keyword) {
    const like = `%${keyword}%`;
    where.push("(u.id LIKE ? OR u.username LIKE ? OR COALESCE(u.display_name, '') LIKE ? OR u.email LIKE ? OR COALESCE(u.phone, '') LIKE ?)");
    args.push(like, like, like, like, like);
  }

  if (params.mode === "override") {
    where.push("p.download_mode IN ('allow', 'deny')");
  } else if (params.mode === "allow") {
    where.push("p.download_mode = 'allow'");
  } else if (params.mode === "deny") {
    where.push("p.download_mode = 'deny'");
  } else if (params.mode === "inherit") {
    where.push("(p.download_mode IS NULL OR p.download_mode = 'inherit')");
  }

  if (params.effective === "enabled") {
    where.push(
      globalDefault
        ? "(p.download_mode IS NULL OR p.download_mode IN ('inherit', 'allow'))"
        : "p.download_mode = 'allow'",
    );
  } else if (params.effective === "disabled") {
    where.push(
      globalDefault
        ? "p.download_mode = 'deny'"
        : "(p.download_mode IS NULL OR p.download_mode IN ('inherit', 'deny'))",
    );
  }

  const whereClause = where.length ? `WHERE ${where.join(" AND ")}` : "";
  const fromClause = "FROM users u LEFT JOIN user_permissions p ON p.user_id = u.id";
  const countRow = await db.queryOne<{ total: number }>(
    `SELECT COUNT(*) AS total ${fromClause} ${whereClause}`,
    args,
  );
  const rows = await db.query<AdminPermissionJoinRow>(
    `SELECT
       u.id AS user_id,
       u.username,
       u.email,
       u.phone,
       u.vip_enabled,
       u.vip_expires_at,
       u.vip_level,
       p.download_mode,
       p.remark,
       p.updated_at
     ${fromClause}
     ${whereClause}
     ORDER BY CASE WHEN p.download_mode IN ('allow', 'deny') THEN 0 ELSE 1 END ASC,
              COALESCE(p.updated_at, 0) DESC,
              u.created_at DESC
     LIMIT ? OFFSET ?`,
    [...args, limit, offset],
  );

  const nowMs = Date.now();
  const list: AdminUserPermissionItem[] = rows.map((row) => {
    const mode = normalizeDownloadPermissionMode(row.download_mode) ?? "inherit";
    const vipExpiresAt = row.vip_expires_at === null ? null : Number(row.vip_expires_at);
    const vipActive = Boolean(Number(row.vip_enabled)) && vipExpiresAt !== null && vipExpiresAt > nowMs;
    return {
      userId: row.user_id,
      username: row.username,
      email: row.email,
      phone: row.phone ?? null,
      vipActive,
      vipLevel: Math.max(1, Number(row.vip_level) || 1),
      downloadMode: mode,
      effectiveDownloadEnabled: computeEffectiveDownloadEnabled(mode, globalDefault),
      remark: mode === "inherit" ? "" : (row.remark ?? ""),
      updatedAt: mode === "inherit" || row.updated_at === null ? null : Number(row.updated_at),
    };
  });

  return buildPaginatedList(list, countRow?.total ?? 0, offset, limit);
}

async function applyUserPermissionInTx(
  tx: DbTransaction,
  userId: string,
  downloadMode: DownloadPermissionMode,
  remark: string,
  nowMs: number,
): Promise<void> {
  if (downloadMode === "inherit") {
    await tx.execute("DELETE FROM user_permissions WHERE user_id = ?", [userId]);
    return;
  }
  const sql =
    tx.dialect === "mysql"
      ? `INSERT INTO user_permissions (user_id, download_mode, remark, updated_at)
         VALUES (?, ?, ?, ?)
         ON DUPLICATE KEY UPDATE
           download_mode = VALUES(download_mode),
           remark = VALUES(remark),
           updated_at = VALUES(updated_at)`
      : `INSERT INTO user_permissions (user_id, download_mode, remark, updated_at)
         VALUES (?, ?, ?, ?)
         ON CONFLICT(user_id) DO UPDATE SET
           download_mode = excluded.download_mode,
           remark = excluded.remark,
           updated_at = excluded.updated_at`;
  await tx.execute(sql, [userId, downloadMode, remark, nowMs]);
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
    await applyUserPermissionInTx(tx, params.userId, params.downloadMode, params.remark ?? "", nowMs);
    return true;
  });
}

export async function batchSetUserDownloadPermissions(params: {
  userIds: string[];
  downloadMode: DownloadPermissionMode;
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
      await applyUserPermissionInTx(tx, id, params.downloadMode, params.remark ?? "", nowMs);
      updatedCount++;
    }
    return { updatedCount, skippedIds };
  });
}

export async function deleteUserPermissionInTx(tx: DbTransaction, userId: string): Promise<void> {
  await tx.execute("DELETE FROM user_permissions WHERE user_id = ?", [userId]);
}
