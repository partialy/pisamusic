import { CalendarCheck2, Download, RefreshCw } from "lucide-react";
import { formatCheckinTime, useCheckinHistory } from "../../hooks/useCheckinHistory";
import DesktopCard from "../components/DesktopCard";
import DesktopPillButton from "../components/DesktopPillButton";
import DesktopShell from "../components/DesktopShell";

export default function DesktopCheckinHistoryPage() {
  const {
    isPreview,
    isLoggedIn,
    items,
    total,
    hasMore,
    loading,
    loadingMore,
    errorMsg,
    reload,
    loadMore,
    triggerLogin,
  } = useCheckinHistory();

  return (
    <DesktopShell
      title="签到记录"
      subtitle={isLoggedIn ? `累计已签到 ${total} 次，展示每次获得的实际奖励` : "登录后查看个人历史签到流水"}
      backTo="/checkin"
      backLabel="返回签到"
      hideNavStrip
      actions={
        !isPreview && isLoggedIn ? (
          <DesktopPillButton
            variant="secondary"
            size="sm"
            icon={<RefreshCw className="h-3.5 w-3.5" />}
            disabled={loading}
            onClick={() => void reload()}
          >
            刷新
          </DesktopPillButton>
        ) : null
      }
    >
      <DesktopCard>
        {loading ? (
          <div className="space-y-3">
            {[0, 1, 2, 3].map((i) => (
              <div key={i} className="flex items-center justify-between py-2">
                <div className="space-y-1.5">
                  <div className="h-4 w-28 animate-pulse rounded bg-[var(--yixi-surface-subtle)]" />
                  <div className="h-3 w-36 animate-pulse rounded bg-[var(--yixi-surface-subtle)]" />
                </div>
                <div className="h-6 w-20 animate-pulse rounded-full bg-[var(--yixi-surface-subtle)]" />
              </div>
            ))}
          </div>
        ) : !isLoggedIn ? (
          <div className="flex flex-col items-center gap-3 py-8 text-center">
            <p className="m-0 text-[13.5px] text-[var(--yixi-text-secondary)]">登录后可查看完整历史签到记录</p>
            {!isPreview ? (
              <DesktopPillButton variant="primary" size="sm" onClick={() => triggerLogin()}>
                前往登录
              </DesktopPillButton>
            ) : null}
          </div>
        ) : errorMsg && items.length === 0 ? (
          <div className="flex flex-col items-center gap-3 py-8 text-center">
            <p className="m-0 text-[13.5px] text-[var(--danger)]">{errorMsg}</p>
            <DesktopPillButton variant="secondary" size="sm" onClick={() => void reload()}>
              重新加载
            </DesktopPillButton>
          </div>
        ) : items.length === 0 ? (
          <div className="flex flex-col items-center gap-2.5 py-10 text-center">
            <CalendarCheck2 className="h-8 w-8 text-[var(--yixi-text-tertiary)]" />
            <p className="m-0 text-[13.5px] text-[var(--yixi-text-secondary)]">暂无签到记录，快去签到领奖励吧</p>
          </div>
        ) : (
          <div className="space-y-4">
            <div className="divide-y yixi-divider">
              {items.map((item) => (
                <div
                  key={item.id}
                  className="yixi-row-hover flex items-center justify-between gap-4 rounded-[10px] px-3 py-3 transition-colors"
                >
                  <div className="min-w-0 space-y-0.5">
                    <div className="flex items-center gap-2.5">
                      <span className="text-[14px] font-semibold text-[var(--yixi-text-primary)]">
                        {item.checkinDay}
                      </span>
                      <span className="rounded-full bg-[var(--yixi-surface-subtle)] px-2 py-0.5 text-[11px] font-medium text-[var(--yixi-text-secondary)]">
                        连签第 {item.streakDays} 天
                      </span>
                    </div>
                    {item.createdAt ? (
                      <div className="text-[12px] text-[var(--yixi-text-secondary)]">
                        签到时间 {formatCheckinTime(item.createdAt)}
                      </div>
                    ) : null}
                  </div>

                  <div className="flex shrink-0 flex-wrap items-center justify-end gap-2">
                    {item.extraQuotaGranted > 0 ? (
                      <span className="yixi-soft-accent inline-flex items-center gap-1 rounded-full border px-2.5 py-1 text-[12px] font-semibold">
                        <Download className="h-3 w-3" />
                        <span>+{item.extraQuotaGranted}次</span>
                      </span>
                    ) : null}
                    {item.vipDaysGranted > 0 ? (
                      <span className="inline-flex items-center gap-1 rounded-full bg-warning-soft px-2.5 py-1 text-[12px] font-semibold text-warning-soft-foreground">
                        <span className="font-extrabold">V</span>
                        <span>+{item.vipDaysGranted}天</span>
                      </span>
                    ) : null}
                  </div>
                </div>
              ))}
            </div>

            {hasMore ? (
              <div className="flex justify-center pt-1">
                <DesktopPillButton
                  variant="secondary"
                  size="sm"
                  disabled={loadingMore}
                  onClick={() => void loadMore()}
                >
                  {loadingMore ? "加载中…" : "加载更多"}
                </DesktopPillButton>
              </div>
            ) : null}
          </div>
        )}
      </DesktopCard>
    </DesktopShell>
  );
}
