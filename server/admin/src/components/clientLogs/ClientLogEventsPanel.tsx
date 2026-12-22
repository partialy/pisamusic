import RawRecordTable from "../table/RawRecordTable";
import { useCallback, useEffect, useState, type Key } from "react";
import { Button, Input, Popconfirm, Select, Space, Tag, Tooltip, message } from "antd";
import type { ColumnsType } from "antd/es/table";
import {
  ClearOutlined,
  DeleteOutlined,
  DownloadOutlined,
  EyeOutlined,
  ReloadOutlined,
  SearchOutlined,
} from "@ant-design/icons";
import dayjs from "dayjs";
import {
  batchDeleteClientLogEvents,
  clearClientLogEventsApi,
  deleteClientLogEvent,
  exportClientLogsJson,
  fetchClientLogEvents,
} from "../../api/clientLogs";
import type { ClientLogCategory, ClientLogEventItem } from "../../types/clientLogs";
import ClientLogTraceDrawer from "./ClientLogTraceDrawer";

const LEVEL_COLORS: Record<string, string> = {
  DEBUG: "default",
  INFO: "blue",
  WARN: "orange",
  ERROR: "red",
  FATAL: "magenta",
};

const CATEGORY_LABELS: Record<string, string> = {
  network: "网络请求",
  crash: "代码报错",
  playback: "播放错误",
  download: "下载错误",
  search: "搜索(旧)",
  source_match: "换源(旧)",
  system: "系统(旧)",
  webview: "WebView(旧)",
};

type Props = {
  category?: ClientLogCategory;
};

export default function ClientLogEventsPanel({ category }: Props) {
  const [items, setItems] = useState<ClientLogEventItem[]>([]);
  const [total, setTotal] = useState(0);
  const [offset, setOffset] = useState(0);
  const [limit, setLimit] = useState(50);
  const [loading, setLoading] = useState(false);
  const [mutating, setMutating] = useState(false);

  const [level, setLevel] = useState<string>();
  const [platform, setPlatform] = useState<string>();
  const [traceIdInput, setTraceIdInput] = useState("");
  const [deviceIdInput, setDeviceIdInput] = useState("");
  const [keywordInput, setKeywordInput] = useState("");
  const [appliedText, setAppliedText] = useState({ traceId: "", deviceId: "", keyword: "" });
  const [revision, setRevision] = useState(0);
  const [selected, setSelected] = useState<ClientLogEventItem | null>(null);
  const [selectedRowKeys, setSelectedRowKeys] = useState<Key[]>([]);

  const categoryLabel = category ? (CATEGORY_LABELS[category] ?? category) : "全部";

  const applySearch = useCallback(() => {
    setOffset(0);
    setSelectedRowKeys([]);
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
        if (offset > 0 && offset >= page.total && page.total > 0) {
          setOffset(Math.max(0, Math.floor((page.total - 1) / limit) * limit));
          return;
        }
        setItems(page.list);
        setTotal(page.total);
        setSelectedRowKeys((prev) => {
          const validIds = new Set(page.list.map((r) => r.id));
          return prev.filter((k) => validIds.has(String(k)));
        });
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
      a.download = `client_logs_${category ?? "all"}_${dayjs().format("YYYYMMDD_HHmmss")}.json`;
      a.click();
      URL.revokeObjectURL(url);
      message.success(`已导出 ${data.count} 条诊断日志`);
    } catch (err) {
      message.error(err instanceof Error ? err.message : "导出失败");
    }
  }

  async function handleDeleteSingle(record: ClientLogEventItem) {
    setMutating(true);
    try {
      await deleteClientLogEvent(record.id);
      if (selected?.id === record.id) setSelected(null);
      setSelectedRowKeys((prev) => prev.filter((k) => k !== record.id));
      message.success("已删除该条日志");
      setRevision((n) => n + 1);
    } catch (err) {
      message.error(err instanceof Error ? err.message : "删除日志失败");
    } finally {
      setMutating(false);
    }
  }

  async function handleBatchDelete() {
    if (!selectedRowKeys.length) return;
    setMutating(true);
    try {
      const ids = selectedRowKeys.map(String);
      const res = await batchDeleteClientLogEvents(ids);
      setSelectedRowKeys([]);
      if (selected && ids.includes(selected.id)) setSelected(null);
      message.success(`已删除 ${res.deletedCount} 条诊断日志`);
      setRevision((n) => n + 1);
    } catch (err) {
      message.error(err instanceof Error ? err.message : "批量删除日志失败");
    } finally {
      setMutating(false);
    }
  }

  async function handleClearAll() {
    setMutating(true);
    try {
      const res = await clearClientLogEventsApi(category);
      setSelectedRowKeys([]);
      setSelected(null);
      setOffset(0);
      message.success(`已清空 ${categoryLabel} 诊断日志 ${res.deletedCount} 条`);
      setRevision((n) => n + 1);
    } catch (err) {
      message.error(err instanceof Error ? err.message : "清空日志失败");
    } finally {
      setMutating(false);
    }
  }

  const levelOptions = category === "network"
    ? [
      { label: "INFO", value: "INFO" },
      { label: "ERROR", value: "ERROR" },
    ]
    : [
      { label: "INFO", value: "INFO" },
      { label: "WARN", value: "WARN" },
      { label: "ERROR", value: "ERROR" },
      { label: "FATAL", value: "FATAL" },
    ];

  const columns: ColumnsType<ClientLogEventItem> = [
    {
      title: "时间",
      dataIndex: "occurred_at",
      width: 170,
      render: (val: number) => dayjs(val).format("YYYY-MM-DD HH:mm:ss"),
    },
    ...(!category
      ? [{
        title: "分类",
        dataIndex: "category",
        width: 100,
        render: (val: string) => <Tag style={{ marginInlineEnd: 0 }}>{CATEGORY_LABELS[val] ?? val}</Tag>,
      }]
      : []),
    {
      title: "等级",
      dataIndex: "level",
      width: 85,
      render: (val: string) => <Tag color={LEVEL_COLORS[val] ?? "default"}>{val}</Tag>,
    },
    {
      title: "事件",
      dataIndex: "event_name",
      width: 170,
      ellipsis: true,
    },
    {
      title: "平台 / 版本",
      width: 135,
      render: (_, r) => `${r.platform} · ${r.app_version}`,
    },
    {
      title: "设备 ID",
      dataIndex: "device_id",
      width: 135,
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
      width: 135,
      ellipsis: true,
      render: (val: string | null) => val || "-",
    },
    {
      title: "操作",
      width: 96,
      align: "center",
      fixed: "right",
      render: (_, record) => (
        <Space size={4}>
          <Tooltip title="查看详情与链路">
            <Button type="link" size="small" icon={<EyeOutlined />} onClick={() => setSelected(record)} />
          </Tooltip>
          <Popconfirm
            title="确认删除该条诊断日志？"
            description="删除后不可恢复。"
            okText="删除"
            okButtonProps={{ danger: true }}
            onConfirm={() => void handleDeleteSingle(record)}
          >
            <Tooltip title="删除">
              <Button type="link" danger size="small" icon={<DeleteOutlined />} disabled={mutating} />
            </Tooltip>
          </Popconfirm>
        </Space>
      ),
    },
  ];

  return (
    <section className="pisa-panel">
      <div className="pisa-panel-body">
        <div className="flex flex-wrap items-center justify-between gap-3 mb-4">
          <Space wrap>
            <Select
              allowClear
              placeholder="等级"
              style={{ width: 110 }}
              value={level}
              onChange={(v) => { setOffset(0); setLevel(v); }}
              options={levelOptions}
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
              style={{ width: 170 }}
              value={traceIdInput}
              onChange={(e) => setTraceIdInput(e.target.value)}
              onPressEnter={applySearch}
            />
            <Input
              allowClear
              placeholder="设备 ID"
              style={{ width: 150 }}
              value={deviceIdInput}
              onChange={(e) => setDeviceIdInput(e.target.value)}
              onPressEnter={applySearch}
            />
            <Input
              allowClear
              placeholder="事件/消息关键词"
              style={{ width: 170 }}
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
          </Space>

          <Space wrap>
            <Button icon={<DownloadOutlined />} onClick={() => void handleExport()}>
              导出 JSON
            </Button>
            <Popconfirm
              title={`确认删除已选中的 ${selectedRowKeys.length} 条日志？`}
              description="此操作不可恢复，并会写入操作审计日志。"
              okText="确认删除"
              okButtonProps={{ danger: true }}
              disabled={!selectedRowKeys.length || mutating}
              onConfirm={() => void handleBatchDelete()}
            >
              <Button
                danger
                icon={<DeleteOutlined />}
                disabled={!selectedRowKeys.length}
                loading={mutating}
              >
                批量删除{selectedRowKeys.length ? ` (${selectedRowKeys.length})` : ""}
              </Button>
            </Popconfirm>
            <Popconfirm
              title={category ? `确认清空全部「${categoryLabel}」日志？` : "确认清空服务端全部诊断日志？"}
              description="将永久删除该分类下的所有服务端诊断事件（不限时间），此操作不可恢复。"
              okText="确认清空"
              okButtonProps={{ danger: true }}
              disabled={total === 0 || mutating}
              onConfirm={() => void handleClearAll()}
            >
              <Button danger type="primary" icon={<ClearOutlined />} disabled={total === 0} loading={mutating}>
                {category ? `清空${categoryLabel}` : "清空全部"}
              </Button>
            </Popconfirm>
          </Space>
        </div>

        <RawRecordTable
          rawEntity="client-log-event"
          rawActions={(r) => [
            { key: "detail", label: "查看详情", run: () => setSelected(r) },
            { key: "delete", label: "删除该条日志", danger: true, run: () => { void handleDeleteSingle(r); } },
          ]}
          rowKey="id"
          size="middle"
          bordered
          loading={loading}
          columns={columns}
          dataSource={items}
          scroll={{ x: 1080 }}
          rowSelection={{
            selectedRowKeys,
            onChange: (keys) => setSelectedRowKeys(keys),
            preserveSelectedRowKeys: false,
          }}
          pagination={{
            current: Math.floor(offset / limit) + 1,
            pageSize: limit,
            total,
            showSizeChanger: true,
            pageSizeOptions: [20, 50, 100, 200],
            showTotal: (t) => `共 ${t} 条`,
            onChange: (page, size) => {
              setSelectedRowKeys([]);
              setOffset((page - 1) * size);
              setLimit(size);
            },
          }}
        />

        <ClientLogTraceDrawer open={Boolean(selected)} item={selected} onClose={() => setSelected(null)} />
      </div>
    </section>
  );
}
