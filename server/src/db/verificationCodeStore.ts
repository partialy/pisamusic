import { randomUUID } from "node:crypto";
import type { PaginatedListData } from "../types/response";
import { buildPaginatedList, normalizePagination } from "../utils/pagination";
import { getAppDb } from "./appDb";
import type { DbTransaction } from "./core/types";
import { toPublicUser, type PublicUser } from "./userStore";

export type VerificationCodeChannel = "email" | "phone";
export type VerificationCodePurpose = "register" | "login" | "profile_email" | "profile_phone" | "reset_password";
export type VerificationCodeStatus = "sent" | "verified" | "expired" | "failed";

export type VerificationCodeRecord = {
  id: string;
  channel: VerificationCodeChannel;
  target: string;
  purpose: VerificationCodePurpose;
  code: string;
  userId: string | null;
  user: PublicUser | null;
  deviceId: string;
  clientIp: string;
  userAgent: string;
  status: VerificationCodeStatus;
  errorMessage: string;
  createdAt: number;
  expiresAt: number;
  verifiedAt: number | null;
};

export type InsertVerificationCodeInput = {
  id?: string;
  channel: VerificationCodeChannel;
  target: string;
  purpose: VerificationCodePurpose;
  code: string;
  userId?: string | null;
  deviceId?: string;
  clientIp?: string;
  userAgent?: string;
  status?: VerificationCodeStatus;
  errorMessage?: string;
  createdAt?: number;
  expiresAt: number;
};

export type VerificationCodeQuery = {
  channel?: string;
  purpose?: string;
  status?: string;
  keyword?: string;
  offset?: unknown;
  limit?: unknown;
};

export type VerificationCodePage = PaginatedListData<VerificationCodeRecord>;

type VerificationCodeRow = {
  id: string;
  channel: VerificationCodeChannel;
  target: string;
  purpose: VerificationCodePurpose;
  code: string;
  user_id: string | null;
  device_id: string;
  client_ip: string;
  user_agent: string;
  status: VerificationCodeStatus;
  error_message: string;
  created_at: number;
  expires_at: number;
  verified_at: number | null;
  // user join fields
  u_email: string | null;
  u_phone: string | null;
  u_username: string | null;
  u_display_name: string | null;
  u_avatar: string | null;
  u_avatar_key: string | null;
  u_vip_enabled: number | null;
  u_vip_expires_at: number | null;
  u_sync_version: number | null;
  u_created_at: number | null;
  u_updated_at: number | null;
  u_last_login_at: number | null;
};

function normalizeText(value: unknown, max = 256): string {
  return typeof value === "string" ? value.trim().slice(0, max) : "";
}

function mapRowToRecord(row: VerificationCodeRow): VerificationCodeRecord {
  let user: PublicUser | null = null;
  if (row.user_id && row.u_username) {
    const userRecord: Parameters<typeof toPublicUser>[0] = {
      id: row.user_id,
      email: row.u_email || "",
      phone: row.u_phone || null,
      username: row.u_username,
      nickname: row.u_display_name?.trim() || row.u_username,
      passwordHash: "",
      avatar: row.u_avatar || "",
      avatarKey: (row.u_avatar_key as any) || "default",
      vipEnabled: row.u_vip_enabled === 1,
      vipExpiresAt: row.u_vip_expires_at,
      vipLevel: 1,
      syncVersion: row.u_sync_version || 0,
      createdAt: row.u_created_at || 0,
      updatedAt: row.u_updated_at || 0,
      lastLoginAt: row.u_last_login_at,
    };
    user = toPublicUser(userRecord);
  }

  // 计算动态状态：如果是 sent 且已经过了 expires_at，则视为 expired
  let status = row.status;
  if (status === "sent" && row.expires_at <= Date.now()) {
    status = "expired";
  }

  return {
    id: row.id,
    channel: row.channel,
    target: row.target,
    purpose: row.purpose,
    code: row.code,
    userId: row.user_id,
    user,
    deviceId: row.device_id,
    clientIp: row.client_ip,
    userAgent: row.user_agent,
    status,
    errorMessage: row.error_message,
    createdAt: row.created_at,
    expiresAt: row.expires_at,
    verifiedAt: row.verified_at,
  };
}

export async function insertVerificationCodeRecord(input: InsertVerificationCodeInput): Promise<string> {
  const db = getAppDb();
  const id = input.id || randomUUID();
  const now = input.createdAt || Date.now();
  const status = input.status || "sent";
  const errorMessage = input.errorMessage || "";
  const deviceId = normalizeText(input.deviceId, 128);
  const clientIp = normalizeText(input.clientIp, 64);
  const userAgent = normalizeText(input.userAgent, 512);
  const userId = input.userId || null;

  (await db.execute(`INSERT INTO verification_code_records (
      id, channel, target, purpose, code, user_id, device_id, client_ip, user_agent,
      status, error_message, created_at, expires_at, verified_at
    ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, NULL)`, [id, input.channel, input.target, input.purpose, input.code, userId, deviceId, clientIp, userAgent, status, errorMessage, now, input.expiresAt]));
  return id;
}

/** 仅按实际已消费的发送记录 ID 回填，不按联系人推断归属。 */
export async function associateConsumedVerificationCode(
  recordId: string, userId: string, deviceId?: string, db: DbTransaction = getAppDb(),
): Promise<void> {
  await db.execute("UPDATE verification_code_records SET user_id=?, device_id=COALESCE(NULLIF(?, ''), device_id) WHERE id=? AND status='verified'", [
    userId, normalizeText(deviceId, 128), recordId,
  ]);
}

export async function markVerificationCodeVerified(
  channel: VerificationCodeChannel,
  target: string,
  purpose: VerificationCodePurpose,
  code: string,
): Promise<boolean> {
  const db = getAppDb();
  const now = Date.now();
  // 查找最近一条未过期且状态为 sent 的匹配记录
  const row = (await db.queryOne(`SELECT id FROM verification_code_records
     WHERE channel = ? AND target = ? AND purpose = ? AND code = ? AND status = 'sent' AND expires_at > ?
     ORDER BY created_at DESC LIMIT 1`, [channel, target, purpose, code, now])) as { id: string } | undefined;

  if (!row) return false;

  const result = (await db.execute(`UPDATE verification_code_records
     SET status = 'verified', verified_at = ?
     WHERE id = ?`, [now, row.id]));

  return result.affectedRows > 0;
}

export async function listVerificationCodeRecords(query: VerificationCodeQuery): Promise<VerificationCodePage> {
  const db = getAppDb();
  const { offset, limit } = normalizePagination(query.offset, query.limit);

  const conditions: string[] = [];
  const params: (string | number)[] = [];

  if (query.channel && query.channel !== "all") {
    conditions.push("v.channel = ?");
    params.push(query.channel);
  }

  if (query.purpose && query.purpose !== "all") {
    conditions.push("v.purpose = ?");
    params.push(query.purpose);
  }

  if (query.status && query.status !== "all") {
    const now = Date.now();
    if (query.status === "verified") {
      conditions.push("v.status = 'verified'");
    } else if (query.status === "failed") {
      conditions.push("v.status = 'failed'");
    } else if (query.status === "expired") {
      conditions.push("(v.status = 'expired' OR (v.status = 'sent' AND v.expires_at <= ?))");
      params.push(now);
    } else if (query.status === "sent") {
      conditions.push("v.status = 'sent' AND v.expires_at > ?");
      params.push(now);
    }
  }

  if (query.keyword) {
    const term = `%${query.keyword.trim()}%`;
    conditions.push(
      "(v.target LIKE ? OR v.device_id LIKE ? OR v.client_ip LIKE ? OR u.username LIKE ? OR COALESCE(u.display_name, '') LIKE ? OR u.id LIKE ?)",
    );
    params.push(term, term, term, term, term, term);
  }

  const whereSql = conditions.length > 0 ? `WHERE ${conditions.join(" AND ")}` : "";

  const countRow = (await db.queryOne(`SELECT COUNT(*) AS total
     FROM verification_code_records v
     LEFT JOIN users u ON u.id = v.user_id
     ${whereSql}`, [...params])) as { total: number };

  const rows = (await db.query(`SELECT
       v.*,
       u.email AS u_email, u.phone AS u_phone, u.username AS u_username, u.display_name AS u_display_name,
       u.avatar AS u_avatar, u.avatar_key AS u_avatar_key,
       u.vip_enabled AS u_vip_enabled, u.vip_expires_at AS u_vip_expires_at,
       u.sync_version AS u_sync_version, u.created_at AS u_created_at,
       u.updated_at AS u_updated_at, u.last_login_at AS u_last_login_at
     FROM verification_code_records v
     LEFT JOIN users u ON u.id = v.user_id
     ${whereSql}
     ORDER BY v.created_at DESC
     LIMIT ? OFFSET ?`, [...params, limit, offset])) as VerificationCodeRow[];

  return buildPaginatedList(rows.map(mapRowToRecord), countRow.total, offset, limit);
}

export async function deleteVerificationCodeRecord(id: string): Promise<boolean> {
  const result = (await getAppDb().execute("DELETE FROM verification_code_records WHERE id = ?", [id]));
  return result.affectedRows > 0;
}
