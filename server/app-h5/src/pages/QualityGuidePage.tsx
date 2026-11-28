import { useEffect, useRef } from "react";
import { useNavigate } from "react-router-dom";
import { Button, Tabs } from "@heroui/react";
import { ChevronRight } from "lucide-react";
import H5HeaderLayout from "../components/H5HeaderLayout";
import { useQualityGuide, type QualityTabKey } from "../hooks/useQualityGuide";
import { QUALITY_GUIDE_SUBTITLE } from "./manifest";

function MobileQualityGuidePage() {
  const navigate = useNavigate();
  const { sourceTab, setSourceTab, sources, tabs, currentSource, loading, error, reload } = useQualityGuide();
  const tabsRootRef = useRef<HTMLDivElement | null>(null);

  useEffect(() => {
    const root = tabsRootRef.current;
    if (!root) return;
    const activeTabEl = root.querySelector<HTMLElement>(`[data-key="${sourceTab}"], [aria-selected="true"]`);
    activeTabEl?.scrollIntoView({ behavior: "smooth", inline: "center", block: "nearest" });
  }, [sourceTab]);

  return (
    <H5HeaderLayout
      title="音质说明"
      subtitle={QUALITY_GUIDE_SUBTITLE}
      stickySlot={
        <div ref={tabsRootRef} className="w-full">
          <Tabs
            variant="secondary"
            selectedKey={sourceTab}
            onSelectionChange={(key) => setSourceTab(String(key) as QualityTabKey)}
            className="h5-scrollable-tabs w-full"
          >
            <Tabs.ListContainer>
              <Tabs.List aria-label="音源筛选" className="w-max min-w-full">
                {tabs.map((tab) => (
                  <Tabs.Tab
                    key={tab.id}
                    id={tab.id}
                    className="w-auto shrink-0 whitespace-nowrap px-3.5 text-[13px] font-medium"
                  >
                    {tab.label}
                    <Tabs.Indicator />
                  </Tabs.Tab>
                ))}
              </Tabs.List>
            </Tabs.ListContainer>
          </Tabs>
        </div>
      }
    >
      <section className="space-y-2 pb-20">
        {loading ? <p className="text-muted text-sm">正在加载音源配置…</p> : error ? (
          <div className="space-y-2 text-sm text-danger"><p>{error}</p><Button size="sm" variant="secondary" onPress={reload}>重新加载</Button></div>
        ) : sourceTab === "all" ? (
          <>
            <div className="flex items-center justify-between">
              <h2 className="text-[14px] font-semibold text-muted">音源标签说明</h2>
              <span className="text-[12px] text-muted">{sources.length} 个音源</span>
            </div>

            <div className="divide-y divide-separator border-t border-b border-separator">
              {sources.map((item) => (
                <button
                  key={item.id}
                  type="button"
                  onClick={() => setSourceTab(item.id)}
                  className="flex w-full items-center justify-between gap-3 py-3 text-left transition-opacity active:opacity-75"
                >
                  <div className="flex min-w-0 items-center gap-2.5">
                    <span className={`h5-source-badge shrink-0 ${item.badgeClass}`}>{item.tag}</span>
                    <span className="truncate text-[14.5px] font-medium text-foreground">{item.name}</span>
                  </div>
                  <div className="flex shrink-0 items-center gap-1 text-[12px] text-muted">
                    <span>{item.id === "spotify" ? "说明" : `${item.qualities.length} 档音质`}</span>
                    <ChevronRight className="h-4 w-4 text-muted" />
                  </div>
                </button>
              ))}
            </div>
          </>
        ) : currentSource ? (
          <>
            <div className="flex items-center justify-between gap-2">
              <div className="flex min-w-0 items-center gap-2">
                <span className={`h5-source-badge shrink-0 ${currentSource.badgeClass}`}>{currentSource.tag}</span>
                <h2 className="truncate text-[14px] font-semibold text-foreground">{currentSource.name}</h2>
              </div>
              <span className="shrink-0 text-[12px] text-muted">{currentSource.qualities.length} 项</span>
            </div>

            <div className="divide-y divide-separator border-t border-b border-separator">
              {currentSource.qualities.length === 0 && <p className="py-3 text-sm text-muted">暂无可选音质档位</p>}
              {currentSource.qualities.map((quality) => (
                <div key={quality.id} className="space-y-0.5 py-3">
                  <div className="text-[14px] font-medium text-foreground">{quality.label}</div>
                </div>
              ))}
            </div>
          </>
        ) : null}
      </section>

      <div
        className="fixed inset-x-0 bottom-0 z-30 border-t border-separator"
        style={{
          backgroundColor: "var(--header-glass-bg)",
          backdropFilter: "blur(20px) saturate(180%)",
          WebkitBackdropFilter: "blur(20px) saturate(180%)",
          paddingBottom: "max(env(safe-area-inset-bottom, 0px), var(--navigation-bar-height, 0px))",
        }}
      >
        <div className="mx-auto flex max-w-xl flex-wrap items-center justify-between gap-2 px-4 py-3">
          <span className="text-[12.5px] text-muted">查看下载配额相关问题</span>
          <div className="flex items-center gap-2">
            <Button size="sm" variant="secondary" className="rounded-full" onPress={() => navigate("/quota")}>
              配额查询
            </Button>
            <Button size="sm" className="rounded-full" onPress={() => navigate("/boost")}>
              提升配额
            </Button>
          </div>
        </div>
      </div>
    </H5HeaderLayout>
  );
}

export default MobileQualityGuidePage;
