import RawRecordTable from "../table/RawRecordTable";
import { useCallback, useEffect, useState } from "react";
import { Button, Card, Input, Select, Space, Tag, Tooltip, message } from "antd";
import type { ColumnsType } from "antd/es/table";
import { DownloadOutlined, EyeOutlined, ReloadOutlined, SearchOutlined } from "@ant-design/icons";
import dayjs from "dayjs";
import { exportClientLogsJson, fetchClientLogEvents } from "../../api/clientLogs";
import { adminCardClasses } from "../../constants/theme";
import type { ClientLogCategory, ClientLogEventItem } from "../../types/clientLogs";
import ClientLogTraceDrawer from "./ClientLogTraceDrawer";

const LEVEL_COLORS: Record<string, string> = {
  DEBUG: "default",
  INFO: "blue",
  WARN: "orange",
  ERROR: "red",
  FATAL: "magenta",
};

type Props = {
  category: ClientLogCategory;
};

export default function ClientLogEventsPanel({ category }: Props) {
  const [items, setItems] = useState<ClientLogEventItem[]>([]);
  const [total, setTotal] = useState(0);
  const [offset, setOffset] = useState(0);
  const [limit, setLimit] = useState(50);
  const [loading, setLoading] = useState(false);

  const [level, setLevel] = useState<string>();
  const [platform, setPlatform] = useState<string>();
  const [traceIdInput, setTraceIdInput] = useState("");
  const [deviceIdInput, setDeviceIdInput] = useState("");
  const [keywordInput, setKeywordInput] = useState("");
  const [appliedText, setAppliedText] = useState({ traceId: "", deviceId: "", keyword: "" });
  const [revision, setRevision] = useState(0);
  const [selected, setSelected] = useState<ClientLogEventItem | null>(null);

  const applySearch = useCallback(() => {
    setOffset(0);
    setAppliedText({
      traceId: traceIdInput.trim(),
      deviceId: deviceIdInput.trim(),
      keyword: keywordInput.trim(),
    });
    setRevision((n) => n + 1);
  }, [traceIdInput, deviceIdInput, keywordInput]);

  useEffect(() => {
    let active = true;
    setLoading(true);
    void fetchClientLogEvents({
      category,
      level,
      platform,
      traceId: appliedText.traceId || undefined,
      deviceId: appliedText.deviceId || undefined,
      keyword: appliedText.keyword || undefined,
      offset,
      limit,
    })
      .then((page) => {
        if (!active) return;
        setItems(page.list);
        setTotal(page.total);
      })
      .catch((err) => {
        if (active) message.error(err instanceof Error ? err.message : "加载诊断日志失败");
      })
      .finally(() => {
        if (active) setLoading(false);
      });
    return () => { active = false; };
  }, [category, level, platform, appliedText, offset, limit, revision]);

  async function handleExport() {
    try {
      const data = await exportClientLogsJson({
        category,
        level,
        traceId: appliedText.traceId || undefined,
      });
      const blob = new Blob([JSON.stringify(data, null, 2)], { type: "application/json;charset=utf-8" });
      const url = URL.createObjectURL(blob);
      const a = document.createElement("a");
      a.href = url;
      a.download = `client_logs_${category}_${dayjs().format("YYYYMMDD_HHmmss")}.json`;
      a.click();
      URL.revokeObjectURL(url);
      message.success(`已导出 ${data.count} 条脱敏日志`);
    } catch (err) {
      message.error(err instanceof Error ? err.message : "导出失败");
    }
  }

  const columns: ColumnsType<ClientLogEventItem> = [
    {
      title: "时间",
      dataIndex: "occurred_at",
      width: 170,
      render: (val: number) => dayjs(val).format("YYYY-MM-DD HH:mm:ss"),
    },
    {
      title: "等级",
      dataIndex: "level",
      width: 85,
      render: (val: string) => <Tag color={LEVEL_COLORS[val] ?? "default"}>{val}</Tag>,
    },
    {
      title: "事件",
      dataIndex: "event_name",
      width: 180,
      ellipsis: true,
    },
    {
      title: "平台 / 版本",
      width: 140,
      render: (_, r) => `${r.platform} · ${r.app_version}`,
    },
    {
      title: "设备 ID",
      dataIndex: "device_id",
      width: 140,
      ellipsis: true,
    },
    {
      title: "摘要",
      dataIndex: "message",
      ellipsis: true,
      render: (val: string) => val || "-",
    },
    {
      title: "Trace ID",
      dataIndex: "trace_id",
      width: 140,
      ellipsis: true,
      render: (val: string | null) => val || "-",
    },
    {
      title: "操作",
      width: 72,
      align: "center",
      render: (_, record) => (
        <Tooltip title="查看详情与链路">
          <Button type="link" size="small" icon={<EyeOutlined />} onClick={() => setSelected(record)} />
        </Tooltip>
      ),
    },
  ];

  return (
    <Card variant="borderless" className={adminCardClasses}>
      <Space wrap className="mb-4">
        <Select
          allowClear
          placeholder="等级"
          style={{ width: 110 }}
          value={level}
          onChange={(v) => { setOffset(0); setLevel(v); }}
          options={[
            { label: "INFO", value: "INFO" },
            { label: "WARN", value: "WARN" },
            { label: "ERROR", value: "ERROR" },
            { label: "FATAL", value: "FATAL" },
          ]}
        />
        <Select
          allowClear
          placeholder="平台"
          style={{ width: 110 }}
          value={platform}
          onChange={(v) => { setOffset(0); setPlatform(v); }}
          options={[
            { label: "Android", value: "android" },
            { label: "PC", value: "desktop" },
          ]}
        />
        <Input
          allowClear
          placeholder="Trace ID"
          style={{ width: 180 }}
          value={traceIdInput}
          onChange={(e) => setTraceIdInput(e.target.value)}
          onPressEnter={applySearch}
        />
        <Input
          allowClear
          placeholder="设备 ID"
          style={{ width: 160 }}
          value={deviceIdInput}
          onChange={(e) => setDeviceIdInput(e.target.value)}
          onPressEnter={applySearch}
        />
        <Input
          allowClear
          placeholder="事件/消息关键词"
          style={{ width: 180 }}
          value={keywordInput}
          onChange={(e) => setKeywordInput(e.target.value)}
          onPressEnter={applySearch}
        />
        <Button icon={<SearchOutlined />} type="primary" onClick={applySearch}>
          查询
        </Button>
        <Button icon={<ReloadOutlined />} onClick={() => setRevision((n) => n + 1)}>
          刷新
        </Button>
        <Button icon={<DownloadOutlined />} onClick={() => void handleExport()}>
          导出脱敏 JSON
        </Button>
      </Space>

      <RawRecordTable rawEntity="client-log-event" rawActions={r=>[{key:"detail",label:"查看详情",run:()=>setSelected(r)}]}
        rowKey="id"
        size="middle"
        bordered
        loading={loading}
        columns={columns}
        dataSource={items}
        pagination={{
          current: Math.floor(offset / limit) + 1,
          pageSize: limit,
          total,
          showSizeChanger: true,
          pageSizeOptions: [20, 50, 100, 200],
          showTotal: (t) => `共 ${t} 条`,
          onChange: (page, size) => {
            setOffset((page - 1) * size);
            setLimit(size);
          },
        }}
      />

      <ClientLogTraceDrawer open={Boolean(selected)} item={selected} onClose={() => setSelected(null)} />
    </Card>
  );
}
