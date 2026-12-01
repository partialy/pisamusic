import { useEffect, useState } from "react";
export type DesktopPageContext = { setDetailTitle: (value: { pathname: string; title: string } | null) => void };
import { Outlet, useLocation, useNavigate } from "react-router-dom";
import {
  AudioLines, BookOpen, CalendarCheck, FileText, Gauge, House,
  MessageCircle, Sparkles, Ticket, TrendingUp, type LucideIcon,
} from "lucide-react";
import { H5_PAGE_MANIFEST } from "../../pages/manifest";
import { useH5NavPages } from "../../utils/h5NavConfig";
import { requestHostSetTitle } from "../../utils/hostBridge";
import { useServiceHome } from "../../hooks/useServiceHome";
import DesktopButtonGroup from "./DesktopButtonGroup";
import DesktopAvatar from "./DesktopAvatar";

const PAGE_ICONS: Partial<Record<string, LucideIcon>> = {
  home: House, "quota-rules": FileText, quality: AudioLines, quota: Gauge,
  boost: TrendingUp, checkin: CalendarCheck, activity: Sparkles, redeem: Ticket,
  contact: MessageCircle, docs: BookOpen,
};

const PAGE_OVERRIDES: Record<string, { title?: string; subtitle?: string }> = {
  "/": { title: "PisaMusic 服务中心", subtitle: "配额说明、音质权限与账户增值服务入口" },
  "/quota-rules": { subtitle: "了解下载次数及永久额外次数规则" },
  "/quota": { subtitle: "查看当前账号的周期下载限额、重置时间与永久额外次数" },
  "/checkin": { subtitle: "每日签到可以获得奖励" },
  "/checkin/history": { title: "签到记录", subtitle: "查看历史签到记录及领取的奖励" },
};

/** PC 专属路由布局，所有业务页面只负责渲染内容。 */
export default function DesktopShell() {
  const navigate = useNavigate();
  const { pathname, search, key, state } = useLocation();
  const { pages, visible } = useH5NavPages();
  const { activeProfile, isLoggedIn, displayName } = useServiceHome();
  const [detailTitle, setDetailTitle] = useState<{ pathname: string; title: string } | null>(null);
  const faqDetail = /^\/docs\/[^/]+$/.test(pathname);
  const manifest = H5_PAGE_MANIFEST.find((page) => page.path === (faqDetail ? "/docs" : pathname));
  const override = PAGE_OVERRIDES[pathname];
  const title = faqDetail ? (detailTitle?.pathname === pathname ? detailTitle.title : "常见问题详情") : override?.title ?? manifest?.title ?? "页面建设中";
  const subtitle = faqDetail ? "问题详情" : override?.subtitle ?? manifest?.subtitle ?? "当前页面正在规划开发";
  const activePath = faqDetail ? "/docs" : pathname === "/checkin/history" ? "/checkin" : pathname;

  useEffect(() => { requestHostSetTitle(title); }, [title]);
  useEffect(() => { window.scrollTo(0, 0); }, [pathname]);
  useEffect(() => {
    window.__pisaDesktopHandleBack = () => {
      if (faqDetail) { if(state?.fromFaqList) navigate(-1); else navigate({ pathname: "/docs", search }, { replace: true }); return true; }
      if (pathname === "/checkin/history") {
        navigate({ pathname: "/checkin", search });
        return true;
      }
      if (key !== "default" && window.history.length > 1) {
        navigate(-1);
        return true;
      }
      return false;
    };
    return () => { delete window.__pisaDesktopHandleBack; };
  }, [pathname, key, navigate, search, faqDetail, state]);

  const navItems = pages.map((page) => {
    const Icon = PAGE_ICONS[page.key] ?? FileText;
    return { key: page.path, label: page.title, active: page.path === activePath, icon: <Icon className="h-3.5 w-3.5" /> };
  });

  return (
    <div className="yixi-shell-root min-h-dvh w-full">
      <div className="mx-auto w-full max-w-[1360px] space-y-5 px-6 py-4 pb-10">
        <header className="flex items-center justify-between gap-4">
          <div className="min-w-0">
            <h1 className="m-0 text-[24px] leading-tight font-bold tracking-tight text-[var(--yixi-text-primary)]">{title}</h1>
            <p className="mt-1 mb-0 text-[13px] leading-relaxed text-[var(--yixi-text-secondary)]">{subtitle}</p>
          </div>
          <div className="flex min-w-0 max-w-[40%] shrink-0 items-center gap-2.5">
            <DesktopAvatar avatarUrl={activeProfile?.avatarUrl} name={isLoggedIn ? displayName : undefined} size={36} />
            <span className="truncate text-[14px] font-medium text-[var(--yixi-text-primary)]">{displayName}</span>
          </div>
        </header>
        {visible && navItems.length > 0 && (
          <nav aria-label="业务页面导航" className="min-w-0 overflow-x-auto">
            <DesktopButtonGroup ariaLabel="业务页面导航" items={navItems} onSelect={(targetPath) => {
              if (targetPath !== pathname) { const query = new URLSearchParams(search); if(targetPath !== "/docs") query.delete("faqKeyword"); navigate({ pathname: targetPath, search: query.toString() }); }
            }} />
          </nav>
        )}
        <main className="min-w-0 space-y-4"><Outlet context={{ setDetailTitle } satisfies DesktopPageContext} /></main>
      </div>
    </div>
  );
}
