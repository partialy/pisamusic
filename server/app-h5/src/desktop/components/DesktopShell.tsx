import { useEffect, type ReactNode } from "react";
import { useLocation, useNavigate } from "react-router-dom";
import {
  AudioLines,
  BookOpen,
  CalendarCheck,
  ChevronLeft,
  FileText,
  Gauge,
  House,
  MessageCircle,
  Sparkles,
  Ticket,
  TrendingUp,
  type LucideIcon,
} from "lucide-react";
import { useH5NavPages } from "../../utils/h5NavConfig";
import { requestHostSetTitle } from "../../utils/hostBridge";
import DesktopButtonGroup from "./DesktopButtonGroup";
import DesktopPillButton from "./DesktopPillButton";

const PAGE_ICONS: Partial<Record<string, LucideIcon>> = {
  home: House,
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

type DesktopShellProps = {
  title: string;
  subtitle?: string;
  actions?: ReactNode;
  backTo?: string;
  backLabel?: string;
  hideNavStrip?: boolean;
  children: ReactNode;
};

/**
 * yixi PC 桌面端页面外壳：
 * - 去掉手机端固定磨砂吸顶栏与底部 SafeArea
 * - 采用 yixi 原生页头（大标题 + 副标题 + 右侧药丸按钮/按钮组）
 * - 顶部提供胶囊分段导航切换已启用业务页面，并与 yixi Header 后退联动
 */
export default function DesktopShell({
  title,
  subtitle,
  actions,
  backTo,
  backLabel = "返回",
  hideNavStrip = false,
  children,
}: DesktopShellProps) {
  const navigate = useNavigate();
  const { pathname, search, key } = useLocation();
  const { pages, visible } = useH5NavPages();

  useEffect(() => {
    requestHostSetTitle(title);
  }, [title]);

  useEffect(() => {
    window.scrollTo(0, 0);
  }, [pathname]);

  useEffect(() => {
    window.__pisaDesktopHandleBack = () => {
      if (backTo) {
        navigate({ pathname: backTo, search });
        return true;
      }
      if (key !== "default" && window.history.length > 1) {
        navigate(-1);
        return true;
      }
      return false;
    };
    return () => {
      delete window.__pisaDesktopHandleBack;
    };
  }, [backTo, key, navigate, search]);

  const navItems = pages.map((page) => {
    const Icon = PAGE_ICONS[page.key] ?? FileText;
    return {
      key: page.path,
      label: page.title,
      active: page.path === pathname,
      icon: <Icon className="h-3.5 w-3.5" />,
    };
  });

  return (
    <div className="yixi-shell-root min-h-dvh w-full">
      <div className="mx-auto w-full max-w-[1360px] space-y-5 px-6 py-4 pb-10">
        {/* yixi 原生风格页头 */}
        <header className="flex flex-wrap items-start justify-between gap-4">
          <div className="flex min-w-0 items-start gap-3">
            {backTo ? (
              <DesktopPillButton
                variant="secondary"
                size="sm"
                icon={<ChevronLeft className="h-4 w-4" />}
                onClick={() => navigate({ pathname: backTo, search })}
                className="mt-0.5 shrink-0"
              >
                {backLabel}
              </DesktopPillButton>
            ) : null}
            <div className="min-w-0">
              <h1 className="m-0 text-[24px] leading-tight font-bold tracking-tight text-[var(--yixi-text-primary)]">
                {title}
              </h1>
              {subtitle ? (
                <p className="mt-1 mb-0 text-[13px] leading-relaxed text-[var(--yixi-text-secondary)]">
                  {subtitle}
                </p>
              ) : null}
            </div>
          </div>

          {actions ? <div className="flex shrink-0 flex-wrap items-center gap-2.5">{actions}</div> : null}
        </header>

        {/* 顶部胶囊分段导航条（替代手机右上角菜单卡片） */}
        {!hideNavStrip && visible && navItems.length > 1 ? (
          <div className="flex items-center justify-between gap-3">
            <DesktopButtonGroup
              ariaLabel="业务页面导航"
              items={navItems}
              onSelect={(targetPath) => {
                if (targetPath !== pathname) {
                  navigate({ pathname: targetPath, search });
                }
              }}
            />
          </div>
        ) : null}

        <div className="space-y-4">{children}</div>
      </div>
    </div>
  );
}
