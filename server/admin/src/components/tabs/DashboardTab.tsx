import { useCallback, useEffect, useMemo, useState } from "react";
import { useNavigate } from "react-router-dom";
import { Alert, Button, Checkbox, Empty, Segmented, Skeleton, theme } from "antd";
import { ReloadOutlined } from "@ant-design/icons";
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
import DashboardOpsSection from "../dashboard/DashboardOpsSection";
import DashboardThemeCard, { type DashboardStripMetric } from "../dashboard/DashboardThemeCard";
import DashboardTrendCard from "../dashboard/DashboardTrendCard";
import "../dashboard/dashboard.css";

interface DashboardTabProps {
  themeColor: string;
}

type RegistrationChartMode = "daily" | "cumulative";

type DashboardTabState = {
  rangeDays: DashboardRangeDays;
  regMode: RegistrationChartMode;
  showPv: boolean;
};

const RANGE_OPTIONS: Array<{ label: string; value: DashboardRangeDays }> = [
  { label: "近 7 天", value: 7 },
  { label: "近 30 天", value: 30 },
  { label: "近 90 天", value: 90 },
];

const REG_MODE_OPTIONS: Array<{ label: string; value: RegistrationChartMode }> = [
  { label: "每日新增", value: "daily" },
  { label: "累计曲线", value: "cumulative" },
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
  const [rangeDays, setRangeDays] = useState<DashboardRangeDays>(
    () => savedTabState?.rangeDays ?? 30,
  );
  const [regMode, setRegMode] = useState<RegistrationChartMode>(
    () => savedTabState?.regMode ?? "daily",
  );
  const [showPv, setShowPv] = useState<boolean>(() => savedTabState?.showPv ?? false);
  const [hiddenSeries, setHiddenSeries] = useState<Record<string, boolean>>({});
  const [refreshKey, setRefreshKey] = useState(0);
  const [data, setData] = useState<AdminDashboardData | null>(null);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState<string | null>(null);

  useEffect(() => {
    setTabState<DashboardTabState>("dashboard", { rangeDays, regMode, showPv });
  }, [rangeDays, regMode, showPv, setTabState]);

  const [reducedMotion] = useState(() => {
    if (typeof window === "undefined") return false;
    return window.matchMedia?.("(prefers-reduced-motion: reduce)").matches ?? false;
  });

  const handleRefresh = useCallback(() => {
    setRefreshKey((k) => k + 1);
  }, []);

  const toggleSeries = useCallback((seriesKey: string) => {
    setHiddenSeries((prev) => ({ ...prev, [seriesKey]: !prev[seriesKey] }));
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

  const registrationMetrics = useMemo<DashboardStripMetric[]>(() => {
    if (!data) return [];
    const s = data.summary;
    const regRate = s.newDevicesToday > 0 ? Math.round((s.newUsersToday / s.newDevicesToday) * 100) : 0;
    return [
      {
        key: "reg-today-dev",
        label: "今日设备",
        value: s.newDevicesToday,
        delta: { current: s.newDevicesToday, previous: s.newDevicesYesterday },
        sub: `Android ${formatNum(s.newAndroidDevicesToday)} · PC ${formatNum(s.newDesktopDevicesToday)}`,
        onClick: () => navigate("/devices"),
      },
      {
        key: "reg-today-user",
        label: "今日用户",
        value: s.newUsersToday,
        delta: { current: s.newUsersToday, previous: s.newUsersYesterday },
        sub: s.newDevicesToday > 0 ? `注册 / 新设备比 ${regRate}%` : `近 7 日新增 ${formatNum(s.newUsers7d)}`,
        onClick: () => navigate("/users"),
      },
      {
        key: "reg-yest-dev",
        label: "昨日设备",
        value: s.newDevicesYesterday,
        sub: `Android ${formatNum(s.newAndroidDevicesYesterday)} · PC ${formatNum(s.newDesktopDevicesYesterday)}`,
        onClick: () => navigate("/devices"),
      },
      {
        key: "reg-yest-user",
        label: "昨日用户",
        value: s.newUsersYesterday,
        sub: `近 7 日新增 ${formatNum(s.newUsers7d)}`,
        onClick: () => navigate("/users"),
      },
      {
        key: "reg-total",
        label: "累计总数（用户 / 设备）",
        dual: {
          primary: s.totalUsers,
          primarySuffix: "户",
          secondary: s.totalDevices,
          secondarySuffix: "台",
        },
        sub: `Android ${formatNum(s.androidDevices)} · PC ${formatNum(s.desktopDevices)}`,
        isTotal: true,
        onClick: () => navigate("/users"),
      },
    ];
  }, [data, navigate]);

  const activeMetrics = useMemo<DashboardStripMetric[]>(() => {
    if (!data) return [];
    const s = data.summary;
    const todayLoginPct =
      s.activeDevicesToday > 0 ? Math.round((s.activeUsersToday / s.activeDevicesToday) * 100) : 0;
    const yestLoginPct =
      s.activeDevicesYesterday > 0
        ? Math.round((s.activeUsersYesterday / s.activeDevicesYesterday) * 100)
        : 0;
    return [
      {
        key: "act-today-dev",
        label: "今日活跃设备",
        value: s.activeDevicesToday,
        delta: { current: s.activeDevicesToday, previous: s.activeDevicesYesterday },
        sub: `Android ${formatNum(s.activeAndroidDevicesToday)} · PC ${formatNum(s.activeDesktopDevicesToday)}`,
        onClick: () => navigate("/devices"),
      },
      {
        key: "act-today-user",
        label: "今日活跃用户",
        value: s.activeUsersToday,
        delta: { current: s.activeUsersToday, previous: s.activeUsersYesterday },
        sub: s.activeDevicesToday > 0 ? `登录态占比 ${todayLoginPct}%` : "今日账号日活",
        onClick: () => navigate("/users"),
      },
      {
        key: "act-yest-dev",
        label: "昨日活跃设备",
        value: s.activeDevicesYesterday,
        sub: `Android ${formatNum(s.activeAndroidDevicesYesterday)} · PC ${formatNum(s.activeDesktopDevicesYesterday)}`,
        onClick: () => navigate("/devices"),
      },
      {
        key: "act-yest-user",
        label: "昨日活跃用户",
        value: s.activeUsersYesterday,
        sub: s.activeDevicesYesterday > 0 ? `登录态占比 ${yestLoginPct}%` : "昨日账号日活",
        onClick: () => navigate("/users"),
      },
      {
        key: "act-range-total",
        label: `近 ${data.rangeDays} 日去重活跃`,
        dual: {
          primary: s.activeDevicesRange,
          primarySuffix: "台",
          secondary: s.activeUsersRange,
          secondarySuffix: "户",
        },
        sub: `周期去重设备 / 账号（7 日设备 ${formatNum(s.activeDevices7d)}）`,
        isTotal: true,
        onClick: () => navigate("/devices"),
      },
    ];
  }, [data, navigate]);

  const websiteMetrics = useMemo<DashboardStripMetric[]>(() => {
    if (!data) return [];
    const s = data.summary;
    return [
      {
        key: "web-today-uv",
        label: "今日访客 (UV)",
        value: s.siteVisitsToday,
        delta: { current: s.siteVisitsToday, previous: s.siteVisitsYesterday },
        sub: `今日 PV ${formatNum(s.sitePageViewsToday)}`,
        onClick: () => navigate("/website-records"),
      },
      {
        key: "web-today-dl",
        label: "今日下载",
        value: s.downloadsToday,
        delta: { current: s.downloadsToday, previous: s.downloadsYesterday },
        sub: `Android ${formatNum(s.androidDownloadsToday)} · PC ${formatNum(s.desktopDownloadsToday)}`,
        onClick: () => navigate("/website-records"),
      },
      {
        key: "web-yest-uv",
        label: "昨日访客 (UV)",
        value: s.siteVisitsYesterday,
        sub: `昨日 PV ${formatNum(s.sitePageViewsYesterday)}`,
        onClick: () => navigate("/website-records"),
      },
      {
        key: "web-yest-dl",
        label: "昨日下载",
        value: s.downloadsYesterday,
        sub: `Android ${formatNum(s.androidDownloadsYesterday)} · PC ${formatNum(s.desktopDownloadsYesterday)}`,
        onClick: () => navigate("/website-records"),
      },
      {
        key: "web-range-total",
        label: `近 ${data.rangeDays} 日总计（UV / 下载）`,
        dual: {
          primary: s.siteVisitsRange,
          secondary: s.downloadsRange,
        },
        sub: `转化率 ${s.downloadConversionRange}% · PV ${formatNum(s.sitePageViewsRange)}`,
        isTotal: true,
        onClick: () => navigate("/website-records"),
      },
    ];
  }, [data, navigate]);

  const queueActive = uploadStats.active + releaseStats.active;
  const queueFailed = uploadStats.failed + releaseStats.failed;
  const primaryColor = themeColor || token.colorPrimary;
  const gridStroke = token.colorBorderSecondary;
  const axisTick = { fontSize: 11, fill: token.colorTextTertiary };

  const renderLegendToggle = (key: string, label: string, color: string, shape: "dot" | "square" = "dot") => {
    const muted = Boolean(hiddenSeries[key]);
    return (
      <button
        key={key}
        type="button"
        className={`pisa-dash-legend-item pisa-dash-legend-item--toggle ${muted ? "pisa-dash-legend-item--muted" : ""}`}
        onClick={() => toggleSeries(key)}
      >
        <span
          className={shape === "square" ? "pisa-dash-legend-square" : "pisa-dash-legend-dot"}
          style={{ backgroundColor: color }}
        />
        <span>{label}</span>
      </button>
    );
  };

  return (
    <div className="pisa-dashboard">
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
          <Button icon={<ReloadOutlined />} loading={loading} onClick={handleRefresh}>
            刷新
          </Button>
        </div>
      </header>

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

      {!data && loading ? (
        <>
          {Array.from({ length: 3 }).map((_, idx) => (
            <div key={idx} className="pisa-dash-card">
              <div className="pisa-dash-card-body">
                <Skeleton active paragraph={{ rows: 5 }} />
              </div>
            </div>
          ))}
        </>
      ) : null}

      {data ? (
        <>
          {/* Row 1: 注册增长一体化大卡 */}
          <DashboardThemeCard
            title="注册增长"
            description="设备首次上报与用户新注册"
            accentColor="#722ed1"
            extra={
              <Segmented<RegistrationChartMode>
                size="small"
                aria-label="注册趋势模式"
                options={REG_MODE_OPTIONS}
                value={regMode}
                onChange={(value) => setRegMode(value)}
              />
            }
            metrics={registrationMetrics}
            animBaseDelay={0}
            legend={
              regMode === "daily" ? (
                <>
                  {renderLegendToggle("newAndroidDevices", "Android 新增设备", "#22c55e", "square")}
                  {renderLegendToggle("newDesktopDevices", "PC 新增设备", "#0ea5e9", "square")}
                  {renderLegendToggle("newUsers", "新增用户", "#722ed1", "dot")}
                </>
              ) : (
                <>
                  {renderLegendToggle("totalDevices", "累计设备", "#0ea5e9", "dot")}
                  {renderLegendToggle("totalUsers", "累计用户", "#722ed1", "dot")}
                </>
              )
            }
            chartHint={`近 ${data.rangeDays} 天 · 点击图例可显隐曲线`}
          >
            {regMode === "daily" ? (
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
                <YAxis allowDecimals={false} tick={axisTick} axisLine={false} tickLine={false} />
                <Tooltip content={<DashboardChartTooltip />} />
                {!hiddenSeries.newAndroidDevices ? (
                  <Bar
                    dataKey="newAndroidDevices"
                    name="newAndroidDevices"
                    stackId="newDev"
                    fill="#22c55e"
                    isAnimationActive={!reducedMotion}
                  />
                ) : null}
                {!hiddenSeries.newDesktopDevices ? (
                  <Bar
                    dataKey="newDesktopDevices"
                    name="newDesktopDevices"
                    stackId="newDev"
                    fill="#0ea5e9"
                    radius={[3, 3, 0, 0]}
                    isAnimationActive={!reducedMotion}
                  />
                ) : null}
                {!hiddenSeries.newUsers ? (
                  <Line
                    type="monotone"
                    dataKey="newUsers"
                    name="newUsers"
                    stroke="#722ed1"
                    strokeWidth={2}
                    dot={false}
                    isAnimationActive={!reducedMotion}
                  />
                ) : null}
              </ComposedChart>
            ) : (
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
                <YAxis allowDecimals={false} tick={axisTick} axisLine={false} tickLine={false} />
                <Tooltip content={<DashboardChartTooltip />} />
                {!hiddenSeries.totalDevices ? (
                  <Area
                    type="monotone"
                    dataKey="totalDevices"
                    name="totalDevices"
                    stroke="#0ea5e9"
                    fill="#0ea5e9"
                    fillOpacity={0.14}
                    strokeWidth={2}
                    isAnimationActive={!reducedMotion}
                  />
                ) : null}
                {!hiddenSeries.totalUsers ? (
                  <Line
                    type="monotone"
                    dataKey="totalUsers"
                    name="totalUsers"
                    stroke="#722ed1"
                    strokeWidth={2}
                    dot={false}
                    isAnimationActive={!reducedMotion}
                  />
                ) : null}
              </AreaChart>
            )}
          </DashboardThemeCard>

          {/* Row 2: 活跃表现一体化大卡 */}
          <DashboardThemeCard
            title="活跃表现"
            description="每日活跃设备与活跃账号（DAU）"
            accentColor="#16a34a"
            extra={
              <span className="pisa-dash-card-desc">
                近 {data.rangeDays} 日账号活跃率{" "}
                {data.summary.totalUsers > 0
                  ? Math.round((data.summary.activeUsersRange / data.summary.totalUsers) * 100)
                  : 0}
                %
              </span>
            }
            metrics={activeMetrics}
            animBaseDelay={70}
            legend={
              <>
                {renderLegendToggle("activeAndroidDevices", "Android 活跃设备", "#16a34a", "dot")}
                {renderLegendToggle("activeDesktopDevices", "PC 活跃设备", "#0284c7", "dot")}
                {renderLegendToggle("activeUsers", "活跃用户 (DAU)", "#722ed1", "dot")}
              </>
            }
            chartHint={`近 ${data.rangeDays} 天 · 历史未采集前为 0`}
          >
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
              <YAxis allowDecimals={false} tick={axisTick} axisLine={false} tickLine={false} />
              <Tooltip content={<DashboardChartTooltip />} />
              {!hiddenSeries.activeUsers ? (
                <Area
                  type="monotone"
                  dataKey="activeUsers"
                  name="activeUsers"
                  stroke="#722ed1"
                  fill="#722ed1"
                  fillOpacity={0.12}
                  strokeWidth={2}
                  isAnimationActive={!reducedMotion}
                />
              ) : null}
              {!hiddenSeries.activeAndroidDevices ? (
                <Line
                  type="monotone"
                  dataKey="activeAndroidDevices"
                  name="activeAndroidDevices"
                  stroke="#16a34a"
                  strokeWidth={2}
                  dot={false}
                  isAnimationActive={!reducedMotion}
                />
              ) : null}
              {!hiddenSeries.activeDesktopDevices ? (
                <Line
                  type="monotone"
                  dataKey="activeDesktopDevices"
                  name="activeDesktopDevices"
                  stroke="#0284c7"
                  strokeWidth={2}
                  dot={false}
                  isAnimationActive={!reducedMotion}
                />
              ) : null}
            </ComposedChart>
          </DashboardThemeCard>

          {/* Row 3: 官网访客与安装包下载一体化大卡 */}
          <DashboardThemeCard
            title="官网访客与安装包下载"
            description="左轴官网日 UV（各域名自然日合计），右轴 Android / PC 下载触发"
            accentColor={primaryColor}
            extra={
              <Checkbox checked={showPv} onChange={(e) => setShowPv(e.target.checked)}>
                叠加 PV
              </Checkbox>
            }
            metrics={websiteMetrics}
            animBaseDelay={140}
            legend={
              <>
                {renderLegendToggle("siteVisits", "官网访客 (UV)", primaryColor, "dot")}
                {showPv ? renderLegendToggle("sitePageViews", "页面浏览 (PV)", "#94a3b8", "dot") : null}
                {renderLegendToggle("androidDownloads", "Android 下载", "#22c55e", "square")}
                {renderLegendToggle("desktopDownloads", "PC 下载", "#0ea5e9", "square")}
              </>
            }
            chartHint={`区间下载 Android ${formatNum(downloadsRangeSummary.android)} / PC ${formatNum(downloadsRangeSummary.desktop)}`}
          >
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
              {!hiddenSeries.siteVisits ? (
                <Area
                  yAxisId="left"
                  type="monotone"
                  dataKey="siteVisits"
                  name="siteVisits"
                  stroke={primaryColor}
                  fill={primaryColor}
                  fillOpacity={0.14}
                  strokeWidth={2}
                  isAnimationActive={!reducedMotion}
                />
              ) : null}
              {showPv && !hiddenSeries.sitePageViews ? (
                <Line
                  yAxisId="left"
                  type="monotone"
                  dataKey="sitePageViews"
                  name="sitePageViews"
                  stroke="#94a3b8"
                  strokeWidth={1.6}
                  strokeDasharray="4 3"
                  dot={false}
                  isAnimationActive={!reducedMotion}
                />
              ) : null}
              {!hiddenSeries.androidDownloads ? (
                <Bar
                  yAxisId="right"
                  dataKey="androidDownloads"
                  name="androidDownloads"
                  stackId="dl"
                  fill="#22c55e"
                  fillOpacity={0.85}
                  isAnimationActive={!reducedMotion}
                />
              ) : null}
              {!hiddenSeries.desktopDownloads ? (
                <Bar
                  yAxisId="right"
                  dataKey="desktopDownloads"
                  name="desktopDownloads"
                  stackId="dl"
                  fill="#0ea5e9"
                  fillOpacity={0.85}
                  radius={[3, 3, 0, 0]}
                  isAnimationActive={!reducedMotion}
                />
              ) : null}
            </ComposedChart>
          </DashboardThemeCard>

          {/* 待办增强 + 音乐业务双栏 + 常用直达 */}
          <DashboardOpsSection
            data={data}
            queueActive={queueActive}
            queueFailed={queueFailed}
            uploadActive={uploadStats.active}
            uploadFailed={uploadStats.failed}
            releaseActive={releaseStats.active}
            releaseFailed={releaseStats.failed}
            quickRoutes={quickRoutes}
            primaryColor={primaryColor}
            gridStroke={gridStroke}
            axisTick={axisTick}
            shortDate={shortDate}
            reducedMotion={reducedMotion}
          />

          {/* 底部：设备平台占比 + Android / PC 版本分布 */}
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
                              <Cell
                                key={entry.name}
                                fill={PLATFORM_COLORS[entry.name] || "#94a3b8"}
                              />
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
