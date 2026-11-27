import { useNavigate } from "react-router-dom";
import { Button } from "@heroui/react";
import { ChevronRight, RefreshCw } from "lucide-react";
import H5HeaderLayout from "../components/H5HeaderLayout";
import UserAvatar from "../components/UserAvatar";
import DesktopQuotaQueryPage from "../desktop/pages/DesktopQuotaQueryPage";
import { useQuotaQuery } from "../hooks/useQuotaQuery";
import { useIsPcPlatform } from "../utils/hostBridge";
import { formatNextResetLabel } from "../utils/quotaFormat";

function getRemainingTextClass(remaining: number, limit: number): string {
  if (remaining <= 0) return "text-danger";
  if (limit > 0 && remaining / limit <= 0.15) return "text-warning";
  return "text-accent";
}

function MobileQuotaQueryPage() {
  const navigate = useNavigate();
  const {
    isPreview,
    activeProfile,
    activeQuota,
    periodRows,
    isLoggedIn,
    displayName,
    maskedContact,
    loading,
    errorMsg,
    reload,
    triggerLogin,
  } = useQuotaQuery({ autoPromptLogin: true });

  return (
    <H5HeaderLayout
      title="下载配额"
      hideLargeHeader
      scrollFadeThreshold={56}
      headerRightOnScroll={
        isLoggedIn ? (
          <UserAvatar avatarUrl={activeProfile?.avatarUrl} name={displayName} size={28} />
        ) : null
      }
    >
      {/* 顶部用户信息（直铺页面顶部，无外框卡片） */}
      <section className="flex items-center justify-between gap-3 pt-1">
        <div className="flex min-w-0 flex-1 items-center gap-3.5">
          <UserAvatar avatarUrl={activeProfile?.avatarUrl} name={displayName} size={52} />
          <div className="min-w-0 flex-1 space-y-0.5">
            <div className="truncate text-[18px] font-bold tracking-tight text-foreground">{displayName}</div>
            {maskedContact ? (
              <div className="truncate text-[13px] text-muted">{maskedContact}</div>
            ) : !isLoggedIn ? (
              <div className="truncate text-[13px] text-muted">登录后查看账号下载配额</div>
            ) : null}
          </div>
        </div>

        {!isLoggedIn && !isPreview ? (
          <Button size="sm" className="shrink-0 rounded-full" onPress={() => triggerLogin()}>
            去登录
          </Button>
        ) : null}
      </section>

      {/* 配额详情（扁平分割线直铺，不嵌套多重卡片） */}
      {isLoggedIn ? (
        <section className="space-y-2">
          <div className="flex items-center justify-between">
            <h2 className="text-[14px] font-semibold text-muted">配额详情</h2>
            {!isPreview && !loading ? (
              <button
                type="button"
                onClick={() => void reload()}
                className="inline-flex items-center gap-1 border-0 bg-transparent p-0 text-[12px] text-muted transition-opacity active:opacity-60"
              >
                <RefreshCw className="h-3.5 w-3.5" />
                <span>刷新</span>
              </button>
            ) : null}
          </div>

          {loading ? (
            <div className="divide-y divide-separator border-t border-b border-separator">
              {[0, 1, 2].map((idx) => (
                <div key={idx} className="space-y-2.5 py-3.5">
                  <div className="flex items-center justify-between">
                    <div className="h-4 w-20 animate-pulse rounded bg-surface-tertiary" />
                    <div className="h-4 w-16 animate-pulse rounded bg-surface-tertiary" />
                  </div>
                  <div className="h-1.5 w-full animate-pulse rounded-full bg-surface-tertiary" />
                  <div className="flex items-center justify-between">
                    <div className="h-3 w-24 animate-pulse rounded bg-surface-tertiary" />
                    <div className="h-3 w-28 animate-pulse rounded bg-surface-tertiary" />
                  </div>
                </div>
              ))}
            </div>
          ) : errorMsg ? (
            <div className="space-y-3 border-t border-b border-separator py-6 text-center">
              <p className="m-0 text-[13px] text-danger">{errorMsg}</p>
              <Button size="sm" variant="secondary" className="rounded-full" onPress={() => void reload()}>
                重新加载
              </Button>
            </div>
          ) : activeQuota ? (
            <div className="divide-y divide-separator border-t border-b border-separator">
              {periodRows.length > 0 ? (
                periodRows.map((row) => {
                  const limit = row.dim.limit ?? 0;
                  const used = Math.max(0, row.dim.used);
                  const remaining = Math.max(0, row.dim.remaining ?? Math.max(0, limit - used));
                  const remainingPercent = limit > 0 ? Math.min(100, (remaining / limit) * 100) : 0;

                  return (
                    <div key={row.key} className="space-y-2 py-3.5">
                      <div className="flex items-center justify-between gap-3">
                        <span className="text-[14px] font-semibold text-foreground">{row.title}</span>
                        <span className={`text-[13px] font-semibold ${getRemainingTextClass(remaining, limit)}`}>
                          剩余 {remaining} 次
                        </span>
                      </div>

                      <div
                        role="meter"
                        aria-label={`${row.title}剩余配额`}
                        aria-valuemin={0}
                        aria-valuemax={100}
                        aria-valuenow={remainingPercent}
                        aria-valuetext={`剩余 ${remaining} 次，共 ${limit} 次`}
                        className="h-1.5 w-full overflow-hidden rounded-full bg-surface-tertiary"
                      >
                        <div
                          className={`h-full rounded-full transition-[width] duration-300 ${remainingPercent <= 15 ? "bg-warning" : "bg-accent"}`}
                          style={{ width: `${remainingPercent}%` }}
                        />
                      </div>

                      <div className="flex items-center justify-between gap-3 text-[12px] text-muted">
                        <span>
                          已用 {used} / {limit} 次
                        </span>
                        <span>{formatNextResetLabel(row.key)}</span>
                      </div>
                    </div>
                  );
                })
              ) : (
                <div className="py-3.5 text-[13px] text-muted">当前账号暂无周期下载次数限制</div>
              )}

              <div className="flex items-center justify-between gap-3 py-3.5">
                <span className="text-[14px] font-medium text-foreground">永久额外次数</span>
                <span className="text-[14px] font-semibold text-foreground">{activeQuota.extraRemaining} 次</span>
              </div>
            </div>
          ) : null}
        </section>
      ) : null}

      {/* 相关引导入口 */}
      <section className="divide-y divide-separator border-t border-b border-separator">
        <button
          type="button"
          onClick={() => navigate("/quota-rules")}
          className="flex w-full items-center justify-between gap-3 py-3.5 text-left transition-opacity active:opacity-70"
        >
          <span className="text-[14.5px] font-medium text-foreground">为什么会限额？</span>
          <ChevronRight className="h-4 w-4 shrink-0 text-muted" />
        </button>

        <button
          type="button"
          onClick={() => navigate("/boost")}
          className="flex w-full items-center justify-between gap-3 py-3.5 text-left transition-opacity active:opacity-70"
        >
          <span className="text-[14.5px] font-medium text-foreground">如何提高限额？</span>
          <ChevronRight className="h-4 w-4 shrink-0 text-muted" />
        </button>
      </section>
    </H5HeaderLayout>
  );
}

export default function QuotaQueryPage() {
  const isPc = useIsPcPlatform();
  return isPc ? <DesktopQuotaQueryPage /> : <MobileQuotaQueryPage />;
}
