import RawRecordTable from "../components/table/RawRecordTable";
import { useCallback, useEffect, useRef, useState } from "react";
import {
  Alert,
  Button,
  Col,
  DatePicker,
  Form,
  Input,
  InputNumber,
  Modal,
  Radio,
  Row,
  Segmented,
  Select,
  Space,
  Table,
  Tabs,
  Tag,
  Typography,
  message,
} from "antd";
import type { ColumnsType } from "antd/es/table";
import {
  CopyOutlined,
  EditOutlined,
  PlusOutlined,
  ReloadOutlined,
  SearchOutlined,
} from "@ant-design/icons";
import dayjs from "dayjs";
import {
  createRedemptionCodesBatch,
  fetchRedemptionBatches,
  fetchRedemptionLogs,
  renameRedemptionBatch,
  type RedemptionBatchSummary,
  type RedemptionCodeItem,
  type RedemptionLogItem,
  type RedemptionRewardType,
} from "../api/redemptionCodes";
import { fetchTierPolicies } from "../api/songDownloads";
import type { VipTierConfig } from "../types/songDownloads";
import { MODAL_BODY_SCROLL_CLASS, MODAL_WIDTH } from "../constants/theme";
import { useAdminWorkspaceStore } from "../hooks/useAdminWorkspaceStore";
import { useAdminLayout } from "../layouts/AdminLayoutContext";
import { ModalTitle } from "../components/ui/ModalTitle";
import RedemptionCodeTable, {
  DEFAULT_CODE_QUERY,
  renderRedemptionRewardTag,
  type RedemptionCodeQuery,
} from "../components/redemption/RedemptionCodeTable";

const { Text } = Typography;

const DEFAULT_VIEW = {
  activeTab: "codes",
  mode: "batch" as "batch" | "all",
  batchesPage: 1,
  batchKeyword: "",
  batchRewardType: "all",
  selectedBatchId: "",
  pendingBatchId: "",
  logsPage: 1,
  logKeyword: "",
  logUserId: "",
  allQuery: DEFAULT_CODE_QUERY,
  batchQuery: undefined as { batchId: string; query: RedemptionCodeQuery } | undefined,
};

function formatTs(ts: number | null | undefined): string {
  if (!ts || ts <= 0) return "-";
  return dayjs(ts).format("YYYY-MM-DD HH:mm");
}

export default function RedemptionCodesPage() {
  const { registerPageActions, refreshCurrentPage } = useAdminLayout();
  const { snapshot, read, update } = useAdminWorkspaceStore("redemptionCodes", DEFAULT_VIEW);
  const {
    activeTab, mode: viewMode, batchesPage, batchKeyword, batchRewardType, selectedBatchId,
    logsPage, logKeyword, logUserId,
  } = snapshot;
  const [refreshSignal, setRefreshSignal] = useState(0);
  const [batchPane, setBatchPane] = useState<"batches" | "codes">("batches");

  // 左侧：批次聚合列表状态
  const [batches, setBatches] = useState<RedemptionBatchSummary[]>([]);
  const [batchesTotal, setBatchesTotal] = useState(0);
  const [batchesLoading, setBatchesLoading] = useState(false);
  const [batchError, setBatchError] = useState<string>();
  const selectedBatch = batches.find((batch) => batch.batchId === selectedBatchId);
  const batchRequest = useRef(0);
  const logRequest = useRef(0);

  // 批次重命名弹窗
  const [renamingBatch, setRenamingBatch] = useState<RedemptionBatchSummary | null>(null);
  const [renameInput, setRenameInput] = useState("");
  const [renamingSaving, setRenamingSaving] = useState(false);

  // 兑换记录状态
  const [logs, setLogs] = useState<RedemptionLogItem[]>([]);
  const [logsTotal, setLogsTotal] = useState(0);
  const [logsLoading, setLogsLoading] = useState(false);
  const [logError, setLogError] = useState<string>();
  const updateAllQuery = useCallback((allQuery: RedemptionCodeQuery) => { update({ allQuery }); }, [update]);
  const updateBatchQuery = useCallback((query: RedemptionCodeQuery) => {
    if (selectedBatchId) update({ batchQuery: { batchId: selectedBatchId, query } });
  }, [selectedBatchId, update]);

  // 生成弹窗与结果
  const [createOpen, setCreateOpen] = useState(false);
  const [creating, setCreating] = useState(false);
  const [vipTiers, setVipTiers] = useState<VipTierConfig[]>([
    { level: 1, name: "VIP 1档", daily: null, weekly: null, monthly: null, total: null, batchLimit: 100 },
  ]);
  const [generatedResult, setGeneratedResult] = useState<{
    batchId: string;
    batchName: string;
    items: RedemptionCodeItem[];
  } | null>(null);

  const [form] = Form.useForm<{
    mode: "single_batch" | "shared";
    batchName: string;
    count: number;
    prefix: string;
    customCode: string;
    rewardType: RedemptionRewardType;
    rewardAmount: number;
    vipLevel: number;
    maxUses: number;
    expiresAt: dayjs.Dayjs | null;
    remark: string;
  }>();

  const watchMode = Form.useWatch("mode", form) ?? "single_batch";
  const watchRewardType = Form.useWatch("rewardType", form) ?? "extra_downloads";

  const loadBatches = useCallback(async () => {
    const request = ++batchRequest.current;
    setBatchesLoading(true);
    setBatchError(undefined);
    try {
      const data = await fetchRedemptionBatches({
        keyword: batchKeyword.trim() || undefined,
        rewardType: batchRewardType === "all" ? undefined : batchRewardType,
        offset: (batchesPage - 1) * 15,
        limit: 15,
      });
      if (request !== batchRequest.current) return;
      if (batchesPage > 1 && (batchesPage - 1) * 15 >= data.total) {
        update({ batchesPage: Math.max(1, Math.ceil(data.total / 15)) });
        return;
      }
      const current = read();
      const next = data.list.find((batch) => batch.batchId === current.pendingBatchId)
        ?? data.list.find((batch) => batch.batchId === current.selectedBatchId)
        ?? data.list[0];
      setBatches(data.list);
      setBatchesTotal(data.total);
      update({ selectedBatchId: next?.batchId ?? "", pendingBatchId: "" });
    } catch (err) {
      if (request === batchRequest.current) setBatchError(err instanceof Error ? err.message : "加载批次列表失败");
    } finally {
      if (request === batchRequest.current) setBatchesLoading(false);
    }
  }, [batchKeyword, batchRewardType, batchesPage, read, update]);

  const loadLogs = useCallback(async () => {
    const request = ++logRequest.current;
    setLogsLoading(true);
    setLogError(undefined);
    try {
      const data = await fetchRedemptionLogs({
        keyword: logKeyword.trim() || undefined,
        userId: logUserId.trim() || undefined,
        offset: (logsPage - 1) * 20,
        limit: 20,
      });
      if (request !== logRequest.current) return;
      setLogs(data.list);
      setLogsTotal(data.total);
    } catch (err) {
      if (request === logRequest.current) setLogError(err instanceof Error ? err.message : "加载兑换记录失败");
    } finally {
      if (request === logRequest.current) setLogsLoading(false);
    }
  }, [logKeyword, logUserId, logsPage]);

  useEffect(() => {
    if (activeTab === "codes" && viewMode === "batch") void loadBatches();
    return () => { batchRequest.current++; };
  }, [activeTab, loadBatches, viewMode, refreshSignal]);

  useEffect(() => {
    if (activeTab === "logs") void loadLogs();
    return () => { logRequest.current++; };
  }, [activeTab, loadLogs]);

  useEffect(() => {
    registerPageActions({ refresh: () => {
      if (read().activeTab === "logs") return loadLogs();
      setRefreshSignal((value) => value + 1);
    } });
    return () => registerPageActions(null);
  }, [loadLogs, read, registerPageActions]);

  const openCreateModal = () => {
    form.setFieldsValue({
      mode: "single_batch",
      batchName: "",
      count: 10,
      prefix: "PM",
      customCode: "",
      rewardType: "extra_downloads",
      rewardAmount: 20,
      vipLevel: 1,
      maxUses: 100,
      expiresAt: null,
      remark: "",
    });
    setCreateOpen(true);
    fetchTierPolicies()
      .then((res) => {
        if (res.vipTiers.length > 0) setVipTiers(res.vipTiers);
      })
      .catch(() => undefined);
  };

  const handleCreateSubmit = async () => {
    if (creating) return;
    const values = await form.validateFields().catch(() => undefined);
    if (!values) return;
    setCreating(true);
    try {
      const res = await createRedemptionCodesBatch({
        mode: values.mode,
        batchName: values.batchName?.trim() || undefined,
        count: values.mode === "single_batch" ? values.count : 1,
        prefix: values.prefix?.trim() || undefined,
        customCode: values.mode === "shared" ? values.customCode?.trim() || undefined : undefined,
        rewardType: values.rewardType,
        rewardAmount: values.rewardAmount,
        vipLevel: values.rewardType === "vip" ? values.vipLevel : 1,
        maxUses: values.mode === "shared" ? values.maxUses : 1,
        expiresAt: values.expiresAt ? values.expiresAt.valueOf() : null,
        remark: values.remark?.trim() || "",
      });
      message.success(`成功生成 ${res.items.length} 个兑换码`);
      setCreateOpen(false);
      setGeneratedResult(res);
      update({ batchesPage: 1, pendingBatchId: res.batchId });
      setRefreshSignal((s) => s + 1);
    } catch (err) {
      message.error(err instanceof Error ? err.message : "生成兑换码失败");
    } finally {
      setCreating(false);
    }
  };

  const handleRenameSubmit = async () => {
    if (!renamingBatch || renamingSaving) return;
    const clean = renameInput.trim();
    if (!clean) {
      message.warning("请输入批次名称");
      return;
    }
    setRenamingSaving(true);
    try {
      const updated = await renameRedemptionBatch(renamingBatch.batchId, clean);
      message.success("批次名称已更新");
      setRenamingBatch(null);
      setBatches((prev) => prev.map((batch) => batch.batchId === updated.batchId ? { ...batch, batchName: updated.batchName } : batch));
      setRefreshSignal((s) => s + 1);
    } catch (err) {
      message.error(err instanceof Error ? err.message : "重命名失败");
    } finally {
      setRenamingSaving(false);
    }
  };

  const handleCopyText = async (text: string, tip: string) => {
    try {
      await navigator.clipboard.writeText(text);
      message.success(tip);
    } catch {
      message.error("复制失败，请手动复制");
    }
  };

  const handleLocateBatch = (batchId: string) => {
    update({ batchKeyword: batchId, batchesPage: 1, pendingBatchId: batchId, mode: "batch" });
    setBatchPane("codes");
  };

  const selectBatch = (batchId: string) => {
    update({ selectedBatchId: batchId });
    setBatchPane("codes");
  };

  const batchColumns: ColumnsType<RedemptionBatchSummary> = [
    {
      title: "批次名称 / 奖励",
      render: (_v, row) => (
        <div className="space-y-1">
          <div className="flex items-center justify-between gap-1">
            <span className="font-semibold text-sm pisa-text-primary truncate max-w-[180px]">
              {row.batchName || `未命名批次 (${row.batchId.slice(0, 6)})`}
            </span>
            <Button
              size="small"
              type="text"
              aria-label="修改批次名称"
              icon={<EditOutlined />}
              onClick={(e) => {
                e.stopPropagation();
                setRenamingBatch(row);
                setRenameInput(row.batchName);
              }}
            />
          </div>
          <div className="flex flex-wrap items-center gap-1">
            {renderRedemptionRewardTag(row.rewardType, row.rewardAmount, row.vipLevel)}
            <Tag color={row.isSharedMode ? "purple" : "blue"} className="!mr-0">
              {row.isSharedMode ? "通用码" : `${row.totalCount} 码`}
            </Tag>
          </div>
          <div className="text-[11px] pisa-text-secondary">
            核销 {row.totalUsedCount}/{row.totalMaxUses} 次 · 启用 {row.enabledCount}/{row.totalCount} ·{" "}
            {formatTs(row.createdAt)}
          </div>
        </div>
      ),
    },
  ];

  const logColumns: ColumnsType<RedemptionLogItem> = [
    {
      title: "兑换码",
      dataIndex: "code",
      width: 180,
      render: (code: string) => <Text code>{code}</Text>,
    },
    {
      title: "用户",
      render: (_v, row) => (
        <div>
          <div className="text-sm font-medium text-slate-800">{row.username || row.userId}</div>
          <div className="text-xs text-slate-400">{row.userEmail || row.userId}</div>
        </div>
      ),
    },
    {
      title: "兑换奖励",
      width: 170,
      render: (_v, row) => renderRedemptionRewardTag(row.rewardType, row.rewardAmount, row.vipLevel),
    },
    {
      title: "兑换时间",
      width: 160,
      render: (_v, row) => <span className="text-xs text-slate-500">{formatTs(row.createdAt)}</span>,
    },
  ];

  // 若在左侧批次搜索框输入了类似兑换码的关键词（不含空格且 >=4 位），自动同步给右侧便于直查定位
  const looksLikeCodeQuery = batchKeyword.trim().length >= 4 && !/\s/.test(batchKeyword.trim())
    ? batchKeyword.trim()
    : "";

  return (
    <div className="pisa-page">
      <header className="pisa-page-header">
        <div>
          <h1 className="pisa-page-title">兑换码管理</h1>
          <p className="pisa-page-desc">生成和管理兑换码，查询兑换记录。</p>
        </div>
        <div className="pisa-page-actions">
          <Button icon={<ReloadOutlined />} onClick={refreshCurrentPage}>刷新</Button>
          {activeTab === "codes" && (
            <Button type="primary" icon={<PlusOutlined />} onClick={openCreateModal}>生成兑换码</Button>
          )}
        </div>
      </header>
        <Tabs
          activeKey={activeTab}
          onChange={(activeTab) => update({ activeTab })}
          items={[
            {
              key: "codes",
              label: "兑换码",
              children: (
                <div className="space-y-4">
                  <div className="flex flex-wrap items-center justify-between gap-2">
                    <Segmented<"batch" | "all">
                      aria-label="兑换码查看方式"
                      value={viewMode}
                      onChange={(mode) => update({ mode })}
                      options={[
                        { label: "按批次管理", value: "batch" },
                        { label: "全部兑换码", value: "all" },
                      ]}
                    />
                  </div>

                  {viewMode === "batch" ? (
                    <>
                    <Segmented<"batches" | "codes">
                      className="lg:!hidden"
                      aria-label="批次管理视图"
                      value={batchPane}
                      onChange={setBatchPane}
                      options={[{ label: "批次列表", value: "batches" }, { label: "批次兑换码", value: "codes" }]}
                    />
                    <Row gutter={[16, 16]}>
                      <Col xs={24} lg={9} xl={8} className={batchPane === "batches" ? "" : "!hidden lg:!block"}>
                        <section className="pisa-panel">
                          <div className="pisa-panel-head"><h2 className="pisa-panel-title">批次</h2></div>
                          <div className="pisa-panel-body space-y-3">
                          <div className="flex flex-wrap items-center gap-2">
                            <Input
                              allowClear
                              placeholder="搜批次名 / 兑换码定位批次 / 备注"
                              prefix={<SearchOutlined />}
                              value={batchKeyword}
                              onChange={(e) => update({ batchesPage: 1, batchKeyword: e.target.value })}
                              className="flex-1 min-w-[180px]"
                            />
                            <Select
                              value={batchRewardType}
                              aria-label="批次奖励"
                              onChange={(batchRewardType) => update({ batchesPage: 1, batchRewardType })}
                              className="w-28"
                              options={[
                                { value: "all", label: "全部奖励" },
                                { value: "extra_downloads", label: "额外次数" },
                                { value: "vip", label: "VIP 时长" },
                              ]}
                            />
                            <Button
                              icon={<ReloadOutlined />}
                              aria-label="刷新批次"
                              loading={batchesLoading}
                              onClick={() => void loadBatches()}
                            />
                          </div>

                          {batchError && <Alert type="error" showIcon message={batchError} action={<Button size="small" onClick={() => void loadBatches()}>重试</Button>} />}
                          <Table
                            rowKey="batchId"
                            size="small"
                            bordered
                            showHeader={false}
                            loading={batchesLoading}
                            columns={batchColumns}
                            dataSource={batches}
                            onRow={(record) => ({
                              tabIndex: 0,
                              "aria-selected": selectedBatchId === record.batchId,
                              onClick: () => selectBatch(record.batchId),
                              onKeyDown: (event) => {
                                if (event.target === event.currentTarget && ["Enter", " "].includes(event.key)) {
                                  event.preventDefault();
                                  selectBatch(record.batchId);
                                }
                              },
                              className: selectedBatchId === record.batchId ? "cursor-pointer bg-[var(--pisa-shell-accent-bg)]" : "cursor-pointer",
                            })}
                            pagination={{
                              current: batchesPage,
                              pageSize: 15,
                              total: batchesTotal,
                              size: "small",
                              onChange: (batchesPage) => update({ batchesPage }),
                              showSizeChanger: false,
                              showTotal: (t) => `${t} 批`,
                            }}
                          />
                          </div>
                        </section>
                      </Col>

                      <Col xs={24} lg={15} xl={16} className={batchPane === "codes" ? "" : "!hidden lg:!block"}>
                        <RedemptionCodeTable
                          key={selectedBatch?.batchId ?? "empty-batch"}
                          mode="batch"
                          batch={selectedBatch}
                          externalSearchKeyword={selectedBatch && batchKeyword.trim() !== selectedBatch.batchId ? looksLikeCodeQuery : ""}
                          query={snapshot.batchQuery?.batchId === selectedBatchId ? snapshot.batchQuery.query : DEFAULT_CODE_QUERY}
                          onQueryChange={updateBatchQuery}
                          refreshSignal={refreshSignal}
                          onDataMutated={() => setRefreshSignal((s) => s + 1)}
                          onOpenRenameBatch={(b) => {
                            setRenamingBatch(b);
                            setRenameInput(b.batchName);
                          }}
                        />
                      </Col>
                    </Row>
                    </>
                  ) : (
                    <RedemptionCodeTable
                      mode="all"
                      query={snapshot.allQuery}
                      onQueryChange={updateAllQuery}
                      refreshSignal={refreshSignal}
                      onDataMutated={() => setRefreshSignal((s) => s + 1)}
                      onLocateBatch={handleLocateBatch}
                    />
                  )}
                </div>
              ),
            },
            {
              key: "logs",
              label: "兑换记录",
              children: (
                <section className="pisa-panel">
                  <div className="pisa-panel-body space-y-3">
                  <div className="pisa-toolbar-filters">
                    <Input
                      allowClear
                      placeholder="搜索兑换码 / 用户名 / 邮箱"
                      prefix={<SearchOutlined />}
                      value={logKeyword}
                      onChange={(e) => update({ logsPage: 1, logKeyword: e.target.value })}
                      className="w-64"
                    />
                    <Input
                      allowClear
                      placeholder="按用户 ID 精确过滤"
                      value={logUserId}
                      onChange={(e) => update({ logsPage: 1, logUserId: e.target.value })}
                      className="w-52"
                    />
                    <Button icon={<ReloadOutlined />} loading={logsLoading} onClick={() => void loadLogs()}>
                      刷新
                    </Button>
                  </div>
                  {logError && <Alert type="error" showIcon message={logError} action={<Button size="small" onClick={() => void loadLogs()}>重试</Button>} />}
                  <RawRecordTable rawEntity="redemption-log"
                    rowKey="id"
                    size="middle"
                    bordered
                    loading={logsLoading}
                    columns={logColumns}
                    dataSource={logs}
                    scroll={{ x: 760 }}
                    pagination={{
                      current: logsPage,
                      pageSize: 20,
                      total: logsTotal,
                      onChange: (logsPage) => update({ logsPage }),
                      showTotal: (t) => `共 ${t} 条`,
                    }}
                  />
                  </div>
                </section>
              ),
            },
          ]}
        />

      <Modal
        open={createOpen}
        centered
        destroyOnClose
        title={<ModalTitle icon={<PlusOutlined className="text-blue-500" />} title="生成兑换码" />}
        onCancel={() => setCreateOpen(false)}
        onOk={() => void handleCreateSubmit()}
        confirmLoading={creating}
        maskClosable={!creating}
        closable={!creating}
        keyboard={!creating}
        cancelButtonProps={{ disabled: creating }}
        classNames={{ body: MODAL_BODY_SCROLL_CLASS }}
        okText="立即生成"
        cancelText="取消"
        width={MODAL_WIDTH.md}
      >
        <Form form={form} layout="vertical" className="pt-2">
          <Form.Item name="batchName" label="批次名称（强烈建议填写，方便后续按批查找）">
            <Input maxLength={80} placeholder="如：开服福利 / 群活动补发" />
          </Form.Item>

          <Form.Item name="mode" label="生成模式">
            <Radio.Group optionType="button" buttonStyle="solid">
              <Radio.Button value="single_batch">批量唯一码（一码一用）</Radio.Button>
              <Radio.Button value="shared">通用口令码（多人可领，每人限 1 次）</Radio.Button>
            </Radio.Group>
          </Form.Item>

          {watchMode === "single_batch" ? (
            <div className="grid grid-cols-2 gap-3">
              <Form.Item
                name="count"
                label="生成数量"
                rules={[{ required: true, message: "请输入数量" }]}
              >
                <InputNumber min={1} max={500} precision={0} className="w-full" />
              </Form.Item>
              <Form.Item name="prefix" label="兑换码前缀（可选）">
                <Input maxLength={12} placeholder="如 PM" />
              </Form.Item>
            </div>
          ) : (
            <div className="grid grid-cols-2 gap-3">
              <Form.Item
                name="customCode"
                label="自定义兑换码"
                rules={[{ required: true, message: "请输入自定义口令码" }]}
              >
                <Input maxLength={32} placeholder="如 PISAVIP2026" />
              </Form.Item>
              <Form.Item
                name="maxUses"
                label="总可兑换次数上限"
                rules={[{ required: true, message: "请输入上限" }]}
              >
                <InputNumber min={1} max={10000000} precision={0} className="w-full" />
              </Form.Item>
            </div>
          )}

          <Form.Item name="rewardType" label="奖励类型">
            <Radio.Group>
              <Radio value="extra_downloads">额外下载次数（永久有效）</Radio>
              <Radio value="vip">VIP 时长（叠加大/升档）</Radio>
            </Radio.Group>
          </Form.Item>

          <div className="grid grid-cols-2 gap-3">
            <Form.Item
              name="rewardAmount"
              label={watchRewardType === "vip" ? "赠送 VIP 天数" : "赠送下载次数"}
              rules={[{ required: true, message: "请输入数值" }]}
            >
              <InputNumber
                min={1}
                max={watchRewardType === "vip" ? 36500 : 1000000}
                precision={0}
                addonAfter={watchRewardType === "vip" ? "天" : "次"}
                className="w-full"
              />
            </Form.Item>

            {watchRewardType === "vip" && (
              <Form.Item
                name="vipLevel"
                label="赋予 VIP 档位（隐藏）"
                rules={[{ required: true, message: "请选择档位" }]}
              >
                <Select
                  options={vipTiers.map((t) => ({
                    value: t.level,
                    label: `Lv${t.level} · ${t.name}`,
                  }))}
                />
              </Form.Item>
            )}
          </div>

          <Form.Item name="expiresAt" label="兑换码截止时间（留空则不过期）">
            <DatePicker showTime className="w-full" placeholder="选择过期时间（可选）" />
          </Form.Item>

          <Form.Item name="remark" label="备注说明" className="!mb-0">
            <Input maxLength={120} placeholder="补充说明（可选）" />
          </Form.Item>
        </Form>
      </Modal>

      <Modal
        open={Boolean(renamingBatch)}
        centered
        destroyOnClose
        title={<ModalTitle icon={<EditOutlined className="text-blue-500" />} title="修改批次名称" />}
        onCancel={() => setRenamingBatch(null)}
        onOk={() => void handleRenameSubmit()}
        confirmLoading={renamingSaving}
        okText="保存"
        cancelText="取消"
        width={MODAL_WIDTH.sm}
      >
        <div className="space-y-2 pt-2">
          <div className="text-xs text-slate-400 font-mono">
            批次 ID: {renamingBatch?.batchId}
          </div>
          <Input
            maxLength={80}
            value={renameInput}
            onChange={(e) => setRenameInput(e.target.value)}
            placeholder="请输入新的批次名称，如：开服福利"
            onPressEnter={() => void handleRenameSubmit()}
          />
        </div>
      </Modal>

      <Modal
        open={Boolean(generatedResult)}
        centered
        destroyOnClose
        width={MODAL_WIDTH.md}
        title={
          <ModalTitle
            icon={<CopyOutlined className="text-emerald-500" />}
            title={`已生成 ${generatedResult?.items.length ?? 0} 个兑换码${
              generatedResult?.batchName ? `（${generatedResult.batchName}）` : ""
            }`}
          />
        }
        onCancel={() => setGeneratedResult(null)}
        footer={[
          <Button key="close" onClick={() => setGeneratedResult(null)}>
            关闭
          </Button>,
          <Button
            key="copy"
            type="primary"
            icon={<CopyOutlined />}
            onClick={() =>
              void handleCopyText(
                generatedResult?.items.map((c) => c.code).join("\n") ?? "",
                "已复制全部兑换码",
              )
            }
          >
            复制全部
          </Button>,
        ]}
      >
        <Space direction="vertical" className="w-full pt-2" size={8}>
          <div className="text-xs text-slate-500 font-mono">批次 ID: {generatedResult?.batchId}</div>
          <Input.TextArea
            readOnly
            rows={Math.min(12, Math.max(4, generatedResult?.items.length ?? 4))}
            value={generatedResult?.items.map((c) => c.code).join("\n") ?? ""}
            className="font-mono text-xs"
          />
        </Space>
      </Modal>
    </div>
  );
}
