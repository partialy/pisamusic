import RawRecordTable from "../../components/table/RawRecordTable";
import { useCallback, useEffect, useState } from "react";
import { Button, Input, Select, Space, Tag, message } from "antd";
import type { ColumnsType } from "antd/es/table";
import { ReloadOutlined, SearchOutlined } from "@ant-design/icons";
import dayjs from "dayjs";
import { fetchClientLogBatches } from "../../api/clientLogs";
import type { ClientLogBatchItem } from "../../types/clientLogs";

export default function ClientLogBatchesPage() {
  const [items, setItems] = useState<ClientLogBatchItem[]>([]);
  const [total, setTotal] = useState(0);
  const [offset, setOffset] = useState(0);
  const [limit, setLimit] = useState(50);
  const [loading, setLoading] = useState(false);

  const [platform, setPlatform] = useState<string>();
  const [triggerMode, setTriggerMode] = useState<string>();
  const [deviceIdInput, setDeviceIdInput] = useState("");
  const [appliedDeviceId, setAppliedDeviceId] = useState("");
  const [revision, setRevision] = useState(0);

  const applySearch = useCallback(() => {
    setOffset(0);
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
        setItems(page.list);
        setTotal(page.total);
      })
      .catch((err) => {
        if (active) message.error(err instanceof Error ? err.message : "加载上报记录失败");
      })
      .finally(() => {
        if (active) setLoading(false);
      });
    return () => { active = false; };
  }, [platform, triggerMode, appliedDeviceId, offset, limit, revision]);

  const columns: ColumnsType<ClientLogBatchItem> = [
    { title: "批次 ID", dataIndex: "batch_id", width: 210, ellipsis: true },
    { title: "平台 / 版本", width: 140, render: (_, r) => `${r.platform} · ${r.app_version}` },
    { title: "设备 ID", dataIndex: "device_id", width: 150, ellipsis: true },
    { title: "策略版本", dataIndex: "policy_revision", width: 95, render: (v: number) => `v${v}` },
    {
      title: "触发方式",
      dataIndex: "trigger_mode",
      width: 90,
      render: (v: string) => <Tag color={v === "auto" ? "blue" : "default"}>{v === "auto" ? "自动" : "手动"}</Tag>,
    },
    {
      title: "接收 / 重复 / 拒绝",
      width: 140,
      render: (_, r) => `${r.accepted_count} / ${r.duplicate_count} / ${r.rejected_count}`,
    },
    {
      title: "体积",
      dataIndex: "payload_bytes",
      width: 95,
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
  ];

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
        <div className="pisa-page-actions">
          <Button icon={<ReloadOutlined />} loading={loading} onClick={() => setRevision((n) => n + 1)}>
            刷新
          </Button>
        </div>
      </header>

      <section className="pisa-panel">
        <div className="pisa-panel-body space-y-3">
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
                { label: "自动上报", value: "auto" },
                { label: "手动上报", value: "manual" },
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
          </Space>

          <RawRecordTable
            rawEntity="client-log-batch"
            rowKey="batch_id"
            size="middle"
            bordered
            loading={loading}
            columns={columns}
            dataSource={items}
            scroll={{ x: 1120 }}
            pagination={{
              current: Math.floor(offset / limit) + 1,
              pageSize: limit,
              total,
              showSizeChanger: true,
              pageSizeOptions: [20, 50, 100],
              showTotal: (t) => `共 ${t} 条`,
              onChange: (page, size) => {
                setOffset((page - 1) * size);
                setLimit(size);
              },
            }}
          />
        </div>
      </section>
    </div>
  );
}
