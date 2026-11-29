import { RefreshCw } from "lucide-react";
import { useLocation, useNavigate } from "react-router-dom";
import DesktopAvatar from "../components/DesktopAvatar";
import { useQuotaQuery } from "../../hooks/useQuotaQuery";
import { formatNextResetLabel, getQuotaMeterColor } from "../../utils/quotaFormat";
import DesktopCard from "../components/DesktopCard";
import DesktopPillButton from "../components/DesktopPillButton";

function getQuotaTextColor(remaining: number, limit: number): string {
  if (remaining <= 0) return "text-[var(--danger)]";
  if (limit > 0 && remaining / limit <= 0.15) return "text-[var(--warning)]";
  return "text-[var(--yixi-primary)]";
}

export default function DesktopQuotaQueryPage() {
  const navigate = useNavigate();
  const { search } = useLocation();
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
    <>
      {/* 顶部账号信息卡（右侧放刷新与登录入口） */}
      <DesktopCard>
        <div className="flex flex-wrap items-center justify-between gap-4">
          <div className="flex min-w-0 items-center gap-3.5">
            <DesktopAvatar avatarUrl={activeProfile?.avatarUrl} name={displayName} size={50} />
            <div className="min-w-0 space-y-0.5">
              <div className="truncate text-[17px] font-bold text-[var(--yixi-text-primary)]">{displayName}</div>
              <div className="truncate text-[12.5px] text-[var(--yixi-text-secondary)]">
                {isLoggedIn ? maskedContact || "已登录 PisaMusic 账号" : "登录后查看并跨端同步账号下载配额"}
              </div>
            </div>
          </div>

          <div className="flex shrink-0 items-center gap-2">
            {!isPreview && isLoggedIn ? (
              <DesktopPillButton variant="secondary" icon={<RefreshCw className="h-3.5 w-3.5" />} disabled={loading} onClick={() => void reload()}>
                {loading ? "刷新中…" : "刷新"}
              </DesktopPillButton>
            ) : null}
            {!isLoggedIn && !isPreview ? (
              <DesktopPillButton variant="primary" onClick={() => triggerLogin()}>
                去登录
              </DesktopPillButton>
            ) : null}
          </div>
        </div>
      </DesktopCard>

      {!isLoggedIn ? (
        <DesktopCard title="暂未登录" description="登录账号后即可查看今日、本周、本月限额与永久额外下载次数。">
          <div className="flex flex-wrap items-center gap-3">
            {!isPreview ? (
              <DesktopPillButton variant="primary" onClick={() => triggerLogin()}>
                立即登录
              </DesktopPillButton>
            ) : null}
            <DesktopPillButton variant="secondary" onClick={() => navigate({ pathname: "/quota-rules", search })}>
              查看配额说明
            </DesktopPillButton>
          </div>
        </DesktopCard>
      ) : loading ? (
        <div className="grid grid-cols-1 gap-4 lg:grid-cols-3">
          <div className="grid grid-cols-1 gap-4 sm:grid-cols-2 lg:col-span-2">
            {[0, 1, 2, 3].map((idx) => (
              <DesktopCard key={idx}>
                <div className="space-y-3">
                  <div className="h-4 w-24 animate-pulse rounded bg-[var(--yixi-surface-subtle)]" />
                  <div className="h-2 w-full animate-pulse rounded-full bg-[var(--yixi-surface-subtle)]" />
                  <div className="h-3 w-36 animate-pulse rounded bg-[var(--yixi-surface-subtle)]" />
                </div>
              </DesktopCard>
            ))}
          </div>
          <DesktopCard>
            <div className="h-28 animate-pulse rounded-[12px] bg-[var(--yixi-surface-subtle)]" />
          </DesktopCard>
        </div>
      ) : errorMsg ? (
        <DesktopCard>
          <div className="flex flex-wrap items-center justify-between gap-4">
            <p className="m-0 text-[13.5px] text-[var(--danger)]">{errorMsg}</p>
            <DesktopPillButton variant="secondary" onClick={() => void reload()}>
              重新加载
            </DesktopPillButton>
          </div>
        </DesktopCard>
      ) : activeQuota ? (
        <div className="grid grid-cols-1 gap-4 lg:grid-cols-12 lg:items-start">
          {/* 左侧 8 列：周期配额 2×2 卡片网格 */}
          <div className="grid grid-cols-1 gap-4 sm:grid-cols-2 lg:col-span-8">
            {periodRows.length > 0 ? (
              periodRows.map((row) => {
                const limit = row.dim.limit ?? 0;
                const used = Math.max(0, row.dim.used);
                const remaining = Math.max(0, row.dim.remaining ?? Math.max(0, limit - used));
                const remainingPercent = limit > 0 ? Math.min(100, (remaining / limit) * 100) : 0;

                return (
                  <DesktopCard key={row.key}>
                    <div className="space-y-3">
                      <div className="flex items-center justify-between gap-2">
                        <span className="text-[14.5px] font-semibold text-[var(--yixi-text-primary)]">
                          {row.title}
                        </span>
                        <span className={`text-[13.5px] font-bold ${getQuotaTextColor(remaining, limit)}`}>
                          剩余 {remaining} 次
                        </span>
                      </div>

                      <div
                        role="meter"
                        aria-label={`${row.title}剩余配额`}
                        aria-valuemin={0}
                        aria-valuemax={100}
                        aria-valuenow={remainingPercent}
                        className="h-2 w-full overflow-hidden rounded-full bg-[var(--yixi-surface-subtle)]"
                      >
                        <div
                          className="h-full rounded-full transition-[width] duration-300"
                          style={{
                            width: `${remainingPercent}%`,
                            backgroundColor: getQuotaMeterColor(remainingPercent, "var(--yixi-primary)"),
                          }}
                        />
                      </div>

                      <div className="flex items-center justify-between gap-2 text-[12px] text-[var(--yixi-text-secondary)]">
                        <span>
                          已用 {used} / {limit} 次
                        </span>
                        <span>{formatNextResetLabel(row.key)}</span>
                      </div>
                    </div>
                  </DesktopCard>
                );
              })
            ) : (
              <DesktopCard className="sm:col-span-2">
                <p className="m-0 text-[13.5px] text-[var(--yixi-text-secondary)]">当前账号暂无周期下载次数限制</p>
              </DesktopCard>
            )}
          </div>

          {/* 右侧 4 列：永久额外次数 KPI 卡 + 快捷入口 */}
          <div className="space-y-4 lg:col-span-4">
            <DesktopCard
              title="永久额外次数"
              description="常规周期配额用尽时自动抵扣，永不过期。"
            >
              <div className="space-y-4">
                <div className="flex items-baseline gap-1.5">
                  <span className="text-[32px] font-extrabold tracking-tight text-[var(--yixi-primary)]">
                    {activeQuota.extraRemaining}
                  </span>
                  <span className="text-[13px] font-medium text-[var(--yixi-text-secondary)]">次可用</span>
                </div>
                <div className="flex flex-wrap gap-2">
                  <DesktopPillButton
                    variant="primary"
                    size="sm"
                    onClick={() => navigate({ pathname: "/checkin", search })}
                  >
                    去签到领次数
                  </DesktopPillButton>
                  <DesktopPillButton
                    variant="secondary"
                    size="sm"
                    onClick={() => navigate({ pathname: "/boost", search })}
                  >
                    更多方式
                  </DesktopPillButton>
                </div>
              </div>
              <div className="mt-3 space-y-2 border-t border-[var(--yixi-border)] pt-3">
                <h3 className="m-0 text-[13px] font-semibold text-[var(--yixi-text-primary)]">常见问题与说明</h3>
                <div className="flex flex-wrap gap-2">
                <DesktopPillButton
                  variant="secondary"
                  size="sm"
                  onClick={() => navigate({ pathname: "/quota-rules", search })}
                >
                  为什么会限额？
                </DesktopPillButton>
                <DesktopPillButton
                  variant="secondary"
                  size="sm"
                  onClick={() => navigate({ pathname: "/quality", search })}
                >
                  查看音质说明
                </DesktopPillButton>
                </div>
              </div>
            </DesktopCard>
          </div>
        </div>
      ) : null}
    </>
  );
}
