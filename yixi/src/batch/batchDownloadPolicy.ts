import type { AccountSessionLike } from "../types/account";
import { isSystemVipActive } from "../types/account";

export type BootstrapBatchDownloadConfig = {
  standardMax?: number | null;
  vipLevelMax?: Record<string, number> | null;
};

export type BatchDownloadPolicy = {
  standardMax: number;
  vipLevelMax: Record<string, number>;
};

export const DEFAULT_STANDARD_BATCH_MAX = 10;
export const DEFAULT_VIP_BATCH_MAX = 100;
export const MIN_BATCH_LIMIT = 1;
export const MAX_BATCH_LIMIT = 5000;

function clampLimit(raw: unknown, fallback: number): number {
  const num = Number(raw);
  if (!Number.isFinite(num)) return fallback;
  const intVal = Math.trunc(num);
  if (intVal < MIN_BATCH_LIMIT || intVal > MAX_BATCH_LIMIT) return fallback;
  return intVal;
}

export function normalizeBatchDownloadPolicy(
  raw?: BootstrapBatchDownloadConfig | null,
): BatchDownloadPolicy {
  const standardMax = clampLimit(raw?.standardMax, DEFAULT_STANDARD_BATCH_MAX);
  const vipLevelMax: Record<string, number> = { "1": DEFAULT_VIP_BATCH_MAX };
  if (raw?.vipLevelMax && typeof raw.vipLevelMax === "object") {
    for (const [key, value] of Object.entries(raw.vipLevelMax)) {
      const level = Number(key);
      const limit = Number(value);
      if (
        Number.isInteger(level) &&
        level >= 1 &&
        level <= 1000 &&
        Number.isInteger(limit) &&
        limit >= MIN_BATCH_LIMIT &&
        limit <= MAX_BATCH_LIMIT
      ) {
        vipLevelMax[String(level)] = limit;
      }
    }
  }
  return { standardMax, vipLevelMax };
}

/**
 * 计算当前账号允许的单次批量下载上限：
 * - 未登录返回 null（禁止批量下载）
 * - 已登录普通用户返回 standardMax（默认 10）
 * - 有效 VIP 按 vipLevel 查表，未配置时向下取不超过该等级的最高已配置档位，最终兜底 VIP 1（默认 100）
 */
export function resolveBatchDownloadMaxCount(
  session: AccountSessionLike | null | undefined,
  policy: BatchDownloadPolicy,
  now = Date.now(),
): number | null {
  if (!session) return null;
  const loggedIn = "loggedIn" in session ? session.loggedIn : session.isLogin;
  const user = "user" in session ? session.user : session.userInfo;
  if (!loggedIn || !user) return null;

  if (!isSystemVipActive(session, now)) {
    return clampLimit(policy.standardMax, DEFAULT_STANDARD_BATCH_MAX);
  }

  const rawLevel = Number(user.vipLevel ?? 1);
  const level = Number.isInteger(rawLevel) && rawLevel >= 1 ? rawLevel : 1;
  const direct = policy.vipLevelMax[String(level)];
  if (typeof direct === "number" && Number.isFinite(direct)) {
    return clampLimit(direct, DEFAULT_VIP_BATCH_MAX);
  }

  let fallbackLevel = 0;
  let fallbackLimit: number | undefined;
  for (const [k, v] of Object.entries(policy.vipLevelMax)) {
    const lv = Number(k);
    if (Number.isInteger(lv) && lv <= level && lv > fallbackLevel) {
      fallbackLevel = lv;
      fallbackLimit = v;
    }
  }
  return clampLimit(fallbackLimit ?? policy.vipLevelMax["1"], DEFAULT_VIP_BATCH_MAX);
}
