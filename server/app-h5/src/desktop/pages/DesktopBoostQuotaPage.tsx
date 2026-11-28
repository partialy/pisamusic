import { ChevronRight } from "lucide-react";
import { useLocation, useNavigate } from "react-router-dom";
import { useBoostQuota } from "../../hooks/useBoostQuota";
import { BOOST_PAGE_SUBTITLE, BOOST_PAGE_TITLE } from "../../pages/manifest";
import DesktopCard from "../components/DesktopCard";
import DesktopPillButton from "../components/DesktopPillButton";
import DesktopShell from "../components/DesktopShell";

export default function DesktopBoostQuotaPage() {
  const navigate = useNavigate();
  const { search } = useLocation();
  const { state, methods, retry } = useBoostQuota();

  return (
    <DesktopShell title={BOOST_PAGE_TITLE} subtitle={BOOST_PAGE_SUBTITLE}>
      <DesktopCard title="获取方式" description="选择以下可用渠道获取更多下载限额或永久额外次数。">
        {state.status === "loading" ? (
          <div className="grid grid-cols-1 gap-3 md:grid-cols-2">
            {[0, 1].map((idx) => (
              <div key={idx} className="h-16 animate-pulse rounded-[12px] bg-[var(--yixi-surface-subtle)]" />
            ))}
          </div>
        ) : state.status === "error" ? (
          <div className="flex flex-wrap items-center justify-between gap-3">
            <p className="m-0 text-[13.5px] text-[var(--yixi-text-secondary)]" role="status">
              暂时无法加载获取方式
            </p>
            <DesktopPillButton variant="secondary" size="sm" onClick={retry}>
              重试
            </DesktopPillButton>
          </div>
        ) : methods.length > 0 ? (
          <div className="grid grid-cols-1 gap-3 md:grid-cols-2">
            {methods.map(({ title, target, icon: Icon }, index) => (
              <DesktopCard
                key={`${target}-${index}`}
                interactive
                onClick={() => navigate({ pathname: target, search })}
              >
                <div className="flex items-center justify-between gap-3">
                  <div className="flex min-w-0 items-center gap-3">
                    <span className="yixi-soft-accent inline-flex h-[38px] w-[38px] shrink-0 items-center justify-center rounded-[12px] border">
                      <Icon className="h-[18px] w-[18px]" />
                    </span>
                    <span className="truncate text-[14.5px] font-semibold text-[var(--yixi-text-primary)]">
                      {title}
                    </span>
                  </div>
                  <span className="inline-flex shrink-0 items-center gap-1 text-[12.5px] font-medium text-[var(--yixi-text-secondary)]">
                    前往 <ChevronRight className="h-4 w-4" />
                  </span>
                </div>
              </DesktopCard>
            ))}
          </div>
        ) : (
          <p className="m-0 text-[13px] text-[var(--yixi-text-secondary)]">暂无获取方式</p>
        )}
      </DesktopCard>
    </DesktopShell>
  );
}
