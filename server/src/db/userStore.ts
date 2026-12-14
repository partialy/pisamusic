import { defaultAccountAvatarUrl } from "../services/defaultAccountAvatarService";
import { randomUUID } from "node:crypto";
import { type DbClient as DatabaseSync, type DbTransaction } from "./core/types";
import { getAppDb } from "./appDb";
import { buildUrl, isAccountAvatarObjectKey } from "../services/qiniuReleaseFiles";
import {
  USERNAME_DAILY_CHANGE_LIMIT,
  UsernameChangeLimitError,
  UsernameConflictError,
  computeUsernameChangesRemaining,
  type AccountGender,
  type AccountProfile,
  type AccountRestriction,
} from "../services/userAccountPolicy";
import { getBeijingPeriodKeys } from "../utils/beijingTime";
import type { ContributorGrowth } from "./musicContributorGrowthStore";
import { readContributorIdentity } from "./musicContributorStore";
import { recordUserDailyActivity } from "./analyticsStore";

export type UserRecord = AccountProfile & AccountRestriction & {
  id: string;
  email: string;
  phone: string | null;
  username: string;
  nickname: string;
  passwordHash: string;
  avatar: string;
  avatarKey: string;
  vipEnabled: boolean;
  vipExpiresAt: number | null;
  vipLevel: number;
  isContributor?: boolean;
  syncVersion: number;
  createdAt: number;
  updatedAt: number;
  lastLoginAt: number | null;
  usernameChangeDay: string | null;
  usernameChangeCount: number;
};

export type PublicUser = {
  id: string;
  /** 未绑定邮箱时为空字符串，保持旧客户端字段类型兼容。 */
  email: string;
  phone?: string | null;
  username: string;
  nickname: string;
  avatar: string;
  avatarKey: string;
  avatarUrl: string;
  vip: boolean;
  vipExpiresAt: number | null;
  vipLevel: number;
  isContributor: boolean;
  createdAt: number;
  lastLoginAt: number | null;
};

export type OwnAccountUser = PublicUser & AccountProfile & {
  contributorGrowth?: ContributorGrowth | null;
  usernameChangesRemainingToday: number;
};

export type CreateUserInput = {
  email: string;
  phone?: string | null;
  username: string;
  nickname?: string;
  passwordHash: string;
  avatar?: string;
  avatarKey?: string;
};

type UserRow = {
  id: string;
  email: string;
  phone: string | null;
  username: string;
  display_name: string | null;
  password_hash: string;
  avatar: string;
  avatar_key: string;
  vip_enabled: number;
  vip_expires_at: number | null;
  vip_level: number;
  sync_version: number;
  created_at: number;
  updated_at: number;
  last_login_at: number | null;
  gender: AccountGender | null;
  birthday: string | null;
  bio: string | null;
  account_status: AccountRestriction["accountStatus"];
  ban_expires_at: number | null;
  username_change_day: string | null;
  username_change_count: number;
};

export const ACCOUNT_AVATAR_KEYS = ["default"] as const;

export type AccountAvatarKey = typeof ACCOUNT_AVATAR_KEYS[number];

export type UpdateUserProfileInput = Partial<AccountProfile> & {
  username?: string;
  nickname?: string;
  email?: string;
  phone?: string | null;
  avatarKey?: string;
  avatarFileId?: string;
  /** 是否强制执行登录名每日修改次数限制（用户自助修改传 true，管理员修改豁免）。 */
  enforceUsernameDailyLimit?: boolean;
};

export function isAccountAvatarKey(value: string): value is AccountAvatarKey {
  return (ACCOUNT_AVATAR_KEYS as readonly string[]).includes(value);
}

function avatarUrlForKey(key: string): string {
  if (key === "default") return defaultAccountAvatarUrl();
  return "";
}

export function isValidAccountAvatarKey(userId: string, key: string): boolean {
  return key === "default" || isAccountAvatarObjectKey(userId, key);
}

export function normalizeAccountAvatarKey(userId: string, key: string): string {
  return isValidAccountAvatarKey(userId, key) ? key : "default";
}

export function accountAvatarUrl(userId: string, key: string, updatedAt = 0): string {
  if (key === "default") return avatarUrlForKey(key);
  if (!isAccountAvatarObjectKey(userId, key)) return avatarUrlForKey("default");
  const suffix = updatedAt > 0 ? `?v=${encodeURIComponent(String(updatedAt))}` : "";
  return `${buildUrl(key, "public-image")}${suffix}`;
}

async function runInTransaction<T>(db: DatabaseSync, fn: () => Promise<T>): Promise<T> {
  return await db.transaction(async () => {
    return await fn();
  });
}

export async function createUser(input: CreateUserInput): Promise<UserRecord> {
  const db = getAppDb();
  return await runInTransaction(db, async () => {
    const now = Date.now();
    const id = randomUUID().replace(/-/g, "");
    const initialNickname = (input.nickname ?? input.username).trim().slice(0, 32) || input.username;
    try {
      await db.execute(
        `INSERT INTO users (
          id, email, phone, username, display_name, password_hash, avatar, avatar_key, vip_enabled, vip_expires_at, vip_level, sync_version, created_at, updated_at, last_login_at
        ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, 0, NULL, 1, 0, ?, ?, ?)`,
        [id, input.email, input.phone ?? null, input.username, initialNickname, input.passwordHash, input.avatar ?? avatarUrlForKey("default"), "default", now, now, now],
      );
    } catch (error) {
      if (isUsernameUniqueViolation(error)) {
        throw new UsernameConflictError();
      }
      throw error;
    }
    const created = await readUserById(id);
    if (!created) throw new Error("用户创建失败");
    return created;
  });
}

function usernameLowerQuery(db: Pick<DatabaseSync, "dialect">, alias = ""): string {
  const col = alias ? `${alias}.username` : "username";
  const lowerCol = alias ? `${alias}.username_lower` : "username_lower";
  return db.dialect === "mysql" ? `${lowerCol} = ?` : `LOWER(${col}) = ?`;
}

function isUsernameUniqueViolation(error: unknown): boolean {
  if (!(error instanceof Error)) return false;
  const msg = error.message;
  return /ux_users_username|ux_users_username_lower|UNIQUE constraint failed: users\.username|Duplicate entry.*ux_users_username/i.test(msg);
}

async function withContributor(tx: DbTransaction, row: UserRow): Promise<UserRecord> {
  return { ...mapUserRow(row), isContributor: await readContributorIdentity(tx, row.id) };
}

export async function readUserById(id: string): Promise<UserRecord | null> {
  const db = getAppDb();
  const row = await db.queryOne<UserRow>("SELECT * FROM users WHERE id = ?", [id]);
  return row ? withContributor(db, row) : null;
}

export async function readUserByEmail(email: string): Promise<UserRecord | null> {
  const row = (await getAppDb().queryOne("SELECT * FROM users WHERE email = ?", [email])) as UserRow | undefined;
  return row ? withContributor(getAppDb(), row) : null;
}

export async function readUserByPhone(phone: string): Promise<UserRecord | null> {
  const row = (await getAppDb().queryOne("SELECT * FROM users WHERE phone = ?", [phone])) as UserRow | undefined;
  return row ? withContributor(getAppDb(), row) : null;
}

export async function readUserByUsername(username: string): Promise<UserRecord | null> {
  const db = getAppDb();
  const row = (await db.queryOne(`SELECT * FROM users WHERE ${usernameLowerQuery(db)}`, [username.toLowerCase()])) as UserRow | undefined;
  return row ? withContributor(db, row) : null;
}

export async function readUserByIdentifier(identifier: string): Promise<UserRecord | null> {
  if (identifier.includes("@")) return await readUserByEmail(identifier);
  if (/^1\d{10}$/.test(identifier)) return await readUserByPhone(identifier);
  return await readUserByUsername(identifier);
}

export async function touchUserLogin(id: string): Promise<void> {
  const now = Date.now();
  await getAppDb().execute("UPDATE users SET last_login_at = ?, updated_at = ? WHERE id = ?", [now, now, id]);
  try {
    await recordUserDailyActivity(id, now);
  } catch (err) {
    console.warn("[analytics] recordUserDailyActivity (login) failed:", err);
  }
}

/**
 * 仅刷新用户最近登录/活跃时间戳，不修改 updated_at（避免自定义头像防缓存版本参数失效）。
 */
export async function touchUserLastLoginAt(id: string): Promise<void> {
  const now = Date.now();
  await getAppDb().execute("UPDATE users SET last_login_at = ? WHERE id = ?", [now, id]);
  try {
    await recordUserDailyActivity(id, now);
  } catch (err) {
    console.warn("[analytics] recordUserDailyActivity (refresh) failed:", err);
  }
}

export async function userExistsForRegister(
  email: string | null,
  phone: string | null,
  username: string,
): Promise<{ emailExists: boolean; phoneExists: boolean; usernameExists: boolean }> {
  const db = getAppDb();
  const emailRow = email ? ((await db.queryOne("SELECT id FROM users WHERE email = ?", [email])) as { id: string } | undefined) : undefined;
  const phoneRow = phone ? ((await db.queryOne("SELECT id FROM users WHERE phone = ?", [phone])) as { id: string } | undefined) : undefined;
  const usernameRow = (await db.queryOne(`SELECT id FROM users WHERE ${usernameLowerQuery(db)}`, [username.toLowerCase()])) as { id: string } | undefined;
  return { emailExists: Boolean(emailRow), phoneExists: Boolean(phoneRow), usernameExists: Boolean(usernameRow) };
}

export async function updateUserProfile(id: string, input: UpdateUserProfileInput): Promise<UserRecord> {
  const db = getAppDb();
  return await db.transaction(async tx => {
    const row = await tx.queryOne<UserRow>(
      "SELECT * FROM users WHERE id = ?" + (tx.dialect === "mysql" ? " FOR UPDATE" : ""), [id],
    );
    const current = row ? mapUserRow(row) : null;
    if (!current) throw new Error("用户不存在");
    const now = Date.now();
    const nextEmail = input.email ?? current.email;
    const nextPhone = input.phone === undefined ? current.phone : input.phone;
    const nextNickname = input.nickname !== undefined ? input.nickname.trim() : current.nickname;

    let nextUsername = current.username;
    let nextChangeDay = current.usernameChangeDay;
    let nextChangeCount = current.usernameChangeCount;
    if (input.username !== undefined && input.username !== current.username) {
      const existing = await tx.queryOne<{ id: string }>(
        `SELECT id FROM users WHERE ${usernameLowerQuery(tx)} AND id <> ?`,
        [input.username.toLowerCase(), id],
      );
      if (existing) throw new UsernameConflictError();
      if (input.enforceUsernameDailyLimit) {
        const dayKey = getBeijingPeriodKeys(now).dayKey;
        const usedToday = current.usernameChangeDay === dayKey ? current.usernameChangeCount : 0;
        if (usedToday >= USERNAME_DAILY_CHANGE_LIMIT) {
          throw new UsernameChangeLimitError();
        }
        nextChangeDay = dayKey;
        nextChangeCount = usedToday + 1;
      }
      nextUsername = input.username;
    }

    const nextAvatarKey = normalizeAccountAvatarKey(id, input.avatarKey ?? current.avatarKey);
    let nextAvatarUrl: string;
    if (input.avatarFileId) nextAvatarUrl = "/uploads/account-avatars/managed/" + input.avatarFileId;
    else if (nextAvatarKey === current.avatarKey && current.avatar.startsWith("/uploads/account-avatars/managed/")) nextAvatarUrl = current.avatar;
    else nextAvatarUrl = accountAvatarUrl(id, nextAvatarKey, now);
    if (input.avatarFileId) {
      const row = await tx.queryOne<{ id: string }>("SELECT id FROM file_records WHERE id=? AND owner_user_id=? AND object_key=? AND usage_type='account-avatar' AND status IN ('pending','uploaded')",
        [input.avatarFileId, id, nextAvatarKey]);
      if (!row) throw new Error("头像文件无法使用");
      await tx.execute("UPDATE file_records SET status='uploaded' WHERE id=? AND status='pending'", [row.id]);
    }
    try {
      await tx.execute(
        `UPDATE users
         SET email = ?, phone = ?, username = ?, display_name = ?, avatar_key = ?, avatar = ?, gender = ?, birthday = ?, bio = ?, username_change_day = ?, username_change_count = ?, updated_at = ?
         WHERE id = ?`,
        [nextEmail, nextPhone, nextUsername, nextNickname, nextAvatarKey, nextAvatarUrl,
          input.gender === undefined ? current.gender : input.gender,
          input.birthday === undefined ? current.birthday : input.birthday,
          input.bio === undefined ? current.bio : input.bio,
          nextChangeDay, nextChangeCount, now, id],
      );
    } catch (error) {
      if (isUsernameUniqueViolation(error)) throw new UsernameConflictError();
      throw error;
    }
    const updated = await tx.queryOne<UserRow>("SELECT * FROM users WHERE id = ?", [id]);
    if (!updated) throw new Error("用户资料更新失败");
    return withContributor(tx, updated);
  });
}

export async function writeUserAccountRestriction(id: string, restriction: AccountRestriction): Promise<void> {
  await getAppDb().execute("UPDATE users SET account_status = ?, ban_expires_at = ?, updated_at = ? WHERE id = ?",
    [restriction.accountStatus, restriction.banExpiresAt, Date.now(), id]);
}

export async function readUserAccountRestriction(id: string): Promise<AccountRestriction | null> {
  const row = await getAppDb().queryOne<Pick<UserRow, "account_status" | "ban_expires_at">>(
    "SELECT account_status, ban_expires_at FROM users WHERE id = ?", [id],
  );
  return row ? { accountStatus: row.account_status, banExpiresAt: row.ban_expires_at == null ? null : Number(row.ban_expires_at) } : null;
}

export async function updateUserPassword(id: string, passwordHash: string): Promise<UserRecord> {
  const db = getAppDb();
  return await runInTransaction(db, async () => {
    const current = await readUserById(id);
    if (!current) throw new Error("用户不存在");
    await db.execute("UPDATE users SET password_hash = ?, updated_at = ? WHERE id = ?", [passwordHash, Date.now(), id]);
    const updated = await readUserById(id);
    if (!updated) throw new Error("密码更新失败");
    return updated;
  });
}

export async function updateUserVip(
  id: string,
  vipEnabled: boolean,
  vipExpiresAt: number | null,
  vipLevel?: number,
): Promise<UserRecord> {
  const db = getAppDb();
  return await runInTransaction(db, async () => {
    const current = await readUserById(id);
    if (!current) throw new Error("用户不存在");
    const expiresAt = vipEnabled ? vipExpiresAt : null;
    if (vipEnabled && (expiresAt == null || !Number.isFinite(expiresAt) || !Number.isInteger(expiresAt) || expiresAt <= Date.now())) {
      throw new Error("启用 VIP 时必须设置晚于当前时间的到期时间");
    }
    const nextLevel = vipLevel !== undefined ? Math.max(1, Math.trunc(vipLevel)) : current.vipLevel;
    await db.execute(
      "UPDATE users SET vip_enabled = ?, vip_expires_at = ?, vip_level = ?, updated_at = ? WHERE id = ?",
      [vipEnabled ? 1 : 0, expiresAt, nextLevel, Date.now(), id],
    );
    const updated = await readUserById(id);
    if (!updated) throw new Error("用户 VIP 权益更新失败");
    return updated;
  });
}

/**
 * 事务内按叠加规则授予/续期 VIP：
 * - 当前有效 VIP：有效时长顺延，等级取 max(当前等级, 新等级)；
 * - 非有效 VIP：从 now 起算有效时长，等级设为目标等级。
 */
export async function applyVipGrantInTx(
  tx: DbTransaction,
  params: {
    userId: string;
    vipLevel: number;
    durationDays?: number;
    expiresAt?: number;
    nowMs?: number;
  },
): Promise<{ vipEnabled: boolean; vipExpiresAt: number; vipLevel: number }> {
  const nowMs = params.nowMs ?? Date.now();
  const row = await tx.queryOne<{
    id: string;
    vip_enabled: number;
    vip_expires_at: number | null;
    vip_level: number;
  }>(
    `SELECT id, vip_enabled, vip_expires_at, vip_level FROM users WHERE id = ?${
      tx.dialect === "mysql" ? " FOR UPDATE" : ""
    }`,
    [params.userId],
  );
  if (!row) throw new Error("用户不存在");

  const targetLevel = Math.max(1, Math.trunc(params.vipLevel));
  const currentActive =
    Number(row.vip_enabled) === 1 && row.vip_expires_at !== null && Number(row.vip_expires_at) > nowMs;
  const currentLevel = Math.max(1, Number(row.vip_level) || 1);

  let nextExpiresAt: number;
  if (params.durationDays !== undefined) {
    const baseMs = currentActive ? Number(row.vip_expires_at) : nowMs;
    nextExpiresAt = baseMs + Math.trunc(params.durationDays) * 24 * 60 * 60 * 1000;
  } else if (params.expiresAt !== undefined) {
    nextExpiresAt = currentActive ? Math.max(Number(row.vip_expires_at), params.expiresAt) : params.expiresAt;
  } else {
    throw new Error("必须指定 VIP 时长或到期时间");
  }

  if (!Number.isFinite(nextExpiresAt) || nextExpiresAt <= nowMs) {
    throw new Error("VIP 到期时间必须晚于当前时间");
  }

  const nextLevel = currentActive ? Math.max(currentLevel, targetLevel) : targetLevel;
  await tx.execute(
    "UPDATE users SET vip_enabled = 1, vip_expires_at = ?, vip_level = ?, updated_at = ? WHERE id = ?",
    [nextExpiresAt, nextLevel, nowMs, params.userId],
  );

  return { vipEnabled: true, vipExpiresAt: nextExpiresAt, vipLevel: nextLevel };
}

/** 仅返回账号当前公开图片地址，拒绝任意存储 URL，供资料与排行榜复用。 */
export function publicAccountAvatarUrl(user: Pick<UserRecord, "id" | "avatarKey" | "avatar" | "updatedAt">): string {
  const avatarKey = normalizeAccountAvatarKey(user.id, user.avatarKey);
  return avatarKey !== "default" && /^\/uploads\/account-avatars\/managed\/[a-f0-9-]{36}$/.test(user.avatar)
    ? user.avatar : accountAvatarUrl(user.id, avatarKey, user.updatedAt);
}

export function toPublicUser(user: Omit<UserRecord, keyof AccountProfile | keyof AccountRestriction | "usernameChangeDay" | "usernameChangeCount">): PublicUser {
  const avatarKey = normalizeAccountAvatarKey(user.id, user.avatarKey);
  const avatarUrl = publicAccountAvatarUrl(user);
  const nickname = user.nickname?.trim() || user.username;
  return {
    id: user.id,
    email: user.email.endsWith("@phone.invalid") ? "" : user.email,
    phone: user.phone,
    username: user.username,
    nickname,
    avatar: avatarUrl,
    avatarKey,
    avatarUrl,
    vip: user.vipEnabled && user.vipExpiresAt != null && user.vipExpiresAt > Date.now(),
    vipExpiresAt: user.vipExpiresAt,
    vipLevel: user.vipLevel,
    isContributor: user.isContributor === true,
    createdAt: user.createdAt,
    lastLoginAt: user.lastLoginAt,
  };
}

export function toOwnAccountUser(user: UserRecord): OwnAccountUser {
  return {
    ...toPublicUser(user),
    ...toAccountProfile(user),
    usernameChangesRemainingToday: computeUsernameChangesRemaining(user.usernameChangeDay, user.usernameChangeCount),
  };
}

export function toAccountProfile(user: AccountProfile): AccountProfile {
  return { gender: user.gender, birthday: user.birthday, bio: user.bio };
}

function mapUserRow(row: UserRow): UserRecord {
  const nickname = row.display_name?.trim() || row.username;
  return {
    id: row.id,
    gender: row.gender ?? null,
    birthday: row.birthday ?? null,
    bio: row.bio ?? null,
    accountStatus: row.account_status ?? "active",
    banExpiresAt: row.ban_expires_at == null ? null : Number(row.ban_expires_at),
    email: row.email,
    phone: row.phone,
    username: row.username,
    nickname,
    passwordHash: row.password_hash,
    avatar: row.avatar,
    avatarKey: row.avatar_key || "default",
    vipEnabled: row.vip_enabled === 1,
    vipExpiresAt: row.vip_expires_at,
    vipLevel: Math.max(1, Number(row.vip_level) || 1),
    syncVersion: row.sync_version,
    createdAt: row.created_at,
    updatedAt: row.updated_at,
    lastLoginAt: row.last_login_at,
    usernameChangeDay: row.username_change_day ?? null,
    usernameChangeCount: Math.max(0, Number(row.username_change_count) || 0),
  };
}
