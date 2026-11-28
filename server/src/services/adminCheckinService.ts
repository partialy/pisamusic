import { configManager } from "../config/configManager";
import {
  formatCheckinRewardLabel,
  getAdminCheckinStats,
  listAdminCheckinLogs,
  normalizeCheckinConfig,
  type CheckinConfig,
  type CheckinDayRewardConfig,
  type CheckinRewardType,
} from "../db/checkinStore";
import { listVipTiers } from "../db/songDownloadStore";
import { getAppDb } from "../db/appDb";
import { getBeijingPeriodKeys, shiftBeijingDayKey } from "../utils/beijingTime";
import { buildPaginatedList, normalizePagination } from "../utils/pagination";
import { CHECKIN_CONFIG_KEY } from "./checkinService";

export class AdminCheckinValidationError extends Error {
  readonly statusCode: number;

  constructor(message: string, statusCode = 400) {
    super(message);
    this.name = "AdminCheckinValidationError";
    this.statusCode = statusCode;
  }
}

export function getAdminCheckinConfig(): CheckinConfig {
  return normalizeCheckinConfig(configManager.get(CHECKIN_CONFIG_KEY, {}));
}

export async function updateAdminCheckinConfig(body: unknown): Promise<CheckinConfig> {
  if (!body || typeof body !== "object" || Array.isArray(body)) {
    throw new AdminCheckinValidationError("请求体必须是对象");
  }
  const input = body as Record<string, unknown>;
  if (typeof input.enabled !== "boolean") {
    throw new AdminCheckinValidationError("enabled 必须是布尔值");
  }
  const maxPerDevice = Number(input.maxAccountsPerDevicePerDay);
  if (!Number.isInteger(maxPerDevice) || maxPerDevice < 0 || maxPerDevice > 100) {
    throw new AdminCheckinValidationError("同设备每日限签账号数必须是 0~100 的整数");
  }
  const rulesNote = typeof input.rulesNote === "string" ? input.rulesNote.trim() : "";
  if (rulesNote.length > 1000) {
    throw new AdminCheckinValidationError("规则说明最多 1000 个字符");
  }
  if (!Array.isArray(input.rewards) || input.rewards.length !== 7) {
    throw new AdminCheckinValidationError("rewards 必须包含第 1 至第 7 天共 7 条配置");
  }

  const vipTiers = await listVipTiers(getAppDb());
  const validVipLevels = new Set(vipTiers.map((t) => t.level));
  validVipLevels.add(1);

  const normalizedRewards: CheckinDayRewardConfig[] = [];
  for (let day = 1; day <= 7; day++) {
    const rawItem = input.rewards.find(
      (r) => r && typeof r === "object" && Number((r as Record<string, unknown>).day) === day,
    ) as Record<string, unknown> | undefined;
    if (!rawItem) {
      throw new AdminCheckinValidationError(`缺少第 ${day} 天的奖励配置`);
    }
    const rewardType = rawItem.rewardType;
    if (rewardType !== "extra_quota" && rewardType !== "vip" && rewardType !== "both") {
      throw new AdminCheckinValidationError(`第 ${day} 天的奖励类型不合法`);
    }
    const extraQuota = Number(rawItem.extraQuota ?? 0);
    if (!Number.isInteger(extraQuota) || extraQuota < 0 || extraQuota > 10000) {
      throw new AdminCheckinValidationError(`第 ${day} 天额外下载次数必须是 0~10000 的整数`);
    }
    const vipDays = Number(rawItem.vipDays ?? 0);
    if (!Number.isInteger(vipDays) || vipDays < 0 || vipDays > 3650) {
      throw new AdminCheckinValidationError(`第 ${day} 天 VIP 天数必须是 0~3650 的整数`);
    }
    const vipLevel = Number(rawItem.vipLevel ?? 1);
    if (!Number.isInteger(vipLevel) || vipLevel < 1 || !validVipLevels.has(vipLevel)) {
      throw new AdminCheckinValidationError(`第 ${day} 天的 VIP 档位不存在`);
    }
    if ((rewardType === "extra_quota" || rewardType === "both") && extraQuota <= 0) {
      throw new AdminCheckinValidationError(`第 ${day} 天包含下载次数奖励时，次数必须大于 0`);
    }
    if ((rewardType === "vip" || rewardType === "both") && vipDays <= 0) {
      throw new AdminCheckinValidationError(`第 ${day} 天包含 VIP 奖励时，天数必须大于 0`);
    }

    const finalExtra = rewardType === "vip" ? 0 : extraQuota;
    const finalVipDays = rewardType === "extra_quota" ? 0 : vipDays;
    const customLabel = typeof rawItem.label === "string" ? rawItem.label.trim().slice(0, 48) : "";

    normalizedRewards.push({
      day,
      rewardType,
      extraQuota: finalExtra,
      vipDays: finalVipDays,
      vipLevel,
      label: customLabel || formatCheckinRewardLabel({ rewardType, extraQuota: finalExtra, vipDays: finalVipDays }),
    });
  }

  const nextConfig: CheckinConfig = {
    enabled: input.enabled,
    maxAccountsPerDevicePerDay: maxPerDevice,
    rulesNote:
      rulesNote ||
      "每日签到可领取永久额外下载次数，连续签到满 7 天可获额外好礼；若中途断签，将从第 1 天重新累计。",
    rewards: normalizedRewards,
  };

  await configManager.set(
    CHECKIN_CONFIG_KEY,
    nextConfig as unknown as import("../config/configTypes").ConfigJsonValue,
  );
  return nextConfig;
}

export async function getAdminCheckinOverviewStats(nowMs = Date.now()) {
  const todayKey = getBeijingPeriodKeys(nowMs).dayKey;
  const recent7DayStartKey = shiftBeijingDayKey(nowMs, -6);
  const stats = await getAdminCheckinStats(todayKey, recent7DayStartKey);
  return {
    todayKey,
    ...stats,
  };
}

export async function queryAdminCheckinLogs(query: Record<string, unknown>) {
  const { offset, limit } = normalizePagination(query.offset, query.limit, {
    defaultLimit: 20,
    maxLimit: 100,
  });
  const keyword = typeof query.keyword === "string" ? query.keyword.trim() : "";
  const day = typeof query.day === "string" && /^\d{4}-\d{2}-\d{2}$/.test(query.day.trim()) ? query.day.trim() : "";
  const rawRewardType = typeof query.rewardType === "string" ? query.rewardType.trim() : "all";
  const rewardType: CheckinRewardType | "all" =
    rawRewardType === "extra_quota" || rawRewardType === "vip" || rawRewardType === "both" ? rawRewardType : "all";

  const { list, total } = await listAdminCheckinLogs({
    offset,
    limit,
    keyword: keyword || undefined,
    day: day || undefined,
    rewardType,
  });

  const mapped = list.map((row) => ({
    id: row.id,
    userId: row.user_id,
    username: row.username ?? "",
    email: row.email ?? "",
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
    deviceKind: row.device_kind,
    deviceId: row.device_id,
    clientIp: row.client_ip,
    createdAt: row.created_at,
  }));

  return buildPaginatedList(mapped, total, offset, limit);
}
