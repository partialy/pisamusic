import { useEffect, useState } from "react";
import { Alert, Empty, Segmented, Spin, Table, Tag, Typography, theme } from "antd";
import {
  Bar,
  BarChart,
  CartesianGrid,
  ComposedChart,
  Legend,
  Line,
  ResponsiveContainer,
  Tooltip as RechartsTooltip,
  XAxis,
  YAxis,
} from "recharts";
import dayjs from "dayjs";
import { requestMusicCacheOverview } from "../../api/musicCache";
import { musicSourceNames, type MusicSourceId } from "../../types/musicSources";
import type {
  MusicCacheOverview,
  MusicCacheRangeDays,
  MusicCacheTopRow,
} from "../../types/musicCache";

const percent = new Intl.NumberFormat("zh-CN", {
  style: "percent",
  maximumFractionDigits: 2,
});
const formatRate = (rate: number | null) =>
  rate === null ? "—" : percent.format(rate);
const formatCount = (value: number) =>
  new Intl.NumberFormat("zh-CN").format(value);

const sourceLabel = (source: string) => {
  if (source === "cloud") return "网盘";
  if (source === "unknown") return "未知";
  return musicSourceNames[source as MusicSourceId] ?? source;
};

const formatQuality = (row: MusicCacheTopRow) => {
  if (row.variant === "br") return `${Number(row.quality) / 1000} kbps`;
  if (row.variant === "quality" && /^\d+$/.test(row.quality))
    return `${row.quality} kbps`;
  return row.quality || "—";
};

function bucketLabel(bucket: number, bucketMs: number) {
  return bucketMs < 86_400_000
    ? dayjs(bucket).format("MM-DD HH:mm")
    : dayjs(bucket).format("MM-DD");
}

type MusicCacheOverviewCardProps = {
  themeColor: string;
  reloadToken: number;
};

export default function MusicCacheOverviewCard({
  themeColor,
  reloadToken,
}: MusicCacheOverviewCardProps) {
  const { token } = theme.useToken();
  const [days, setDays] = useState<MusicCacheRangeDays>(7);
  const [data, setData] = useState<MusicCacheOverview>();
  const [loading, setLoading] = useState(false);
  const [error, setError] = useState("");

  useEffect(() => {
    const controller = new AbortController();
    setLoading(true);
    setError("");
    requestMusicCacheOverview(days, controller.signal)
      .then((result) => {
        if (!controller.signal.aborted) setData(result);
      })
      .catch((reason: unknown) => {
        if (!controller.signal.aborted)
          setError(
            reason instanceof Error ? reason.message : "加载缓存概览失败",
          );
      })
      .finally(() => {
        if (!controller.signal.aborted) setLoading(false);
      });
    return () => controller.abort();
  }, [days, reloadToken]);

  const bucketMs = data?.bucketMs ?? 3_600_000;
  const trend = (data?.series ?? []).map((point) => ({
    label: bucketLabel(point.bucket, bucketMs),
    requests: point.requests,
    hits: point.hits,
    hitRate:
      point.hitRate === null ? null : Number((point.hitRate * 100).toFixed(2)),
  }));
  const bySource = (data?.bySource ?? []).map((row) => ({
    name: sourceLabel(row.source),
    requests: row.requests,
    hits: row.hits,
    hitRate:
      row.hitRate === null ? 0 : Number((row.hitRate * 100).toFixed(2)),
  }));

  const primaryColor = themeColor || token.colorPrimary;
  const gridStroke = token.colorBorderSecondary;
  const axisTick = { fontSize: 11, fill: token.colorTextTertiary };
  const requestCounts = data?.requestCounts;

  return (
    <>
      {error ? <Alert showIcon type="error" message={error} /> : null}

      {requestCounts && (
        <section className="pisa-panel">
          <div className="pisa-panel-head">
            <h2 className="pisa-panel-title">各音源取链次数</h2>
            <Typography.Text strong>所有音源累计 {formatCount(requestCounts.total)} 次</Typography.Text>
          </div>
          <div className="pisa-panel-body">
            <Typography.Text type="secondary">
              按北京时间统计进入缓存流程的取链请求，含缓存命中和未命中。
            </Typography.Text>
            <Table
              size="middle"
              bordered
              loading={loading}
              pagination={false}
              rowKey="source"
              dataSource={requestCounts.bySource}
              columns={[
                { title: "音源", dataIndex: "source", render: sourceLabel },
                { title: `今日（${requestCounts.today.slice(5)}）`, dataIndex: "today", align: "right", render: formatCount },
                { title: `昨日（${requestCounts.yesterday.slice(5)}）`, dataIndex: "yesterday", align: "right", render: formatCount },
                { title: "累计次数", dataIndex: "total", align: "right", render: formatCount },
              ]}
            />
          </div>
        </section>
      )}

      <div className="pisa-kpi-row">
        <div className="pisa-kpi-card">
          <div className="pisa-kpi-head">
            <span className="pisa-kpi-label">近 {days} 天命中率</span>
            <Tag color="blue" style={{ marginInlineEnd: 0 }}>
              缓存效率
            </Tag>
          </div>
          <div className="pisa-kpi-value pisa-kpi-value--accent">
            {formatRate(data?.totals.hitRate ?? null)}
          </div>
          <p className="pisa-kpi-sub">
            累计命中率 {formatRate(data?.cumulative.hitRate ?? null)}
          </p>
        </div>

        <div className="pisa-kpi-card">
          <div className="pisa-kpi-head">
            <span className="pisa-kpi-label">取链请求</span>
            <Tag style={{ marginInlineEnd: 0 }}>近 {days} 天</Tag>
          </div>
          <div className="pisa-kpi-value">
            {formatCount(data?.totals.requests ?? 0)}
          </div>
          <p className="pisa-kpi-sub">
            累计 {formatCount(data?.cumulative.requests ?? 0)} 次取链
          </p>
        </div>

        <div className="pisa-kpi-card">
          <div className="pisa-kpi-head">
            <span className="pisa-kpi-label">命中次数</span>
            <Tag color="success" style={{ marginInlineEnd: 0 }}>
              直链复用
            </Tag>
          </div>
          <div className="pisa-kpi-value pisa-kpi-value--success">
            {formatCount(data?.totals.hits ?? 0)}
          </div>
          <p className="pisa-kpi-sub">探测通过直接返回缓存直链</p>
        </div>

        <div className="pisa-kpi-card">
          <div className="pisa-kpi-head">
            <span className="pisa-kpi-label">未命中（触发取链）</span>
            <Tag color="warning" style={{ marginInlineEnd: 0 }}>
              回源
            </Tag>
          </div>
          <div className="pisa-kpi-value">
            {formatCount(data?.totals.misses ?? 0)}
          </div>
          <p className="pisa-kpi-sub">触发一次真实取链并回填缓存</p>
        </div>
      </div>

      <section className="pisa-panel">
        <div className="pisa-panel-head">
          <div>
            <h2 className="pisa-panel-title">命中率与取链趋势</h2>
          </div>
          <div className="flex flex-wrap items-center gap-3">
            <Typography.Text type="secondary" className="text-xs">
              累计 {formatCount(data?.cumulative.requests ?? 0)} 次取链 ·{" "}
              {formatRate(data?.cumulative.hitRate ?? null)}
            </Typography.Text>
            <Segmented<MusicCacheRangeDays>
              size="small"
              aria-label="统计周期"
              value={days}
              onChange={(value) => setDays(value)}
              options={[
                { value: 1, label: "近 24 小时" },
                { value: 7, label: "近 7 天" },
                { value: 30, label: "近 30 天" },
              ]}
            />
          </div>
        </div>

        <div className="pisa-panel-body">
          <Spin spinning={loading}>
            <div className="h-72 w-full">
              {trend.length === 0 ? (
                <Empty description="暂无取链统计" className="pt-16" />
              ) : (
                <ResponsiveContainer width="100%" height="100%">
                  <ComposedChart
                    data={trend}
                    margin={{ top: 8, right: 8, left: -12, bottom: 0 }}
                  >
                    <CartesianGrid
                      strokeDasharray="3 3"
                      stroke={gridStroke}
                      vertical={false}
                    />
                    <XAxis
                      dataKey="label"
                      tick={axisTick}
                      minTickGap={24}
                      axisLine={{ stroke: gridStroke }}
                      tickLine={false}
                    />
                    <YAxis
                      yAxisId="count"
                      allowDecimals={false}
                      tick={axisTick}
                      axisLine={false}
                      tickLine={false}
                    />
                    <YAxis
                      yAxisId="rate"
                      orientation="right"
                      domain={[0, 100]}
                      unit="%"
                      tick={axisTick}
                      axisLine={false}
                      tickLine={false}
                    />
                    <RechartsTooltip
                      contentStyle={{
                        backgroundColor: token.colorBgElevated,
                        borderColor: token.colorBorderSecondary,
                        borderRadius: 8,
                        color: token.colorText,
                      }}
                      formatter={(value, name) =>
                        name === "命中率"
                          ? [`${value}%`, name]
                          : [formatCount(Number(value)), name]
                      }
                    />
                    <Legend />
                    <Bar
                      yAxisId="count"
                      dataKey="requests"
                      name="取链请求"
                      fill={primaryColor}
                      fillOpacity={0.45}
                      radius={[4, 4, 0, 0]}
                    />
                    <Bar
                      yAxisId="count"
                      dataKey="hits"
                      name="命中次数"
                      fill={primaryColor}
                      radius={[4, 4, 0, 0]}
                    />
                    <Line
                      yAxisId="rate"
                      type="monotone"
                      dataKey="hitRate"
                      name="命中率"
                      stroke="#f59e0b"
                      strokeWidth={2}
                      dot={false}
                      connectNulls
                    />
                  </ComposedChart>
                </ResponsiveContainer>
              )}
            </div>
          </Spin>
        </div>
      </section>

      <div className="pisa-panel-grid-2">
        <section className="pisa-panel">
          <div className="pisa-panel-head">
            <h2 className="pisa-panel-title">分音源命中率</h2>
            <span className="text-xs pisa-text-tertiary">近 {days} 天</span>
          </div>
          <div className="pisa-panel-body">
            <Spin spinning={loading}>
              <div className="h-64 w-full">
                {bySource.length === 0 ? (
                  <Empty description="暂无分音源数据" className="pt-12" />
                ) : (
                  <ResponsiveContainer width="100%" height="100%">
                    <BarChart
                      data={bySource}
                      layout="vertical"
                      margin={{ top: 4, right: 24, left: 8, bottom: 4 }}
                    >
                      <CartesianGrid
                        strokeDasharray="3 3"
                        stroke={gridStroke}
                        horizontal={false}
                      />
                      <XAxis
                        type="number"
                        domain={[0, 100]}
                        unit="%"
                        tick={axisTick}
                        axisLine={false}
                        tickLine={false}
                      />
                      <YAxis
                        type="category"
                        dataKey="name"
                        width={72}
                        tick={axisTick}
                        axisLine={false}
                        tickLine={false}
                      />
                      <RechartsTooltip
                        contentStyle={{
                          backgroundColor: token.colorBgElevated,
                          borderColor: token.colorBorderSecondary,
                          borderRadius: 8,
                          color: token.colorText,
                        }}
                        formatter={(value, name) =>
                          name === "命中率"
                            ? [`${value}%`, name]
                            : [formatCount(Number(value)), name]
                        }
                      />
                      <Bar
                        dataKey="hitRate"
                        name="命中率"
                        fill={primaryColor}
                        radius={[0, 4, 4, 0]}
                        barSize={16}
                      />
                    </BarChart>
                  </ResponsiveContainer>
                )}
              </div>
            </Spin>
          </div>
        </section>

        <section className="pisa-panel">
          <div className="pisa-panel-head">
            <h2 className="pisa-panel-title">命中 Top 10（累计）</h2>
            <span className="text-xs pisa-text-tertiary">按累计命中降序</span>
          </div>
          <div className="pisa-panel-body">
            <Table<MusicCacheTopRow>
              size="small"
              bordered
              rowKey="key"
              pagination={false}
              loading={loading}
              dataSource={data?.top ?? []}
              scroll={{ x: 520, y: 224 }}
              locale={{ emptyText: "暂无缓存命中记录" }}
              columns={[
                {
                  title: "音源",
                  dataIndex: "source",
                  width: 86,
                  render: (_, row) => sourceLabel(row.source),
                },
                {
                  title: "歌曲 ID / Hash",
                  dataIndex: "songId",
                  ellipsis: true,
                  render: (_, row) => (
                    <span className="pisa-mono">{row.songId}</span>
                  ),
                },
                {
                  title: "音质",
                  key: "quality",
                  width: 92,
                  render: (_, row) => (
                    <span className="pisa-mono">{formatQuality(row)}</span>
                  ),
                },
                {
                  title: "命中",
                  dataIndex: "hits",
                  width: 68,
                  align: "right",
                  render: (v: number) => <span className="pisa-mono">{v}</span>,
                },
                {
                  title: "请求",
                  dataIndex: "requests",
                  width: 68,
                  align: "right",
                  render: (v: number) => <span className="pisa-mono">{v}</span>,
                },
                {
                  title: "命中率",
                  dataIndex: "hitRate",
                  width: 76,
                  align: "right",
                  render: (_, row) => (
                    <span className="pisa-mono">{formatRate(row.hitRate)}</span>
                  ),
                },
              ]}
            />
          </div>
        </section>
      </div>
    </>
  );
}
