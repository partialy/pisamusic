import type { ApiResponse } from "../types/response";

export const accountGenders = ["male", "female", "non_binary", "other", "prefer_not_to_say"] as const;
export type AccountGender = (typeof accountGenders)[number];
export type AccountProfile = { gender: AccountGender | null; birthday: string | null; bio: string | null };
export type AccountStatus = "active" | "banned";
export type AccountRestriction = { accountStatus: AccountStatus; banExpiresAt: number | null };

export function isAccountBanned(account: AccountRestriction, now = Date.now()): boolean {
  return account.accountStatus === "banned" && (account.banExpiresAt === null || account.banExpiresAt > now);
}

export function parseAccountGender(value: unknown): AccountGender | null {
  if (value === null) return null;
  const gender = accountGenders.find(option => option === value);
  if (!gender) throw new Error("性别选项无效");
  return gender;
}

export function parseAccountBirthday(value: unknown, today = new Date().toISOString().slice(0, 10)): string | null {
  if (value === null) return null;
  if (typeof value !== "string" || !/^(?!0000)\d{4}-\d{2}-\d{2}$/.test(value)) {
    throw new Error("生日格式应为 YYYY-MM-DD");
  }
  const time = Date.parse(value + "T00:00:00Z");
  if (!Number.isFinite(time) || new Date(time).toISOString().slice(0, 10) !== value || value > today) {
    throw new Error("请选择有效且不晚于今天的生日");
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
