import { useEffect, useState } from "react";
import { Alert, Button, Empty, Segmented, Spin, Table, Typography } from "antd";
import { CartesianGrid, Legend, Line, LineChart, Tooltip, XAxis, YAxis } from "recharts";
import { fetchWebsiteAnalytics } from "../../api/websiteAnalytics";
import type { WebsiteAnalyticsData } from "../../types/websiteAnalytics";
import DashboardMetricCard from "../dashboard/DashboardMetricCard";
import DashboardTrendCard from "../dashboard/DashboardTrendCard";

type Days = WebsiteAnalyticsData["days"];
type Props = { domain?: string; themeColor: string; refreshKey: number; days: Days; onDaysChange: (days: Days) => void };

export default function WebsiteDomainStats({ domain, themeColor, refreshKey, days, onDaysChange }: Props) {
  const [data, setData] = useState<WebsiteAnalyticsData | null>(null);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState<string | null>(null);
  const [retry, setRetry] = useState(0);

  useEffect(() => {
    const controller = new AbortController();
    setLoading(true);
    setData(null);
    setError(null);
    void fetchWebsiteAnalytics(days, domain, controller.signal).then((result) => {
      if (!controller.signal.aborted) setData(result);
    }).catch((reason) => {
      if (!controller.signal.aborted) setError(reason instanceof Error ? reason.message : "域名统计加载失败");
    }).finally(() => {
      if (!controller.signal.aborted) setLoading(false);
    });
    return () => controller.abort();
  }, [days, domain, refreshKey, retry]);

  const summary = data?.summary;
  return (
    <div className="space-y-4">
      <section className="pisa-panel">
        <div className="pisa-panel-head">
          <div>
            <h2 className="pisa-panel-title">流量概览</h2>
            <p className="pisa-page-desc">累计日 UV 按域名逐日相加，跨域或跨天会重复计数。下载按安装包跳转计数。</p>
          </div>
          <Segmented<Days>
            aria-label="统计时间范围"
            options={[{ label: "近 7 天", value: 7 }, { label: "近 30 天", value: 30 }, { label: "近 90 天", value: 90 }]}
            value={days}
            onChange={onDaysChange}
          />
        </div>
        {(data || loading) && <div className="pisa-panel-body">
          <Typography.Text type="secondary">
            {data ? `北京时间 ${data.startDay} 至 ${data.endDay}` : "正在加载域名统计…"}
          </Typography.Text>
        </div>}
      </section>
      {error ? <Alert type="error" showIcon message={error} action={<Button size="small" onClick={() => setRetry((value) => value + 1)}>重试</Button>} /> : null}
      {loading ? <div className="flex justify-center py-16"><Spin aria-label="正在加载域名统计" /></div> : null}
      {summary && data ? <>
        <div className="grid grid-cols-1 gap-4 sm:grid-cols-2 xl:grid-cols-5">
          <DashboardMetricCard label="累计日 UV" value={summary.uv} accentColor={themeColor} />
          <DashboardMetricCard label="页面浏览 PV" value={summary.pv} accentColor={themeColor} />
          <DashboardMetricCard label="下载触发" value={summary.downloads} accentColor={themeColor} />
          <DashboardMetricCard label="Android 下载触发" value={summary.androidDownloads} accentColor={themeColor} />
          <DashboardMetricCard label="PC 下载触发" value={summary.desktopDownloads} accentColor={themeColor} />
        </div>
        {data.trend.length ? <DashboardTrendCard title="访问与下载趋势" description="每日 UV、PV 和下载触发次数；无记录日期补零">
          <LineChart data={data.trend} margin={{ top: 8, right: 12, bottom: 0, left: 0 }} accessibilityLayer>
            <CartesianGrid strokeDasharray="3 3" vertical={false} />
            <XAxis dataKey="day" tickFormatter={(day: string) => day.slice(5)} />
            <YAxis allowDecimals={false} width={45} />
            <Tooltip />
            <Legend />
            <Line name="UV" dataKey="uv" stroke={themeColor} dot={false} isAnimationActive={false} />
            <Line name="PV" dataKey="pv" stroke="#0ea5e9" dot={false} isAnimationActive={false} />
            <Line name="下载触发" dataKey="downloads" stroke="#22c55e" dot={false} isAnimationActive={false} />
          </LineChart>
        </DashboardTrendCard> : <Empty description="暂无趋势数据" />}
        <section className="pisa-panel">
          <div className="pisa-panel-head"><h2 className="pisa-panel-title">域名排行与占比</h2></div>
          <div className="pisa-panel-body">
          <Table rowKey="domain" size="small" bordered dataSource={data.domains} scroll={{ x: 850 }} pagination={{ size: "small", pageSize: 10, showSizeChanger: false, showTotal: t => `共 ${t} 个域名` }} columns={[
            { title: "域名", dataIndex: "domain", ellipsis: true, render: (value: string) => value || "未知域名" },
            { title: "累计日 UV", dataIndex: "uv", align: "right", sorter: (a, b) => a.uv - b.uv, defaultSortOrder: "descend" },
            { title: "UV 占比", key: "uvShare", align: "right", render: (_, row) => `${summary.uv ? (row.uv * 100 / summary.uv).toFixed(1) : "0.0"}%` },
            { title: "PV", dataIndex: "pv", align: "right", sorter: (a, b) => a.pv - b.pv },
            { title: "PV 占比", key: "pvShare", align: "right", render: (_, row) => `${summary.pv ? (row.pv * 100 / summary.pv).toFixed(1) : "0.0"}%` },
            { title: "Android 下载", dataIndex: "androidDownloads", align: "right" },
            { title: "PC 下载", dataIndex: "desktopDownloads", align: "right" },
            { title: "下载触发", dataIndex: "downloads", align: "right" },
            { title: "下载占比", key: "downloadShare", align: "right", render: (_, row) => `${summary.downloads ? (row.downloads * 100 / summary.downloads).toFixed(1) : "0.0"}%` },
          ]} />
          </div>
        </section>
        <section className="pisa-panel">
          <div className="pisa-panel-head"><h2 className="pisa-panel-title">页面 PV 排行</h2></div>
          <div className="pisa-panel-body">
          <Table rowKey="path" size="small" bordered dataSource={data.topPages} pagination={{ size: "small", pageSize: 10, showSizeChanger: false, showTotal: t => `共 ${t} 个页面` }} columns={[
            { title: "页面路径", dataIndex: "path", ellipsis: true },
            { title: "PV", dataIndex: "pv", align: "right", width: 120 },
          ]} />
          </div>
        </section>
      </> : null}
    </div>
  );
}
