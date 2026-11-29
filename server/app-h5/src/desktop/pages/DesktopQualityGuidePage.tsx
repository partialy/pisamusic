import { ChevronRight } from "lucide-react";
import { useQualityGuide, type QualityTabKey } from "../../hooks/useQualityGuide";
import DesktopButtonGroup from "../components/DesktopButtonGroup";
import DesktopCard from "../components/DesktopCard";
import DesktopPillButton from "../components/DesktopPillButton";

export default function DesktopQualityGuidePage() {
  const { sourceTab, setSourceTab, sources, tabs, currentSource, loading, error, reload } = useQualityGuide();

  return (
    <>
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

      {loading ? <DesktopCard>正在加载音源配置…</DesktopCard> : error ? (
        <DesktopCard><p className="text-danger text-sm">{error}</p><DesktopPillButton onClick={reload}>重新加载</DesktopPillButton></DesktopCard>
      ) : sourceTab === "all" ? (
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
            {currentSource.qualities.length === 0 && <p className="text-sm text-[var(--yixi-text-secondary)]">暂无可选音质档位</p>}
            {currentSource.qualities.map((quality) => (
              <div
                key={quality.id}
                className="rounded-[12px] border border-[var(--yixi-border)] bg-[var(--yixi-surface-subtle)] p-4"
              >
                <div className="text-[14px] font-semibold text-[var(--yixi-text-primary)]">{quality.label}</div>

              </div>
            ))}
          </div>
        </DesktopCard>
      ) : null}
    </>
  );
}
