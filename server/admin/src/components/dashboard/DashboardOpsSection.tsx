import { useNavigate } from "react-router-dom";
import { Empty, Tag } from "antd";
import { StarFilled } from "@ant-design/icons";
import {
  Bar,
  BarChart,
  CartesianGrid,
  Tooltip,
  XAxis,
  YAxis,
} from "recharts";
import { musicSourceCode, musicSourceColor } from "../../constants/musicSourceMeta";
import type { AdminRouteItem } from "../../router/adminRoutes";
import type { AdminDashboardData } from "../../types/dashboard";
import AnimatedNumber from "./AnimatedNumber";
import DashboardChartTooltip from "./DashboardChartTooltip";
import { formatBytes } from "./DashboardMetricCard";
import DashboardTrendCard from "./DashboardTrendCard";

const numberFormatter = new Intl.NumberFormat("zh-CN");
const formatNum = (val: number) => numberFormatter.format(val);

const SOURCE_BAR_COLORS: Record<string, string> = {
  "kg-lite": "#0ea5e9",
  kg: "#1677ff",
  wy: "#ef4444",
  qq: "#22c55e",
  kw: "#f59e0b",
  migu: "#eb2f96",
  fivesing: "#13c2c2",
  qianqian: "#fa541c",
  soda: "#a0d911",
  bilibili: "#f43f5e",
  cloud: "#8b5cf6",
};

interface DashboardOpsSectionProps {
  data: AdminDashboardData;
  queueActive: number;
  queueFailed: number;
  uploadActive: number;
  uploadFailed: number;
  releaseActive: number;
  releaseFailed: number;
  quickRoutes: { items: AdminRouteItem[]; fromFavorites: boolean };
  primaryColor: string;
  gridStroke: string;
  axisTick: { fontSize: number; fill: string };
  shortDate: (dateStr: string) => string;
  reducedMotion: boolean;
}

export default function DashboardOpsSection({
  data,
  queueActive,
  queueFailed,
  uploadActive,
  uploadFailed,
  releaseActive,
  releaseFailed,
  quickRoutes,
  primaryColor,
  gridStroke,
  axisTick,
  shortDate,
  reducedMotion,
}: DashboardOpsSectionProps) {
  const navigate = useNavigate();
  const { summary, credentialPool, musicLinkBySource, daily, rangeDays } = data;

  const invalidCredentials = credentialPool.reduce((sum, item) => sum + item.invalid, 0);
  const maxLinkReq = Math.max(1, ...musicLinkBySource.map((item) => item.requests));

  return (
    <>
      {/* 待办与运维健康 */}
      <section className="pisa-dash-card">
        <div className="pisa-dash-card-head">
          <div className="pisa-dash-card-title-wrap">
            <h3 className="pisa-dash-card-title">待办与运维健康</h3>
            <p className="pisa-dash-card-desc">
              对象存储 {formatBytes(summary.uploadedFileBytes)}（{formatNum(summary.uploadedFiles)} 个文件）· 有效分享 {formatNum(summary.validShares)}（访问 {formatNum(summary.shareAccesses)}）
            </p>
          </div>
          <span className="pisa-dash-card-desc">点击卡片直达处理</span>
        </div>

        <div className="pisa-dash-card-body">
          <div className="pisa-dash-ops-grid">
            <button
              type="button"
              className={`pisa-dash-ops-item ${summary.pendingFeedback > 0 ? "pisa-dash-ops-item--warning" : ""}`}
              onClick={() => navigate("/feedback")}
            >
              <div className="pisa-dash-ops-top">
                <span className="pisa-dash-ops-label">待处理反馈</span>
                {summary.pendingFeedback > 0 ? (
                  <Tag color="warning" style={{ marginInlineEnd: 0 }}>待处理</Tag>
                ) : null}
              </div>
              <div className="pisa-dash-ops-val">
                <AnimatedNumber value={summary.pendingFeedback} delay={120} />
              </div>
              <span className="pisa-dash-ops-sub">
                {summary.pendingFeedback > 0 ? "前往反馈管理" : "当前已清零"}
              </span>
            </button>

            <button
              type="button"
              className={`pisa-dash-ops-item ${summary.pendingFaultReports > 0 ? "pisa-dash-ops-item--error" : ""}`}
              onClick={() => navigate("/client-logs/diagnostics?tab=all")}
            >
              <div className="pisa-dash-ops-top">
                <span className="pisa-dash-ops-label">近 24h 诊断错误</span>
                {summary.pendingFaultReports > 0 ? (
                  <Tag color="error" style={{ marginInlineEnd: 0 }}>待排查</Tag>
                ) : null}
              </div>
              <div className="pisa-dash-ops-val">
                <AnimatedNumber value={summary.pendingFaultReports} delay={140} />
              </div>
              <span className="pisa-dash-ops-sub">
                {summary.pendingFaultReports > 0 ? "前往诊断日志" : "当前无错误"}
              </span>
            </button>

            <button
              type="button"
              className={`pisa-dash-ops-item ${summary.pendingCloudMusic > 0 ? "pisa-dash-ops-item--warning" : ""}`}
              onClick={() => navigate("/cloud-music?status=pending_review")}
            >
              <div className="pisa-dash-ops-top">
                <span className="pisa-dash-ops-label">云盘待审</span>
                {summary.pendingCloudMusic > 0 ? (
                  <Tag color="warning" style={{ marginInlineEnd: 0 }}>待审核</Tag>
                ) : null}
              </div>
              <div className="pisa-dash-ops-val">
                <AnimatedNumber value={summary.pendingCloudMusic} delay={160} />
              </div>
              <span className="pisa-dash-ops-sub">
                {summary.pendingCloudMusic > 0 ? "前往审核歌曲" : "当前已清零"}
              </span>
            </button>

            <button
              type="button"
              className={`pisa-dash-ops-item ${summary.pendingQaQuestions > 0 ? "pisa-dash-ops-item--warning" : ""}`}
              onClick={() => navigate("/faqs")}
            >
              <div className="pisa-dash-ops-top">
                <span className="pisa-dash-ops-label">FAQ 待回复</span>
                {summary.pendingQaQuestions > 0 ? (
                  <Tag color="warning" style={{ marginInlineEnd: 0 }}>待回复</Tag>
                ) : null}
              </div>
              <div className="pisa-dash-ops-val">
                <AnimatedNumber value={summary.pendingQaQuestions} delay={180} />
              </div>
              <span className="pisa-dash-ops-sub">
                {summary.pendingQaQuestions > 0 ? "前往常见问题" : "当前已清零"}
              </span>
            </button>

            <button
              type="button"
              className={`pisa-dash-ops-item ${summary.pendingCredentialSubmissions > 0 ? "pisa-dash-ops-item--warning" : ""}`}
              onClick={() => navigate("/music-credential-pool")}
            >
              <div className="pisa-dash-ops-top">
                <span className="pisa-dash-ops-label">萤火待审投稿</span>
                {summary.pendingCredentialSubmissions > 0 ? (
                  <Tag color="warning" style={{ marginInlineEnd: 0 }}>待审核</Tag>
                ) : null}
              </div>
              <div className="pisa-dash-ops-val">
                <AnimatedNumber value={summary.pendingCredentialSubmissions} delay={200} />
              </div>
              <span className="pisa-dash-ops-sub">
                有效投稿人 {formatNum(summary.contributorCount)}
              </span>
            </button>

            <button
              type="button"
              className={`pisa-dash-ops-item ${invalidCredentials > 0 ? "pisa-dash-ops-item--error" : ""}`}
              onClick={() => navigate("/music-credentials")}
            >
              <div className="pisa-dash-ops-top">
                <span className="pisa-dash-ops-label">音源凭据池</span>
                {invalidCredentials > 0 ? (
                  <Tag color="error" style={{ marginInlineEnd: 0 }}>{invalidCredentials} 失效</Tag>
                ) : (
                  <Tag color="success" style={{ marginInlineEnd: 0 }}>正常</Tag>
                )}
              </div>
              {credentialPool.length > 0 ? (
                <div className="pisa-dash-pool-pills">
                  {credentialPool.slice(0, 6).map((item) => (
                    <span
                      key={item.source}
                      className={`pisa-dash-pool-pill ${item.invalid > 0 ? "pisa-dash-pool-pill--bad" : ""}`}
                    >
                      {musicSourceCode(item.source)} {item.healthy}/{item.total}
                    </span>
                  ))}
                </div>
              ) : (
                <div className="pisa-dash-ops-val">暂无凭据</div>
              )}
              <span className="pisa-dash-ops-sub">健康启用数 / 总凭据数</span>
            </button>

            <button
              type="button"
              className={`pisa-dash-ops-item ${summary.crashes24h > 0 ? "pisa-dash-ops-item--error" : ""}`}
              onClick={() => navigate("/client-logs/diagnostics?tab=crash")}
            >
              <div className="pisa-dash-ops-top">
                <span className="pisa-dash-ops-label">近 24h 代码报错</span>
                {summary.crashes24h > 0 ? (
                  <Tag color="error" style={{ marginInlineEnd: 0 }}>需关注</Tag>
                ) : (
                  <Tag color="success" style={{ marginInlineEnd: 0 }}>平稳</Tag>
                )}
              </div>
              <div className="pisa-dash-ops-val">
                <AnimatedNumber value={summary.crashes24h} delay={220} />
              </div>
              <span className="pisa-dash-ops-sub">客户端报错上报</span>
            </button>

            <button
              type="button"
              className={`pisa-dash-ops-item ${summary.failedScheduledTasks > 0 ? "pisa-dash-ops-item--error" : ""}`}
              onClick={() => navigate("/scheduled-tasks")}
            >
              <div className="pisa-dash-ops-top">
                <span className="pisa-dash-ops-label">定时任务</span>
                {summary.failedScheduledTasks > 0 ? (
                  <Tag color="error" style={{ marginInlineEnd: 0 }}>{summary.failedScheduledTasks} 失败</Tag>
                ) : (
                  <Tag color="success" style={{ marginInlineEnd: 0 }}>正常</Tag>
                )}
              </div>
              <div className="pisa-dash-ops-val">
                {formatNum(Math.max(0, summary.totalScheduledTasks - summary.failedScheduledTasks))} / {formatNum(summary.totalScheduledTasks)}
              </div>
              <span className="pisa-dash-ops-sub">前往任务调度</span>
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
                  ? `网盘 ${uploadActive}/${uploadFailed} · 发布 ${releaseActive}/${releaseFailed}`
                  : "网盘上传与版本发布"}
              </span>
            </button>

            <button
              type="button"
              className="pisa-dash-ops-item"
              onClick={() => navigate("/checkin")}
            >
              <div className="pisa-dash-ops-top">
                <span className="pisa-dash-ops-label">今日签到 / 一起听</span>
                {summary.onlineListenRooms > 0 ? (
                  <Tag color="blue" style={{ marginInlineEnd: 0 }}>{summary.onlineListenRooms} 房在线</Tag>
                ) : null}
              </div>
              <div className="pisa-dash-ops-val">
                <AnimatedNumber value={summary.todayCheckins} delay={240} />
                <span style={{ fontSize: 12, fontWeight: 400, marginLeft: 6, color: "var(--pisa-dash-tertiary)" }}>
                  / {formatNum(summary.onlineListenPeople)} 人
                </span>
              </div>
              <span className="pisa-dash-ops-sub">
                有效 VIP {formatNum(summary.activeVipUsers)} · 分享 {formatNum(summary.validShares)}
              </span>
            </button>
          </div>
        </div>
      </section>

      {/* 音乐业务双栏：取链分源命中率 + App 内歌曲下载趋势 */}
      <div className="pisa-dash-two-col">
        <section className="pisa-dash-card">
          <div className="pisa-dash-card-head">
            <div className="pisa-dash-card-title-wrap">
              <h3 className="pisa-dash-card-title">今日取链流量与缓存命中</h3>
              <p className="pisa-dash-card-desc">
                今日共 {formatNum(summary.musicLinkRequestsToday)} 次
                {summary.musicLinkHitRateToday !== null ? ` · 总命中率 ${summary.musicLinkHitRateToday}%` : ""}
              </p>
            </div>
            <button
              type="button"
              className="pisa-dash-legend-item--toggle"
              style={{ fontSize: 12, color: "var(--pisa-dash-accent-text)" }}
              onClick={() => navigate("/music-cache")}
            >
              缓存管理 →
            </button>
          </div>
          <div className="pisa-dash-card-body">
            {musicLinkBySource.length > 0 ? (
              <div className="pisa-dash-src-list">
                {musicLinkBySource.slice(0, 7).map((item) => {
                  const pct = Math.max(4, Math.round((item.requests / maxLinkReq) * 100));
                  const barColor = SOURCE_BAR_COLORS[item.source.toLowerCase()] || primaryColor;
                  return (
                    <div key={item.source} className="pisa-dash-src-row">
                      <div>
                        <Tag color={musicSourceColor(item.source)} style={{ marginInlineEnd: 0 }}>
                          {musicSourceCode(item.source)}
                        </Tag>
                      </div>
                      <div
                        className="pisa-dash-src-track"
                        title={`请求 ${formatNum(item.requests)} · 命中 ${formatNum(item.hits)}`}
                      >
                        <div
                          className="pisa-dash-src-fill"
                          style={{ width: `${pct}%`, backgroundColor: barColor }}
                        />
                      </div>
                      <div className="pisa-dash-src-stat">
                        {formatNum(item.requests)} · <strong>{item.hitRate ?? 0}%</strong>
                      </div>
                    </div>
                  );
                })}
              </div>
            ) : (
              <div className="pisa-dash-empty-box h-[210px]">
                <Empty image={Empty.PRESENTED_IMAGE_SIMPLE} description="今日暂无取链缓存记录" />
              </div>
            )}
          </div>
        </section>

        <DashboardTrendCard
          title="App 内歌曲下载趋势"
          description={`今日 ${formatNum(summary.songDownloadsToday)} · 昨日 ${formatNum(summary.songDownloadsYesterday)} · 近 ${rangeDays} 日 ${formatNum(summary.songDownloadsRange)}`}
          extra={
            <button
              type="button"
              className="pisa-dash-legend-item--toggle"
              style={{ fontSize: 12, color: "var(--pisa-dash-accent-text)" }}
              onClick={() => navigate("/download-quota")}
            >
              播放与下载 →
            </button>
          }
          legend={
            <span className="pisa-dash-legend-item">
              <span className="pisa-dash-legend-square" style={{ backgroundColor: primaryColor }} />
              <span>歌曲下载次数</span>
            </span>
          }
          heightClass="h-[210px]"
        >
          <BarChart
            data={daily}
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
            <Bar
              dataKey="songDownloads"
              name="songDownloads"
              fill={primaryColor}
              fillOpacity={0.85}
              radius={[3, 3, 0, 0]}
              isAnimationActive={!reducedMotion}
            />
          </BarChart>
        </DashboardTrendCard>
      </div>

      {/* 常用直达 */}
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
          <div className="pisa-dash-quick-grid-wide">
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
    </>
  );
}
