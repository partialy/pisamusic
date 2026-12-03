import { useCallback, useEffect, useMemo, useState } from "react";
import { useNavigate } from "react-router-dom";
import { Alert, Button, Empty, Segmented, Skeleton, Tag, theme } from "antd";
import { ReloadOutlined, StarFilled } from "@ant-design/icons";
import {
  Area,
  AreaChart,
  Bar,
  BarChart,
  CartesianGrid,
  Cell,
  ComposedChart,
  Line,
  Pie,
  PieChart,
  ResponsiveContainer,
  Tooltip,
  XAxis,
  YAxis,
} from "recharts";
import { fetchAdminDashboard } from "../../api/client";
import { useAdminLayout } from "../../layouts/AdminLayoutContext";
import {
  findAdminRouteByKey,
  type AdminRouteItem,
  type AdminRouteKey,
} from "../../router/adminRoutes";
import { useCloudMusicUploadQueue } from "../../state/CloudMusicUploadQueueContext";
import { useReleasePublishQueue } from "../../state/ReleasePublishQueueContext";
import type {
  AdminDashboardData,
  DashboardRangeDays,
} from "../../types/dashboard";
import { useFavoriteRoutes } from "../../utils/favoriteRoutes";
import DashboardChartTooltip from "../dashboard/DashboardChartTooltip";
import DashboardMetricCard, { formatBytes } from "../dashboard/DashboardMetricCard";
import DashboardTrendCard from "../dashboard/DashboardTrendCard";
import "../dashboard/dashboard.css";

interface DashboardTabProps {
  themeColor: string;
}

type PrimaryChartMode = "users" | "devices";

type DashboardTabState = {
  rangeDays: DashboardRangeDays;
  primaryChart: PrimaryChartMode;
};

const RANGE_OPTIONS: Array<{ label: string; value: DashboardRangeDays }> = [
  { label: "近 7 天", value: 7 },
  { label: "近 30 天", value: 30 },
  { label: "近 90 天", value: 90 },
];

const PRIMARY_CHART_OPTIONS: Array<{ label: string; value: PrimaryChartMode }> = [
  { label: "用户增长", value: "users" },
  { label: "设备活跃", value: "devices" },
];

const DEFAULT_QUICK_ROUTE_KEYS: readonly AdminRouteKey[] = [
  "files",
  "musicSources",
  "update",
  "downloadQuota",
  "scheduledTasks",
  "authConfig",
];

const PLATFORM_COLORS: Record<string, string> = {
  Android: "#22c55e",
  PC: "#0ea5e9",
};

const numberFormatter = new Intl.NumberFormat("zh-CN");
const formatNum = (val: number) => numberFormatter.format(val);

export default function DashboardTab({ themeColor }: DashboardTabProps) {
  const navigate = useNavigate();
  const { token } = theme.useToken();
  const { registerPageActions, getTabState, setTabState } = useAdminLayout();
  const { stats: uploadStats } = useCloudMusicUploadQueue();
  const { stats: releaseStats } = useReleasePublishQueue();
  const { favorites } = useFavoriteRoutes();

  const savedTabState = getTabState<DashboardTabState>("dashboard");
  const [rangeDays, setRangeDays] = useState<DashboardRangeDays>(() => savedTabState?.rangeDays ?? 30);
  const [primaryChart, setPrimaryChart] = useState<PrimaryChartMode>(() => savedTabState?.primaryChart ?? "users");
  const [refreshKey, setRefreshKey] = useState(0);
  const [data, setData] = useState<AdminDashboardData | null>(null);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState<string | null>(null);

  useEffect(() => {
    setTabState<DashboardTabState>("dashboard", { rangeDays, primaryChart });
  }, [primaryChart, rangeDays, setTabState]);

  const [reducedMotion] = useState(() => {
    if (typeof window === "undefined") return false;
    return window.matchMedia?.("(prefers-reduced-motion: reduce)").matches ?? false;
  });

  const handleRefresh = useCallback(() => {
    setRefreshKey((k) => k + 1);
  }, []);

  useEffect(() => {
    registerPageActions({ refresh: handleRefresh });
    return () => registerPageActions(null);
  }, [registerPageActions, handleRefresh]);

  useEffect(() => {
    const controller = new AbortController();
    setLoading(true);
    setError(null);

    void fetchAdminDashboard(rangeDays, controller.signal)
      .then((res) => {
        setData(res);
      })
      .catch((reason) => {
        if (!controller.signal.aborted) {
          setError(reason instanceof Error ? reason.message : "加载失败");
        }
      })
      .finally(() => {
        if (!controller.signal.aborted) {
          setLoading(false);
        }
      });

    return () => controller.abort();
  }, [rangeDays, refreshKey]);

  const shortDate = useMemo(
    () => (dateStr: string) => (dateStr.length >= 10 ? dateStr.slice(5) : dateStr),
    [],
  );

  const quickRoutes = useMemo<{ items: AdminRouteItem[]; fromFavorites: boolean }>(() => {
    const sourceKeys = favorites.length > 0 ? favorites : DEFAULT_QUICK_ROUTE_KEYS;
    const items = sourceKeys.flatMap((key) => {
      const route = findAdminRouteByKey(key);
      return route ? [route] : [];
    });
    return { items, fromFavorites: favorites.length > 0 };
  }, [favorites]);

  const downloadsRangeSummary = useMemo(() => {
    const rows = data?.distributions.downloadsByPlatform ?? [];
    let android = 0;
    let desktop = 0;
    for (const item of rows) {
      if (item.name === "Android") android = item.value;
      if (item.name === "PC") desktop = item.value;
    }
    return { android, desktop, total: android + desktop };
  }, [data]);

  const devicePlatformTotal = useMemo(() => {
    return (data?.distributions.devicePlatforms ?? []).reduce((sum, item) => sum + item.value, 0);
  }, [data]);

  const queueActive = uploadStats.active + releaseStats.active;
  const queueFailed = uploadStats.failed + releaseStats.failed;
  const primaryColor = themeColor || token.colorPrimary;
  const gridStroke = token.colorBorderSecondary;
  const axisTick = { fontSize: 11, fill: token.colorTextTertiary };

  return (
    <div className="pisa-dashboard">
      {/* Page Header */}
      <header className="pisa-dash-header">
        <div>
          <h1 className="pisa-dash-title">仪表盘</h1>
          <p className="pisa-dash-desc">
            时区：Asia/Shanghai（UTC+8）
            {data?.generatedAt
              ? ` · 更新于 ${new Date(data.generatedAt).toLocaleTimeString("zh-CN")}`
              : ""}
          </p>
        </div>

        <div className="pisa-dash-actions">
          <Segmented<DashboardRangeDays>
            aria-label="统计时间范围"
            options={RANGE_OPTIONS}
            value={rangeDays}
            onChange={(value) => setRangeDays(value)}
          />
          <Button
            icon={<ReloadOutlined />}
            loading={loading}
            onClick={handleRefresh}
          >
            刷新
          </Button>
        </div>
      </header>

      {/* Error State */}
      {error ? (
        <Alert
          type="error"
          showIcon
          message="加载仪表盘数据失败"
          description={error}
          action={
            <Button size="small" onClick={handleRefresh}>
              重试
            </Button>
          }
        />
      ) : null}

      {/* Initial Loading Skeleton */}
      {!data && loading ? (
        <>
          <div className="pisa-dash-kpi-grid">
            {Array.from({ length: 4 }).map((_, idx) => (
              <div key={idx} className="pisa-dash-kpi">
                <Skeleton active paragraph={{ rows: 2 }} title={{ width: "45%" }} />
              </div>
            ))}
          </div>
          <div className="pisa-dash-primary-grid">
            <div className="pisa-dash-card">
              <div className="pisa-dash-card-body">
                <Skeleton active paragraph={{ rows: 7 }} />
              </div>
            </div>
            <div className="pisa-dash-card">
              <div className="pisa-dash-card-body">
                <Skeleton active paragraph={{ rows: 7 }} />
              </div>
            </div>
          </div>
        </>
      ) : null}

      {data ? (
        <>
          {/* Section 1: 1-Row 4 Aggregated KPI Cards */}
          <div className="pisa-dash-kpi-grid">
            <DashboardMetricCard
              label="用户总数"
              value={data.summary.totalUsers}
              badge="用户"
              badgeColor="blue"
              hint={`今日 +${formatNum(data.summary.newUsersToday)} · 近 7 日新增 ${formatNum(data.summary.newUsers7d)}（登录 ${formatNum(data.summary.loggedInUsers7d)}）`}
              onClick={() => navigate("/users")}
            />
            <DashboardMetricCard
              label="7 日活跃设备"
              value={data.summary.activeDevices7d}
              badge="设备"
              badgeColor="cyan"
              hint={`累计 ${formatNum(data.summary.totalDevices)}（Android ${formatNum(data.summary.androidDevices)} / PC ${formatNum(data.summary.desktopDevices)}）`}
              onClick={() => navigate("/devices")}
            />
            <DashboardMetricCard
              label="7 日官网访客"
              value={data.summary.siteVisits7d}
              badge="官网"
              badgeColor="geekblue"
              hint={`今日 ${formatNum(data.summary.siteVisitsToday)} · 各域名自然日 UV 合计`}
              onClick={() => navigate("/website-records")}
            />
            <DashboardMetricCard
              label="7 日官网下载"
              value={data.summary.downloads7d}
              badge="下载"
              badgeColor="green"
              hint={`今日 ${formatNum(data.summary.downloadsToday)} · 下载转化率 ${data.summary.downloadConversion7d}%`}
              onClick={() => navigate("/website-records")}
            />
          </div>

          {/* Section 2: Primary 1.5fr : 1fr Split */}
          <div className="pisa-dash-primary-grid">
            {/* Left: Main Trend Chart with User / Device Switcher */}
            <DashboardTrendCard
              title={primaryChart === "users" ? "用户增长趋势" : "设备增长与活跃"}
              description={
                primaryChart === "users"
                  ? "每日新增注册用户与累计用户"
                  : "每日新增设备（柱状）与每日活跃设备（折线）"
              }
              extra={
                <Segmented<PrimaryChartMode>
                  size="small"
                  aria-label="主趋势视图切换"
                  options={PRIMARY_CHART_OPTIONS}
                  value={primaryChart}
                  onChange={(value) => setPrimaryChart(value)}
                />
              }
              legend={
                primaryChart === "users" ? (
                  <>
                    <span className="pisa-dash-legend-item">
                      <span className="pisa-dash-legend-dot" style={{ backgroundColor: primaryColor }} />
                      <span>新增用户</span>
                    </span>
                    <span className="pisa-dash-legend-item">
                      <span className="pisa-dash-legend-dot" style={{ backgroundColor: "#722ed1" }} />
                      <span>累计用户</span>
                    </span>
                  </>
                ) : (
                  <>
                    <span className="pisa-dash-legend-item">
                      <span className="pisa-dash-legend-square" style={{ backgroundColor: "#22c55e" }} />
                      <span>Android 新增</span>
                    </span>
                    <span className="pisa-dash-legend-item">
                      <span className="pisa-dash-legend-square" style={{ backgroundColor: "#0ea5e9" }} />
                      <span>PC 新增</span>
                    </span>
                    <span className="pisa-dash-legend-item">
                      <span className="pisa-dash-legend-dot" style={{ backgroundColor: "#16a34a" }} />
                      <span>Android 活跃</span>
                    </span>
                    <span className="pisa-dash-legend-item">
                      <span className="pisa-dash-legend-dot" style={{ backgroundColor: "#0284c7" }} />
                      <span>PC 活跃</span>
                    </span>
                  </>
                )
              }
              heightClass="min-h-[300px]"
            >
              {primaryChart === "users" ? (
                <AreaChart
                  data={data.daily}
                  accessibilityLayer
                  margin={{ top: 8, right: 8, left: -12, bottom: 0 }}
                >
                  <CartesianGrid strokeDasharray="3 3" stroke={gridStroke} vertical={false} />
                  <XAxis
                    dataKey="date"
                    tickFormatter={shortDate}
                    minTickGap={24}
                    tick={axisTick}
                    axisLine={{ stroke: gridStroke }}
                    tickLine={false}
                  />
                  <YAxis
                    yAxisId="left"
                    allowDecimals={false}
                    tick={axisTick}
                    axisLine={false}
                    tickLine={false}
                  />
                  <YAxis
                    yAxisId="right"
                    orientation="right"
                    allowDecimals={false}
                    tick={axisTick}
                    axisLine={false}
                    tickLine={false}
                  />
                  <Tooltip content={<DashboardChartTooltip />} />
                  <Area
                    yAxisId="left"
                    type="monotone"
                    dataKey="newUsers"
                    name="newUsers"
                    stroke={primaryColor}
                    fill={primaryColor}
                    fillOpacity={0.14}
                    strokeWidth={2}
                    isAnimationActive={!reducedMotion}
                  />
                  <Line
                    yAxisId="right"
                    type="monotone"
                    dataKey="totalUsers"
                    name="totalUsers"
                    stroke="#722ed1"
                    strokeWidth={2}
                    dot={false}
                    isAnimationActive={!reducedMotion}
                  />
                </AreaChart>
              ) : (
                <ComposedChart
                  data={data.daily}
                  accessibilityLayer
                  margin={{ top: 8, right: 8, left: -12, bottom: 0 }}
                >
                  <CartesianGrid strokeDasharray="3 3" stroke={gridStroke} vertical={false} />
                  <XAxis
                    dataKey="date"
                    tickFormatter={shortDate}
                    minTickGap={24}
                    tick={axisTick}
                    axisLine={{ stroke: gridStroke }}
                    tickLine={false}
                  />
                  <YAxis
                    allowDecimals={false}
                    tick={axisTick}
                    axisLine={false}
                    tickLine={false}
                  />
                  <Tooltip content={<DashboardChartTooltip />} />
                  <Bar
                    dataKey="newAndroidDevices"
                    name="newAndroidDevices"
                    fill="#22c55e"
                    radius={[3, 3, 0, 0]}
                    isAnimationActive={!reducedMotion}
                  />
                  <Bar
                    dataKey="newDesktopDevices"
                    name="newDesktopDevices"
                    fill="#0ea5e9"
                    radius={[3, 3, 0, 0]}
                    isAnimationActive={!reducedMotion}
                  />
                  <Line
                    type="monotone"
                    dataKey="activeAndroidDevices"
                    name="activeAndroidDevices"
                    stroke="#16a34a"
                    strokeWidth={2}
                    dot={false}
                    isAnimationActive={!reducedMotion}
                  />
                  <Line
                    type="monotone"
                    dataKey="activeDesktopDevices"
                    name="activeDesktopDevices"
                    stroke="#0284c7"
                    strokeWidth={2}
                    dot={false}
                    isAnimationActive={!reducedMotion}
                  />
                </ComposedChart>
              )}
            </DashboardTrendCard>

            {/* Right: Operations & Health + Starred Quick Jump */}
            <div className="pisa-dash-side-stack">
              <section className="pisa-dash-card">
                <div className="pisa-dash-card-head">
                  <div className="pisa-dash-card-title-wrap">
                    <h3 className="pisa-dash-card-title">待办与资源</h3>
                  </div>
                  <span className="pisa-dash-card-desc">点击直达处理</span>
                </div>
                <div className="pisa-dash-card-body">
                  <div className="pisa-dash-ops-grid">
                    <button
                      type="button"
                      className={`pisa-dash-ops-item ${data.summary.pendingFeedback > 0 ? "pisa-dash-ops-item--warning" : ""}`}
                      onClick={() => navigate("/feedback")}
                    >
                      <div className="pisa-dash-ops-top">
                        <span className="pisa-dash-ops-label">待处理反馈</span>
                        {data.summary.pendingFeedback > 0 ? (
                          <Tag color="warning" style={{ marginInlineEnd: 0 }}>待处理</Tag>
                        ) : null}
                      </div>
                      <div className="pisa-dash-ops-val">{formatNum(data.summary.pendingFeedback)}</div>
                      <span className="pisa-dash-ops-sub">
                        {data.summary.pendingFeedback > 0 ? "前往反馈管理" : "当前已清零"}
                      </span>
                    </button>

                    <button
                      type="button"
                      className={`pisa-dash-ops-item ${data.summary.pendingFaultReports > 0 ? "pisa-dash-ops-item--error" : ""}`}
                      onClick={() => navigate("/fault-reports")}
                    >
                      <div className="pisa-dash-ops-top">
                        <span className="pisa-dash-ops-label">待处理故障</span>
                        {data.summary.pendingFaultReports > 0 ? (
                          <Tag color="error" style={{ marginInlineEnd: 0 }}>待排查</Tag>
                        ) : null}
                      </div>
                      <div className="pisa-dash-ops-val">{formatNum(data.summary.pendingFaultReports)}</div>
                      <span className="pisa-dash-ops-sub">
                        {data.summary.pendingFaultReports > 0 ? "前往故障管理" : "当前已清零"}
                      </span>
                    </button>

                    <button
                      type="button"
                      className={`pisa-dash-ops-item ${
                        queueFailed > 0
                          ? "pisa-dash-ops-item--error"
                          : queueActive > 0
                            ? "pisa-dash-ops-item--warning"
                            : ""
                      }`}
                      onClick={() => navigate("/tasks")}
                    >
                      <div className="pisa-dash-ops-top">
                        <span className="pisa-dash-ops-label">后台队列</span>
                        {queueFailed > 0 ? (
                          <Tag color="error" style={{ marginInlineEnd: 0 }}>有失败</Tag>
                        ) : queueActive > 0 ? (
                          <Tag color="processing" style={{ marginInlineEnd: 0 }}>运行中</Tag>
                        ) : null}
                      </div>
                      <div className="pisa-dash-ops-val">
                        {queueFailed > 0
                          ? `${formatNum(queueFailed)} 项失败`
                          : queueActive > 0
                            ? `${formatNum(queueActive)} 项进行中`
                            : "空闲"}
                      </div>
                      <span className="pisa-dash-ops-sub">
                        {queueActive > 0 || queueFailed > 0
                          ? `网盘 ${uploadStats.active}/${uploadStats.failed} · 发布 ${releaseStats.active}/${releaseStats.failed}`
                          : "网盘上传与版本发布"}
                      </span>
                    </button>

                    <button
                      type="button"
                      className="pisa-dash-ops-item"
                      onClick={() => navigate("/shares")}
                    >
                      <span className="pisa-dash-ops-label">有效分享</span>
                      <div className="pisa-dash-ops-val">{formatNum(data.summary.validShares)}</div>
                      <span className="pisa-dash-ops-sub">累计访问 {formatNum(data.summary.shareAccesses)} 次</span>
                    </button>

                    <button
                      type="button"
                      className={`pisa-dash-ops-item ${data.summary.pendingCloudMusic > 0 ? "pisa-dash-ops-item--warning" : ""}`}
                      onClick={() => navigate("/cloud-music?status=pending_review")}
                    >
                      <div className="pisa-dash-ops-top">
                        <span className="pisa-dash-ops-label">云盘待审</span>
                        {data.summary.pendingCloudMusic > 0 && <Tag color="warning" style={{ marginInlineEnd: 0 }}>待审核</Tag>}
                      </div>
                      <div className="pisa-dash-ops-val">{formatNum(data.summary.pendingCloudMusic)}</div>
                      <span className="pisa-dash-ops-sub">
                        {data.summary.pendingCloudMusic > 0 ? "前往审核歌曲" : "当前已清零"}
                      </span>
                    </button>

                    <button
                      type="button"
                      className="pisa-dash-ops-item"
                      onClick={() => navigate("/files")}
                    >
                      <span className="pisa-dash-ops-label">对象存储</span>
                      <div className="pisa-dash-ops-val">{formatBytes(data.summary.uploadedFileBytes)}</div>
                      <span className="pisa-dash-ops-sub">
                        已上传 {formatNum(data.summary.uploadedFiles)} 个（七牛 / R2）
                      </span>
                    </button>
                  </div>
                </div>
              </section>

              <section className="pisa-dash-card">
                <div className="pisa-dash-card-head">
                  <div className="pisa-dash-card-title-wrap">
                    <h3 className="pisa-dash-card-title">常用直达</h3>
                  </div>
                  <span className="pisa-dash-card-desc">
                    {quickRoutes.fromFavorites
                      ? `已星标 ${quickRoutes.items.length} 项`
                      : "推荐入口 · 点侧栏星标可自定义"}
                  </span>
                </div>
                <div className="pisa-dash-card-body">
                  <div className="pisa-dash-quick-grid">
                    {quickRoutes.items.map((route) => {
                      const subLabel =
                        [route.groupTitle, route.subGroupTitle].filter(Boolean).join(" · ") || "概览";
                      return (
                        <button
                          key={route.key}
                          type="button"
                          className="pisa-dash-quick-item"
                          onClick={() => navigate(route.path)}
                        >
                          <div className="pisa-dash-quick-title">
                            {quickRoutes.fromFavorites ? (
                              <StarFilled className="pisa-dash-quick-star" aria-hidden="true" />
                            ) : null}
                            <span>{route.title}</span>
                          </div>
                          <span className="pisa-dash-quick-sub">{subLabel}</span>
                        </button>
                      );
                    })}
                  </div>
                </div>
              </section>
            </div>
          </div>

          {/* Section 3: Site Visits & Downloads Trend */}
          <div className="pisa-dash-two-col">
            <DashboardTrendCard
              title="官网访问量趋势"
              description="北京时间各域名每日 UV 合计；同一人跨域访问可能重复计算"
              legend={
                <span className="pisa-dash-legend-item">
                  <span className="pisa-dash-legend-dot" style={{ backgroundColor: primaryColor }} />
                  <span>独立访客 (UV)</span>
                </span>
              }
              heightClass="h-[240px]"
            >
              <AreaChart
                data={data.daily}
                accessibilityLayer
                margin={{ top: 8, right: 8, left: -12, bottom: 0 }}
              >
                <CartesianGrid strokeDasharray="3 3" stroke={gridStroke} vertical={false} />
                <XAxis
                  dataKey="date"
                  tickFormatter={shortDate}
                  minTickGap={24}
                  tick={axisTick}
                  axisLine={{ stroke: gridStroke }}
                  tickLine={false}
                />
                <YAxis
                  allowDecimals={false}
                  tick={axisTick}
                  axisLine={false}
                  tickLine={false}
                />
                <Tooltip content={<DashboardChartTooltip />} />
                <Area
                  type="monotone"
                  dataKey="siteVisits"
                  name="siteVisits"
                  stroke={primaryColor}
                  fill={primaryColor}
                  fillOpacity={0.16}
                  strokeWidth={2}
                  isAnimationActive={!reducedMotion}
                />
              </AreaChart>
            </DashboardTrendCard>

            <DashboardTrendCard
              title="官网下载趋势"
              description="每日通过官网进入服务端的下载重定向次数"
              extra={
                <span className="pisa-dash-card-desc">
                  区间共 {formatNum(downloadsRangeSummary.total)}（Android {formatNum(downloadsRangeSummary.android)} / PC {formatNum(downloadsRangeSummary.desktop)}）
                </span>
              }
              legend={
                <>
                  <span className="pisa-dash-legend-item">
                    <span className="pisa-dash-legend-square" style={{ backgroundColor: "#22c55e" }} />
                    <span>Android</span>
                  </span>
                  <span className="pisa-dash-legend-item">
                    <span className="pisa-dash-legend-square" style={{ backgroundColor: "#0ea5e9" }} />
                    <span>PC</span>
                  </span>
                </>
              }
              heightClass="h-[240px]"
            >
              <BarChart
                data={data.daily}
                accessibilityLayer
                margin={{ top: 8, right: 8, left: -12, bottom: 0 }}
              >
                <CartesianGrid strokeDasharray="3 3" stroke={gridStroke} vertical={false} />
                <XAxis
                  dataKey="date"
                  tickFormatter={shortDate}
                  minTickGap={24}
                  tick={axisTick}
                  axisLine={{ stroke: gridStroke }}
                  tickLine={false}
                />
                <YAxis
                  allowDecimals={false}
                  tick={axisTick}
                  axisLine={false}
                  tickLine={false}
                />
                <Tooltip content={<DashboardChartTooltip />} />
                <Bar
                  dataKey="androidDownloads"
                  name="androidDownloads"
                  stackId="dl"
                  fill="#22c55e"
                  isAnimationActive={!reducedMotion}
                />
                <Bar
                  dataKey="desktopDownloads"
                  name="desktopDownloads"
                  stackId="dl"
                  fill="#0ea5e9"
                  radius={[3, 3, 0, 0]}
                  isAnimationActive={!reducedMotion}
                />
              </BarChart>
            </DashboardTrendCard>
          </div>

          {/* Section 4: Platform & Version Distributions */}
          <div className="pisa-dash-three-col">
            <section className="pisa-dash-card">
              <div className="pisa-dash-card-head">
                <div className="pisa-dash-card-title-wrap">
                  <h3 className="pisa-dash-card-title">设备平台占比</h3>
                  <p className="pisa-dash-card-desc">Android 与 PC 累计设备占比</p>
                </div>
              </div>
              <div className="pisa-dash-card-body">
                {devicePlatformTotal > 0 ? (
                  <div className="pisa-dash-pie-layout">
                    <div className="pisa-dash-pie-chart">
                      <ResponsiveContainer width="100%" height="100%" debounce={120}>
                        <PieChart accessibilityLayer margin={{ top: 0, right: 0, left: 0, bottom: 0 }}>
                          <Pie
                            data={data.distributions.devicePlatforms}
                            cx="50%"
                            cy="50%"
                            innerRadius={48}
                            outerRadius={72}
                            paddingAngle={3}
                            dataKey="value"
                            nameKey="name"
                            isAnimationActive={!reducedMotion}
                          >
                            {data.distributions.devicePlatforms.map((entry) => (
                              <Cell key={entry.name} fill={PLATFORM_COLORS[entry.name] || "#94a3b8"} />
                            ))}
                          </Pie>
                          <Tooltip content={<DashboardChartTooltip />} />
                        </PieChart>
                      </ResponsiveContainer>
                    </div>
                    <div className="pisa-dash-pie-legend">
                      {data.distributions.devicePlatforms.map((entry) => {
                        const pct = ((entry.value / devicePlatformTotal) * 100).toFixed(1);
                        return (
                          <div key={entry.name} className="pisa-dash-pie-row">
                            <span className="pisa-dash-pie-name">
                              <span
                                className="pisa-dash-legend-dot"
                                style={{ backgroundColor: PLATFORM_COLORS[entry.name] || "#94a3b8" }}
                              />
                              <span>{entry.name}</span>
                            </span>
                            <div className="pisa-dash-pie-metric">
                              {formatNum(entry.value)}
                              <span className="pisa-dash-pie-pct">{pct}%</span>
                            </div>
                          </div>
                        );
                      })}
                    </div>
                  </div>
                ) : (
                  <div className="pisa-dash-empty-box h-[220px]">
                    <Empty image={Empty.PRESENTED_IMAGE_SIMPLE} description="暂无设备平台数据" />
                  </div>
                )}
              </div>
            </section>

            <DashboardTrendCard
              title="Android 版本分布"
              description="TOP 6 版本分布"
              heightClass="h-[220px]"
              empty={data.distributions.androidVersions.length === 0}
              emptyText="暂无 Android 版本数据"
            >
              <BarChart
                data={data.distributions.androidVersions}
                layout="vertical"
                accessibilityLayer
                margin={{ top: 4, right: 16, left: 8, bottom: 4 }}
              >
                <CartesianGrid strokeDasharray="3 3" stroke={gridStroke} horizontal={false} />
                <XAxis
                  type="number"
                  allowDecimals={false}
                  tick={axisTick}
                  axisLine={false}
                  tickLine={false}
                />
                <YAxis
                  type="category"
                  dataKey="name"
                  tick={axisTick}
                  width={60}
                  axisLine={false}
                  tickLine={false}
                />
                <Tooltip content={<DashboardChartTooltip />} />
                <Bar
                  dataKey="value"
                  name="count"
                  fill="#22c55e"
                  radius={[0, 4, 4, 0]}
                  isAnimationActive={!reducedMotion}
                />
              </BarChart>
            </DashboardTrendCard>

            <DashboardTrendCard
              title="PC 版本分布"
              description="TOP 6 版本分布"
              heightClass="h-[220px]"
              empty={data.distributions.desktopVersions.length === 0}
              emptyText="暂无 PC 版本数据"
            >
              <BarChart
                data={data.distributions.desktopVersions}
                layout="vertical"
                accessibilityLayer
                margin={{ top: 4, right: 16, left: 8, bottom: 4 }}
              >
                <CartesianGrid strokeDasharray="3 3" stroke={gridStroke} horizontal={false} />
                <XAxis
                  type="number"
                  allowDecimals={false}
                  tick={axisTick}
                  axisLine={false}
                  tickLine={false}
                />
                <YAxis
                  type="category"
                  dataKey="name"
                  tick={axisTick}
                  width={60}
                  axisLine={false}
                  tickLine={false}
                />
                <Tooltip content={<DashboardChartTooltip />} />
                <Bar
                  dataKey="value"
                  name="count"
                  fill="#0ea5e9"
                  radius={[0, 4, 4, 0]}
                  isAnimationActive={!reducedMotion}
                />
              </BarChart>
            </DashboardTrendCard>
          </div>
        </>
      ) : null}
    </div>
  );
}
