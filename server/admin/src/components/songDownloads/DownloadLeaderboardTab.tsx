import { useCallback, useEffect, useState } from "react";
import { Alert, Button, DatePicker, Input, Segmented, Select, Table, Tag, Tooltip, message } from "antd";
import type { ColumnsType } from "antd/es/table";
import { DownloadOutlined, EyeOutlined, SearchOutlined } from "@ant-design/icons";
import dayjs from "dayjs";
import { fetchDownloadLeaderboard } from "../../api/songDownloads";
import { useOpenDetail } from "../detail/detailContext";
import { downloadSourceOptions } from "../../types/musicSources";
import type { DownloadLeaderboardItem, DownloadLeaderboardSort } from "../../types/songDownloads";

export type LeaderboardFilters = {
  subjectType: "user" | "device";
  days: 7 | 30 | 90 | "all";
  dates: [string, string] | null;
  source: string;
  platform: string;
  keyword: string;
  sort: DownloadLeaderboardSort;
  page: number;
};

export const DEFAULT_LEADERBOARD_FILTERS: LeaderboardFilters = {
  subjectType: "user",
  days: 30,
  dates: null,
  source: "all",
  platform: "all",
  keyword: "",
  sort: "downloads",
  page: 1,
};

const PAGE_SIZE = 20;
const DAY_FORMAT = "YYYY-MM-DD";
const MAX_EXPORT_ROWS = 10000;
const PERIOD_OPTIONS = [
  { value: 7, label: "近 7 天" },
  { value: 30, label: "近 30 天" },
  { value: 90, label: "近 90 天" },
  { value: "all", label: "全部时间" },
];
const SORT_OPTIONS: Array<{ value: DownloadLeaderboardSort; label: string }> = [
  { value: "downloads", label: "下载次数最多" },
  { value: "activeDays", label: "下载天数最多（最常下载）" },
  { value: "batches", label: "下载批次最多" },
  { value: "lastDownloadedAt", label: "最近下载时间" },
];

function formatTime(ts: number) {
  return ts ? new Date(ts).toLocaleString("zh-CN") : "-";
}

function csvCell(value: unknown) {
  const text = value === null || value === undefined ? "" : String(value);
  return /[",\r\n]/.test(text) ? `"${text.replace(/"/g, '""')}"` : text;
}

export default function DownloadLeaderboardTab({ filters, onFiltersChange, refreshVersion }: {
  filters: LeaderboardFilters;
  onFiltersChange: (filters: LeaderboardFilters) => void;
  refreshVersion: number;
}) {
  const openDetail = useOpenDetail();
  const { subjectType, days, dates, source, platform, keyword, sort, page } = filters;
  const [data, setData] = useState<Awaited<ReturnType<typeof fetchDownloadLeaderboard>>>();
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState<string>();
  const [retry, setRetry] = useState(0);
  const [exporting, setExporting] = useState(false);
  const startDay = dates?.[0];
  const endDay = dates?.[1];

  useEffect(() => {
    let active = true;
    setLoading(true);
    setError(undefined);
    void fetchDownloadLeaderboard({
      subjectType,
      days: dates ? undefined : days,
      startDay,
      endDay,
      source,
      platform,
      keyword: keyword.trim() || undefined,
      sort,
      offset: (page - 1) * PAGE_SIZE,
      limit: PAGE_SIZE,
    })
      .then((result) => { if (active) setData(result); })
      .catch((err) => {
        if (active) setError(err instanceof Error ? err.message : "加载下载排行榜失败");
      })
      .finally(() => { if (active) setLoading(false); });
    return () => { active = false; };
  }, [subjectType, days, dates, startDay, endDay, source, platform, keyword, sort, page, refreshVersion, retry]);

  const resetPage = useCallback((patch: Partial<LeaderboardFilters>) => {
    onFiltersChange({ ...filters, ...patch, page: 1 });
  }, [filters, onFiltersChange]);

  const handleExport = async () => {
    setExporting(true);
    try {
      const rows: DownloadLeaderboardItem[] = [];
      const batchLimit = 500;
      for (let offset = 0; offset < MAX_EXPORT_ROWS; offset += batchLimit) {
        const batch = await fetchDownloadLeaderboard({
          subjectType,
          days: dates ? undefined : days,
          startDay,
          endDay,
          source,
          platform,
          keyword: keyword.trim() || undefined,
          sort,
          offset,
          limit: Math.min(batchLimit, MAX_EXPORT_ROWS - offset),
        });
        rows.push(...batch.list);
        if (rows.length >= batch.total || batch.list.length === 0) break;
      }
      const header = ["排名", "主体类型", "主体标识", "名称", "账号", "邮箱 / 设备标识", "下载歌曲数", "活跃天数", "下载批次", "不同歌曲数", "首次下载", "最近下载"];
      const lines = [header.map(csvCell).join(",")];
      rows.forEach((r, index) => {
        lines.push([
          index + 1,
          r.subjectType === "user" ? "已登录账号" : "游客设备",
          r.subjectKey,
          r.displayName,
          r.username || "",
          r.userEmail || r.deviceName || r.secondaryLabel,
          r.downloadCount,
          r.activeDays,
          r.batchCount,
          r.uniqueSongs,
          formatTime(r.firstDownloadedAt),
          formatTime(r.lastDownloadedAt),
        ].map(csvCell).join(","));
      });
      const url = URL.createObjectURL(new Blob(["\uFEFF" + lines.join("\r\n")], { type: "text/csv;charset=utf-8" }));
      const link = document.createElement("a");
      link.href = url;
      link.download = `下载排行榜_${subjectType === "user" ? "账号" : "游客设备"}_${new Date().toISOString().slice(0, 10)}.csv`;
      link.click();
      setTimeout(() => URL.revokeObjectURL(url), 1000);
      message.success(`已导出 ${rows.length} 条排行记录`);
    } catch (err) {
      message.error(err instanceof Error ? err.message : "导出排行榜失败");
    } finally {
      setExporting(false);
    }
  };

  const columns: ColumnsType<DownloadLeaderboardItem> = [
    {
      title: "排名",
      width: 72,
      render: (_v, _r, idx) => <span className="font-mono font-semibold">#{(page - 1) * PAGE_SIZE + idx + 1}</span>,
    },
    {
      title: subjectType === "user" ? "用户" : "游客设备",
      render: (_v, r) => (
        <div className="min-w-0">
          <div className="font-medium pisa-text-primary truncate max-w-[260px]">{r.displayName}</div>
          <div className="text-xs pisa-text-secondary truncate max-w-[260px]">{r.secondaryLabel}</div>
        </div>
      ),
    },
    {
      title: "下载次数",
      dataIndex: "downloadCount",
      align: "right",
      width: 110,
      render: (v: number) => <span className="font-semibold pisa-text-primary">{v.toLocaleString("zh-CN")}</span>,
    },
    {
      title: "活跃天数",
      dataIndex: "activeDays",
      align: "right",
      width: 100,
      render: (v: number) => <Tag color={v >= 7 ? "gold" : "default"}>{v} 天</Tag>,
    },
    {
      title: "下载批次",
      dataIndex: "batchCount",
      align: "right",
      width: 100,
    },
    {
      title: "不同歌曲",
      dataIndex: "uniqueSongs",
      align: "right",
      width: 100,
    },
    {
      title: "首次下载",
      dataIndex: "firstDownloadedAt",
      width: 165,
      render: (ts: number) => formatTime(ts),
    },
    {
      title: "最近下载",
      dataIndex: "lastDownloadedAt",
      width: 165,
      render: (ts: number) => formatTime(ts),
    },
    {
      title: "操作",
      width: 96,
      fixed: "right",
      align: "center",
      render: (_v, r) => (
        r.subjectType === "user" && r.userId ? (
          <Tooltip title="查看该用户下载记录">
            <Button
              type="link"
              size="small"
              icon={<EyeOutlined />}
              aria-label="查看该用户下载记录"
              onClick={() => openDetail({ type: "user", id: r.userId!, tab: "downloads" })}
            />
          </Tooltip>
        ) : r.deviceKind && r.deviceId ? (
          <Tooltip title="查看设备详情">
            <Button
              type="link"
              size="small"
              icon={<EyeOutlined />}
              aria-label="查看设备详情"
              onClick={() => openDetail({ type: "device", id: r.deviceId!, kind: r.deviceKind! })}
            />
          </Tooltip>
        ) : null
      ),
    },
  ];

  return (
    <section className="pisa-panel">
      <div className="pisa-panel-head">
        <h2 className="pisa-panel-title">下载排行榜</h2>
        <div className="pisa-toolbar-filters">
          <Button icon={<DownloadOutlined />} loading={exporting} onClick={() => void handleExport()}>导出 CSV</Button>
        </div>
      </div>
      <div className="pisa-panel-body space-y-3">
        <div className="pisa-toolbar-filters">
          <Segmented
            aria-label="排行主体"
            value={subjectType}
            options={[
              { value: "user", label: "账号榜" },
              { value: "device", label: "游客设备榜" },
            ]}
            onChange={(value) => resetPage({ subjectType: value as "user" | "device" })}
          />
          <Select<LeaderboardFilters["days"]>
            aria-label="排行时间范围"
            className="w-28"
            value={days}
            disabled={!!dates}
            options={PERIOD_OPTIONS}
            onChange={(value) => resetPage({ days: value, dates: null })}
          />
          <DatePicker.RangePicker
            aria-label="自定义排行日期范围（北京时间）"
            placeholder={["开始日期", "结束日期"]}
            value={dates ? [dayjs(dates[0]), dayjs(dates[1])] : null}
            onChange={(range) => resetPage({
              dates: range?.[0] && range[1] ? [range[0].format(DAY_FORMAT), range[1].format(DAY_FORMAT)] : null,
            })}
            className="max-w-full"
          />
          <Select
            aria-label="排行音源"
            className="w-28"
            value={source}
            options={downloadSourceOptions}
            onChange={(value) => resetPage({ source: value })}
          />
          <Select
            aria-label="排行平台"
            className="w-28"
            value={platform}
            options={[
              { value: "all", label: "全部平台" },
              { value: "desktop", label: "PC" },
              { value: "android", label: "Android" },
            ]}
            onChange={(value) => resetPage({ platform: value })}
          />
          <Select<DownloadLeaderboardSort>
            aria-label="排行排序指标"
            className="w-52"
            value={sort}
            options={SORT_OPTIONS}
            onChange={(value) => resetPage({ sort: value })}
          />
          <Input
            allowClear
            aria-label="搜索排行榜主体"
            placeholder={subjectType === "user" ? "用户名 / 昵称 / 邮箱 / 用户 ID" : "设备名 / 设备 ID"}
            prefix={<SearchOutlined />}
            value={keyword}
            onChange={(event) => resetPage({ keyword: event.target.value })}
            className="w-64 max-w-full"
          />
        </div>
        <p className="m-0 text-xs pisa-text-secondary">
          按北京时间统计成功发放下载链接的歌曲数；活跃天数用于识别经常下载的主体，日期范围优先于快捷周期，CSV 最多导出 {MAX_EXPORT_ROWS.toLocaleString("zh-CN")} 条。
        </p>
        {error && <Alert type="error" showIcon message={error} action={<Button size="small" onClick={() => setRetry((value) => value + 1)}>重试</Button>} />}
        <Table
          rowKey="subjectKey"
          size="middle"
          bordered
          scroll={{ x: 1080 }}
          loading={loading}
          columns={columns}
          dataSource={data?.list ?? []}
          pagination={{
            current: page,
            pageSize: PAGE_SIZE,
            total: data?.total ?? 0,
            showSizeChanger: false,
            onChange: (nextPage) => onFiltersChange({ ...filters, page: nextPage }),
            showTotal: (total) => "共 " + total + (subjectType === "user" ? " 个账号" : " 台设备"),
          }}
        />
      </div>
    </section>
  );
}
