import {
  AudioLines,
  BookOpen,
  CalendarCheck,
  ChevronRight,
  FileText,
  Gauge,
  MessageCircle,
  Sparkles,
  Ticket,
  TrendingUp,
  type LucideIcon,
} from "lucide-react";
import { useLocation, useNavigate } from "react-router-dom";
import UserAvatar from "../../components/UserAvatar";
import { useServiceHome } from "../../hooks/useServiceHome";
import DesktopCard from "../components/DesktopCard";
import DesktopPillButton from "../components/DesktopPillButton";
import DesktopShell from "../components/DesktopShell";

const ENTRY_ICONS: Partial<Record<string, LucideIcon>> = {
  "quota-rules": FileText,
  quality: AudioLines,
  quota: Gauge,
  boost: TrendingUp,
  checkin: CalendarCheck,
  activity: Sparkles,
  redeem: Ticket,
  contact: MessageCircle,
  docs: BookOpen,
};

export default function DesktopServiceHomePage() {
  const navigate = useNavigate();
  const { search } = useLocation();
  const {
    entries,
    isPreview,
    previewSim,
    activeProfile,
    isLoggedIn,
    displayName,
    maskedContact,
    triggerLogin,
  } = useServiceHome();

  return (
    <DesktopShell
      title="PisaMusic 服务中心"
      subtitle="配额说明、音质权限与账户增值服务入口"
      actions={
        <DesktopPillButton variant="primary" onClick={() => navigate({ pathname: "/quota", search })}>
          查询下载配额
        </DesktopPillButton>
      }
    >
      {/* 顶部账号身份卡 */}
      <DesktopCard>
        <div className="flex flex-wrap items-center justify-between gap-4">
          <div className="flex min-w-0 items-center gap-3.5">
            <UserAvatar avatarUrl={activeProfile?.avatarUrl} name={displayName} size={48} />
            <div className="min-w-0 space-y-1">
              <div className="flex flex-wrap items-center gap-2">
                <span className="truncate text-[16px] font-bold text-[var(--yixi-text-primary)]">
                  {isLoggedIn ? displayName : "游客浏览模式"}
                </span>
                {isPreview ? (
                  <span className="yixi-soft-accent rounded-full border px-2.5 py-0.5 text-[11px] font-semibold">
                    {previewSim.tierLabel}
                  </span>
                ) : null}
              </div>
              <p className="m-0 truncate text-[12.5px] text-[var(--yixi-text-secondary)]">
                {isLoggedIn
                  ? maskedContact || "已登录 PisaMusic 账号，可跨端共享下载配额与签到奖励"
                  : "登录 PisaMusic 账号可解锁更高周期配额、每日签到奖励与跨端同步"}
              </p>
            </div>
          </div>

          <div className="flex shrink-0 items-center gap-2">
            {!isLoggedIn && !isPreview ? (
              <DesktopPillButton variant="primary" size="sm" onClick={() => triggerLogin()}>
                登录账号
              </DesktopPillButton>
            ) : (
              <DesktopPillButton
                variant="secondary"
                size="sm"
                onClick={() => navigate({ pathname: "/checkin", search })}
              >
                每日签到
              </DesktopPillButton>
            )}
          </div>
        </div>
      </DesktopCard>

      {/* 3 列 12px 功能入口卡片网格 */}
      <div className="grid grid-cols-1 gap-3.5 md:grid-cols-2 lg:grid-cols-3">
        {entries.map((item) => {
          const Icon = ENTRY_ICONS[item.key] ?? FileText;
          const isReady = item.status === "ready";
          return (
            <DesktopCard
              key={item.key}
              interactive
              onClick={() => navigate({ pathname: item.path, search })}
            >
              <div className="flex items-start justify-between gap-3">
                <div className="flex min-w-0 items-start gap-3">
                  <span className="yixi-soft-accent inline-flex h-[38px] w-[38px] shrink-0 items-center justify-center rounded-[12px] border">
                    <Icon className="h-[18px] w-[18px]" />
                  </span>
                  <div className="min-w-0 space-y-1">
                    <div className="flex items-center gap-2">
                      <span className="truncate text-[14.5px] font-semibold text-[var(--yixi-text-primary)]">
                        {item.title}
                      </span>
                      <span
                        className={`shrink-0 rounded-full px-2 py-0.5 text-[11px] font-semibold ${
                          isReady
                            ? "yixi-soft-accent border"
                            : "bg-[var(--yixi-surface-subtle)] text-[var(--yixi-text-tertiary)]"
                        }`}
                      >
                        {isReady ? "已上线" : "规划中"}
                      </span>
                    </div>
                    <p className="m-0 line-clamp-2 text-[12px] leading-relaxed text-[var(--yixi-text-secondary)]">
                      {item.subtitle}
                    </p>
                  </div>
                </div>
                <ChevronRight className="mt-1 h-4 w-4 shrink-0 text-[var(--yixi-text-tertiary)]" />
              </div>
            </DesktopCard>
          );
        })}
      </div>
    </DesktopShell>
  );
}
