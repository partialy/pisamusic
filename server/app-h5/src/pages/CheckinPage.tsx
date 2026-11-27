import { useNavigate } from "react-router-dom";
import { Button } from "@heroui/react";
import { Check, ChevronRight, Download } from "lucide-react";
import H5HeaderLayout from "../components/H5HeaderLayout";
import UserAvatar from "../components/UserAvatar";
import DesktopCheckinPage from "../desktop/pages/DesktopCheckinPage";
import {
  CN_DAY_LABELS,
  WEEKDAY_LABELS,
  formatDetailReward,
  useCheckin,
} from "../hooks/useCheckin";
import { useIsPcPlatform } from "../utils/hostBridge";

function MobileCheckinPage() {
  const navigate = useNavigate();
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
    <H5HeaderLayout
      title="每日签到"
      hideLargeHeader
      scrollFadeThreshold={56}
      headerRightOnScroll={
        isLoggedIn ? <UserAvatar avatarUrl={activeProfile?.avatarUrl} name={displayName} size={28} /> : null
      }
    >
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
          <Button size="sm" variant="secondary" className="shrink-0 rounded-full" onPress={() => triggerLogin()}>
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
          <Button size="sm" variant="secondary" className="rounded-full" onPress={() => void reload()}>
            重新加载
          </Button>
        </section>
      ) : (
        <>
          <section className="space-y-2 border-t border-b border-separator py-3">
            <div className="flex items-center justify-between">
              <h2 className="text-[15px] font-bold text-foreground">
                {calendarMeta.year}年{calendarMeta.month}月
              </h2>
              <span className="text-[12px] text-muted">
                {isLoggedIn ? `本月已签 ${calendarMeta.logMap.size} 天` : "登录后记录每日签到"}
              </span>
            </div>

            <div className="grid grid-cols-7 text-center text-[11px] font-medium text-muted">
              {WEEKDAY_LABELS.map((w) => (
                <div key={w} className="py-0.5">
                  {w}
                </div>
              ))}
            </div>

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
                          {hasExtra ? <Download className="h-3.5 w-3.5 text-accent" strokeWidth={2.3} /> : null}
                          {hasVip ? <span className="text-[11.5px] font-extrabold leading-none text-warning">V</span> : null}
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

          <section className="space-y-2">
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

          <section className="divide-y divide-separator border-t border-b border-separator">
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

          {status?.rulesNote ? (
            <section className="space-y-1">
              <h2 className="text-[13.5px] font-semibold text-muted">规则说明</h2>
              <p className="m-0 text-[12.5px] leading-relaxed text-muted">{status.rulesNote}</p>
            </section>
          ) : null}

          {status && status.rewards.length > 0 ? (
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
          ) : null}
        </>
      )}
    </H5HeaderLayout>
  );
}

export default function CheckinPage() {
  const isPc = useIsPcPlatform();
  return isPc ? <DesktopCheckinPage /> : <MobileCheckinPage />;
}
