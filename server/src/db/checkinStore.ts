import { randomUUID } from "node:crypto";
import { getAppDb } from "./appDb";
import { authScopeKey, lockAuthScopes } from "./authGuardLockStore";
import type { SqlValue } from "./core/types";
import { adjustExtraQuotaInTx } from "./songDownloadStore";
import { applyVipGrantInTx } from "./userStore";

export type CheckinRewardType = "extra_quota" | "vip" | "both";

export type CheckinDayRewardConfig = {
  day: number;
  rewardType: CheckinRewardType;
  extraQuota: number;
  vipDays: number;
  vipLevel: number;
  label: string;
};

export type CheckinConfig = {
  enabled: boolean;
  maxAccountsPerDevicePerDay: number;
  rulesNote: string;
  rewards: CheckinDayRewardConfig[];
};

export type UserCheckinStateRow = {
  user_id: string;
  current_streak: number;
  cycle_day: number;
  total_days: number;
  last_checkin_day: string;
  updated_at: number;
};

export type UserCheckinLogRow = {
  id: string;
  user_id: string;
  checkin_day: string;
  streak_days: number;
  cycle_day: number;
  reward_type: CheckinRewardType;
  extra_quota_granted: number;
  vip_days_granted: number;
  vip_level_granted: number;
  device_kind: string;
  device_id: string;
  client_ip: string;
  created_at: number;
};

export type AdminCheckinLogRow = UserCheckinLogRow & {
  username: string | null;
  email: string | null;
};

export class CheckinConflictError extends Error {
  constructor(message = "今日已完成签到") {
    super(message);
    this.name = "CheckinConflictError";
  }
}

export class CheckinLimitError extends Error {
  constructor(message = "当前设备今日签到账号数已达上限") {
    super(message);
    this.name = "CheckinLimitError";
  }
}

export const DEFAULT_CHECKIN_REWARDS: CheckinDayRewardConfig[] = [
  { day: 1, rewardType: "extra_quota", extraQuota: 2, vipDays: 0, vipLevel: 1, label: "2 次下载" },
  { day: 2, rewardType: "extra_quota", extraQuota: 2, vipDays: 0, vipLevel: 1, label: "2 次下载" },
  { day: 3, rewardType: "extra_quota", extraQuota: 3, vipDays: 0, vipLevel: 1, label: "3 次下载" },
  { day: 4, rewardType: "extra_quota", extraQuota: 3, vipDays: 0, vipLevel: 1, label: "3 次下载" },
  { day: 5, rewardType: "extra_quota", extraQuota: 4, vipDays: 0, vipLevel: 1, label: "4 次下载" },
  { day: 6, rewardType: "extra_quota", extraQuota: 5, vipDays: 0, vipLevel: 1, label: "5 次下载" },
  { day: 7, rewardType: "extra_quota", extraQuota: 10, vipDays: 0, vipLevel: 1, label: "10 次下载" },
];

export function formatCheckinRewardLabel(reward: Pick<CheckinDayRewardConfig, "rewardType" | "extraQuota" | "vipDays">): string {
  const parts: string[] = [];
  if ((reward.rewardType === "extra_quota" || reward.rewardType === "both") && reward.extraQuota > 0) {
    parts.push(`${reward.extraQuota} 次下载`);
  }
  if ((reward.rewardType === "vip" || reward.rewardType === "both") && reward.vipDays > 0) {
    parts.push(`${reward.vipDays} 天 VIP`);
  }
  return parts.join(" + ") || "签到好礼";
}

export function normalizeCheckinConfig(raw: unknown): CheckinConfig {
  const obj = raw && typeof raw === "object" && !Array.isArray(raw) ? (raw as Record<string, unknown>) : {};
  const enabled = typeof obj.enabled === "boolean" ? obj.enabled : true;
  const rawMax = Number(obj.maxAccountsPerDevicePerDay);
  const maxAccountsPerDevicePerDay =
    Number.isInteger(rawMax) && rawMax >= 0 && rawMax <= 100 ? rawMax : 1;
  const rulesNote =
    typeof obj.rulesNote === "string" && obj.rulesNote.trim()
      ? obj.rulesNote.trim().slice(0, 1000)
      : "每日签到可领取永久额外下载次数，连续签到满 7 天可获额外好礼；若中途断签，将从第 1 天重新累计。";

  const rawRewards = Array.isArray(obj.rewards) ? obj.rewards : [];
  const rewards: CheckinDayRewardConfig[] = [];
  for (let day = 1; day <= 7; day++) {
    const fallback = DEFAULT_CHECKIN_REWARDS[day - 1]!;
    const found = rawRewards.find(
      (item) => item && typeof item === "object" && Number((item as Record<string, unknown>).day) === day,
    ) as Record<string, unknown> | undefined;
    if (!found) {
      rewards.push({ ...fallback });
      continue;
    }
    const rewardType: CheckinRewardType =
      found.rewardType === "vip" || found.rewardType === "both" ? found.rewardType : "extra_quota";
    const extraQuota =
      Number.isInteger(Number(found.extraQuota)) && Number(found.extraQuota) >= 0
        ? Math.min(10000, Number(found.extraQuota))
        : fallback.extraQuota;
    const vipDays =
      Number.isInteger(Number(found.vipDays)) && Number(found.vipDays) >= 0
        ? Math.min(3650, Number(found.vipDays))
        : 0;
    const vipLevel =
      Number.isInteger(Number(found.vipLevel)) && Number(found.vipLevel) >= 1
        ? Math.min(1000, Number(found.vipLevel))
        : 1;
    const rawLabel = typeof found.label === "string" ? found.label.trim().slice(0, 48) : "";
    rewards.push({
      day,
      rewardType,
      extraQuota: rewardType === "vip" ? 0 : extraQuota,
      vipDays: rewardType === "extra_quota" ? 0 : vipDays,
      vipLevel,
      label: rawLabel || formatCheckinRewardLabel({ rewardType, extraQuota, vipDays }),
    });
  }

  return { enabled, maxAccountsPerDevicePerDay, rulesNote, rewards };
}

export async function getUserCheckinState(userId: string): Promise<UserCheckinStateRow | null> {
  const row = await getAppDb().queryOne<UserCheckinStateRow>(
    "SELECT * FROM user_checkin_states WHERE user_id = ?",
    [userId],
  );
  if (!row) return null;
  return {
    ...row,
    current_streak: Number(row.current_streak) || 0,
    cycle_day: Number(row.cycle_day) || 0,
    total_days: Number(row.total_days) || 0,
    updated_at: Number(row.updated_at) || 0,
  };
}

export async function listUserCheckinLogs(params: {
  userId: string;
  offset: number;
  limit: number;
}): Promise<{ list: UserCheckinLogRow[]; total: number }> {
  const db = getAppDb();
  const [rows, countRow] = await Promise.all([
    db.query<UserCheckinLogRow>(
      `SELECT * FROM user_checkin_logs
       WHERE user_id = ?
       ORDER BY created_at DESC, id DESC
       LIMIT ? OFFSET ?`,
      [params.userId, params.limit, params.offset],
    ),
    db.queryOne<{ total: number }>(
      "SELECT COUNT(*) AS total FROM user_checkin_logs WHERE user_id = ?",
      [params.userId],
    ),
  ]);
  return {
    list: rows.map(mapLogRow),
    total: Number(countRow?.total ?? 0),
  };
}

export async function listUserCheckinLogsInMonth(
  userId: string,
  monthKey: string,
): Promise<UserCheckinLogRow[]> {
  const rows = await getAppDb().query<UserCheckinLogRow>(
    `SELECT * FROM user_checkin_logs
     WHERE user_id = ? AND checkin_day >= ? AND checkin_day <= ?
     ORDER BY checkin_day ASC`,
    [userId, `${monthKey}-01`, `${monthKey}-31`],
  );
  return rows.map(mapLogRow);
}

function isDuplicateDayError(error: unknown): boolean {
  if (!error || typeof error !== "object") return false;
  const err = error as { code?: unknown; message?: unknown };
  const code = typeof err.code === "string" ? err.code : "";
  const message = typeof err.message === "string" ? err.message : "";
  return (
    code === "ER_DUP_ENTRY" ||
    code === "SQLITE_CONSTRAINT_UNIQUE" ||
    code === "SQLITE_CONSTRAINT_PRIMARYKEY" ||
    message.includes("ux_user_checkin_logs_user_day") ||
    message.includes("UNIQUE constraint failed") ||
    message.includes("Duplicate entry")
  );
}

export async function executeDailyCheckinTx(params: {
  userId: string;
  todayKey: string;
  yesterdayKey: string;
  deviceKind: string;
  deviceId: string;
  deviceFingerprint?: string;
  clientIp: string;
  config: CheckinConfig;
  nowMs?: number;
}): Promise<{
  log: UserCheckinLogRow;
  state: UserCheckinStateRow;
  extraRemaining: number;
  vipExpiresAt: number | null;
}> {
  const nowMs = params.nowMs ?? Date.now();
  return getAppDb().transaction(async (tx) => {
    if (params.deviceId || params.deviceFingerprint) {
      await lockAuthScopes(tx, [
        authScopeKey("checkin-device", `${params.deviceKind}:${params.deviceFingerprint || params.deviceId}`),
      ]);
    }
    const existingLog = await tx.queryOne<{ id: string }>(
      "SELECT id FROM user_checkin_logs WHERE user_id = ? AND checkin_day = ?",
      [params.userId, params.todayKey],
    );
    if (existingLog) {
      throw new CheckinConflictError("今日已完成签到");
    }

    if (params.config.maxAccountsPerDevicePerDay > 0 && (params.deviceId || params.deviceFingerprint)) {
      const deviceCountRow = params.deviceFingerprint
        ? await tx.queryOne<{ cnt: number }>(
            `SELECT COUNT(DISTINCT user_id) AS cnt
             FROM user_checkin_logs
             WHERE checkin_day = ? AND device_kind = ? AND device_id IN (
               SELECT device_id FROM device_download_identities WHERE device_kind = ? AND fingerprint = ?
               UNION SELECT device_id FROM user_device_relations WHERE device_kind = ? AND fingerprint = ?
               UNION SELECT device_id FROM device_registration_history WHERE device_kind = ? AND fingerprint = ?
               UNION SELECT ?
             )`,
            [
              params.todayKey,
              params.deviceKind,
              params.deviceKind,
              params.deviceFingerprint,
              params.deviceKind,
              params.deviceFingerprint,
              params.deviceKind,
              params.deviceFingerprint,
              params.deviceId,
            ],
          )
        : await tx.queryOne<{ cnt: number }>(
            `SELECT COUNT(DISTINCT user_id) AS cnt
             FROM user_checkin_logs
             WHERE checkin_day = ? AND device_kind = ? AND device_id = ?`,
            [params.todayKey, params.deviceKind, params.deviceId],
          );
      if (Number(deviceCountRow?.cnt ?? 0) >= params.config.maxAccountsPerDevicePerDay) {
        throw new CheckinLimitError("当前设备今日签到账号数已达上限，请明天再来");
      }
    }

    const prevState = await tx.queryOne<UserCheckinStateRow>(
      `SELECT * FROM user_checkin_states WHERE user_id = ?${
        tx.dialect === "mysql" ? " FOR UPDATE" : ""
      }`,
      [params.userId],
    );

    const prevStreak = Number(prevState?.current_streak ?? 0);
    const prevCycleDay = Number(prevState?.cycle_day ?? 0);
    const prevTotal = Number(prevState?.total_days ?? 0);

    const isContinuous = prevState?.last_checkin_day === params.yesterdayKey;
    const nextStreak = isContinuous ? prevStreak + 1 : 1;
    const cycleDay = isContinuous ? (prevCycleDay % 7) + 1 : 1;
    const nextTotal = prevTotal + 1;

    const reward = params.config.rewards[cycleDay - 1] ?? DEFAULT_CHECKIN_REWARDS[cycleDay - 1]!;
    const logId = randomUUID();
    const extraQuotaGranted =
      reward.rewardType === "extra_quota" || reward.rewardType === "both" ? reward.extraQuota : 0;
    const vipDaysGranted =
      reward.rewardType === "vip" || reward.rewardType === "both" ? reward.vipDays : 0;
    const vipLevelGranted = vipDaysGranted > 0 ? reward.vipLevel : 1;

    let extraRemaining = 0;
    if (extraQuotaGranted > 0) {
      extraRemaining = await adjustExtraQuotaInTx(tx, {
        subjectType: "user",
        subjectKey: params.userId,
        delta: extraQuotaGranted,
        sourceType: "daily_checkin",
        refId: logId,
        remark: `每日签到第 ${cycleDay} 天奖励`,
        nowMs,
      });
    } else {
      const quotaRow = await tx.queryOne<{ extra_balance: number }>(
        "SELECT extra_balance FROM song_download_quota_states WHERE subject_type = 'user' AND subject_key = ?",
        [params.userId],
      );
      extraRemaining = Number(quotaRow?.extra_balance ?? 0);
    }

    let vipExpiresAt: number | null = null;
    if (vipDaysGranted > 0) {
      const vipGrant = await applyVipGrantInTx(tx, {
        userId: params.userId,
        vipLevel: vipLevelGranted,
        durationDays: vipDaysGranted,
        nowMs,
      });
      vipExpiresAt = vipGrant.vipExpiresAt;
    }

    try {
      await tx.execute(
        `INSERT INTO user_checkin_logs (
          id, user_id, checkin_day, streak_days, cycle_day, reward_type,
          extra_quota_granted, vip_days_granted, vip_level_granted,
          device_kind, device_id, client_ip, created_at
        ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)`,
        [
          logId,
          params.userId,
          params.todayKey,
          nextStreak,
          cycleDay,
          reward.rewardType,
          extraQuotaGranted,
          vipDaysGranted,
          vipLevelGranted,
          params.deviceKind,
          params.deviceId,
          params.clientIp,
          nowMs,
        ],
      );
    } catch (error) {
      if (isDuplicateDayError(error)) {
        throw new CheckinConflictError("今日已完成签到");
      }
      throw error;
    }

    if (prevState) {
      await tx.execute(
        `UPDATE user_checkin_states
         SET current_streak = ?, cycle_day = ?, total_days = ?, last_checkin_day = ?, updated_at = ?
         WHERE user_id = ?`,
        [nextStreak, cycleDay, nextTotal, params.todayKey, nowMs, params.userId],
      );
    } else {
      await tx.execute(
        `INSERT INTO user_checkin_states (
          user_id, current_streak, cycle_day, total_days, last_checkin_day, updated_at
        ) VALUES (?, ?, ?, ?, ?, ?)`,
        [params.userId, nextStreak, cycleDay, nextTotal, params.todayKey, nowMs],
      );
    }

    const log: UserCheckinLogRow = {
      id: logId,
      user_id: params.userId,
      checkin_day: params.todayKey,
      streak_days: nextStreak,
      cycle_day: cycleDay,
      reward_type: reward.rewardType,
      extra_quota_granted: extraQuotaGranted,
      vip_days_granted: vipDaysGranted,
      vip_level_granted: vipLevelGranted,
      device_kind: params.deviceKind,
      device_id: params.deviceId,
      client_ip: params.clientIp,
      created_at: nowMs,
    };

    const state: UserCheckinStateRow = {
      user_id: params.userId,
      current_streak: nextStreak,
      cycle_day: cycleDay,
      total_days: nextTotal,
      last_checkin_day: params.todayKey,
      updated_at: nowMs,
    };

    return { log, state, extraRemaining, vipExpiresAt };
  });
}

export async function getAdminCheckinStats(todayKey: string, recent7DayStartKey: string) {
  const db = getAppDb();
  const [todayRow, recent7Row, totalRow] = await Promise.all([
    db.queryOne<{ cnt: number }>(
      "SELECT COUNT(*) AS cnt FROM user_checkin_logs WHERE checkin_day = ?",
      [todayKey],
    ),
    db.queryOne<{ cnt: number }>(
      "SELECT COUNT(*) AS cnt FROM user_checkin_logs WHERE checkin_day >= ?",
      [recent7DayStartKey],
    ),
    db.queryOne<{ total_logs: number; total_extra: number; total_vip_days: number }>(
      `SELECT COUNT(*) AS total_logs,
              COALESCE(SUM(extra_quota_granted), 0) AS total_extra,
              COALESCE(SUM(vip_days_granted), 0) AS total_vip_days
       FROM user_checkin_logs`,
    ),
  ]);

  return {
    todayCount: Number(todayRow?.cnt ?? 0),
    recent7DaysCount: Number(recent7Row?.cnt ?? 0),
    totalCheckins: Number(totalRow?.total_logs ?? 0),
    totalExtraQuotaGranted: Number(totalRow?.total_extra ?? 0),
    totalVipDaysGranted: Number(totalRow?.total_vip_days ?? 0),
  };
}

export async function listAdminCheckinLogs(params: {
  offset: number;
  limit: number;
  keyword?: string;
  day?: string;
  rewardType?: CheckinRewardType | "all";
}): Promise<{ list: AdminCheckinLogRow[]; total: number }> {
  const db = getAppDb();
  const whereParts: string[] = [];
  const args: SqlValue[] = [];

  if (params.day) {
    whereParts.push("l.checkin_day = ?");
    args.push(params.day);
  }
  if (params.rewardType && params.rewardType !== "all") {
    whereParts.push("l.reward_type = ?");
    args.push(params.rewardType);
  }
  if (params.keyword) {
    const like = `%${params.keyword}%`;
    whereParts.push("(u.username LIKE ? OR COALESCE(u.display_name, '') LIKE ? OR u.email LIKE ? OR l.user_id LIKE ? OR l.device_id LIKE ?)");
    args.push(like, like, like, like, like);
  }

  const whereSql = whereParts.length > 0 ? `WHERE ${whereParts.join(" AND ")}` : "";
  const baseFrom = `FROM user_checkin_logs l LEFT JOIN users u ON u.id = l.user_id ${whereSql}`;

  const [rows, countRow] = await Promise.all([
    db.query<AdminCheckinLogRow>(
      `SELECT l.*, u.username, u.email
       ${baseFrom}
       ORDER BY l.created_at DESC, l.id DESC
       LIMIT ? OFFSET ?`,
      [...args, params.limit, params.offset],
    ),
    db.queryOne<{ total: number }>(
      `SELECT COUNT(*) AS total ${baseFrom}`,
      args,
    ),
  ]);

  return {
    list: rows.map((row) => ({
      ...mapLogRow(row),
      username: row.username ?? null,
      email: row.email ?? null,
    })),
    total: Number(countRow?.total ?? 0),
  };
}

function mapLogRow(row: UserCheckinLogRow): UserCheckinLogRow {
  return {
    ...row,
    streak_days: Number(row.streak_days) || 0,
    cycle_day: Number(row.cycle_day) || 0,
    extra_quota_granted: Number(row.extra_quota_granted) || 0,
    vip_days_granted: Number(row.vip_days_granted) || 0,
    vip_level_granted: Number(row.vip_level_granted) || 1,
    created_at: Number(row.created_at) || 0,
  };
}
