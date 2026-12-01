import { useCallback, useEffect, useMemo, useState } from "react";
import {
  getHostUserProfile,
  requestHostLogin,
  requestHostSystemApi,
  type HostUserProfile,
} from "../utils/hostBridge";
import { getSimulatedCheckinStatus, useAdminPreviewContext } from "../utils/previewBridge";

export type CheckinRewardType = "extra_quota" | "vip" | "both";

export type CheckinDayReward = {
  day: number;
  rewardType: CheckinRewardType;
  extraQuota: number;
  vipDays: number;
  vipLevel: number;
  label: string;
};

export type CheckinLogItem = {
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

export type CheckinStatusPayload = {
  enabled: boolean;
  serverDay: string;
  monthKey: string;
  rulesNote: string;
  rewards: CheckinDayReward[];
  isLoggedIn: boolean;
  checkedInToday: boolean;
  currentStreak: number;
  completedCycleDays: number;
  nextCycleDay: number;
  totalDays: number;
  extraRemaining: number;
  todayReward: CheckinDayReward | null;
  monthLogs: CheckinLogItem[];
  recentLogs: CheckinLogItem[];
};

type CheckinSubmitPayload = {
  log: CheckinLogItem;
  currentStreak: number;
  cycleDay: number;
  totalDays: number;
  extraRemaining: number;
  vipExpiresAt: number | null;
};

export type CalendarCell = {
  key: string;
  dayNum: number;
  isCurrentMonth: boolean;
  dayKey?: string;
};

export const WEEKDAY_LABELS = ["一", "二", "三", "四", "五", "六", "日"];
export const CN_DAY_LABELS = ["第一天", "第二天", "第三天", "第四天", "第五天", "第六天", "第七天"];

function pad2(n: number): string {
  return n < 10 ? `0${n}` : String(n);
}

function parseServerDay(serverDay?: string): { year: number; month: number; date: number; monthKey: string } {
  const match = /^(\d{4})-(\d{2})-(\d{2})$/.exec(serverDay ?? "");
  if (match) {
    const year = Number(match[1]);
    const month = Number(match[2]);
    const date = Number(match[3]);
    return { year, month, date, monthKey: `${match[1]}-${match[2]}` };
  }
  const shifted = new Date(Date.now() + 8 * 3600_000);
  const year = shifted.getUTCFullYear();
  const month = shifted.getUTCMonth() + 1;
  const date = shifted.getUTCDate();
  return { year, month, date, monthKey: `${year}-${pad2(month)}` };
}

export function formatButtonReward(reward?: CheckinDayReward | null): string {
  if (!reward) return "好礼";
  const parts: string[] = [];
  if ((reward.rewardType === "extra_quota" || reward.rewardType === "both") && reward.extraQuota > 0) {
    parts.push(`${reward.extraQuota}次下载`);
  }
  if ((reward.rewardType === "vip" || reward.rewardType === "both") && reward.vipDays > 0) {
    parts.push(`${reward.vipDays}天VIP`);
  }
  return parts.join("+") || reward.label || "好礼";
}

export function formatDetailReward(reward: CheckinDayReward): string {
  const parts: string[] = [];
  if ((reward.rewardType === "extra_quota" || reward.rewardType === "both") && reward.extraQuota > 0) {
    parts.push(`${reward.extraQuota}次下载`);
  }
  if ((reward.rewardType === "vip" || reward.rewardType === "both") && reward.vipDays > 0) {
    parts.push(`${reward.vipDays}天VIP`);
  }
  return parts.join(" + ") || reward.label || "签到好礼";
}

export function useCheckin() {
  const { isPreview, state: previewState, profile: previewSim } = useAdminPreviewContext();

  const [hostProfile, setHostProfile] = useState<HostUserProfile | null>(null);
  const [status, setStatus] = useState<CheckinStatusPayload | null>(() =>
    isPreview ? getSimulatedCheckinStatus(previewState.preset) : null,
  );
  const [loading, setLoading] = useState<boolean>(() => !isPreview);
  const [submitting, setSubmitting] = useState(false);
  const [errorMsg, setErrorMsg] = useState("");
  const [successTip, setSuccessTip] = useState("");
  const [selectedDayLog, setSelectedDayLog] = useState<CheckinLogItem | null>(null);

  const reload = useCallback(async (forceProfileRefresh = false) => {
    if (isPreview) return;
    setLoading(true);
    setErrorMsg("");
    try {
      const [profile, data] = await Promise.all([
        getHostUserProfile(forceProfileRefresh),
        requestHostSystemApi<CheckinStatusPayload>({ method: "GET", path: "/api/checkin/status" }),
      ]);
      setHostProfile(profile);
      setStatus(data);
    } catch (err) {
      setErrorMsg(err instanceof Error && err.message ? err.message : "加载签到信息失败");
    } finally {
      setLoading(false);
    }
  }, [isPreview]);

  useEffect(() => {
    if (isPreview) {
      setStatus(getSimulatedCheckinStatus(previewState.preset));
      setLoading(false);
      setErrorMsg("");
      setSuccessTip("");
      setSelectedDayLog(null);
      return;
    }
    void reload(false);
  }, [isPreview, previewState.preset, reload]);

  useEffect(() => {
    if (isPreview) return;
    let timer: ReturnType<typeof setTimeout> | undefined;
    const onAuthChanged = () => {
      if (timer !== undefined) clearTimeout(timer);
      timer = setTimeout(() => {
        timer = undefined;
        setSuccessTip("");
        setSelectedDayLog(null);
        void reload(true);
      }, 150);
    };
    window.addEventListener("pmAuthChanged", onAuthChanged);
    return () => {
      if (timer !== undefined) clearTimeout(timer);
      window.removeEventListener("pmAuthChanged", onAuthChanged);
    };
  }, [isPreview, reload]);

  const activeProfile: HostUserProfile | null = isPreview
    ? {
        isLoggedIn: previewSim.isLoggedIn,
        userId: previewSim.preset,
        username: previewSim.nickname,
        maskedEmail: "",
        maskedPhone: "",
        avatarUrl: previewSim.avatarUrl ?? "",
        vip: previewSim.isVip,
      }
    : hostProfile;

  const isLoggedIn = Boolean(status?.isLoggedIn || activeProfile?.isLoggedIn);
  const displayName = isLoggedIn ? activeProfile?.username || "PisaMusic 用户" : "未登录";

  const calendarMeta = useMemo(() => {
    const { year, month, date, monthKey } = parseServerDay(status?.serverDay);
    const firstDayUtc = new Date(Date.UTC(year, month - 1, 1)).getUTCDay();
    const leadingBlanks = (firstDayUtc + 6) % 7;
    const prevMonthDays = new Date(Date.UTC(year, month - 1, 0)).getUTCDate();
    const daysInMonth = new Date(Date.UTC(year, month, 0)).getUTCDate();
    const trailingBlanks = (7 - ((leadingBlanks + daysInMonth) % 7)) % 7;

    const cells: CalendarCell[] = [];
    for (let i = leadingBlanks - 1; i >= 0; i--) {
      const dayNum = prevMonthDays - i;
      cells.push({ key: `prev-${dayNum}`, dayNum, isCurrentMonth: false });
    }
    for (let dayNum = 1; dayNum <= daysInMonth; dayNum++) {
      cells.push({
        key: `${monthKey}-${pad2(dayNum)}`,
        dayNum,
        isCurrentMonth: true,
        dayKey: `${monthKey}-${pad2(dayNum)}`,
      });
    }
    for (let dayNum = 1; dayNum <= trailingBlanks; dayNum++) {
      cells.push({ key: `next-${dayNum}`, dayNum, isCurrentMonth: false });
    }

    const logMap = new Map<string, CheckinLogItem>();
    for (const item of status?.monthLogs ?? []) {
      logMap.set(item.checkinDay, item);
    }

    return { year, month, todayDate: date, cells, logMap };
  }, [status?.serverDay, status?.monthLogs]);

  const handleCheckin = async () => {
    if (!status || submitting) return;
    if (!status.enabled) return;

    if (!isLoggedIn) {
      if (isPreview) {
        setErrorMsg("后台预览切换为「标准用户」即可体验签到状态");
        return;
      }
      requestHostLogin();
      return;
    }

    if (status.checkedInToday) return;

    if (isPreview) {
      const dayReward = status.todayReward ?? status.rewards[status.nextCycleDay - 1];
      const nextStreak = status.currentStreak + 1;
      const newLog: CheckinLogItem = {
        id: `preview-${Date.now()}`,
        checkinDay: status.serverDay,
        streakDays: nextStreak,
        cycleDay: status.nextCycleDay,
        rewardType: dayReward?.rewardType ?? "extra_quota",
        extraQuotaGranted: dayReward?.extraQuota ?? 0,
        vipDaysGranted: dayReward?.vipDays ?? 0,
        vipLevelGranted: dayReward?.vipLevel ?? 1,
        rewardLabel: dayReward?.label ?? "签到好礼",
        createdAt: Date.now(),
      };
      setStatus({
        ...status,
        checkedInToday: true,
        currentStreak: nextStreak,
        completedCycleDays: status.nextCycleDay,
        totalDays: status.totalDays + 1,
        extraRemaining: status.extraRemaining + (dayReward?.extraQuota ?? 0),
        monthLogs: [...status.monthLogs.filter((l) => l.checkinDay !== newLog.checkinDay), newLog],
        recentLogs: [newLog, ...status.recentLogs].slice(0, 10),
      });
      setSelectedDayLog(newLog);
      setSuccessTip(`签到成功，已领取 ${newLog.rewardLabel}`);
      return;
    }

    setSubmitting(true);
    setErrorMsg("");
    setSuccessTip("");
    try {
      const res = await requestHostSystemApi<CheckinSubmitPayload>({
        method: "POST",
        path: "/api/checkin",
        body: {},
      });
      setStatus((prev) =>
        prev
          ? {
              ...prev,
              checkedInToday: true,
              currentStreak: res.currentStreak,
              completedCycleDays: res.cycleDay,
              totalDays: res.totalDays,
              extraRemaining: res.extraRemaining,
              monthLogs: [...prev.monthLogs.filter((l) => l.checkinDay !== res.log.checkinDay), res.log],
              recentLogs: [res.log, ...prev.recentLogs].slice(0, 10),
            }
          : prev,
      );
      setSelectedDayLog(res.log);
      setSuccessTip(`签到成功，已获得 ${res.log.rewardLabel}`);
    } catch (err) {
      setErrorMsg(err instanceof Error && err.message ? err.message : "签到失败，请稍后重试");
    } finally {
      setSubmitting(false);
    }
  };

  const buttonText = !status?.enabled
    ? "签到活动暂未开放"
    : !isLoggedIn
      ? `签到得·${formatButtonReward(status.todayReward)}`
      : status.checkedInToday
        ? "今日已签到"
        : submitting
          ? "正在签到…"
          : `签到得·${formatButtonReward(status.todayReward)}`;

  return {
    isPreview,
    activeProfile,
    isLoggedIn,
    displayName,
    status,
    loading,
    submitting,
    errorMsg,
    successTip,
    selectedDayLog,
    setSelectedDayLog,
    calendarMeta,
    buttonText,
    handleCheckin,
    reload: () => reload(true),
    triggerLogin: requestHostLogin,
  };
}
