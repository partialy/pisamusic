import { useEffect, useState } from "react";
import { Alert, Card, Col, Empty, Row, Select, Space, Spin, Statistic, Table, Typography } from "antd";
import {
  Bar, BarChart, CartesianGrid, ComposedChart, Legend, Line, ResponsiveContainer,
  Tooltip as RechartsTooltip, XAxis, YAxis,
} from "recharts";
import dayjs from "dayjs";
import { requestMusicCacheOverview } from "../../api/musicCache";
import { adminCardClasses } from "../../constants/theme";
import { musicSourceNames, type MusicSourceId } from "../../types/musicSources";
import type { MusicCacheOverview, MusicCacheRangeDays, MusicCacheTopRow } from "../../types/musicCache";

const percent = new Intl.NumberFormat("zh-CN", { style: "percent", maximumFractionDigits: 2 });
const formatRate = (rate: number | null) => rate === null ? "—" : percent.format(rate);
const formatCount = (value: number) => new Intl.NumberFormat("zh-CN").format(value);
const sourceLabel = (source: MusicSourceId | "cloud" | "unknown") => {
  if (source === "cloud") return "网盘";
  if (source === "unknown") return "未知";
  return musicSourceNames[source] ?? source;
};
const formatQuality = (row: MusicCacheTopRow) => {
  if (row.variant === "br") return `${Number(row.quality) / 1000} kbps`;
  if (row.variant === "quality" && /^\d+$/.test(row.quality)) return `${row.quality} kbps`;
  return row.quality || "—";
};

function bucketLabel(bucket: number, bucketMs: number) {
  return bucketMs < 86_400_000 ? dayjs(bucket).format("MM-DD HH:mm") : dayjs(bucket).format("MM-DD");
}

type MusicCacheOverviewCardProps = {
  themeColor: string;
  reloadToken: number;
};

export default function MusicCacheOverviewCard({ themeColor, reloadToken }: MusicCacheOverviewCardProps) {
  const [days, setDays] = useState<MusicCacheRangeDays>(7);
  const [data, setData] = useState<MusicCacheOverview>();
  const [loading, setLoading] = useState(false);
  const [error, setError] = useState("");

  useEffect(() => {
    const controller = new AbortController();
    setLoading(true);
    setError("");
    requestMusicCacheOverview(days, controller.signal)
      .then(result => { if (!controller.signal.aborted) setData(result); })
      .catch((reason: unknown) => {
        if (!controller.signal.aborted) setError(reason instanceof Error ? reason.message : "加载缓存概览失败");
      })
      .finally(() => { if (!controller.signal.aborted) setLoading(false); });
    return () => controller.abort();
  }, [days, reloadToken]);

  const bucketMs = data?.bucketMs ?? 3_600_000;
  const trend = (data?.series ?? []).map(point => ({
    label: bucketLabel(point.bucket, bucketMs),
    requests: point.requests,
    hits: point.hits,
    hitRate: point.hitRate === null ? null : Number((point.hitRate * 100).toFixed(2)),
  }));
  const bySource = (data?.bySource ?? []).map(row => ({
    name: sourceLabel(row.source),
    requests: row.requests,
    hits: row.hits,
    hitRate: row.hitRate === null ? 0 : Number((row.hitRate * 100).toFixed(2)),
  }));

  return <Space direction="vertical" size="middle" className="w-full">
    {error && <Alert showIcon type="error" message={error} />}
    <Row gutter={[12, 12]}>
      <Col xs={12} md={6}>
        <Card className={adminCardClasses} loading={loading}>
          <Statistic title={`近 ${days} 天命中率`} value={formatRate(data?.totals.hitRate ?? null)} />
        </Card>
      </Col>
      <Col xs={12} md={6}>
        <Card className={adminCardClasses} loading={loading}>
          <Statistic title="取链请求" value={data?.totals.requests ?? 0} formatter={value => formatCount(Number(value))} />
        </Card>
      </Col>
      <Col xs={12} md={6}>
        <Card className={adminCardClasses} loading={loading}>
          <Statistic title="命中次数" value={data?.totals.hits ?? 0} formatter={value => formatCount(Number(value))} />
        </Card>
      </Col>
      <Col xs={12} md={6}>
        <Card className={adminCardClasses} loading={loading}>
          <Statistic title="未命中（触发取链）" value={data?.totals.misses ?? 0} formatter={value => formatCount(Number(value))} />
        </Card>
      </Col>
    </Row>
    <Card
      className={adminCardClasses}
      title="命中率与取链趋势"
      extra={<Space>
        <Typography.Text type="secondary" className="text-xs">
          累计 {formatCount(data?.cumulative.requests ?? 0)} 次取链 · {formatRate(data?.cumulative.hitRate ?? null)}
        </Typography.Text>
        <Select<MusicCacheRangeDays> value={days} className="w-32" onChange={value => setDays(value)}
          options={[{ value: 1, label: "近 24 小时" }, { value: 7, label: "近 7 天" }, { value: 30, label: "近 30 天" }]} />
      </Space>}
    >
      <Spin spinning={loading}>
        <div className="h-72 w-full text-slate-600 dark:text-slate-300">
          {trend.length === 0
            ? <Empty description="暂无取链统计" className="pt-16" />
            : <ResponsiveContainer width="100%" height="100%">
              <ComposedChart data={trend} margin={{ top: 8, right: 8, left: 0, bottom: 0 }}>
                <CartesianGrid strokeDasharray="3 3" stroke="currentColor" strokeOpacity={0.16} />
                <XAxis dataKey="label" tick={{ fontSize: 12, fill: "currentColor" }} minTickGap={24} />
                <YAxis yAxisId="count" allowDecimals={false} tick={{ fontSize: 12, fill: "currentColor" }} />
                <YAxis yAxisId="rate" orientation="right" domain={[0, 100]} unit="%"
                  tick={{ fontSize: 12, fill: "currentColor" }} />
                <RechartsTooltip formatter={(value, name) => name === "命中率"
                  ? [`${value}%`, name] : [formatCount(Number(value)), name]} />
                <Legend />
                <Bar yAxisId="count" dataKey="requests" name="取链请求" fill={themeColor} fillOpacity={0.55} radius={[4, 4, 0, 0]} />
                <Bar yAxisId="count" dataKey="hits" name="命中次数" fill={themeColor} radius={[4, 4, 0, 0]} />
                <Line yAxisId="rate" type="monotone" dataKey="hitRate" name="命中率" stroke="#f59e0b"
                  strokeWidth={2} dot={false} connectNulls />
              </ComposedChart>
            </ResponsiveContainer>}
        </div>
      </Spin>
    </Card>
    <Row gutter={[12, 12]}>
      <Col xs={24} xl={12}>
        <Card className={adminCardClasses} title="分音源命中率">
          <Spin spinning={loading}>
            <div className="h-64 w-full text-slate-600 dark:text-slate-300">
              {bySource.length === 0
                ? <Empty description="暂无分音源数据" className="pt-12" />
                : <ResponsiveContainer width="100%" height="100%">
                  <BarChart data={bySource} layout="vertical" margin={{ top: 4, right: 24, left: 8, bottom: 4 }}>
                    <CartesianGrid strokeDasharray="3 3" stroke="currentColor" strokeOpacity={0.16} />
                    <XAxis type="number" domain={[0, 100]} unit="%" tick={{ fontSize: 12, fill: "currentColor" }} />
                    <YAxis type="category" dataKey="name" width={72} tick={{ fontSize: 12, fill: "currentColor" }} />
                    <RechartsTooltip formatter={(value, name) => name === "命中率"
                      ? [`${value}%`, name] : [formatCount(Number(value)), name]} />
                    <Bar dataKey="hitRate" name="命中率" fill={themeColor} radius={[0, 4, 4, 0]} barSize={16} />
                  </BarChart>
                </ResponsiveContainer>}
            </div>
          </Spin>
        </Card>
      </Col>
      <Col xs={24} xl={12}>
        <Card className={adminCardClasses} title="命中 Top 10（累计）">
          <Table<MusicCacheTopRow> size="small" bordered rowKey="key" pagination={false}
            loading={loading} dataSource={data?.top ?? []} scroll={{ x: 520, y: 224 }}
            locale={{ emptyText: "暂无缓存命中记录" }}
            columns={[
              { title: "音源", dataIndex: "source", width: 86, render: (_, row) => sourceLabel(row.source) },
              { title: "歌曲 ID / Hash", dataIndex: "songId", ellipsis: true },
              { title: "音质", key: "quality", width: 92, render: (_, row) => formatQuality(row) },
              { title: "命中", dataIndex: "hits", width: 68, align: "right" },
              { title: "请求", dataIndex: "requests", width: 68, align: "right" },
              { title: "命中率", dataIndex: "hitRate", width: 76, align: "right", render: (_, row) => formatRate(row.hitRate) },
            ]} />
        </Card>
      </Col>
    </Row>
    <Typography.Text type="secondary" className="text-xs">
      仅统计进入缓存流程的取链请求；缓存直链探测通过才计为命中，未命中即触发一次真实取链并写入新缓存。
    </Typography.Text>
  </Space>;
}
