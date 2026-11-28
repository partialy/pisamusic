import { CalendarCheck2, Check, Download, Gauge, History } from "lucide-react";
import { useLocation, useNavigate } from "react-router-dom";
import UserAvatar from "../../components/UserAvatar";
import {
  CN_DAY_LABELS,
  WEEKDAY_LABELS,
  formatDetailReward,
  useCheckin,
} from "../../hooks/useCheckin";
import DesktopButtonGroup from "../components/DesktopButtonGroup";
import DesktopCard from "../components/DesktopCard";
import DesktopPillButton from "../components/DesktopPillButton";
import DesktopShell from "../components/DesktopShell";

export default function DesktopCheckinPage() {
  const navigate = useNavigate();
  const { search } = useLocation();
  const {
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
    reload,
    triggerLogin,
  } = useCheckin();

  return (
    <DesktopShell
      title="每日签到"
      subtitle="每日签到领取永久额外下载次数或 VIP 时长，连签满 7 天享额外好礼"
      actions={
        <DesktopButtonGroup
          ariaLabel="签到快捷入口"
          items={[
            {
              key: "quota",
              label: isLoggedIn ? `额外次数 ${status?.extraRemaining ?? 0}` : "查看配额",
              icon: <Gauge className="h-3.5 w-3.5" />,
            },
            {
              key: "history",
              label: isLoggedIn ? `签到记录 (${status?.totalDays ?? 0})` : "签到记录",
              icon: <History className="h-3.5 w-3.5" />,
            },
          ]}
          onSelect={(key) => {
            if (key === "quota") navigate({ pathname: "/quota", search });
            else if (key === "history") navigate({ pathname: "/checkin/history", search });
          }}
        />
      }
    >
      {/* 顶部用户状态栏 */}
      <DesktopCard>
        <div className="flex flex-wrap items-center justify-between gap-4">
          <div className="flex min-w-0 items-center gap-3.5">
            <UserAvatar avatarUrl={activeProfile?.avatarUrl} name={displayName} size={48} />
            <div className="min-w-0 space-y-0.5">
              <div className="flex flex-wrap items-center gap-2">
                <span className="truncate text-[16.5px] font-bold text-[var(--yixi-text-primary)]">
                  {isLoggedIn ? displayName : "每日签到领奖励"}
                </span>
                {isLoggedIn ? (
                  <span className="yixi-soft-accent rounded-full border px-2.5 py-0.5 text-[11px] font-semibold">
                    已连签 {status?.currentStreak ?? 0} 天 · 累计 {status?.totalDays ?? 0} 天
                  </span>
                ) : null}
              </div>
              <p className="m-0 truncate text-[12.5px] text-[var(--yixi-text-secondary)]">
                {isLoggedIn
                  ? `当前永久额外下载次数 ${status?.extraRemaining ?? 0} 次`
                  : "登录 PisaMusic 账号即可记录签到日历并领取每日奖励"}
              </p>
            </div>
          </div>

          {!isLoggedIn && !isPreview ? (
            <DesktopPillButton variant="primary" size="sm" onClick={() => triggerLogin()}>
              去登录
            </DesktopPillButton>
          ) : null}
        </div>
      </DesktopCard>

      {loading ? (
        <div className="grid grid-cols-1 gap-4 lg:grid-cols-12">
          <DesktopCard className="lg:col-span-7">
            <div className="h-[320px] animate-pulse rounded-[12px] bg-[var(--yixi-surface-subtle)]" />
          </DesktopCard>
          <DesktopCard className="lg:col-span-5">
            <div className="h-[320px] animate-pulse rounded-[12px] bg-[var(--yixi-surface-subtle)]" />
          </DesktopCard>
        </div>
      ) : errorMsg && !status ? (
        <DesktopCard>
          <div className="flex flex-wrap items-center justify-between gap-3">
            <p className="m-0 text-[13.5px] text-[var(--danger)]">{errorMsg}</p>
            <DesktopPillButton variant="secondary" size="sm" onClick={() => void reload()}>
              重新加载
            </DesktopPillButton>
          </div>
        </DesktopCard>
      ) : (
        <div className="grid grid-cols-1 gap-4 lg:grid-cols-12 lg:items-start">
          {/* 左侧 7 列：当月签到日历卡片 */}
          <DesktopCard
            className="lg:col-span-7"
            title={`${calendarMeta.year}年${calendarMeta.month}月`}
            description={isLoggedIn ? `本月已累计签到 ${calendarMeta.logMap.size} 天，点击已签日期可查看当次奖励` : "登录后记录每日签到"}
          >
            <div className="space-y-2.5">
              <div className="grid grid-cols-7 text-center text-[11.5px] font-semibold text-[var(--yixi-text-secondary)]">
                {WEEKDAY_LABELS.map((w) => (
                  <div key={w} className="py-1">
                    {w}
                  </div>
                ))}
              </div>

              <div className="grid grid-cols-7 gap-1.5">
                {calendarMeta.cells.map((cell) => {
                  if (!cell.isCurrentMonth || !cell.dayKey) {
                    return (
                      <div key={cell.key} className="flex items-center justify-center py-0.5">
                        <div className="flex h-11 w-11 items-center justify-center text-[13.5px] text-[var(--yixi-text-tertiary)] opacity-45 select-none">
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

                  const cellStyle = isToday
                    ? {
                        borderColor: "var(--yixi-primary)",
                        backgroundColor: "var(--yixi-primary-soft)",
                      }
                    : isSelected
                      ? {
                          borderColor: "var(--yixi-border-strong)",
                          backgroundColor: "var(--yixi-surface-control-hover)",
                        }
                      : {
                          borderColor: "transparent",
                          backgroundColor: "transparent",
                        };

                  return (
                    <div key={cell.key} className="flex items-center justify-center py-0.5">
                      <button
                        type="button"
                        disabled={!log}
                        onClick={() => {
                          if (!log) return;
                          setSelectedDayLog((prev) => (prev?.id === log.id ? null : log));
                        }}
                        style={cellStyle}
                        className={`relative flex h-11 w-11 flex-col items-center justify-center rounded-full border-[1.5px] p-0 transition-colors ${
                          log ? "cursor-pointer hover:bg-[var(--yixi-surface-control-hover)]" : "cursor-default"
                        }`}
                      >
                        <span
                          className={`text-[14px] leading-none ${
                            isToday
                              ? "font-bold text-[var(--yixi-primary-soft-fg)]"
                              : isChecked
                                ? "font-semibold text-[var(--yixi-text-primary)]"
                                : isFuture
                                  ? "text-[var(--yixi-text-tertiary)]"
                                  : "text-[var(--yixi-text-primary)]"
                          }`}
                        >
                          {cell.dayNum}
                        </span>

                        {hasExtra || hasVip ? (
                          <div className="mt-0.5 flex h-3.5 items-center justify-center gap-0.5">
                            {hasExtra ? (
                              <Download className="h-3 w-3 text-[var(--yixi-primary)]" strokeWidth={2.3} />
                            ) : null}
                            {hasVip ? (
                              <span className="text-[11px] font-extrabold leading-none text-[var(--warning)]">V</span>
                            ) : null}
                          </div>
                        ) : null}

                        {isChecked ? (
                          <span
                            aria-label="已签到"
                            className="absolute -top-0.5 -right-0.5 flex h-4 w-4 items-center justify-center rounded-full bg-[var(--success)] text-[var(--success-foreground)]"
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
                <div className="rounded-[12px] bg-[var(--yixi-surface-subtle)] px-3.5 py-2.5 text-center text-[12.5px] text-[var(--yixi-text-secondary)]">
                  <span className="font-semibold text-[var(--yixi-text-primary)]">{selectedDayLog.checkinDay}</span>
                  {" · 连签第 "}
                  {selectedDayLog.streakDays}
                  {" 天 · 领取 "}
                  <span className="font-semibold text-[var(--yixi-text-primary)]">{selectedDayLog.rewardLabel}</span>
                </div>
              ) : null}
            </div>
          </DesktopCard>

          {/* 右侧 5 列：签到操作卡 + 7 日奖励阶梯卡 + 规则卡 */}
          <div className="space-y-4 lg:col-span-5">
            <DesktopCard title="今日签到">
              <div className="space-y-3">
                <DesktopPillButton
                  variant={isLoggedIn && (status?.checkedInToday || !status?.enabled) ? "secondary" : "primary"}
                  size="lg"
                  icon={<CalendarCheck2 className="h-4 w-4" />}
                  disabled={!status?.enabled || Boolean(isLoggedIn && status?.checkedInToday) || submitting}
                  onClick={() => void handleCheckin()}
                  className="w-full"
                >
                  {buttonText}
                </DesktopPillButton>

                {successTip ? (
                  <div className="rounded-[12px] bg-success-soft px-3.5 py-2.5 text-center text-[12.5px] font-medium text-success-soft-foreground">
                    {successTip}
                  </div>
                ) : errorMsg ? (
                  <div className="rounded-[12px] bg-danger-soft px-3.5 py-2.5 text-center text-[12.5px] font-medium text-danger-soft-foreground">
                    {errorMsg}
                  </div>
                ) : isLoggedIn && status?.checkedInToday ? (
                  <p className="m-0 text-center text-[12px] text-[var(--yixi-text-secondary)]">
                    今日已完成签到，明天 00:00 后可继续
                  </p>
                ) : null}
              </div>
            </DesktopCard>

            {status && status.rewards.length > 0 ? (
              <DesktopCard title="7 日连签奖励阶梯">
                <div className="space-y-2">
                  {status.rewards.map((item) => {
                    const isActiveDay = isLoggedIn
                      ? status.checkedInToday
                        ? item.day === status.completedCycleDays
                        : item.day === status.nextCycleDay
                      : item.day === 1;
                    return (
                      <div
                        key={item.day}
                        className={`flex items-center justify-between gap-2 rounded-[10px] px-2.5 py-1.5 text-[12.5px] ${
                          isActiveDay
                            ? "yixi-soft-accent border font-semibold"
                            : "text-[var(--yixi-text-secondary)]"
                        }`}
                      >
                        <span>
                          {CN_DAY_LABELS[item.day - 1] ?? `第${item.day}天`}：{formatDetailReward(item)}
                        </span>
                        {isActiveDay ? <span className="shrink-0 text-[11px] font-bold">今日</span> : null}
                      </div>
                    );
                  })}
                </div>
              </DesktopCard>
            ) : null}

            {status?.rulesNote ? (
              <DesktopCard title="规则说明">
                <p className="m-0 text-[12.5px] leading-relaxed text-[var(--yixi-text-secondary)]">
                  {status.rulesNote}
                </p>
              </DesktopCard>
            ) : null}
          </div>
        </div>
      )}
    </DesktopShell>
  );
}
