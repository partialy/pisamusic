import { useEffect, useState } from "react";

export type MockUserPresetKey = "guest" | "standard" | "vip";
export type PreviewThemeMode = "light" | "dark";
export type PreviewPlatformMode = "mobile" | "pc";

export type SimulatedUserProfile = {
  preset: MockUserPresetKey;
  tierLabel: string;
  nickname: string;
  avatarUrl?: string;
  email?: string;
  phone?: string;
  isLoggedIn: boolean;
  isVip: boolean;
  vipExpireAt?: string;
  dailyRemaining: number;
  dailyLimit: number;
  weeklyRemaining: number;
  weeklyLimit: number;
  monthlyRemaining: number;
  monthlyLimit: number;
  totalRemaining?: number | null;
  totalLimit?: number | null;
  extraCredits: number;
  qualitySummary: string;
};

export type PreviewNavConfig = {
  enabled: boolean;
  pageSwitches: Record<string, boolean>;
  updatedAt?: number;
};

export type AdminPreviewState = {
  authorized: boolean;
  preset: MockUserPresetKey;
  theme?: PreviewThemeMode;
  platform?: PreviewPlatformMode;
  nativeHeader?: boolean;
  navConfig?: PreviewNavConfig;
};

const SIMULATED_PRESETS: Record<MockUserPresetKey, SimulatedUserProfile> = {
  guest: {
    preset: "guest",
    tierLabel: "未登录游客",
    nickname: "访客设备 · iPhone Preview",
    isLoggedIn: false,
    isVip: false,
    dailyRemaining: 3,
    dailyLimit: 5,
    weeklyRemaining: 12,
    weeklyLimit: 15,
    monthlyRemaining: 28,
    monthlyLimit: 30,
    extraCredits: 0,
    qualitySummary: "标准音质（128k）",
  },
  standard: {
    preset: "standard",
    tierLabel: "注册用户",
    nickname: "PisaUser_Demo",
    email: "pisa_demo@example.com",
    phone: "13800138000",
    isLoggedIn: true,
    isVip: false,
    dailyRemaining: 16,
    dailyLimit: 20,
    weeklyRemaining: 64,
    weeklyLimit: 80,
    monthlyRemaining: 210,
    monthlyLimit: 240,
    totalRemaining: null,
    totalLimit: null,
    extraCredits: 15,
    qualitySummary: "最高极高音质（320k / 无损按音源规则）",
  },
  vip: {
    preset: "vip",
    tierLabel: "VIP 会员（已解锁）",
    nickname: "PisaVIP_Official",
    email: "vip_official@pisamusic.cn",
    phone: "13912345678",
    isLoggedIn: true,
    isVip: true,
    vipExpireAt: "2027-12-31",
    dailyRemaining: 99,
    dailyLimit: 100,
    weeklyRemaining: 495,
    weeklyLimit: 500,
    monthlyRemaining: 1980,
    monthlyLimit: 2000,
    totalRemaining: null,
    totalLimit: null,
    extraCredits: 120,
    qualitySummary: "全音质已解锁（FLAC / Hi-Res / 全景声 / 母带）",
  },
};

export const PREVIEW_CONTEXT_EVENT = "pmPreviewContextChanged";
export const PREVIEW_MESSAGE_TYPE = "pisa-h5-preview-context";

let currentPreviewState: AdminPreviewState = {
  authorized: false,
  preset: "guest",
};

/** 从 location.search 与 HashRouter hash 查询串同时提取参数，兼容 /h5/?a=1#/route 与 /h5/#/route?a=1。 */
export function readCombinedQueryParam(name: string): string {
  if (typeof window === "undefined") return "";
  try {
    const searchParams = new URLSearchParams(window.location.search);
    const fromSearch = searchParams.get(name)?.trim();
    if (fromSearch) return fromSearch;
    const hash = window.location.hash || "";
    const qIdx = hash.indexOf("?");
    if (qIdx !== -1) {
      const hashParams = new URLSearchParams(hash.slice(qIdx + 1));
      const fromHash = hashParams.get(name)?.trim();
      if (fromHash) return fromHash;
    }
  } catch {
    // 忽略异常 URL 查询
  }
  return "";
}

export function normalizeMockPreset(raw: unknown): MockUserPresetKey {
  if (raw === "standard" || raw === "vip") return raw;
  return "guest";
}

export function parseAdminPreviewRequest(): { isAdminPreview: boolean; token: string; initialPreset: MockUserPresetKey } {
  const previewType = readCombinedQueryParam("previewType");
  if (previewType !== "admin") {
    return { isAdminPreview: false, token: "", initialPreset: "guest" };
  }
  return {
    isAdminPreview: true,
    token: readCombinedQueryParam("previewToken"),
    initialPreset: normalizeMockPreset(readCombinedQueryParam("previewUser")),
  };
}

export function getAdminPreviewState(): AdminPreviewState {
  return currentPreviewState;
}

export function getSimulatedUserProfile(preset = currentPreviewState.preset): SimulatedUserProfile {
  return SIMULATED_PRESETS[preset] ?? SIMULATED_PRESETS.guest;
}

export type SimulatedCheckinDayReward = {
  day: number;
  rewardType: "extra_quota" | "vip" | "both";
  extraQuota: number;
  vipDays: number;
  vipLevel: number;
  label: string;
};

export type SimulatedCheckinLogItem = {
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

export type SimulatedCheckinStatus = {
  enabled: boolean;
  serverDay: string;
  monthKey: string;
  rulesNote: string;
  rewards: SimulatedCheckinDayReward[];
  isLoggedIn: boolean;
  checkedInToday: boolean;
  currentStreak: number;
  completedCycleDays: number;
  nextCycleDay: number;
  totalDays: number;
  extraRemaining: number;
  todayReward: SimulatedCheckinDayReward | null;
  monthLogs: SimulatedCheckinLogItem[];
  recentLogs: SimulatedCheckinLogItem[];
};

const PREVIEW_CHECKIN_REWARDS: SimulatedCheckinDayReward[] = [
  { day: 1, rewardType: "extra_quota", extraQuota: 2, vipDays: 0, vipLevel: 1, label: "2 次下载" },
  { day: 2, rewardType: "extra_quota", extraQuota: 3, vipDays: 0, vipLevel: 1, label: "3 次下载" },
  { day: 3, rewardType: "both", extraQuota: 2, vipDays: 1, vipLevel: 1, label: "2 次下载 + 1 天 VIP" },
  { day: 4, rewardType: "extra_quota", extraQuota: 3, vipDays: 0, vipLevel: 1, label: "3 次下载" },
  { day: 5, rewardType: "vip", extraQuota: 0, vipDays: 1, vipLevel: 1, label: "1 天 VIP" },
  { day: 6, rewardType: "extra_quota", extraQuota: 5, vipDays: 0, vipLevel: 1, label: "5 次下载" },
  { day: 7, rewardType: "both", extraQuota: 10, vipDays: 3, vipLevel: 1, label: "10 次下载 + 3 天 VIP" },
];

function pad2(n: number): string {
  return n < 10 ? `0${n}` : String(n);
}

function getPreviewBeijingDateParts() {
  const shifted = new Date(Date.now() + 8 * 3600_000);
  const year = shifted.getUTCFullYear();
  const month = shifted.getUTCMonth() + 1;
  const date = shifted.getUTCDate();
  const monthKey = `${year}-${pad2(month)}`;
  const serverDay = `${monthKey}-${pad2(date)}`;
  return { year, month, date, monthKey, serverDay };
}

function buildPreviewMonthLogs(
  monthKey: string,
  todayDate: number,
  includeToday: boolean,
): SimulatedCheckinLogItem[] {
  const logs: SimulatedCheckinLogItem[] = [];
  const samples: Array<{
    offsetFromToday: number;
    streak: number;
    cycleDay: number;
    rewardType: "extra_quota" | "vip" | "both";
    extra: number;
    vipDays: number;
    label: string;
  }> = [];

  if (todayDate > 6) {
    samples.push(
      { offsetFromToday: 5, streak: 1, cycleDay: 1, rewardType: "extra_quota", extra: 2, vipDays: 0, label: "2 次下载" },
      { offsetFromToday: 4, streak: 2, cycleDay: 2, rewardType: "vip", extra: 0, vipDays: 1, label: "1 天 VIP" },
    );
  }
  if (todayDate > 2) {
    samples.push({
      offsetFromToday: 2,
      streak: 1,
      cycleDay: 1,
      rewardType: "extra_quota",
      extra: 2,
      vipDays: 0,
      label: "2 次下载",
    });
  }
  if (todayDate > 1) {
    samples.push({
      offsetFromToday: 1,
      streak: 2,
      cycleDay: 2,
      rewardType: "both",
      extra: 2,
      vipDays: 1,
      label: "2 次下载 + 1 天 VIP",
    });
  }
  if (includeToday) {
    samples.push({
      offsetFromToday: 0,
      streak: 3,
      cycleDay: 3,
      rewardType: "both",
      extra: 10,
      vipDays: 3,
      label: "10 次下载 + 3 天 VIP",
    });
  }

  samples.forEach((s, idx) => {
    const dayNum = todayDate - s.offsetFromToday;
    if (dayNum < 1) return;
    logs.push({
      id: `sim-log-${idx + 1}`,
      checkinDay: `${monthKey}-${pad2(dayNum)}`,
      streakDays: s.streak,
      cycleDay: s.cycleDay,
      rewardType: s.rewardType,
      extraQuotaGranted: s.extra,
      vipDaysGranted: s.vipDays,
      vipLevelGranted: 1,
      rewardLabel: s.label,
      createdAt: Date.now() - s.offsetFromToday * 86400_000,
    });
  });

  return logs;
}

export function getSimulatedCheckinStatus(preset: MockUserPresetKey): SimulatedCheckinStatus {
  const profile = getSimulatedUserProfile(preset);
  const { date, monthKey, serverDay } = getPreviewBeijingDateParts();
  const rulesNote =
    "每日签到可领取永久额外下载次数，连续签到满 7 天可获额外好礼；若中途断签，将从第 1 天重新累计。";

  if (preset === "guest") {
    return {
      enabled: true,
      serverDay,
      monthKey,
      rulesNote,
      rewards: PREVIEW_CHECKIN_REWARDS,
      isLoggedIn: false,
      checkedInToday: false,
      currentStreak: 0,
      completedCycleDays: 0,
      nextCycleDay: 1,
      totalDays: 0,
      extraRemaining: 0,
      todayReward: PREVIEW_CHECKIN_REWARDS[0]!,
      monthLogs: [],
      recentLogs: [],
    };
  }

  if (preset === "vip") {
    const monthLogs = buildPreviewMonthLogs(monthKey, date, true);
    return {
      enabled: true,
      serverDay,
      monthKey,
      rulesNote,
      rewards: PREVIEW_CHECKIN_REWARDS,
      isLoggedIn: true,
      checkedInToday: true,
      currentStreak: 7,
      completedCycleDays: 7,
      nextCycleDay: 1,
      totalDays: 28,
      extraRemaining: profile.extraCredits,
      todayReward: PREVIEW_CHECKIN_REWARDS[6]!,
      monthLogs,
      recentLogs: [...monthLogs].reverse(),
    };
  }

  const monthLogs = buildPreviewMonthLogs(monthKey, date, false);
  return {
    enabled: true,
    serverDay,
    monthKey,
    rulesNote,
    rewards: PREVIEW_CHECKIN_REWARDS,
    isLoggedIn: true,
    checkedInToday: false,
    currentStreak: 2,
    completedCycleDays: 2,
    nextCycleDay: 3,
    totalDays: 20,
    extraRemaining: profile.extraCredits,
    todayReward: PREVIEW_CHECKIN_REWARDS[2]!,
    monthLogs,
    recentLogs: [...monthLogs].reverse(),
  };
}

export function getSimulatedCheckinHistory(preset: MockUserPresetKey): SimulatedCheckinLogItem[] {
  return getSimulatedCheckinStatus(preset).recentLogs;
}

function updatePreviewState(patch: Partial<AdminPreviewState>) {
  currentPreviewState = { ...currentPreviewState, ...patch };
  if (typeof window !== "undefined") {
    window.dispatchEvent(new CustomEvent(PREVIEW_CONTEXT_EVENT, { detail: currentPreviewState }));
    window.dispatchEvent(new CustomEvent("pmThemeChanged", { detail: { isDark: currentPreviewState.theme === "dark" } }));
    window.dispatchEvent(new CustomEvent("pmSafeAreaChanged"));
  }
}

export function markAdminPreviewAuthorized(authorized: boolean, initialPreset: MockUserPresetKey = "guest") {
  const themeParam = readCombinedQueryParam("theme");
  const platformParam = readCombinedQueryParam("platform").toLowerCase();
  const nativeHeaderParam = readCombinedQueryParam("nativeHeader");
  updatePreviewState({
    authorized,
    preset: authorized ? initialPreset : "guest",
    theme: authorized && (themeParam === "light" || themeParam === "dark") ? themeParam : undefined,
    platform:
      authorized && (platformParam === "pc" || platformParam === "desktop")
        ? "pc"
        : authorized && platformParam === "mobile"
          ? "mobile"
          : undefined,
    nativeHeader:
      authorized && (nativeHeaderParam === "1" || nativeHeaderParam === "true")
        ? true
        : authorized && (nativeHeaderParam === "0" || nativeHeaderParam === "false")
          ? false
          : undefined,
  });
}

/** 仅向同源后端校验 Admin 预览签名 Token，禁止读取外部 apiBase 参数防止越权。 */
export async function verifyAdminPreviewToken(token: string, signal?: AbortSignal): Promise<{ valid: boolean; reason?: string }> {
  if (!token) {
    return { valid: false, reason: "缺少预览令牌" };
  }
  try {
    const url = `/api/config/h5-preview/verify?type=admin&token=${encodeURIComponent(token)}`;
    const res = await fetch(url, {
      method: "GET",
      headers: { Accept: "application/json" },
      cache: "no-store",
      signal,
    });
    const body = (await res.json()) as { success?: boolean; data?: { valid?: boolean; reason?: string } };
    if (res.ok && body.success && body.data?.valid === true) {
      return { valid: true };
    }
    return { valid: false, reason: body.data?.reason || "后台预览校验未通过" };
  } catch (err) {
    if (signal?.aborted) throw err;
    return { valid: false, reason: "校验服务连接失败" };
  }
}

/** 处理来自 Admin 父窗口的上下文更新，仅在服务端校验通过后生效。 */
export function applyParentPreviewMessage(data: unknown): void {
  if (!currentPreviewState.authorized) return;
  if (!data || typeof data !== "object" || Array.isArray(data)) return;
  const payload = data as Record<string, unknown>;
  if (payload.type !== PREVIEW_MESSAGE_TYPE) return;

  const patch: Partial<AdminPreviewState> = {};
  if (payload.mockUserPreset === "guest" || payload.mockUserPreset === "standard" || payload.mockUserPreset === "vip") {
    patch.preset = payload.mockUserPreset;
  }
  if (payload.theme === "light" || payload.theme === "dark") {
    patch.theme = payload.theme;
  }
  if (payload.platform === "pc" || payload.platform === "mobile") {
    patch.platform = payload.platform;
  }
  if (typeof payload.nativeHeader === "boolean") {
    patch.nativeHeader = payload.nativeHeader;
  }
  if (payload.navConfig && typeof payload.navConfig === "object" && !Array.isArray(payload.navConfig)) {
    const rawNav = payload.navConfig as Record<string, unknown>;
    if (typeof rawNav.enabled === "boolean") {
      const pageSwitches: Record<string, boolean> = {};
      if (rawNav.pageSwitches && typeof rawNav.pageSwitches === "object" && !Array.isArray(rawNav.pageSwitches)) {
        for (const [key, val] of Object.entries(rawNav.pageSwitches as Record<string, unknown>)) {
          if (typeof val === "boolean") pageSwitches[key] = val;
        }
      }
      patch.navConfig = {
        enabled: rawNav.enabled,
        pageSwitches,
        updatedAt: typeof rawNav.updatedAt === "number" ? rawNav.updatedAt : undefined,
      };
    }
  }
  updatePreviewState(patch);
}

export function useAdminPreviewContext(): {
  isPreview: boolean;
  state: AdminPreviewState;
  profile: SimulatedUserProfile;
} {
  const [state, setState] = useState<AdminPreviewState>(() => getAdminPreviewState());

  useEffect(() => {
    const sync = () => setState(getAdminPreviewState());
    sync();
    window.addEventListener(PREVIEW_CONTEXT_EVENT, sync);
    return () => window.removeEventListener(PREVIEW_CONTEXT_EVENT, sync);
  }, []);

  return {
    isPreview: state.authorized,
    state,
    profile: getSimulatedUserProfile(state.preset),
  };
}
