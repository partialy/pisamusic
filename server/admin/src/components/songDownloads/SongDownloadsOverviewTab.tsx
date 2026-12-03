import { useEffect, useState } from "react";
import { Alert, Button, Select, Table, Tag } from "antd";
import type { ColumnsType } from "antd/es/table";
import { Area, AreaChart, CartesianGrid, Tooltip as RechartsTooltip, XAxis, YAxis } from "recharts";
import { fetchSongDownloadOverview, fetchTopDownloadedSongs } from "../../api/songDownloads";
import { downloadSourceOptions } from "../../types/musicSources";
import type { SongDownloadOverviewStats, TopDownloadedSongItem } from "../../types/songDownloads";
import { resolveSongCoverUrl } from "../../utils/songCover";
import DashboardMetricCard from "../dashboard/DashboardMetricCard";
import DashboardTrendCard from "../dashboard/DashboardTrendCard";

type Days = 7 | 30 | 90;
type OverviewFilters = {
  days: Days;
  topDays: Days | "all";
  topSource: string;
  topPage: number;
};

export const DEFAULT_OVERVIEW_FILTERS: OverviewFilters = { days: 7, topDays: 30, topSource: "all", topPage: 1 };
const PAGE_SIZE = 15;
const PERIOD_OPTIONS = [
  { value: 7, label: "近 7 天" },
  { value: 30, label: "近 30 天" },
  { value: 90, label: "近 90 天" },
];

function sourceLabel(source: string) {
  return downloadSourceOptions.find((item) => item.value === source)?.label ?? (source.toUpperCase() || "未知");
}

export default function SongDownloadsOverviewTab({ themeColor, filters, onFiltersChange, refreshVersion }: {
  themeColor: string;
  filters: OverviewFilters;
  onFiltersChange: (filters: OverviewFilters) => void;
  refreshVersion: number;
}) {
  const { days, topDays, topSource, topPage } = filters;
  const [overview, setOverview] = useState<SongDownloadOverviewStats>();
  const [overviewError, setOverviewError] = useState<string>();
  const [overviewRetry, setOverviewRetry] = useState(0);
  const [loadingOverview, setLoadingOverview] = useState(true);
  const [topSongs, setTopSongs] = useState<TopDownloadedSongItem[]>([]);
  const [topTotal, setTopTotal] = useState(0);
  const [topError, setTopError] = useState<string>();
  const [topRetry, setTopRetry] = useState(0);
  const [loadingTop, setLoadingTop] = useState(true);

  useEffect(() => {
    let active = true;
    setLoadingOverview(true);
    setOverviewError(undefined);
    void fetchSongDownloadOverview(days)
      .then((data) => { if (active) setOverview(data); })
      .catch((error) => {
        if (active) setOverviewError(error instanceof Error ? error.message : "加载下载概览失败");
      })
      .finally(() => { if (active) setLoadingOverview(false); });
    return () => { active = false; };
  }, [days, overviewRetry, refreshVersion]);

  useEffect(() => {
    let active = true;
    setLoadingTop(true);
    setTopError(undefined);
    setTopSongs([]);
    void fetchTopDownloadedSongs({ days: topDays, source: topSource, offset: (topPage - 1) * PAGE_SIZE, limit: PAGE_SIZE })
      .then((data) => {
        if (!active) return;
        setTopSongs(data.list);
        setTopTotal(data.total);
      })
      .catch((error) => {
        if (active) setTopError(error instanceof Error ? error.message : "加载下载排行失败");
      })
      .finally(() => { if (active) setLoadingTop(false); });
    return () => { active = false; };
  }, [topDays, topSource, topPage, topRetry, refreshVersion]);

  const currentOverview = overview?.days === days ? overview : undefined;
  const metrics = [
    { label: "今日下载歌曲", value: currentOverview?.todayDownloads },
    { label: "近 " + days + " 天下载数", value: currentOverview?.periodDownloads },
    { label: "累计下载歌曲", value: currentOverview?.totalDownloads },
    { label: "累计下载批次", value: currentOverview?.totalBatches },
  ];

  const columns: ColumnsType<TopDownloadedSongItem> = [
    {
      title: "排名",
      width: 72,
      render: (_v, _r, idx) => <span className="font-mono font-semibold">#{(topPage - 1) * PAGE_SIZE + idx + 1}</span>,
    },
    {
      title: "歌曲",
      render: (_v, r) => {
        const coverSrc = resolveSongCoverUrl(r.coverUrl, 240);
        return (
          <div className="flex items-center gap-3">
            {coverSrc ? (
              <img src={coverSrc} alt="" className="h-10 w-10 rounded-lg object-cover bg-[var(--pisa-page-subtle)]" />
            ) : (
              <div className="h-10 w-10 rounded-lg bg-[var(--pisa-page-subtle)] flex items-center justify-center text-xs pisa-text-tertiary">
                无图
              </div>
            )}
            <div className="min-w-0">
              <div className="font-medium pisa-text-primary truncate max-w-[260px]">{r.songName || "未知歌曲"}</div>
              <div className="text-xs pisa-text-secondary truncate max-w-[260px]">
                {r.singer || "未知歌手"} {r.album ? `· ${r.album}` : ""}
              </div>
            </div>
          </div>
        );
      },
    },
    {
      title: "音源",
      dataIndex: "source",
      width: 110,
      render: (s: string) => <Tag>{sourceLabel(s)}</Tag>,
    },
    {
      title: "下载次数",
      dataIndex: "downloadCount",
      align: "right",
      width: 110,
      render: (v: number) => <span className="font-semibold pisa-text-primary">{v}</span>,
    },
    {
      title: "独立用户/设备",
      dataIndex: "uniqueSubjects",
      align: "right",
      width: 120,
    },
    {
      title: "最近下载",
      dataIndex: "lastDownloadedAt",
      width: 170,
      render: (ts: number) => (ts ? new Date(ts).toLocaleString("zh-CN") : "-"),
    },
  ];

  return (
    <div className="space-y-4">
      {overviewError && (
        <Alert type="error" showIcon message={overviewError} action={<Button size="small" onClick={() => setOverviewRetry((value) => value + 1)}>重试概览</Button>} />
      )}
      <div className="grid grid-cols-2 gap-3 xl:grid-cols-4">
        {metrics.map(({ label, value }) => <DashboardMetricCard key={label} label={label} value={value ?? "—"} />)}
      </div>

      <DashboardTrendCard
        title="下载趋势"
        description="按北京时间汇总每日下载歌曲数。"
        extra={
          <Select<Days>
            aria-label="下载趋势周期"
            className="w-28"
            options={PERIOD_OPTIONS}
            value={days}
            onChange={(days) => onFiltersChange({ ...filters, days })}
          />
        }
        empty={!currentOverview?.trend.length}
        emptyText={loadingOverview ? "正在加载趋势…" : overviewError ? "趋势加载失败" : "暂无下载数据"}
      >
        <AreaChart data={currentOverview?.trend ?? []} margin={{ top: 8, right: 12, bottom: 0, left: 0 }} accessibilityLayer>
          <CartesianGrid strokeDasharray="3 3" vertical={false} />
          <XAxis dataKey="day" tickFormatter={(day: string) => day.slice(5)} tick={{ fontSize: 12 }} />
          <YAxis allowDecimals={false} width={48} tick={{ fontSize: 12 }} />
          <RechartsTooltip />
          <Area type="monotone" dataKey="downloads" name="下载歌曲数" stroke={themeColor} fill={themeColor}
            fillOpacity={0.18} isAnimationActive={false} />
        </AreaChart>
      </DashboardTrendCard>

      {currentOverview && (
        <div className="pisa-panel-grid-2">
          <section className="pisa-panel">
            <div className="pisa-panel-head"><h2 className="pisa-panel-title">音源分布</h2></div>
            <div className="pisa-panel-body flex flex-wrap gap-2">
              {currentOverview.bySource.length ? currentOverview.bySource.map(({ source, count }) => (
                <Tag className="!mr-0" key={source}>{sourceLabel(source)} {count.toLocaleString("zh-CN")}</Tag>
              )) : <span className="text-xs pisa-text-secondary">暂无音源数据</span>}
            </div>
          </section>
          <section className="pisa-panel">
            <div className="pisa-panel-head"><h2 className="pisa-panel-title">平台分布</h2></div>
            <div className="pisa-panel-body flex flex-wrap gap-2">
              {currentOverview.byPlatform.length ? currentOverview.byPlatform.map(({ platform, count }) => (
                <Tag className="!mr-0" key={platform}>
                  {platform === "desktop" ? "PC" : platform === "android" ? "Android" : platform} {count.toLocaleString("zh-CN")}
                </Tag>
              )) : <span className="text-xs pisa-text-secondary">暂无平台数据</span>}
            </div>
          </section>
        </div>
      )}

      <section className="pisa-panel">
        <div className="pisa-panel-head">
          <h2 className="pisa-panel-title">歌曲下载排行</h2>
          <div className="pisa-toolbar-filters">
            <Select<OverviewFilters["topDays"]>
              aria-label="排行时间范围"
              value={topDays}
              className="w-28"
              options={[...PERIOD_OPTIONS, { value: "all", label: "全部时间" }]}
              onChange={(topDays) => onFiltersChange({ ...filters, topPage: 1, topDays })}
            />
            <Select
              aria-label="排行音源"
              value={topSource}
              className="w-32"
              options={downloadSourceOptions}
              onChange={(topSource) => onFiltersChange({ ...filters, topPage: 1, topSource })}
            />
          </div>
        </div>
        <div className="pisa-panel-body space-y-3">
          {topError && <Alert type="error" showIcon message={topError} action={<Button size="small" onClick={() => setTopRetry((value) => value + 1)}>重试排行</Button>} />}
          <Table
            rowKey={(row) => row.source + ":" + row.songId}
            size="middle"
            bordered
            scroll={{ x: 900 }}
            loading={loadingTop}
            columns={columns}
            dataSource={topSongs}
            pagination={{
              current: topPage, pageSize: PAGE_SIZE, total: topTotal, showSizeChanger: false,
              onChange: (topPage) => onFiltersChange({ ...filters, topPage }),
              showTotal: (total) => "共 " + total + " 首",
            }}
          />
        </div>
      </section>
    </div>
  );
}
