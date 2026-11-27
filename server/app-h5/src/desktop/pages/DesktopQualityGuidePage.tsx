import { ChevronRight, Gauge, TrendingUp } from "lucide-react";
import { useLocation, useNavigate } from "react-router-dom";
import { useQualityGuide, type QualityTabKey } from "../../hooks/useQualityGuide";
import { QUALITY_GUIDE_SUBTITLE } from "../../pages/manifest";
import DesktopButtonGroup from "../components/DesktopButtonGroup";
import DesktopCard from "../components/DesktopCard";
import DesktopShell from "../components/DesktopShell";

export default function DesktopQualityGuidePage() {
  const navigate = useNavigate();
  const { search } = useLocation();
  const { sourceTab, setSourceTab, sources, tabs, currentSource } = useQualityGuide();

  return (
    <DesktopShell
      title="音质说明"
      subtitle={QUALITY_GUIDE_SUBTITLE}
      actions={
        <DesktopButtonGroup
          ariaLabel="配额与提升快捷入口"
          items={[
            { key: "quota", label: "配额查询", icon: <Gauge className="h-3.5 w-3.5" /> },
            { key: "boost", label: "提升配额", icon: <TrendingUp className="h-3.5 w-3.5" />, active: true },
          ]}
          onSelect={(key) => {
            if (key === "quota") navigate({ pathname: "/quota", search });
            else if (key === "boost") navigate({ pathname: "/boost", search });
          }}
        />
      }
    >
      {/* 音源切换胶囊按钮组 */}
      <div className="flex flex-wrap items-center justify-between gap-3">
        <DesktopButtonGroup
          ariaLabel="音源筛选"
          items={tabs.map((tab) => ({
            key: tab.id,
            label: tab.fullName ? `${tab.label} · ${tab.fullName}` : tab.label,
            active: sourceTab === tab.id,
          }))}
          onSelect={(key) => setSourceTab(key as QualityTabKey)}
        />
      </div>

      {sourceTab === "all" ? (
        <DesktopCard title="音源标签说明" description={`共 ${sources.length} 个音源，点击卡片查看对应音质档位。`}>
          <div className="grid grid-cols-1 gap-3 md:grid-cols-2 lg:grid-cols-3">
            {sources.map((item) => (
              <DesktopCard key={item.id} interactive onClick={() => setSourceTab(item.id)}>
                <div className="flex items-center justify-between gap-3">
                  <div className="flex min-w-0 items-center gap-2.5">
                    <span className={`h5-source-badge shrink-0 ${item.badgeClass}`}>{item.tag}</span>
                    <span className="truncate text-[14.5px] font-semibold text-[var(--yixi-text-primary)]">
                      {item.name}
                    </span>
                  </div>
                  <div className="flex shrink-0 items-center gap-1 text-[12px] text-[var(--yixi-text-secondary)]">
                    <span>{item.id === "spotify" ? "说明" : `${item.qualities.length} 档音质`}</span>
                    <ChevronRight className="h-4 w-4 text-[var(--yixi-text-tertiary)]" />
                  </div>
                </div>
              </DesktopCard>
            ))}
          </div>
        </DesktopCard>
      ) : currentSource ? (
        <DesktopCard
          title={`${currentSource.tag} · ${currentSource.name}`}
          description={`共 ${currentSource.qualities.length} 项音质档位说明`}
          actions={
            <span className={`h5-source-badge ${currentSource.badgeClass}`}>{currentSource.tag}</span>
          }
        >
          <div className="grid grid-cols-1 gap-3 md:grid-cols-2">
            {currentSource.qualities.map((quality) => (
              <div
                key={quality.id}
                className="rounded-[12px] border border-[var(--yixi-border)] bg-[var(--yixi-surface-subtle)] p-4"
              >
                <div className="text-[14px] font-semibold text-[var(--yixi-text-primary)]">{quality.label}</div>
                <p className="mt-1 mb-0 text-[12.5px] leading-relaxed text-[var(--yixi-text-secondary)]">
                  {quality.description}
                </p>
              </div>
            ))}
          </div>
        </DesktopCard>
      ) : null}
    </DesktopShell>
  );
}
