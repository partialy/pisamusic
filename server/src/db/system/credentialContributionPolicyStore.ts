import { createHash } from "node:crypto";
import type { DbTransaction } from "../core/types";
import { shiftBeijingDayKey } from "../../utils/beijingTime";

const KEY = "musicCredentials.contributions";
export const contributionAutoSources = ["kg", "kg-lite", "wy", "qq"] as const;
export const contributionDefaults = {
  autoApprove: false, recheckEnabled: false, rewardsEnabled: false,
  autoSources: [...contributionAutoSources] as string[],
  recheckHour: 4, retryMinutes: 10,
  ratioBps: 1000, dailyMin: null as number | null, dailyCap: null as number | null,
  precheckCooldownSec: 60, precheckDailyLimit: 20,
};
export type ContributionPolicy = typeof contributionDefaults;
export const DAY_MS = 86_400_000;
export const beijingDay = (now = Date.now()) => shiftBeijingDayKey(now, 0);
export const yesterdayBeijingDay = (now = Date.now()) => shiftBeijingDayKey(now, -1);
export const dayAt = (key: string, hour: number) => Date.parse(key + "T00:00:00+08:00") + hour * 3600_000;
export function nextDailyRunAt(now: number, hour: number) {
  const target = dayAt(beijingDay(now), hour);
  return target > now ? target : target + DAY_MS;
}

const MINUTE_MS = 60_000;
function patrolWindowMinutes(hour: number): [number, number] {
  return [Math.max(0, hour * 60 - 30), hour * 60 + 30];
}

export function patrolWindowBounds(day: string, hour: number): { start: number; end: number } {
  const [startMin, endMin] = patrolWindowMinutes(hour);
  const midnight = dayAt(day, 0);
  return { start: midnight + startMin * MINUTE_MS, end: midnight + endMin * MINUTE_MS };
}

export function contributionPatrolAt(day: string, hour: number) {
  const [start, end] = patrolWindowMinutes(hour);
  // 同一天与同一配置复用同一个随机分钟，重启或保存其他设置时沿用。
  const draw = createHash("sha256").update(`firefly-patrol:${day}:${hour}`).digest().readUInt32BE(0);
  return dayAt(day, 0) + (start + draw % (end - start + 1)) * MINUTE_MS;
}

export function nextContributionPatrolAt(now: number, hour: number, lastPatrolDay?: string) {
  const today = beijingDay(now);
  const target = contributionPatrolAt(today, hour);
  return lastPatrolDay !== today && target > now ? target : contributionPatrolAt(shiftBeijingDayKey(now, 1), hour);
}

export function contributionPatrolWindowLabel(hour: number) {
  const time = (minute: number) => `${String(Math.floor(minute / 60)).padStart(2, "0")}:${String(minute % 60).padStart(2, "0")}`;
  return patrolWindowMinutes(hour).map(time).join("–");
}

export function validateContributionPolicy(input: unknown): ContributionPolicy {
  if (!input || typeof input !== "object") throw new Error("投稿策略格式无效");
  const row = input as Record<string, unknown>;
  function bool(key: string) {
    if (typeof row[key] !== "boolean") throw new Error("投稿策略开关无效");
    return row[key];
  }
  function int(key: string, min: number, max: number) {
    const value = row[key];
    if (typeof value !== "number" || !Number.isInteger(value) || value < min || value > max) throw new Error("投稿策略数值超出有效范围");
    return value;
  }
  function optionalInt(key: string, min: number, max: number, fallback: number) {
    return row[key] === undefined ? fallback : int(key, min, max);
  }
  function nullableInt(key: string, min: number, max: number) {
    const value = row[key];
    if (value === undefined || value === null) return null;
    if (typeof value !== "number" || !Number.isInteger(value) || value < min || value > max) throw new Error("投稿策略数值超出有效范围");
    return value;
  }
  if (!Array.isArray(row.autoSources) || row.autoSources.some(value => !contributionAutoSources.includes(value))) throw new Error("自动校验音源无效");
  const dailyMin = nullableInt("dailyMin", 0, 1_000_000_000);
  const dailyCap = nullableInt("dailyCap", 0, 1_000_000_000);
  if (dailyMin !== null && dailyCap !== null && dailyMin > dailyCap) {
    throw new Error("每账号日保底不能大于日上限");
  }
  return {
    autoApprove: bool("autoApprove"), recheckEnabled: bool("recheckEnabled"), rewardsEnabled: bool("rewardsEnabled"),
    autoSources: [...new Set<string>(row.autoSources)],
    recheckHour: int("recheckHour", 0, 23),
    retryMinutes: optionalInt("retryMinutes", 1, 60, contributionDefaults.retryMinutes),
    ratioBps: int("ratioBps", 0, 10000),
    dailyMin,
    dailyCap,
    precheckCooldownSec: optionalInt("precheckCooldownSec", 5, 600, contributionDefaults.precheckCooldownSec),
    precheckDailyLimit: optionalInt("precheckDailyLimit", 1, 200, contributionDefaults.precheckDailyLimit),
  };
}

export async function readContributionPolicy(tx: DbTransaction): Promise<ContributionPolicy> {
  const row = await tx.queryOne<{ value_json: string }>("SELECT value_json FROM runtime_configs WHERE `key`=?", [KEY]);
  return row ? validateContributionPolicy(JSON.parse(row.value_json)) : contributionDefaults;
}

export async function writeContributionPolicy(tx: DbTransaction, policy: ContributionPolicy, now = Date.now()) {
  await tx.execute(tx.dialect === "mysql"
    ? "INSERT INTO runtime_configs (`key`,name,value_json,updated_at) VALUES(?,?,?,?) ON DUPLICATE KEY UPDATE value_json=VALUES(value_json),updated_at=VALUES(updated_at)"
    : "INSERT INTO runtime_configs (`key`,name,value_json,updated_at) VALUES(?,?,?,?) ON CONFLICT(`key`) DO UPDATE SET value_json=excluded.value_json,updated_at=excluded.updated_at",
    [KEY, "Cookie 投稿策略", JSON.stringify(policy), now]);
  await tx.execute(tx.dialect === "mysql"
    ? "INSERT INTO music_credential_reward_policies (day_key,ratio_bps,daily_cap) VALUES(?,?,?) ON DUPLICATE KEY UPDATE ratio_bps=VALUES(ratio_bps),daily_cap=VALUES(daily_cap)"
    : "INSERT INTO music_credential_reward_policies (day_key,ratio_bps,daily_cap) VALUES(?,?,?) ON CONFLICT(day_key) DO UPDATE SET ratio_bps=excluded.ratio_bps,daily_cap=excluded.daily_cap",
    [shiftBeijingDayKey(now, 1), policy.ratioBps, policy.dailyCap]);
}
