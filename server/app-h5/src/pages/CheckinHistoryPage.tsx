import { Button } from "@heroui/react";
import { CalendarCheck2, Download } from "lucide-react";
import H5HeaderLayout from "../components/H5HeaderLayout";
import DesktopCheckinHistoryPage from "../desktop/pages/DesktopCheckinHistoryPage";
import { formatCheckinTime, useCheckinHistory } from "../hooks/useCheckinHistory";
import { useIsPcPlatform } from "../utils/hostBridge";

function MobileCheckinHistoryPage() {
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
    <H5HeaderLayout
      title="签到记录"
      subtitle={isLoggedIn ? `累计已签到 ${total} 次，展示每次获得的实际奖励` : "登录后查看个人历史签到流水"}
    >
      {loading ? (
        <div className="divide-y divide-separator border-t border-b border-separator">
          {[0, 1, 2, 3].map((i) => (
            <div key={i} className="flex items-center justify-between py-3.5">
              <div className="space-y-1.5">
                <div className="h-4 w-24 animate-pulse rounded bg-surface-tertiary" />
                <div className="h-3 w-32 animate-pulse rounded bg-surface-tertiary" />
              </div>
              <div className="h-6 w-20 animate-pulse rounded-full bg-surface-tertiary" />
            </div>
          ))}
        </div>
      ) : !isLoggedIn ? (
        <section className="space-y-3 border-t border-b border-separator py-8 text-center">
          <p className="m-0 text-[13.5px] text-muted">登录后可查看完整历史签到记录</p>
          {!isPreview ? (
            <Button size="sm" className="rounded-full" onPress={() => triggerLogin()}>
              前往登录
            </Button>
          ) : null}
        </section>
      ) : errorMsg && items.length === 0 ? (
        <section className="space-y-3 border-t border-b border-separator py-8 text-center">
          <p className="m-0 text-[13px] text-danger">{errorMsg}</p>
          <Button size="sm" variant="secondary" className="rounded-full" onPress={() => void reload()}>
            重新加载
          </Button>
        </section>
      ) : items.length === 0 ? (
        <section className="flex flex-col items-center gap-2 border-t border-b border-separator py-10 text-center">
          <CalendarCheck2 className="h-7 w-7 text-muted" />
          <p className="m-0 text-[13.5px] text-muted">暂无签到记录，快去签到领奖励吧</p>
        </section>
      ) : (
        <section className="space-y-3">
          <div className="divide-y divide-separator border-t border-b border-separator">
            {items.map((item) => (
              <div key={item.id} className="flex items-center justify-between gap-3 py-3.5">
                <div className="min-w-0 space-y-0.5">
                  <div className="text-[14.5px] font-medium text-foreground">{item.checkinDay}</div>
                  <div className="text-[12px] text-muted">
                    连续第 {item.streakDays} 天{item.createdAt ? ` · ${formatCheckinTime(item.createdAt)}` : ""}
                  </div>
                </div>

                <div className="flex shrink-0 flex-wrap items-center justify-end gap-1.5">
                  {item.extraQuotaGranted > 0 ? (
                    <span className="inline-flex items-center gap-1 rounded-full bg-accent-soft px-2.5 py-1 text-[12px] font-semibold text-accent-soft-foreground">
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
              <Button
                size="sm"
                variant="secondary"
                className="rounded-full px-6"
                isDisabled={loadingMore}
                onPress={() => void loadMore()}
              >
                {loadingMore ? "加载中…" : "加载更多"}
              </Button>
            </div>
          ) : null}
        </section>
      )}
    </H5HeaderLayout>
  );
}

export default function CheckinHistoryPage() {
  const isPc = useIsPcPlatform();
  return isPc ? <DesktopCheckinHistoryPage /> : <MobileCheckinHistoryPage />;
}
