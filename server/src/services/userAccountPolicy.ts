import type { ApiResponse } from "../types/response";
import { getBeijingPeriodKeys } from "../utils/beijingTime";

export const accountGenders = ["male", "female", "non_binary", "other", "prefer_not_to_say"] as const;
export type AccountGender = (typeof accountGenders)[number];
export type AccountProfile = { gender: AccountGender | null; birthday: string | null; bio: string | null };
export type AccountStatus = "active" | "banned";
export type AccountRestriction = { accountStatus: AccountStatus; banExpiresAt: number | null };

export const USERNAME_DAILY_CHANGE_LIMIT = 5;
export const LOGIN_USERNAME_RE = /^[A-Za-z0-9_\-\u4e00-\u9fa5]{2,32}$/;
export const ACCOUNT_BIRTHDAY_MIN = "1900-01-01";

export function isAccountBanned(account: AccountRestriction, now = Date.now()): boolean {
  return account.accountStatus === "banned" && (account.banExpiresAt === null || account.banExpiresAt > now);
}

export function validateLoginUsername(username: string): string | null {
  if (!username) return "登录名不能为空";
  if (username.includes("@")) return "登录名不能包含 @ 符号";
  if (/^\d{11}$/.test(username)) return "登录名不能为纯 11 位数字";
  if (!LOGIN_USERNAME_RE.test(username)) return "登录名需为 2-32 位中文、字母、数字、下划线或短横线";
  return null;
}

export function parseAccountNickname(value: unknown): string {
  if (typeof value !== "string") throw new Error("昵称必须是文本");
  if (/[\r\n]/.test(value)) throw new Error("昵称不能包含换行符");
  const nickname = value.trim();
  if (!nickname) throw new Error("昵称不能为空");
  if ([...nickname].length > 32) throw new Error("昵称不能超过 32 个字符");
  return nickname;
}

export function computeUsernameChangesRemaining(day: string | null, count: number, now = Date.now()): number {
  const today = getBeijingPeriodKeys(now).dayKey;
  const used = day === today ? Math.max(0, Math.trunc(count)) : 0;
  return Math.max(0, USERNAME_DAILY_CHANGE_LIMIT - used);
}

export function parseAccountGender(value: unknown): AccountGender | null {
  if (value === null) return null;
  const gender = accountGenders.find(option => option === value);
  if (!gender) throw new Error("性别选项无效");
  return gender;
}

export function parseAccountBirthday(value: unknown, today?: string): string | null {
  if (value === null) return null;
  if (typeof value !== "string" || !/^(?!0000)\d{4}-\d{2}-\d{2}$/.test(value)) {
    throw new Error("生日格式应为 YYYY-MM-DD");
  }
  const utcDay = new Date().toISOString().slice(0, 10);
  const bjDay = getBeijingPeriodKeys().dayKey;
  const maxDay = today ?? (bjDay > utcDay ? bjDay : utcDay);
  const time = Date.parse(value + "T00:00:00Z");
  if (!Number.isFinite(time) || new Date(time).toISOString().slice(0, 10) !== value || value > maxDay) {
    throw new Error("请选择有效且不晚于今天的生日");
  }
  if (value < ACCOUNT_BIRTHDAY_MIN) {
    throw new Error("请选择 1900-01-01 及以后的生日");
  }
  return value;
}

export function parseAccountBio(value: unknown): string | null {
  if (value === null) return null;
  if (typeof value !== "string") throw new Error("个性签名必须是文本");
  const bio = value.replace(/\r\n?/g, "\n").trim();
  if (bio.length > 160) throw new Error("个性签名不能超过 160 字");
  return bio || null;
}

export class UsernameChangeLimitError extends Error {
  readonly limit = USERNAME_DAILY_CHANGE_LIMIT;
  readonly remaining = 0;

  constructor(message = `今日登录名修改次数已达上限（${USERNAME_DAILY_CHANGE_LIMIT}/${USERNAME_DAILY_CHANGE_LIMIT}），请明天 00:00 后再试`) {
    super(message);
  }
}

export class UsernameConflictError extends Error {
  constructor(message = "该登录名已被使用") {
    super(message);
  }
}

export class AccountBannedError extends Error {
  constructor(readonly banExpiresAt: number | null) {
    super(banExpiresAt === null ? "该账号已被永久封禁" : "该账号处于临时封禁期");
  }
}

export function assertAccountActive(account: AccountRestriction): void {
  if (isAccountBanned(account)) throw new AccountBannedError(account.banExpiresAt);
}

export function accountBannedResponse(error: AccountBannedError): ApiResponse<{ reason: "ACCOUNT_BANNED"; banExpiresAt: number | null }> {
  return { code: 403, success: false, msg: error.message, data: { reason: "ACCOUNT_BANNED", banExpiresAt: error.banExpiresAt } };
}
