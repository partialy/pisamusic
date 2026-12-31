import { configManager } from "../config/configManager";
import {
  executeDailyCheckinTx,
  formatCheckinRewardLabel,
  getUserCheckinState,
  listUserCheckinLogs,
  listUserCheckinLogsInMonth,
  normalizeCheckinConfig,
  type CheckinConfig,
  type CheckinDayRewardConfig,
} from "../db/checkinStore";
import { getDownloadQuotaSnapshot } from "../db/songDownloadStore";
import { resolveUserPermissions } from "../db/userPermissionStore";
import type { PublicUser } from "../db/userStore";
import type { DeviceMessageIdentity } from "../middleware/deviceMessageToken";
import { getBeijingPeriodKeys, shiftBeijingDayKey } from "../utils/beijingTime";
import { buildPaginatedList, normalizePagination } from "../utils/pagination";

export const CHECKIN_CONFIG_KEY = "checkin.config";

export class CheckinServiceError extends Error {
  readonly statusCode: number;

  constructor(message: string, statusCode = 400) {
    super(message);
    this.name = "CheckinServiceError";
    this.statusCode = statusCode;
  }
}

export function getActiveCheckinConfig(): CheckinConfig {
  return normalizeCheckinConfig(configManager.get(CHECKIN_CONFIG_KEY, {}));
}

export type ClientCheckinLogItem = {
  id: string;
  checkinDay: string;
  streakDays: number;
  cycleDay: number;
  rewardType: string;
  extraQuotaGranted: number;
  vipDaysGranted: number;
  vipLevelGranted: number;
  rewardLabel: string;
  createdAt: number;
};

function toClientLogItem(row: {
  id: string;
  checkin_day: string;
  streak_days: number;
  cycle_day: number;
  reward_type: "extra_quota" | "vip" | "both";
  extra_quota_granted: number;
  vip_days_granted: number;
  vip_level_granted: number;
  created_at: number;
}): ClientCheckinLogItem {
  return {
    id: row.id,
    checkinDay: row.checkin_day,
    streakDays: row.streak_days,
    cycleDay: row.cycle_day,
    rewardType: row.reward_type,
    extraQuotaGranted: row.extra_quota_granted,
    vipDaysGranted: row.vip_days_granted,
    vipLevelGranted: row.vip_level_granted,
    rewardLabel: formatCheckinRewardLabel({
      rewardType: row.reward_type,
      extraQuota: row.extra_quota_granted,
      vipDays: row.vip_days_granted,
    }),
    createdAt: row.created_at,
  };
}

export async function getCheckinStatusForClient(params: {
  user: PublicUser | null;
  nowMs?: number;
}) {
  const nowMs = params.nowMs ?? Date.now();
  const config = getActiveCheckinConfig();
  const permissions = await resolveUserPermissions(params.user?.id ?? null);
  const checkinEnabled = permissions.modules.checkin;
  const periods = getBeijingPeriodKeys(nowMs);
  const todayKey = periods.dayKey;
  const monthKey = periods.monthKey;
  const yesterdayKey = shiftBeijingDayKey(nowMs, -1);

  if (!params.user) {
    return {
      enabled: checkinEnabled,
      serverDay: todayKey,
      monthKey,
      rulesNote: config.rulesNote,
      rewards: config.rewards,
      isLoggedIn: false,
      checkedInToday: false,
      currentStreak: 0,
      completedCycleDays: 0,
      nextCycleDay: 1,
      totalDays: 0,
      extraRemaining: 0,
      todayReward: config.rewards[0] ?? null,
      monthLogs: [] as ClientCheckinLogItem[],
      recentLogs: [] as ClientCheckinLogItem[],
    };
  }

  const [state, recent, monthRows, quota] = await Promise.all([
    getUserCheckinState(params.user.id),
    listUserCheckinLogs({ userId: params.user.id, offset: 0, limit: 10 }),
    listUserCheckinLogsInMonth(params.user.id, monthKey),
    getDownloadQuotaSnapshot("user", params.user.id, nowMs),
  ]);

  let checkedInToday = false;
  let effectiveStreak = 0;
  let completedCycleDays = 0;
  let nextCycleDay = 1;

  if (state && state.last_checkin_day === todayKey) {
    checkedInToday = true;
    effectiveStreak = state.current_streak;
    completedCycleDays = Math.min(7, Math.max(1, state.cycle_day));
    nextCycleDay = (completedCycleDays % 7) + 1;
  } else if (state && state.last_checkin_day === yesterdayKey) {
    checkedInToday = false;
    effectiveStreak = state.current_streak;
    const prevCycle = Math.min(7, Math.max(1, state.cycle_day));
    // 昨日满 7 天时，今日开启新一轮 1..7 循环，阶梯面板从 0 已签展示
    completedCycleDays = prevCycle === 7 ? 0 : prevCycle;
    nextCycleDay = (prevCycle % 7) + 1;
  }

  const activeDayIndex = checkedInToday ? completedCycleDays - 1 : nextCycleDay - 1;
  const todayReward: CheckinDayRewardConfig | null = config.rewards[activeDayIndex] ?? config.rewards[0] ?? null;

  return {
    enabled: checkinEnabled,
    serverDay: todayKey,
    monthKey,
    rulesNote: config.rulesNote,
    rewards: config.rewards,
    isLoggedIn: true,
    checkedInToday,
    currentStreak: effectiveStreak,
    completedCycleDays,
    nextCycleDay,
    totalDays: state?.total_days ?? 0,
    extraRemaining: quota.extraRemaining,
    todayReward,
    monthLogs: monthRows.map(toClientLogItem),
    recentLogs: recent.list.map(toClientLogItem),
  };
}

export async function submitDailyCheckin(params: {
  user: PublicUser;
  deviceIdentity: DeviceMessageIdentity;
  clientIp: string;
  nowMs?: number;
}) {
  const nowMs = params.nowMs ?? Date.now();
  const config = getActiveCheckinConfig();

  const todayKey = getBeijingPeriodKeys(nowMs).dayKey;
  const yesterdayKey = shiftBeijingDayKey(nowMs, -1);

  const result = await executeDailyCheckinTx({
    userId: params.user.id,
    todayKey,
    yesterdayKey,
    deviceKind: params.deviceIdentity.kind,
    deviceId: params.deviceIdentity.deviceId,
    deviceFingerprint: params.deviceIdentity.fingerprint,
    clientIp: params.clientIp,
    config,
    nowMs,
  });

  return {
    log: toClientLogItem(result.log),
    currentStreak: result.state.current_streak,
    cycleDay: result.state.cycle_day,
    totalDays: result.state.total_days,
    extraRemaining: result.extraRemaining,
    vipExpiresAt: result.vipExpiresAt,
  };
}

export async function getMyCheckinHistory(params: {
  userId: string;
  offset: unknown;
  limit: unknown;
}) {
  const { offset, limit } = normalizePagination(params.offset, params.limit, {
    defaultLimit: 20,
    maxLimit: 100,
  });
  const { list, total } = await listUserCheckinLogs({
    userId: params.userId,
    offset,
    limit,
  });
  return buildPaginatedList(list.map(toClientLogItem), total, offset, limit);
}
