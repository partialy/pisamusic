import { fetchWithAuth, parseJson } from "./client";
import type { PaginatedListData } from "../types/config";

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

export type AdminCheckinStats = {
  todayKey: string;
  todayCount: number;
  recent7DaysCount: number;
  totalCheckins: number;
  totalExtraQuotaGranted: number;
  totalVipDaysGranted: number;
};

export type AdminCheckinLogItem = {
  id: string;
  userId: string;
  username: string;
  email: string;
  checkinDay: string;
  streakDays: number;
  cycleDay: number;
  rewardType: CheckinRewardType;
  extraQuotaGranted: number;
  vipDaysGranted: number;
  vipLevelGranted: number;
  rewardLabel: string;
  deviceKind: string;
  deviceId: string;
  clientIp: string;
  createdAt: number;
};

async function unwrap<T>(res: Response): Promise<T> {
  const body = await parseJson<T>(res);
  if (!res.ok || !body.success || body.data == null) {
    throw new Error(body.msg || `HTTP ${res.status}`);
  }
  return body.data;
}

export async function fetchAdminCheckinConfig(): Promise<CheckinConfig> {
  const res = await fetchWithAuth("/api/admin/checkin/config");
  return unwrap(res);
}

export async function saveAdminCheckinConfig(payload: CheckinConfig): Promise<CheckinConfig> {
  const res = await fetchWithAuth("/api/admin/checkin/config", {
    method: "PUT",
    body: JSON.stringify(payload),
  });
  return unwrap(res);
}

export async function fetchAdminCheckinStats(): Promise<AdminCheckinStats> {
  const res = await fetchWithAuth("/api/admin/checkin/stats");
  return unwrap(res);
}

export async function fetchAdminCheckinLogs(params: {
  offset?: number;
  limit?: number;
  keyword?: string;
  day?: string;
  rewardType?: string;
}): Promise<PaginatedListData<AdminCheckinLogItem>> {
  const sp = new URLSearchParams();
  if (params.offset !== undefined) sp.set("offset", String(params.offset));
  if (params.limit !== undefined) sp.set("limit", String(params.limit));
  if (params.keyword) sp.set("keyword", params.keyword);
  if (params.day) sp.set("day", params.day);
  if (params.rewardType && params.rewardType !== "all") sp.set("rewardType", params.rewardType);
  const query = sp.toString();
  const res = await fetchWithAuth(`/api/admin/checkin/logs${query ? `?${query}` : ""}`);
  return unwrap(res);
}
