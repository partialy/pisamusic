import RawRecordTable from "../table/RawRecordTable";
import { lazy, Suspense, useCallback, useEffect, useRef, useState } from "react";
import { Alert, Button, DatePicker, Input, Segmented, Select, Skeleton, Tag, Tooltip, Typography } from "antd";
import type { ColumnsType } from "antd/es/table";
import { EyeOutlined, ReloadOutlined } from "@ant-design/icons";
import dayjs from "dayjs";
import { fetchAdminWebsiteDownloadRecords, fetchAdminWebsiteVisitRecords } from "../../api/client";
import { useAdminWorkspaceStore } from "../../hooks/useAdminWorkspaceStore";
import { useAdminLayout } from "../../layouts/AdminLayoutContext";
import type { AdminWebsiteDownloadListItem, AdminWebsiteVisitListItem, WebsiteRecordType } from "../../types/config";
import { RELEASE_PLATFORM_LABELS, RELEASE_PLATFORM_TAG_COLORS } from "../../utils/releaseFormHelpers";
import { formatTimestamp } from "../../utils/date";
import WebsiteRecordDetailDrawer from "../modals/WebsiteRecordDetailDrawer";

const WebsiteDomainStats = lazy(() => import("./WebsiteDomainStats"));
const { Text } = Typography;
const PAGE_LIMIT = 20;
const DAY_FORMAT = "YYYY-MM-DD";
const FIRST_PAGE = { visit: 0, download: 0 };

type View = WebsiteRecordType | "stats";
type DomainMode = "all" | "unknown" | "custom";
type Workspace = {
  view: View;
  domainMode: DomainMode;
  domainInput: string;
  domain?: string;
  dates: [string, string] | null;
  offsets: Record<WebsiteRecordType, number>;
  days: 7 | 30 | 90;
};

function normalizeDomain(value: string) {
  return value.trim().toLowerCase().replace(/\.$/, "") || undefined;
}

export default function WebsiteRecordsTab({ themeColor }: { themeColor: string }) {
  const { registerPageActions, refreshCurrentPage } = useAdminLayout();
  const { snapshot, update } = useAdminWorkspaceStore<Workspace>("websiteRecords", {
    view: "visit", domainMode: "all", domainInput: "", dates: null, offsets: FIRST_PAGE, days: 30,
  });
  const { view, domain, domainMode, domainInput, dates, offsets, days } = snapshot;
  const [visitItems, setVisitItems] = useState<AdminWebsiteVisitListItem[]>([]);
  const [downloadItems, setDownloadItems] = useState<AdminWebsiteDownloadListItem[]>([]);
  const [totals, setTotals] = useState(FIRST_PAGE);
  const [refreshKey, setRefreshKey] = useState(0);
  const [loading, setLoading] = useState(false);
  const [error, setError] = useState<string>();
  const [detail, setDetail] = useState<{ type: WebsiteRecordType; id: string }>();
  const requestIdRef = useRef(0);
  const offset = view === "stats" ? 0 : offsets[view];
  const startDay = dates?.[0];
  const endDay = dates?.[1];

  const loadRecords = useCallback(async () => {
    if (view === "stats") return;
    const requestId = ++requestIdRef.current;
    setLoading(true);
    setError(undefined);
    const filter = { domain, startDay, endDay };
    try {
      if (view === "visit") {
        const data = await fetchAdminWebsiteVisitRecords(offset, PAGE_LIMIT, filter);
        if (requestId !== requestIdRef.current) return;
        setVisitItems(data.list);
        setTotals((current) => ({ ...current, visit: data.total }));
      } else {
        const data = await fetchAdminWebsiteDownloadRecords(offset, PAGE_LIMIT, filter);
        if (requestId !== requestIdRef.current) return;
        setDownloadItems(data.list);
        setTotals((current) => ({ ...current, download: data.total }));
      }
    } catch (reason) {
      if (requestId === requestIdRef.current) setError(reason instanceof Error ? reason.message : "官网记录加载失败");
    } finally {
      if (requestId === requestIdRef.current) setLoading(false);
    }
  }, [view, offset, domain, startDay, endDay]);

  useEffect(() => {
    void loadRecords();
    return () => { requestIdRef.current++; };
  }, [loadRecords, refreshKey]);

  useEffect(() => {
    registerPageActions({ refresh: () => setRefreshKey((key) => key + 1) });
    return () => registerPageActions(null);
  }, [registerPageActions]);

  const pagination = view === "stats" ? false as const : {
    current: Math.floor(offset / PAGE_LIMIT) + 1,
    pageSize: PAGE_LIMIT,
    total: totals[view],
    showSizeChanger: false,
    showQuickJumper: true,
    showTotal: (total: number) => "共 " + total + " 条" + (view === "visit" ? "访问" : "下载") + "记录",
    onChange: (page: number) => update({ offsets: { ...offsets, [view]: (page - 1) * PAGE_LIMIT } }),
  };

  const visitColumns: ColumnsType<AdminWebsiteVisitListItem> = [
    { title: "访问域名", dataIndex: "domain", key: "domain", width: 200, ellipsis: true, render: (value: string) => value || "未知域名" },
    {
      title: "访问日期",
      dataIndex: "visitDay",
      key: "visitDay",
      width: 120,
      render: (day: string) => <Text strong className="pisa-text-primary">{day}</Text>,
    },
    {
      title: "访问路径",
      dataIndex: "path",
      key: "path",
      ellipsis: true,
      render: (path: string) => (
        <Tooltip title={path}>
          <Text className="font-mono text-xs pisa-text-primary">{path || "/"}</Text>
        </Tooltip>
      ),
    },
    {
      title: "来源页面",
      dataIndex: "referrer",
      key: "referrer",
      ellipsis: true,
      render: (ref: string) => (
        <Tooltip title={ref}>
          <span className="pisa-text-secondary text-xs truncate">{ref || "-"}</span>
        </Tooltip>
      ),
    },
    {
      title: "IP 地址",
      dataIndex: "ipAddress",
      key: "ipAddress",
      width: 150,
      render: (ip: string) => (
        <Text copyable={ip ? { text: ip } : undefined} className="font-mono text-xs pisa-text-secondary">
          {ip || "-"}
        </Text>
      ),
    },
    {
      title: "语言 / 分辨率",
      key: "langRes",
      width: 180,
      render: (_, record) => (
        <span className="text-xs pisa-text-secondary">
          {record.language || "-"} · {record.screenWidth}×{record.screenHeight}
        </span>
      ),
    },
    {
      title: "访问时间",
      dataIndex: "createdAt",
      key: "createdAt",
      width: 170,
      render: (ts: number) => (
        <Text type="secondary" className="text-xs">
          {formatTimestamp(ts)}
        </Text>
      ),
    },
    {
      title: "操作",
      key: "actions",
      fixed: "right",
      width: 60,
      render: (_, record) => (
        <Tooltip title="查看访问详情">
          <Button
            type="link"
            size="small"
            icon={<EyeOutlined />}
            aria-label="查看访问详情"
            onClick={() => setDetail({ type: "visit", id: record.id })}
          />
        </Tooltip>
      ),
    },
  ];

  const downloadColumns: ColumnsType<AdminWebsiteDownloadListItem> = [
    { title: "访问域名", dataIndex: "domain", key: "domain", width: 200, ellipsis: true, render: (value: string) => value || "未知域名" },
    {
      title: "下载日期",
      dataIndex: "downloadDay",
      key: "downloadDay",
      width: 120,
      render: (day: string) => <Text strong className="pisa-text-primary">{day}</Text>,
    },
    {
      title: "平台",
      dataIndex: "platform",
      key: "platform",
      width: 100,
      align: "center",
      render: (platform: AdminWebsiteDownloadListItem["platform"]) => (
        <Tag color={RELEASE_PLATFORM_TAG_COLORS[platform]}>
          {RELEASE_PLATFORM_LABELS[platform]}
        </Tag>
      ),
    },
    {
      title: "版本",
      dataIndex: "version",
      key: "version",
      width: 120,
      render: (ver: string) => (
        <Text strong className="font-mono text-xs pisa-text-primary">
          {ver || "-"}
        </Text>
      ),
    },
    {
      title: "文件记录 ID",
      dataIndex: "fileRecordId",
      key: "fileRecordId",
      ellipsis: true,
      render: (id: string | null) => (
        <Tooltip title={id}>
          <Text copyable={id ? { text: id } : undefined} className="font-mono text-xs pisa-text-secondary">
            {id || "-"}
          </Text>
        </Tooltip>
      ),
    },
    {
      title: "IP 地址",
      dataIndex: "ipAddress",
      key: "ipAddress",
      width: 150,
      render: (ip: string) => (
        <Text copyable={ip ? { text: ip } : undefined} className="font-mono text-xs pisa-text-secondary">
          {ip || "-"}
        </Text>
      ),
    },
    {
      title: "下载时间",
      dataIndex: "createdAt",
      key: "createdAt",
      width: 170,
      render: (ts: number) => (
        <Text type="secondary" className="text-xs">
          {formatTimestamp(ts)}
        </Text>
      ),
    },
    {
      title: "操作",
      key: "actions",
      fixed: "right",
      width: 60,
      render: (_, record) => (
        <Tooltip title="查看下载详情">
          <Button
            type="link"
            size="small"
            icon={<EyeOutlined />}
            aria-label="查看下载详情"
            onClick={() => setDetail({ type: "download", id: record.id })}
          />
        </Tooltip>
      ),
    },
  ];

  return (
    <div className="pisa-page">
      <header className="pisa-page-header">
        <div>
          <h1 className="pisa-page-title">官网记录</h1>
          <p className="pisa-page-desc">查询官网访问、安装包下载和各域名的流量趋势。</p>
        </div>
        <div className="pisa-page-actions">
          <Button icon={<ReloadOutlined />} loading={view !== "stats" && loading} onClick={refreshCurrentPage}>刷新</Button>
        </div>
      </header>

      <Segmented<View>
        aria-label="官网记录视图"
        className="self-start"
        options={[
          { label: "访问记录", value: "visit" },
          { label: "下载记录", value: "download" },
          { label: "域名统计", value: "stats" },
        ]}
        value={view}
        onChange={(view) => update({ view })}
      />

      <section className="pisa-panel">
        <div className="pisa-panel-body space-y-3">
          <div className="pisa-toolbar-filters">
            <Select<DomainMode>
              aria-label="访问域名筛选"
              value={domainMode}
              style={{ width: 130 }}
              options={[{ label: "全部域名", value: "all" }, { label: "未知域名", value: "unknown" }, { label: "指定域名", value: "custom" }]}
              onChange={(domainMode) => update({
                domainMode,
                domain: domainMode === "unknown" ? "" : domainMode === "custom" ? normalizeDomain(domainInput) : undefined,
                offsets: FIRST_PAGE,
              })}
            />
            {domainMode === "custom" && (
              <Input.Search
                aria-label="指定访问域名"
                placeholder="输入域名，如 music.example.com"
                value={domainInput}
                onChange={(event) => update({ domainInput: event.target.value })}
                onSearch={(value) => update({ domain: normalizeDomain(value), offsets: FIRST_PAGE })}
                enterButton="筛选"
                allowClear
                style={{ width: 310, maxWidth: "100%" }}
              />
            )}
            {view !== "stats" && (
              <DatePicker.RangePicker
                aria-label="记录日期范围（北京时间）"
                placeholder={["开始日期", "结束日期"]}
                value={dates ? [dayjs(dates[0]), dayjs(dates[1])] : null}
                onChange={(range) => update({
                  dates: range?.[0] && range[1] ? [range[0].format(DAY_FORMAT), range[1].format(DAY_FORMAT)] : null,
                  offsets: FIRST_PAGE,
                })}
                className="max-w-full"
              />
            )}
          </div>
          {view !== "stats" && (
            <>
              <p className="m-0 text-xs pisa-text-secondary">
                {view === "visit" ? "访问记录按北京时间的每日域名 UV 去重。" : "下载记录按北京时间统计安装包跳转次数。"}
              </p>
              {error && <Alert type="error" showIcon message={error} action={<Button size="small" onClick={() => void loadRecords()}>重试</Button>} />}
              {view === "visit" ? (
                <RawRecordTable<AdminWebsiteVisitListItem> rawEntity="website-visit" rawActions={r=>[{key:"detail",label:"查看详情",run:()=>setDetail({type:"visit",id:r.id})}]} rowKey="id" columns={visitColumns} dataSource={visitItems}
                  loading={loading} size="middle" scroll={{ x: 1200 }} bordered pagination={pagination} />
              ) : (
                <RawRecordTable<AdminWebsiteDownloadListItem> rawEntity="website-download" rawActions={r=>[{key:"detail",label:"查看详情",run:()=>setDetail({type:"download",id:r.id})}]} rowKey="id" columns={downloadColumns} dataSource={downloadItems}
                  loading={loading} size="middle" scroll={{ x: 1100 }} bordered pagination={pagination} />
              )}
            </>
          )}
        </div>
      </section>

      {view === "stats" && (
        <Suspense fallback={<section className="pisa-panel"><div className="pisa-panel-body"><Skeleton active /></div></section>}>
          <WebsiteDomainStats domain={domain} themeColor={themeColor} refreshKey={refreshKey} days={days} onDaysChange={(days) => update({ days })} />
        </Suspense>
      )}
      {detail && <WebsiteRecordDetailDrawer key={detail.type + detail.id} recordType={detail.type} id={detail.id} onClose={() => setDetail(undefined)} />}
    </div>
  );
}
