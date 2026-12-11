import RawRecordTable from "../../components/table/RawRecordTable";
import { useCallback, useEffect, useState } from "react";
import { Alert, Card, Col, Row, Segmented, Statistic, Tag, message } from "antd";
import type { ColumnsType } from "antd/es/table";
import dayjs from "dayjs";
import { fetchClientLogOverview } from "../../api/clientLogs";
import { adminCardClasses } from "../../constants/theme";
import type { ClientLogBatchItem, ClientLogOverview } from "../../types/clientLogs";

const CATEGORY_LABELS: Record<string, string> = {
  playback: "播放",
  download: "下载",
  search: "搜索",
  network: "网络",
  source_match: "换源",
  crash: "崩溃",
  system: "系统",
  webview: "WebView",
};

export default function ClientLogOverviewPage() {
  const [rangeDays, setRangeDays] = useState<1 | 7 | 30>(7);
  const [loading, setLoading] = useState(false);
  const [data, setData] = useState<ClientLogOverview>();

  const load = useCallback(async (isActive?: () => boolean) => {
    setLoading(true);
    try {
      const result = await fetchClientLogOverview(rangeDays);
      if (!isActive || isActive()) {
        setData(result);
      }
    } catch (err) {
      if (!isActive || isActive()) {
        message.error(err instanceof Error ? err.message : "加载日志概览失败");
      }
    } finally {
      if (!isActive || isActive()) {
        setLoading(false);
      }
    }
  }, [rangeDays]);

  useEffect(() => {
    let active = true;
    void load(() => active);
    return () => { active = false; };
  }, [load]);

  const batchCols: ColumnsType<ClientLogBatchItem> = [
    { title: "批次 ID", dataIndex: "batch_id", ellipsis: true, width: 200 },
    { title: "平台 / 版本", width: 140, render: (_, r) => `${r.platform} · ${r.app_version}` },
    { title: "设备 ID", dataIndex: "device_id", ellipsis: true, width: 140 },
    {
      title: "触发方式",
      dataIndex: "trigger_mode",
      width: 90,
      render: (v: string) => <Tag color={v === "auto" ? "blue" : "default"}>{v === "auto" ? "自动" : "手动"}</Tag>,
    },
    { title: "接收 / 重复", width: 120, render: (_, r) => `${r.accepted_count} / ${r.duplicate_count}` },
    { title: "上报时间", dataIndex: "created_at", width: 170, render: (v: number) => dayjs(v).format("YYYY-MM-DD HH:mm:ss") },
  ];

  return (
    <div className="space-y-4">
      <Alert
        type="info"
        showIcon
        message="以下统计仅基于客户端已上报至服务端的诊断日志数据，不等同于全量设备本地日志或真实故障率。"
      />

      <Card
        variant="borderless"
        className={adminCardClasses}
        title="客户端日志概览"
        extra={
          <Segmented
            value={rangeDays}
            onChange={(v) => setRangeDays(v as 1 | 7 | 30)}
            options={[
              { label: "近 24 小时", value: 1 },
              { label: "近 7 天", value: 7 },
              { label: "近 30 天", value: 30 },
            ]}
          />
        }
      >
        <Row gutter={16}>
          <Col span={8}>
            <Statistic title="已上报事件总数" value={data?.totalEvents ?? 0} loading={loading} />
          </Col>
          <Col span={8}>
            <Statistic title="涉及设备数" value={data?.deviceCount ?? 0} loading={loading} />
          </Col>
          <Col span={8}>
            <Statistic title="ERROR / FATAL 条数" value={data?.errorCount ?? 0} loading={loading} />
          </Col>
        </Row>

        <div className="mt-6 flex flex-wrap gap-2">
          {(data?.byCategory ?? []).map((item) => (
            <Tag key={item.category} color="processing">
              {CATEGORY_LABELS[item.category] ?? item.category}：{item.count}
            </Tag>
          ))}
        </div>
      </Card>

      <Card variant="borderless" className={adminCardClasses} title="最近上报批次">
        <RawRecordTable rawEntity="client-log-batch"
          rowKey="batch_id"
          size="middle"
          bordered
          loading={loading}
          columns={batchCols}
          dataSource={data?.recentBatches ?? []}
          pagination={false}
        />
      </Card>
    </div>
  );
}
