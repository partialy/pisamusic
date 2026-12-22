import RawRecordTable from "../../components/table/RawRecordTable";
import { useCallback, useEffect, useState } from "react";
import {
  Alert,
  Button,
  Form,
  InputNumber,
  Modal,
  Popconfirm,
  Select,
  Skeleton,
  Space,
  Switch,
  Table,
  Tag,
  Typography,
  message,
} from "antd";
import type { ColumnsType } from "antd/es/table";
import { DeleteOutlined, HistoryOutlined, ReloadOutlined, SaveOutlined } from "@ant-design/icons";
import dayjs from "dayjs";
import AdminTabbedPage from "../../components/system/AdminTabbedPage";
import {
  clearClientLogEventsApi,
  executeClientLogCleanup,
  fetchClientLogAudits,
  fetchClientLoggingPolicy,
  fetchClientLoggingPolicyHistory,
  previewClientLogCleanup,
  rollbackClientLoggingPolicy,
  saveClientLoggingPolicy,
} from "../../api/clientLogs";
import { MODAL_WIDTH } from "../../constants/theme";
import { ModalTitle } from "../../components/ui/ModalTitle";
import type {
  ClientLogAuditItem,
  ClientLogCategory,
  ClientLogLevel,
  ClientLogModulePolicy,
  ClientLoggingPolicy,
  ClientLoggingPolicyHistoryItem,
} from "../../types/clientLogs";

const CATEGORY_ORDER: ClientLogCategory[] = ["network", "crash", "playback", "download"];

const CATEGORY_LABELS: Record<ClientLogCategory, string> = {
  playback: "播放错误",
  download: "下载错误",
  search: "搜索",
  network: "网络请求",
  source_match: "换源",
  crash: "代码报错",
  system: "系统",
  webview: "WebView",
};

const LEVEL_OPTIONS: Array<{ label: ClientLogLevel; value: ClientLogLevel }> = [
  { label: "INFO", value: "INFO" },
  { label: "WARN", value: "WARN" },
  { label: "ERROR", value: "ERROR" },
  { label: "FATAL", value: "FATAL" },
];

export default function ClientLogConfigPage() {
  const [policy, setPolicy] = useState<ClientLoggingPolicy>();
  const [loading, setLoading] = useState(false);
  const [saving, setSaving] = useState(false);
  const [historyOpen, setHistoryOpen] = useState(false);
  const [history, setHistory] = useState<ClientLoggingPolicyHistoryItem[]>([]);

  // 清理与审计
  const [cleanupCategory, setCleanupCategory] = useState<ClientLogCategory>();
  const [cleanupDays, setCleanupDays] = useState(30);
  const [previewCount, setPreviewCount] = useState<number | null>(null);
  const [audits, setAudits] = useState<ClientLogAuditItem[]>([]);
  const [auditTotal, setAuditTotal] = useState(0);
  const [auditOffset, setAuditOffset] = useState(0);

  const loadPolicy = useCallback(async () => {
    setLoading(true);
    try {
      setPolicy(await fetchClientLoggingPolicy());
    } catch (err) {
      message.error(err instanceof Error ? err.message : "加载日志策略失败");
    } finally {
      setLoading(false);
    }
  }, []);

  const loadAudits = useCallback(async () => {
    try {
      const page = await fetchClientLogAudits(auditOffset, 20);
      setAudits(page.list);
      setAuditTotal(page.total);
    } catch {
      // 忽略首次加载错误
    }
  }, [auditOffset]);

  useEffect(() => {
    void loadPolicy();
  }, [loadPolicy]);

  useEffect(() => {
    void loadAudits();
  }, [loadAudits]);

  async function handleSave() {
    if (!policy) return;
    setSaving(true);
    try {
      const saved = await saveClientLoggingPolicy(policy);
      setPolicy(saved);
      message.success(`已保存并发布日志策略 revision=${saved.revision}`);
      void loadAudits();
    } catch (err) {
      message.error(err instanceof Error ? err.message : "保存失败");
    } finally {
      setSaving(false);
    }
  }

  async function openHistory() {
    setHistoryOpen(true);
    try {
      setHistory(await fetchClientLoggingPolicyHistory());
    } catch (err) {
      message.error(err instanceof Error ? err.message : "加载历史策略失败");
    }
  }

  async function handleRollback(rev: number) {
    try {
      const saved = await rollbackClientLoggingPolicy(rev);
      setPolicy(saved);
      setHistoryOpen(false);
      message.success(`已回滚并发布新版本 revision=${saved.revision}`);
      void loadAudits();
    } catch (err) {
      message.error(err instanceof Error ? err.message : "回滚失败");
    }
  }

  function updateModule(cat: ClientLogCategory, patch: Partial<ClientLogModulePolicy>) {
    if (!policy) return;
    setPolicy({
      ...policy,
      modules: {
        ...policy.modules,
        [cat]: { ...policy.modules[cat], ...patch },
      },
    });
  }

  const moduleColumns: ColumnsType<{ category: ClientLogCategory; config: ClientLogModulePolicy }> = [
    {
      title: "模块",
      width: 110,
      render: (_, r) => <Typography.Text strong>{CATEGORY_LABELS[r.category]}</Typography.Text>,
    },
    {
      title: "本地采集",
      width: 85,
      render: (_, r) => (
        <Switch size="small" checked={r.config.enabled} onChange={(v) => updateModule(r.category, { enabled: v })} />
      ),
    },
    {
      title: "采集等级",
      width: 110,
      render: (_, r) => (
        <Select
          size="small"
          value={r.config.captureMinLevel}
          options={r.category === "network" ? LEVEL_OPTIONS.filter(({ value }) => value === "INFO" || value === "ERROR") : LEVEL_OPTIONS}
          onChange={(v) => updateModule(r.category, { captureMinLevel: v })}
        />
      ),
    },
    {
      title: "手动上报",
      width: 85,
      render: (_, r) => (
        <Switch
          size="small"
          checked={r.config.manualUploadEnabled}
          onChange={(v) => updateModule(r.category, { manualUploadEnabled: v })}
        />
      ),
    },
    {
      title: "自动上报",
      width: 85,
      render: (_, r) => (
        <Switch
          size="small"
          checked={r.config.autoUploadEnabled}
          onChange={(v) => updateModule(r.category, { autoUploadEnabled: v })}
        />
      ),
    },
    {
      title: "自动等级",
      width: 110,
      render: (_, r) => (
        <Select
          size="small"
          value={r.config.autoUploadMinLevel}
          options={LEVEL_OPTIONS}
          onChange={(v) => updateModule(r.category, { autoUploadMinLevel: v })}
        />
      ),
    },
    {
      title: "本地保留(天)",
      width: 110,
      render: (_, r) => (
        <InputNumber
          size="small"
          min={1}
          max={90}
          value={r.config.localRetentionDays}
          onChange={(v) => updateModule(r.category, { localRetentionDays: Number(v ?? 7) })}
        />
      ),
    },
    {
      title: "服务端保留(天)",
      width: 115,
      render: (_, r) => (
        <InputNumber
          size="small"
          min={1}
          max={365}
          value={r.config.serverRetentionDays}
          onChange={(v) => updateModule(r.category, { serverRetentionDays: Number(v ?? 30) })}
        />
      ),
    },
    {
      title: "最终生效预览",
      width: 150,
      render: (_, r) => {
        const autoActive = Boolean(policy?.enabled && policy?.autoUploadEnabled && r.config.enabled && r.config.autoUploadEnabled);
        return <Tag color={autoActive ? "blue" : "default"}>{autoActive ? `自动(${r.config.autoUploadMinLevel}+)` : "仅本地/手动"}</Tag>;
      },
    },
  ];

  const basicTab = policy ? (
    <section className="pisa-panel">
      <div className="pisa-panel-head">
        <div className="flex items-center gap-2 flex-wrap">
          <h2 className="pisa-panel-title">基础采集与上报策略</h2>
          <Tag color="blue" style={{ marginInlineEnd: 0 }}>版本 v{policy.revision}</Tag>
        </div>
        <Space size={8} wrap>
          <Button icon={<HistoryOutlined />} onClick={() => void openHistory()}>历史策略</Button>
          <Button type="primary" icon={<SaveOutlined />} loading={saving} onClick={() => void handleSave()}>
            保存并发布
          </Button>
        </Space>
      </div>
      <div className="pisa-panel-body">
      <Alert
        type={policy.autoUploadEnabled ? "info" : "warning"}
        showIcon
        className="mb-4"
        message={policy.autoUploadEnabled ? "全局自动上报已开启（仅已登录用户按模块策略执行）" : "全局自动上报当前关闭，客户端仅在本地采集或手动上报"}
      />
      <Form layout="vertical" className="max-w-3xl">
        <Space size="large" wrap>
          <Form.Item label="客户端日志总开关">
            <Switch checked={policy.enabled} onChange={(v) => setPolicy({ ...policy, enabled: v })} />
          </Form.Item>
          <Form.Item label="允许手动上报">
            <Switch checked={policy.manualUploadEnabled} onChange={(v) => setPolicy({ ...policy, manualUploadEnabled: v })} />
          </Form.Item>
          <Form.Item label="自动上报总开关">
            <Switch checked={policy.autoUploadEnabled} onChange={(v) => setPolicy({ ...policy, autoUploadEnabled: v })} />
          </Form.Item>
          <Form.Item label="仅非低电量时自动上报">
            <Switch
              checked={policy.upload.requireBatteryNotLow}
              onChange={(v) => setPolicy({ ...policy, upload: { ...policy.upload, requireBatteryNotLow: v } })}
            />
          </Form.Item>
        </Space>

        <Space size="middle" wrap>
          <Form.Item label="上报模式">
            <Select
              style={{ width: 180 }}
              value={policy.upload.mode}
              onChange={(v) => setPolicy({ ...policy, upload: { ...policy.upload, mode: v } })}
              options={[
                { label: "异常触发 + 定时补偿", value: "error_and_periodic" },
                { label: "仅异常触发", value: "error_only" },
                { label: "仅定时批量", value: "periodic" },
              ]}
            />
          </Form.Item>
          <Form.Item label="定时周期（分钟）">
            <InputNumber
              min={15}
              max={1440}
              value={policy.upload.intervalMinutes}
              onChange={(v) => setPolicy({ ...policy, upload: { ...policy.upload, intervalMinutes: Number(v ?? 60) } })}
            />
          </Form.Item>
          <Form.Item label="网络条件">
            <Select
              style={{ width: 140 }}
              value={policy.upload.network}
              onChange={(v) => setPolicy({ ...policy, upload: { ...policy.upload, network: v } })}
              options={[
                { label: "仅 Wi-Fi", value: "wifi_only" },
                { label: "任意网络", value: "any" },
              ]}
            />
          </Form.Item>
          <Form.Item label="客户端软上限 (MiB)">
            <InputNumber
              min={10}
              max={50}
              value={policy.localStorage.softLimitMiB}
              onChange={(v) => setPolicy({ ...policy, localStorage: { ...policy.localStorage, softLimitMiB: Number(v ?? 50) } })}
            />
          </Form.Item>
          <Form.Item label="每日设备上报上限 (条)">
            <InputNumber
              min={10}
              max={5000}
              value={policy.upload.dailyMaxEvents}
              onChange={(v) => setPolicy({ ...policy, upload: { ...policy.upload, dailyMaxEvents: Number(v ?? 500) } })}
            />
          </Form.Item>
        </Space>
      </Form>
      </div>
    </section>
  ) : loading ? (
    <section className="pisa-panel"><div className="pisa-panel-body"><Skeleton active paragraph={{ rows: 6 }} /></div></section>
  ) : null;

  const modulesTab = policy ? (
    <section className="pisa-panel">
      <div className="pisa-panel-head">
        <h2 className="pisa-panel-title">模块级策略</h2>
        <Button type="primary" icon={<SaveOutlined />} loading={saving} onClick={() => void handleSave()}>
          保存并发布
        </Button>
      </div>
      <div className="pisa-panel-body">
      <Table
        rowKey="category"
        size="middle"
        bordered
        pagination={false}
        columns={moduleColumns}
        dataSource={CATEGORY_ORDER.map((category) => ({ category, config: policy.modules[category] }))}
        scroll={{ x: 960 }}
      />
      </div>
    </section>
  ) : loading ? (
    <section className="pisa-panel"><div className="pisa-panel-body"><Skeleton active paragraph={{ rows: 6 }} /></div></section>
  ) : null;

  const cleanupTab = (
    <div className="space-y-4">
      <section className="pisa-panel">
        <div className="pisa-panel-head"><h2 className="pisa-panel-title">服务端历史日志清理</h2></div>
        <div className="pisa-panel-body">
        <Space wrap>
          <Select
            allowClear
            placeholder="全部分类"
            style={{ width: 140 }}
            value={cleanupCategory}
            onChange={(v) => { setCleanupCategory(v); setPreviewCount(null); }}
            options={CATEGORY_ORDER.map((c) => ({ label: CATEGORY_LABELS[c], value: c }))}
          />
          <span>清理早于</span>
          <InputNumber min={1} max={365} value={cleanupDays} onChange={(v) => { setCleanupDays(Number(v ?? 30)); setPreviewCount(null); }} />
          <span>天前的服务端事件</span>
          <Button
            onClick={() => void previewClientLogCleanup({ category: cleanupCategory, olderThanDays: cleanupDays }).then((r) => setPreviewCount(r.count))}
          >
            预览待删数量
          </Button>
          {previewCount !== null ? <Tag color="orange">预计清理 {previewCount} 条</Tag> : null}
          <Popconfirm
            title="确认清理服务端历史日志？"
            description="此操作不可恢复，并会写入管理员审计日志。"
            onConfirm={() => void executeClientLogCleanup({ category: cleanupCategory, olderThanDays: cleanupDays }).then((r) => {
              message.success(`已清理 ${r.deletedCount} 条服务端日志`);
              setPreviewCount(null);
              void loadAudits();
            })}
          >
            <Button danger icon={<DeleteOutlined />}>按天数清理</Button>
          </Popconfirm>
          <Popconfirm
            title={cleanupCategory ? `确认清空全部「${CATEGORY_LABELS[cleanupCategory]}」日志？` : "确认清空服务端全部诊断日志？"}
            description="不限时间，将立即删除所选范围的全部诊断日志，此操作不可恢复。"
            okText="确认清空"
            okButtonProps={{ danger: true }}
            onConfirm={() => void clearClientLogEventsApi(cleanupCategory).then((r) => {
              message.success(`已清空 ${r.deletedCount} 条服务端日志`);
              setPreviewCount(null);
              void loadAudits();
            })}
          >
            <Button danger type="primary" icon={<DeleteOutlined />}>
              {cleanupCategory ? `清空${CATEGORY_LABELS[cleanupCategory]}` : "全量清空"}
            </Button>
          </Popconfirm>
        </Space>
        </div>
      </section>

      <section className="pisa-panel">
        <div className="pisa-panel-head">
          <h2 className="pisa-panel-title">操作审计记录</h2>
          <Button icon={<ReloadOutlined />} onClick={() => void loadAudits()}>刷新</Button>
        </div>
        <div className="pisa-panel-body">
        <RawRecordTable rawEntity="client-log-audit"
          rowKey="id"
          size="middle"
          bordered
          dataSource={audits}
          columns={[
            { title: "时间", dataIndex: "created_at", width: 170, render: (v: number) => dayjs(v).format("YYYY-MM-DD HH:mm:ss") },
            { title: "管理员", dataIndex: "admin_username", width: 120 },
            { title: "动作", dataIndex: "action", width: 140 },
            { title: "摘要", dataIndex: "summary" },
          ]}
          pagination={{
            current: Math.floor(auditOffset / 20) + 1,
            pageSize: 20,
            total: auditTotal,
            onChange: (p) => setAuditOffset((p - 1) * 20),
          }}
        />
        </div>
      </section>
    </div>
  );

  return (
    <>
      <AdminTabbedPage
        route="clientLogConfig"
        title="日志配置"
        description="管理客户端采集开关、模块级自动上报策略及服务端清理规则。"
        content={{
          basic: basicTab,
          modules: modulesTab,
          cleanup: cleanupTab,
        }}
      />

      <Modal
        title={<ModalTitle title="历史策略版本" />}
        open={historyOpen}
        width={MODAL_WIDTH.md}
        footer={null}
        onCancel={() => setHistoryOpen(false)}
      >
        <Table
          rowKey="revision"
          size="small"
          bordered
          dataSource={history}
          pagination={false}
          columns={[
            { title: "版本", dataIndex: "revision", width: 80, render: (r: number) => `v${r}` },
            { title: "发布时间", dataIndex: "savedAt", width: 170, render: (t: number) => dayjs(t).format("YYYY-MM-DD HH:mm:ss") },
            { title: "操作者", dataIndex: "savedBy", width: 110 },
            {
              title: "操作",
              width: 100,
              render: (_, record) => (
                <Popconfirm title={`确认回滚到 v${record.revision} 并发布新版本？`} onConfirm={() => void handleRollback(record.revision)}>
                  <Button type="link" size="small">回滚此版本</Button>
                </Popconfirm>
              ),
            },
          ]}
        />
      </Modal>
    </>
  );
}
