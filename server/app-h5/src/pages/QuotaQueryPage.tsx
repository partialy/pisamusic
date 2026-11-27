import { useCallback, useEffect, useMemo, useRef, useState } from "react";
import { useNavigate } from "react-router-dom";
import { Button } from "@heroui/react";
import { ChevronRight, RefreshCw } from "lucide-react";
import H5HeaderLayout from "../components/H5HeaderLayout";
import UserAvatar from "../components/UserAvatar";
import {
  fetchHostDownloadQuota,
  getHostUserProfile,
  isPcPlatform,
  requestHostLogin,
  type HostUserProfile,
} from "../utils/hostBridge";
import { useAdminPreviewContext, type SimulatedUserProfile } from "../utils/previewBridge";
import {
  formatMaskedContact,
  formatNextResetLabel,
  maskEmail,
  maskPhone,
  type DownloadQuotaSnapshot,
  type QuotaDimension,
  type QuotaPeriodKey,
} from "../utils/quotaFormat";

type PeriodRowConfig = {
  key: QuotaPeriodKey;
  title: string;
  dim: QuotaDimension;
};

function buildPreviewProfile(sim: SimulatedUserProfile): HostUserProfile {
  return {
    isLoggedIn: sim.isLoggedIn,
    userId: sim.isLoggedIn ? sim.preset : "",
    username: sim.isLoggedIn ? sim.nickname : "",
    maskedEmail: sim.isLoggedIn ? maskEmail(sim.email) : "",
    maskedPhone: sim.isLoggedIn ? maskPhone(sim.phone) : "",
    avatarUrl: sim.isLoggedIn ? (sim.avatarUrl ?? "") : "",
    vip: sim.isVip,
  };
}

function buildPreviewQuota(sim: SimulatedUserProfile): DownloadQuotaSnapshot {
  const toDimension = (limit: number | null | undefined, remaining: number | null | undefined): QuotaDimension => {
    if (limit === null || limit === undefined) {
      return { limit: null, used: 0, remaining: null };
    }
    const safeRemaining = Math.max(0, remaining ?? 0);
    return {
      limit,
      used: Math.max(0, limit - safeRemaining),
      remaining: safeRemaining,
    };
  };

  return {
    subjectType: sim.isLoggedIn ? "user" : "device",
    subjectKey: sim.preset,
    isGuest: !sim.isLoggedIn,
    overrideEnabled: false,
    extraRemaining: sim.extraCredits,
    daily: toDimension(sim.dailyLimit, sim.dailyRemaining),
    weekly: toDimension(sim.weeklyLimit, sim.weeklyRemaining),
    monthly: toDimension(sim.monthlyLimit, sim.monthlyRemaining),
    total: toDimension(sim.totalLimit ?? null, sim.totalRemaining ?? null),
  };
}

function getRemainingTextClass(remaining: number, limit: number): string {
  if (remaining <= 0) return "text-danger";
  if (limit > 0 && remaining / limit <= 0.15) return "text-warning";
  return "text-accent";
}

export default function QuotaQueryPage() {
  const navigate = useNavigate();
  const isPc = isPcPlatform();
  const { isPreview, profile: previewSim } = useAdminPreviewContext();

  const [hostProfile, setHostProfile] = useState<HostUserProfile | null>(null);
  const [hostQuota, setHostQuota] = useState<DownloadQuotaSnapshot | null>(null);
  const [loading, setLoading] = useState<boolean>(() => !isPreview);
  const [errorMsg, setErrorMsg] = useState<string>("");
  const autoLoginTriggeredRef = useRef(false);

  const loadHostData = useCallback(async () => {
    if (isPreview) return;
    setLoading(true);
    setErrorMsg("");

    const profile = await getHostUserProfile();
    setHostProfile(profile);

    if (!profile || !profile.isLoggedIn) {
      setHostQuota(null);
      setLoading(false);
      if (!autoLoginTriggeredRef.current) {
        autoLoginTriggeredRef.current = true;
        requestHostLogin();
      }
      return;
    }

    try {
      const quota = await fetchHostDownloadQuota();
      setHostQuota(quota);
    } catch (err) {
      setErrorMsg(err instanceof Error && err.message ? err.message : "配额查询失败，请重试");
    } finally {
      setLoading(false);
    }
  }, [isPreview]);

  useEffect(() => {
    if (isPreview) {
      setLoading(false);
      setErrorMsg("");
      return;
    }
    void loadHostData();
  }, [isPreview, loadHostData]);

  useEffect(() => {
    if (isPreview) return;
    const onAuthChanged = () => {
      void loadHostData();
    };
    window.addEventListener("pmAuthChanged", onAuthChanged);
    return () => window.removeEventListener("pmAuthChanged", onAuthChanged);
  }, [isPreview, loadHostData]);

  const activeProfile = useMemo(
    () => (isPreview ? buildPreviewProfile(previewSim) : hostProfile),
    [isPreview, previewSim, hostProfile],
  );

  const activeQuota = useMemo(
    () => (isPreview ? buildPreviewQuota(previewSim) : hostQuota),
    [isPreview, previewSim, hostQuota],
  );

  const periodRows: PeriodRowConfig[] = useMemo(() => {
    if (!activeQuota) return [];
    const candidates: PeriodRowConfig[] = [
      { key: "daily", title: "今日下载", dim: activeQuota.daily },
      { key: "weekly", title: "本周下载", dim: activeQuota.weekly },
      { key: "monthly", title: "本月下载", dim: activeQuota.monthly },
      { key: "total", title: "累计下载", dim: activeQuota.total },
    ];
    return candidates.filter((item) => item.dim.limit !== null);
  }, [activeQuota]);

  const isLoggedIn = Boolean(activeProfile?.isLoggedIn);
  const displayName = isLoggedIn ? activeProfile?.username || "PisaMusic 用户" : "未登录";
  const maskedContact = isLoggedIn
    ? formatMaskedContact(activeProfile?.maskedEmail, activeProfile?.maskedPhone)
    : "";

  const handleTriggerLogin = () => {
    requestHostLogin();
  };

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
          <Button size="sm" className="shrink-0 rounded-full" onPress={handleTriggerLogin}>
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
                onClick={() => void loadHostData()}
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
            <div className="border-t border-b border-separator py-6 text-center space-y-3">
              <p className="m-0 text-[13px] text-danger">{errorMsg}</p>
              <Button size="sm" variant="secondary" className="rounded-full" onPress={() => void loadHostData()}>
                重新加载
              </Button>
            </div>
          ) : activeQuota ? (
            <div
              className={
                isPc
                  ? "grid grid-cols-1 gap-3 md:grid-cols-2"
                  : "divide-y divide-separator border-t border-b border-separator"
              }
            >
              {periodRows.length > 0 ? (
                periodRows.map((row) => {
                  const limit = row.dim.limit ?? 0;
                  const used = Math.max(0, row.dim.used);
                  const remaining = Math.max(0, row.dim.remaining ?? Math.max(0, limit - used));
                  const remainingPercent = limit > 0 ? Math.min(100, (remaining / limit) * 100) : 0;

                  return (
                    <div
                      key={row.key}
                      className={
                        isPc
                          ? "space-y-2 rounded-2xl border border-border bg-surface p-4"
                          : "space-y-2 py-3.5"
                      }
                    >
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
                <div
                  className={
                    isPc
                      ? "rounded-2xl border border-border bg-surface p-4 text-[13px] text-muted md:col-span-2"
                      : "py-3.5 text-[13px] text-muted"
                  }
                >
                  当前账号暂无周期下载次数限制
                </div>
              )}

              <div
                className={
                  isPc
                    ? "flex items-center justify-between gap-3 rounded-2xl border border-border bg-surface p-4 md:col-span-2"
                    : "flex items-center justify-between gap-3 py-3.5"
                }
              >
                <span className="text-[14px] font-medium text-foreground">永久额外次数</span>
                <span className="text-[14px] font-semibold text-foreground">{activeQuota.extraRemaining} 次</span>
              </div>
            </div>
          ) : null}
        </section>
      ) : null}

      {/* 相关引导入口 */}
      <section
        className={
          isPc
            ? "grid grid-cols-1 gap-3 md:grid-cols-2"
            : "divide-y divide-separator border-t border-b border-separator"
        }
      >
        <button
          type="button"
          onClick={() => navigate("/quota-rules")}
          className={
            isPc
              ? "flex w-full items-center justify-between gap-3 rounded-2xl border border-border bg-surface px-4 py-3.5 text-left transition-colors hover:bg-surface-hover"
              : "flex w-full items-center justify-between gap-3 py-3.5 text-left transition-opacity active:opacity-70"
          }
        >
          <span className="text-[14.5px] font-medium text-foreground">为什么会限额？</span>
          <ChevronRight className="h-4 w-4 shrink-0 text-muted" />
        </button>

        <button
          type="button"
          onClick={() => navigate("/boost")}
          className={
            isPc
              ? "flex w-full items-center justify-between gap-3 rounded-2xl border border-border bg-surface px-4 py-3.5 text-left transition-colors hover:bg-surface-hover"
              : "flex w-full items-center justify-between gap-3 py-3.5 text-left transition-opacity active:opacity-70"
          }
        >
          <span className="text-[14.5px] font-medium text-foreground">如何提高限额？</span>
          <ChevronRight className="h-4 w-4 shrink-0 text-muted" />
        </button>
      </section>
    </H5HeaderLayout>
  );
}
