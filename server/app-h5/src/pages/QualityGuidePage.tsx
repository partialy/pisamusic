import { useEffect, useRef, useState } from "react";
import { useNavigate } from "react-router-dom";
import { Button, Tabs } from "@heroui/react";
import { ChevronRight } from "lucide-react";
import H5HeaderLayout from "../components/H5HeaderLayout";
import { isPcPlatform } from "../utils/hostBridge";
import { QUALITY_GUIDE_SUBTITLE } from "./manifest";

type SourceId = "kg" | "wy" | "qq" | "migu" | "soda" | "fivesing" | "bilibili" | "apple" | "spotify";
type TabKey = "all" | SourceId;

type QualityItem = {
  id: string;
  label: string;
  description: string;
};

type SourceMeta = {
  id: SourceId;
  tag: string;
  name: string;
  badgeClass: string;
  qualities: QualityItem[];
};

const SOURCE_ITEMS: SourceMeta[] = [
  {
    id: "kg",
    tag: "KG",
    name: "很酷的狗",
    badgeClass: "h5-source-badge--kg",
    qualities: [
      { id: "kg-128", label: "标准 (128 kbps)", description: "基础 MP3 音质，文件体积小，加载迅速。" },
      { id: "kg-320", label: "高品质 (320 kbps)", description: "高码率 MP3 音质，细节表现优于标准档。" },
      { id: "kg-flac", label: "FLAC 无损 (flac)", description: "CD 级无损压缩音频格式，保留原始音频信息。" },
      { id: "kg-high", label: "无损 (high)", description: "高保真无损档位，音质细腻通透。" },
      { id: "kg-viper-atmos", label: "蝰蛇全景声", description: "多声道空间环绕声效，带来沉浸听感。" },
      { id: "kg-viper-clear", label: "蝰蛇超清音质", description: "母带级超清解析音质，还原更丰富的声音细节。" },
    ],
  },
  {
    id: "wy",
    tag: "WY",
    name: "网抑",
    badgeClass: "h5-source-badge--wy",
    qualities: [
      { id: "wy-std", label: "标准 (standard / 128 kbps)", description: "常规标准音质，适合日常流畅收听。" },
      { id: "wy-higher", label: "较高 (higher)", description: "较标准档位拥有更高的采样与码率表现。" },
      { id: "wy-exhigh", label: "极高 (exhigh / 320 kbps)", description: "高码率压缩音频，接近 CD 听感。" },
      { id: "wy-lossless", label: "无损 (lossless / 999000)", description: "CD 级 FLAC 无损音质，完整保留音频动态。" },
      { id: "wy-hires", label: "Hi-Res", description: "高解析度音频规格，高频与泛音细节更丰富。" },
      { id: "wy-jyeffect", label: "高清环绕声 (jyeffect)", description: "增强空间层次感的高清环绕声效。" },
      { id: "wy-sky", label: "沉浸环绕声 (sky)", description: "营造开阔声场与立体包裹感的沉浸声效。" },
      { id: "wy-dolby", label: "杜比全景声 (dolby)", description: "支持三维空间声场定位的杜比全景声规格。" },
      { id: "wy-jymaster", label: "超清母带 (jymaster)", description: "母带级高解析规格，提供细腻饱满的听觉还原。" },
    ],
  },
  {
    id: "qq",
    tag: "Q",
    name: "企鹅",
    badgeClass: "h5-source-badge--qq",
    qualities: [
      { id: "qq-standard", label: "标准 (standard)", description: "标准在线音频档位，兼顾加载速度与清晰听感。" },
    ],
  },
  {
    id: "migu",
    tag: "M",
    name: "migu",
    badgeClass: "h5-source-badge--migu",
    qualities: [
      { id: "migu-low", label: "低品质 (low)", description: "轻量低码率档位，适合弱网环境节省流量。" },
      { id: "migu-standard", label: "标准 (standard)", description: "常规标准音质，满足日常播放需求。" },
      { id: "migu-high", label: "高品质 (high)", description: "高码率音质，人声与伴奏分离度更好。" },
      { id: "migu-lossless", label: "无损 (lossless)", description: "无损音频档位，完整保留原音质细节。" },
      { id: "migu-hires", label: "Hi-Res 无损 (hires)", description: "高解析度无损音频，声场更宽广。" },
      { id: "migu-spatial", label: "空间音频 (spatial)", description: "立体空间音频效果，突出环绕沉浸体验。" },
      { id: "migu-master", label: "32 bit 母带 (master)", description: "32 bit 高规格母带音质，还原录棚级听感。" },
    ],
  },
  {
    id: "soda",
    tag: "S",
    name: "可乐",
    badgeClass: "h5-source-badge--soda",
    qualities: [
      { id: "soda-preview", label: "试听片段 (preview)", description: "歌曲精华试听片段，仅支持在线试听。" },
      { id: "soda-standard", label: "标准 (standard)", description: "标准音质档位，播放稳定流畅。" },
      { id: "soda-higher", label: "较高品质 (higher)", description: "较标准档位音质更清晰，细节有所提升。" },
      { id: "soda-high", label: "高品质 (high)", description: "高码率音频，听感更饱满自然。" },
      { id: "soda-spatial", label: "空间音频 (spatial)", description: "空间环绕声效，增强声场立体感。" },
      { id: "soda-lossless", label: "无损 (lossless)", description: "无损压缩音频，还原 CD 级音质细节。" },
      { id: "soda-hires", label: "Hi-Res 无损 (hires)", description: "高解析无损规格，呈现更丰富的声音层次。" },
    ],
  },
  {
    id: "fivesing",
    tag: "5",
    name: "5S",
    badgeClass: "h5-source-badge--fivesing",
    qualities: [
      { id: "fivesing-standard", label: "标准 (standard)", description: "常规标准音质，文件轻量易加载。" },
      { id: "fivesing-higher", label: "较高品质 (higher)", description: "较高码率档位，听感清晰均衡。" },
      { id: "fivesing-high", label: "高品质 (high)", description: "高码率音频档位，还原更佳的人声与伴奏细节。" },
    ],
  },
  {
    id: "bilibili",
    tag: "B",
    name: "小电视",
    badgeClass: "h5-source-badge--bilibili",
    qualities: [
      { id: "bilibili-low", label: "低品质 (low)", description: "低码率音频档位，加载快且节省流量。" },
      { id: "bilibili-standard", label: "标准 (standard)", description: "常规标准音频档位，适合日常收听。" },
      { id: "bilibili-high", label: "高品质 (high)", description: "高码率音频档位，声底更干净饱满。" },
    ],
  },
  {
    id: "apple",
    tag: "A",
    name: "水果",
    badgeClass: "h5-source-badge--apple",
    qualities: [
      { id: "apple-preview", label: "试听片段 (preview)", description: "官方曲库试听片段，仅提供在线预览试听。" },
    ],
  },
  {
    id: "spotify",
    tag: "P",
    name: "Spo",
    badgeClass: "h5-source-badge--spotify",
    qualities: [
      { id: "spotify-none", label: "暂无可选音质档位", description: "当前主要用于曲目检索与信息展示，暂未开放独立音质档位选择。" },
    ],
  },
];

const TAB_ITEMS: Array<{ id: TabKey; label: string }> = [
  { id: "all", label: "全部" },
  ...SOURCE_ITEMS.map((item) => ({ id: item.id, label: item.tag })),
];

export default function QualityGuidePage() {
  const navigate = useNavigate();
  const isPc = isPcPlatform();
  const [sourceTab, setSourceTab] = useState<TabKey>("all");
  const tabsRootRef = useRef<HTMLDivElement | null>(null);

  useEffect(() => {
    const root = tabsRootRef.current;
    if (!root) return;
    const activeTabEl = root.querySelector<HTMLElement>(`[data-key="${sourceTab}"], [aria-selected="true"]`);
    activeTabEl?.scrollIntoView({ behavior: "smooth", inline: "center", block: "nearest" });
  }, [sourceTab]);

  const currentSource = sourceTab === "all" ? null : SOURCE_ITEMS.find((item) => item.id === sourceTab) ?? null;

  return (
    <H5HeaderLayout
      title="音质说明"
      subtitle={QUALITY_GUIDE_SUBTITLE}
      stickySlot={
        <div ref={tabsRootRef} className="w-full">
          <Tabs
            variant="secondary"
            selectedKey={sourceTab}
            onSelectionChange={(key) => setSourceTab(String(key) as TabKey)}
            className="h5-scrollable-tabs w-full"
          >
            <Tabs.ListContainer>
              <Tabs.List aria-label="音源筛选" className="w-max min-w-full">
                {TAB_ITEMS.map((tab) => (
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
      <section className={sourceTab === "all" ? "space-y-2 pb-20" : "space-y-2 pb-20"}>
        {sourceTab === "all" ? (
          <>
            <div className="flex items-center justify-between">
              <h2 className="text-[14px] font-semibold text-muted">音源标签说明</h2>
              <span className="text-[12px] text-muted">{SOURCE_ITEMS.length} 个音源</span>
            </div>

            <div
              className={
                isPc
                  ? "grid grid-cols-1 gap-3 md:grid-cols-2"
                  : "divide-y divide-separator border-t border-b border-separator"
              }
            >
              {SOURCE_ITEMS.map((item) => (
                <button
                  key={item.id}
                  type="button"
                  onClick={() => setSourceTab(item.id)}
                  className={
                    isPc
                      ? "flex w-full items-center justify-between gap-3 rounded-2xl border border-border bg-surface px-4 py-3 text-left transition-colors hover:bg-surface-hover"
                      : "flex w-full items-center justify-between gap-3 py-3 text-left transition-opacity active:opacity-75"
                  }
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

            <div
              className={
                isPc
                  ? "grid grid-cols-1 gap-3 md:grid-cols-2"
                  : "divide-y divide-separator border-t border-b border-separator"
              }
            >
              {currentSource.qualities.map((quality) => (
                <div
                  key={quality.id}
                  className={
                    isPc
                      ? "space-y-1 rounded-2xl border border-border bg-surface p-4"
                      : "space-y-0.5 py-3"
                  }
                >
                  <div className="text-[14px] font-medium text-foreground">{quality.label}</div>
                  <p className="m-0 text-[12px] leading-relaxed text-muted">{quality.description}</p>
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
        <div
          className={`mx-auto flex flex-wrap items-center justify-between gap-2 py-3 ${
            isPc ? "max-w-4xl px-6" : "max-w-xl px-4"
          }`}
        >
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
