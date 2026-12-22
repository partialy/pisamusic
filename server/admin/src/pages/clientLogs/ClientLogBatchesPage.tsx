import RawRecordTable from "../../components/table/RawRecordTable";
import { useCallback, useEffect, useState, type Key } from "react";
import { Button, Input, Popconfirm, Select, Space, Tag, Tooltip, message } from "antd";
import type { ColumnsType } from "antd/es/table";
import { ClearOutlined, DeleteOutlined, ReloadOutlined, SearchOutlined } from "@ant-design/icons";
import dayjs from "dayjs";
import {
  batchDeleteClientLogBatches,
  clearClientLogBatchesApi,
  deleteClientLogBatch,
  fetchClientLogBatches,
} from "../../api/clientLogs";
import type { ClientLogBatchItem } from "../../types/clientLogs";

type Props = {
  embedded?: boolean;
};

export default function ClientLogBatchesPage({ embedded = false }: Props) {
  const [items, setItems] = useState<ClientLogBatchItem[]>([]);
  const [total, setTotal] = useState(0);
  const [offset, setOffset] = useState(0);
  const [limit, setLimit] = useState(50);
  const [loading, setLoading] = useState(false);
  const [mutating, setMutating] = useState(false);

  const [platform, setPlatform] = useState<string>();
  const [triggerMode, setTriggerMode] = useState<string>();
  const [deviceIdInput, setDeviceIdInput] = useState("");
  const [appliedDeviceId, setAppliedDeviceId] = useState("");
  const [revision, setRevision] = useState(0);
  const [selectedRowKeys, setSelectedRowKeys] = useState<Key[]>([]);

  const applySearch = useCallback(() => {
    setOffset(0);
    setSelectedRowKeys([]);
    setAppliedDeviceId(deviceIdInput.trim());
    setRevision((n) => n + 1);
  }, [deviceIdInput]);

  useEffect(() => {
    let active = true;
    setLoading(true);
    void fetchClientLogBatches({
      platform,
      triggerMode,
      deviceId: appliedDeviceId || undefined,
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
          const validIds = new Set(page.list.map((r) => r.batch_id));
          return prev.filter((k) => validIds.has(String(k)));
        });
      })
      .catch((err) => {
        if (active) message.error(err instanceof Error ? err.message : "加载上报记录失败");
      })
      .finally(() => {
        if (active) setLoading(false);
      });
    return () => { active = false; };
  }, [platform, triggerMode, appliedDeviceId, offset, limit, revision]);

  async function handleDeleteSingle(record: ClientLogBatchItem) {
    setMutating(true);
    try {
      await deleteClientLogBatch(record.batch_id);
      setSelectedRowKeys((prev) => prev.filter((k) => k !== record.batch_id));
      message.success("已删除该条上报记录");
      setRevision((n) => n + 1);
    } catch (err) {
      message.error(err instanceof Error ? err.message : "删除上报记录失败");
    } finally {
      setMutating(false);
    }
  }

  async function handleBatchDelete() {
    if (!selectedRowKeys.length) return;
    setMutating(true);
    try {
      const res = await batchDeleteClientLogBatches(selectedRowKeys.map(String));
      setSelectedRowKeys([]);
      message.success(`已删除 ${res.deletedCount} 条上报记录`);
      setRevision((n) => n + 1);
    } catch (err) {
      message.error(err instanceof Error ? err.message : "批量删除上报记录失败");
    } finally {
      setMutating(false);
    }
  }

  async function handleClearAll() {
    setMutating(true);
    try {
      const res = await clearClientLogBatchesApi();
      setSelectedRowKeys([]);
      setOffset(0);
      message.success(`已清空 ${res.deletedCount} 条上报记录`);
      setRevision((n) => n + 1);
    } catch (err) {
      message.error(err instanceof Error ? err.message : "清空上报记录失败");
    } finally {
      setMutating(false);
    }
  }

  const columns: ColumnsType<ClientLogBatchItem> = [
    { title: "批次 ID", dataIndex: "batch_id", width: 200, ellipsis: true },
    { title: "平台 / 版本", width: 135, render: (_, r) => `${r.platform} · ${r.app_version}` },
    { title: "设备 ID", dataIndex: "device_id", width: 145, ellipsis: true },
    { title: "策略版本", dataIndex: "policy_revision", width: 90, render: (v: number) => `v${v}` },
    {
      title: "触发方式",
      dataIndex: "trigger_mode",
      width: 90,
      render: (v: string) => <Tag color={v === "auto" ? "blue" : "default"}>{v === "auto" ? "自动" : "手动"}</Tag>,
    },
    {
      title: "接收 / 重复 / 拒绝",
      width: 135,
      render: (_, r) => `${r.accepted_count} / ${r.duplicate_count} / ${r.rejected_count}`,
    },
    {
      title: "体积",
      dataIndex: "payload_bytes",
      width: 90,
      render: (b: number) => `${(b / 1024).toFixed(1)} KB`,
    },
    {
      title: "状态",
      dataIndex: "status",
      width: 90,
      render: (s: string) => <Tag color={s === "accepted" ? "green" : "orange"}>{s}</Tag>,
    },
    {
      title: "上报时间",
      dataIndex: "created_at",
      width: 170,
      render: (v: number) => dayjs(v).format("YYYY-MM-DD HH:mm:ss"),
    },
    {
      title: "操作",
      width: 72,
      align: "center",
      fixed: "right",
      render: (_, record) => (
        <Popconfirm
          title="确认删除该条上报记录？"
          description="仅删除批次记录，不影响已入库事件。"
          okText="删除"
          okButtonProps={{ danger: true }}
          onConfirm={() => void handleDeleteSingle(record)}
        >
          <Tooltip title="删除">
            <Button type="link" danger size="small" icon={<DeleteOutlined />} disabled={mutating} />
          </Tooltip>
        </Popconfirm>
      ),
    },
  ];

  const panel = (
    <section className="pisa-panel">
      <div className="pisa-panel-body space-y-3">
        <div className="flex flex-wrap items-center justify-between gap-3">
          <Space wrap>
            <Select
              allowClear
              placeholder="平台"
              style={{ width: 120 }}
              value={platform}
              onChange={(v) => { setOffset(0); setPlatform(v); }}
              options={[
                { label: "Android", value: "android" },
                { label: "PC", value: "desktop" },
              ]}
            />
            <Select
              allowClear
              placeholder="触发方式"
              style={{ width: 120 }}
              value={triggerMode}
              onChange={(v) => { setOffset(0); setTriggerMode(v); }}
              options={[
                { label: "手动", value: "manual" },
                { label: "自动", value: "auto" },
              ]}
            />
            <Input
              allowClear
              placeholder="设备 ID"
              style={{ width: 180 }}
              value={deviceIdInput}
              onChange={(e) => setDeviceIdInput(e.target.value)}
              onPressEnter={applySearch}
            />
            <Button icon={<SearchOutlined />} type="primary" onClick={applySearch}>
              查询
            </Button>
            <Button icon={<ReloadOutlined />} loading={loading} onClick={() => setRevision((n) => n + 1)}>
              刷新
            </Button>
          </Space>

          <Space wrap>
            <Popconfirm
              title={`确认删除已选中的 ${selectedRowKeys.length} 条上报记录？`}
              description="此操作不可恢复，并会写入操作审计日志。"
              okText="确认删除"
              okButtonProps={{ danger: true }}
              disabled={!selectedRowKeys.length || mutating}
              onConfirm={() => void handleBatchDelete()}
            >
              <Button danger icon={<DeleteOutlined />} disabled={!selectedRowKeys.length} loading={mutating}>
                批量删除{selectedRowKeys.length ? ` (${selectedRowKeys.length})` : ""}
              </Button>
            </Popconfirm>
            <Popconfirm
              title="确认清空全部上报批次记录？"
              description="仅清空批次流水，不影响诊断事件表，操作不可恢复。"
              okText="确认清空"
              okButtonProps={{ danger: true }}
              disabled={total === 0 || mutating}
              onConfirm={() => void handleClearAll()}
            >
              <Button danger type="primary" icon={<ClearOutlined />} disabled={total === 0} loading={mutating}>
                清空全部
              </Button>
            </Popconfirm>
          </Space>
        </div>

        <RawRecordTable
          rawEntity="client-log-batch"
          rawActions={(r) => [
            { key: "delete", label: "删除该条记录", danger: true, run: () => { void handleDeleteSingle(r); } },
          ]}
          rowKey="batch_id"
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
      </div>
    </section>
  );

  if (embedded) return panel;

  return (
    <div className="pisa-page">
      <header className="pisa-page-header">
        <div>
          <div className="pisa-page-title-row">
            <h1 className="pisa-page-title">上报记录</h1>
            <Tag style={{ marginInlineEnd: 0 }}>客户端日志</Tag>
          </div>
          <p className="pisa-page-desc">按平台、触发方式与设备查询客户端诊断日志的批量上报历史。</p>
        </div>
      </header>
      {panel}
    </div>
  );
}
