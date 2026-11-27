import { useCallback, useEffect, useMemo, useState } from "react";
import { useNavigate } from "react-router-dom";
import { Button } from "@heroui/react";
import { Check, ChevronRight, Download } from "lucide-react";
import H5HeaderLayout from "../components/H5HeaderLayout";
import UserAvatar from "../components/UserAvatar";
import {
  getHostUserProfile,
  isPcPlatform,
  requestHostLogin,
  requestHostSystemApi,
  type HostUserProfile,
} from "../utils/hostBridge";
import { getSimulatedCheckinStatus, useAdminPreviewContext } from "../utils/previewBridge";

type CheckinRewardType = "extra_quota" | "vip" | "both";

type CheckinDayReward = {
  day: number;
  rewardType: CheckinRewardType;
  extraQuota: number;
  vipDays: number;
  vipLevel: number;
  label: string;
};

type CheckinLogItem = {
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

type CheckinStatusPayload = {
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

type CalendarCell = {
  key: string;
  dayNum: number;
  isCurrentMonth: boolean;
  dayKey?: string;
};

const WEEKDAY_LABELS = ["一", "二", "三", "四", "五", "六", "日"];
const CN_DAY_LABELS = ["第一天", "第二天", "第三天", "第四天", "第五天", "第六天", "第七天"];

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

function formatButtonReward(reward?: CheckinDayReward | null): string {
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

function formatDetailReward(reward: CheckinDayReward): string {
  const parts: string[] = [];
  if ((reward.rewardType === "extra_quota" || reward.rewardType === "both") && reward.extraQuota > 0) {
    parts.push(`${reward.extraQuota}次下载`);
  }
  if ((reward.rewardType === "vip" || reward.rewardType === "both") && reward.vipDays > 0) {
    parts.push(`${reward.vipDays}天VIP`);
  }
  return parts.join(" + ") || reward.label || "签到好礼";
}

export default function CheckinPage() {
  const navigate = useNavigate();
  const isPc = isPcPlatform();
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

  const loadCheckinStatus = useCallback(async () => {
    if (isPreview) return;
    setLoading(true);
    setErrorMsg("");
    try {
      const [profile, data] = await Promise.all([
        getHostUserProfile(),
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
    void loadCheckinStatus();
  }, [isPreview, previewState.preset, loadCheckinStatus]);

  useEffect(() => {
    if (isPreview) return;
    const onAuthChanged = () => {
      setSuccessTip("");
      setSelectedDayLog(null);
      void loadCheckinStatus();
    };
    window.addEventListener("pmAuthChanged", onAuthChanged);
    return () => window.removeEventListener("pmAuthChanged", onAuthChanged);
  }, [isPreview, loadCheckinStatus]);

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
    const firstDayUtc = new Date(Date.UTC(year, month - 1, 1)).getUTCDay(); // 0=周日..6=周六
    const leadingBlanks = (firstDayUtc + 6) % 7; // 周一作为第1列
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

  return (
    <H5HeaderLayout
      title="每日签到"
      hideLargeHeader
      scrollFadeThreshold={56}
      headerRightOnScroll={
        isLoggedIn ? <UserAvatar avatarUrl={activeProfile?.avatarUrl} name={displayName} size={28} /> : null
      }
    >
      {/* 顶部用户信息（扁平直铺） */}
      <section className="flex items-center justify-between gap-3 pt-1">
        <div className="flex min-w-0 flex-1 items-center gap-3.5">
          <UserAvatar avatarUrl={activeProfile?.avatarUrl} name={displayName} size={48} />
          <div className="min-w-0 flex-1 space-y-0.5">
            <div className="truncate text-[17px] font-bold tracking-tight text-foreground">
              {isLoggedIn ? displayName : "每日签到领奖励"}
            </div>
            <div className="truncate text-[12.5px] text-muted">
              {isLoggedIn
                ? `已连续签到 ${status?.currentStreak ?? 0} 天 · 累计 ${status?.totalDays ?? 0} 天`
                : "登录 PisaMusic 账号即可领取每日下载次数或 VIP"}
            </div>
          </div>
        </div>

        {!isLoggedIn && !isPreview ? (
          <Button size="sm" variant="secondary" className="shrink-0 rounded-full" onPress={() => requestHostLogin()}>
            去登录
          </Button>
        ) : null}
      </section>

      {loading ? (
        <section className="space-y-3">
          <div className="h-[268px] w-full animate-pulse rounded-2xl bg-surface-secondary" />
          <div className="h-11 w-full animate-pulse rounded-full bg-surface-secondary" />
        </section>
      ) : errorMsg && !status ? (
        <section className="space-y-3 border-t border-b border-separator py-8 text-center">
          <p className="m-0 text-[13px] text-danger">{errorMsg}</p>
          <Button size="sm" variant="secondary" className="rounded-full" onPress={() => void loadCheckinStatus()}>
            重新加载
          </Button>
        </section>
      ) : (() => {
        const calendarNode = (
          /* 当月签到日历（紧凑行距，含暗淡跨月不可点击日期，无多重卡片套娃） */
          <section
            className={
              isPc
                ? "space-y-3 rounded-2xl border border-border bg-surface p-5"
                : "space-y-2 border-t border-b border-separator py-3"
            }
          >
            <div className="flex items-center justify-between">
              <h2 className="text-[15px] font-bold text-foreground">
                {calendarMeta.year}年{calendarMeta.month}月
              </h2>
              <span className="text-[12px] text-muted">
                {isLoggedIn ? `本月已签 ${calendarMeta.logMap.size} 天` : "登录后记录每日签到"}
              </span>
            </div>

            {/* 星期栏 */}
            <div className="grid grid-cols-7 text-center text-[11px] font-medium text-muted">
              {WEEKDAY_LABELS.map((w) => (
                <div key={w} className="py-0.5">
                  {w}
                </div>
              ))}
            </div>

            {/* 日期网格 */}
            <div className="grid grid-cols-7 gap-y-1">
              {calendarMeta.cells.map((cell) => {
                if (!cell.isCurrentMonth || !cell.dayKey) {
                  return (
                    <div key={cell.key} className="flex items-center justify-center py-0.5">
                      <div className="flex h-11 w-11 items-center justify-center text-[14px] text-calendar-outside select-none">
                        {cell.dayNum}
                      </div>
                    </div>
                  );
                }

                const log = isLoggedIn ? calendarMeta.logMap.get(cell.dayKey) : undefined;
                const isToday = cell.dayNum === calendarMeta.todayDate;
                const isFuture = cell.dayNum > calendarMeta.todayDate;
                const isChecked = Boolean(log);
                const isSelected = Boolean(log && selectedDayLog?.id === log.id);

                // 当次奖励图标：已签日期显示实际领取奖励；今日未签预览今日待领奖励；其余不显示
                let hasExtra = false;
                let hasVip = false;
                if (log) {
                  hasExtra = log.extraQuotaGranted > 0;
                  hasVip = log.vipDaysGranted > 0;
                } else if (isToday && status?.enabled && !status.checkedInToday && status.todayReward) {
                  hasExtra =
                    (status.todayReward.rewardType === "extra_quota" || status.todayReward.rewardType === "both") &&
                    status.todayReward.extraQuota > 0;
                  hasVip =
                    (status.todayReward.rewardType === "vip" || status.todayReward.rewardType === "both") &&
                    status.todayReward.vipDays > 0;
                }

                const hasRewardIcon = hasExtra || hasVip;

                const circleClass = isToday
                  ? "border-[1.5px] border-accent bg-accent-soft"
                  : isSelected
                    ? "bg-surface-secondary"
                    : "bg-transparent";

                const numberClass = isToday
                  ? "font-bold text-accent-soft-foreground"
                  : isChecked
                    ? "font-semibold text-foreground"
                    : isFuture
                      ? "text-muted"
                      : "text-foreground";

                return (
                  <div key={cell.key} className="flex items-center justify-center py-0.5">
                    <button
                      type="button"
                      disabled={!log}
                      onClick={() => {
                        if (!log) return;
                        setSelectedDayLog((prev) => (prev?.id === log.id ? null : log));
                      }}
                      className={`relative flex h-11 w-11 flex-col items-center justify-center rounded-full border-0 p-0 transition-colors ${circleClass} ${
                        log ? "cursor-pointer active:opacity-75" : "cursor-default"
                      }`}
                    >
                      <span className={`text-[14.5px] leading-none ${numberClass}`}>{cell.dayNum}</span>

                      {hasRewardIcon ? (
                        <div className="mt-0.5 flex h-3.5 items-center justify-center gap-0.5">
                          {hasExtra ? (
                            <Download className="h-3.5 w-3.5 text-accent" strokeWidth={2.3} />
                          ) : null}
                          {hasVip ? (
                            <span className="text-[11.5px] font-extrabold leading-none text-warning">V</span>
                          ) : null}
                        </div>
                      ) : null}

                      {isChecked ? (
                        <span
                          aria-label="已签到"
                          className="absolute -top-0.5 -right-0.5 flex h-4 w-4 items-center justify-center rounded-full bg-success text-success-foreground"
                        >
                          <Check className="h-2.5 w-2.5" strokeWidth={3} />
                        </span>
                      ) : null}
                    </button>
                  </div>
                );
              })}
            </div>

            {selectedDayLog ? (
              <div className="rounded-xl bg-surface-secondary px-3 py-2 text-center text-[12px] text-muted">
                <span className="font-medium text-foreground">{selectedDayLog.checkinDay}</span> · 连签第{" "}
                {selectedDayLog.streakDays} 天 · 领取{" "}
                <span className="font-semibold text-foreground">{selectedDayLog.rewardLabel}</span>
              </div>
            ) : null}
          </section>
        );

        const actionNode = (
          /* 主签到按钮 */
          <section className={isPc ? "space-y-2.5 rounded-2xl border border-border bg-surface p-5" : "space-y-2"}>
            <Button
              fullWidth
              size="lg"
              variant={isLoggedIn && (status?.checkedInToday || !status?.enabled) ? "secondary" : "primary"}
              isDisabled={!status?.enabled || Boolean(isLoggedIn && status?.checkedInToday) || submitting}
              onPress={() => void handleCheckin()}
              className="h-11 rounded-full text-[15px] font-semibold"
            >
              {buttonText}
            </Button>

            {successTip ? (
              <div className="rounded-2xl bg-success-soft px-3.5 py-2.5 text-center text-[13px] font-medium text-success-soft-foreground">
                {successTip}
              </div>
            ) : errorMsg ? (
              <div className="rounded-2xl bg-danger-soft px-3.5 py-2.5 text-center text-[13px] font-medium text-danger-soft-foreground">
                {errorMsg}
              </div>
            ) : isLoggedIn && status?.checkedInToday ? (
              <p className="m-0 text-center text-[12px] text-muted">明天 00:00 后可继续签到</p>
            ) : null}
          </section>
        );

        const linksNode = (
          /* 资产与流水入口 */
          <section
            className={
              isPc
                ? "divide-y divide-separator rounded-2xl border border-border bg-surface px-4"
                : "divide-y divide-separator border-t border-b border-separator"
            }
          >
            <button
              type="button"
              onClick={() => navigate("/quota")}
              className="flex w-full items-center justify-between gap-3 py-3.5 text-left transition-opacity active:opacity-70"
            >
              <span className="text-[14.5px] font-medium text-foreground">当前永久额外次数</span>
              <div className="flex items-center gap-1.5 text-[13.5px]">
                <span className="font-semibold text-accent">
                  {isLoggedIn ? `${status?.extraRemaining ?? 0} 次` : "查看配额"}
                </span>
                <ChevronRight className="h-4 w-4 text-muted" />
              </div>
            </button>

            <button
              type="button"
              onClick={() => navigate("/checkin/history")}
              className="flex w-full items-center justify-between gap-3 py-3.5 text-left transition-opacity active:opacity-70"
            >
              <span className="text-[14.5px] font-medium text-foreground">签到记录</span>
              <div className="flex items-center gap-1.5 text-[13.5px]">
                <span className="font-semibold text-foreground">
                  {isLoggedIn ? `${status?.totalDays ?? 0}天` : "查看记录"}
                </span>
                <ChevronRight className="h-4 w-4 text-muted" />
              </div>
            </button>
          </section>
        );

        const rulesNode = status?.rulesNote ? (
          <section className="space-y-1">
            <h2 className="text-[13.5px] font-semibold text-muted">规则说明</h2>
            <p className="m-0 text-[12.5px] leading-relaxed text-muted">{status.rulesNote}</p>
          </section>
        ) : null;

        const rewardsNode =
          status && status.rewards.length > 0 ? (
            <section className="space-y-1.5">
              <div className="text-[13.5px] font-semibold text-muted">当前奖励详情：</div>
              <div className="space-y-1 text-[12.5px] leading-relaxed text-muted">
                {status.rewards.map((item) => {
                  const isActiveDay = isLoggedIn
                    ? status.checkedInToday
                      ? item.day === status.completedCycleDays
                      : item.day === status.nextCycleDay
                    : item.day === 1;
                  return (
                    <div key={item.day} className="flex items-center justify-between gap-2">
                      <span className={isActiveDay ? "font-medium text-foreground" : undefined}>
                        {CN_DAY_LABELS[item.day - 1] ?? `第${item.day}天`}：{formatDetailReward(item)}
                      </span>
                      {isActiveDay ? (
                        <span className="shrink-0 rounded-full bg-accent-soft px-2 py-0.5 text-[10.5px] font-medium text-accent-soft-foreground">
                          今日
                        </span>
                      ) : null}
                    </div>
                  );
                })}
              </div>
            </section>
          ) : null;

        if (isPc) {
          return (
            <div className="grid grid-cols-1 gap-6 md:grid-cols-[minmax(0,1.08fr)_minmax(0,0.92fr)] md:items-start">
              {calendarNode}
              <div className="space-y-4">
                {actionNode}
                {linksNode}
                {rulesNode || rewardsNode ? (
                  <div className="space-y-4 rounded-2xl border border-border bg-surface p-5">
                    {rulesNode}
                    {rewardsNode}
                  </div>
                ) : null}
              </div>
            </div>
          );
        }

        return (
          <>
            {calendarNode}
            {actionNode}
            {linksNode}
            {rulesNode}
            {rewardsNode}
          </>
        );
      })()}
    </H5HeaderLayout>
  );
}
