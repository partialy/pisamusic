import { useCallback, useEffect, useMemo, useState } from "react";
import {
  Alert,
  Button,
  Input,
  Modal,
  Popconfirm,
  Segmented,
  Select,
  Space,
  Switch,
  Table,
  Tabs,
  Tag,
  Tooltip,
  Typography,
  message,
} from "antd";
import type { ColumnsType } from "antd/es/table";
import {
  BellOutlined,
  CopyOutlined,
  DeleteOutlined,
  EditOutlined,
  EyeOutlined,
  ReloadOutlined,
  RollbackOutlined,
  SearchOutlined,
  SendOutlined,
} from "@ant-design/icons";
import {
  deleteNotificationCampaign,
  deleteNotificationRecord,
  fetchNotificationCampaigns,
  fetchNotificationRecords,
  fetchNotificationTemplates,
  resetNotificationTemplate,
  saveNotificationTemplate,
  sendNotificationCampaign,
  setNotificationTemplateEnabled,
  type AdminNotificationCampaign,
  type AdminNotificationRecord,
  type AdminNotificationTemplate,
  type NotificationCategory,
  type NotificationTargetType,
} from "../api/notifications";
import { MODAL_BODY_SCROLL_CLASS, MODAL_WIDTH } from "../constants/theme";
import { ModalTitle } from "../components/ui/ModalTitle";
import { PmDocEditor } from "../components/pmDoc/PmDocEditor";
import { PmDocPreview } from "../components/pmDoc/PmDocPreview";
import AdminUserPicker from "../components/users/AdminUserPicker";
import type { AdminUserListItem } from "../types/config";
import {
  interpolatePmDocText,
  PM_DOC_SCHEMA_VERSION,
  pmDocSchema,
  renderPmDocTemplate,
  type PmDoc,
  type PmDocCardTone,
} from "../shared/pmDoc/protocol";
import { formatTimestamp } from "../utils/date";
import { useAdminLayout } from "../layouts/AdminLayoutContext";

const CATEGORY_META: Record<NotificationCategory, { label: string; color: string }> = {
  system: { label: "系统与安全", color: "blue" },
  benefit: { label: "权益与活动", color: "green" },
  interaction: { label: "互动与审核", color: "purple" },
};

const TARGET_META: Record<NotificationTargetType, { label: string; color: string }> = {
  users: { label: "指定用户", color: "geekblue" },
  vip: { label: "有效 VIP", color: "gold" },
  all: { label: "全部用户", color: "volcano" },
};

const TONE_OPTIONS = pmDocSchema.cardTones.map((tone) => ({
  value: tone,
  label: pmDocSchema.tones[tone].label,
}));

function createDefaultDoc(text = ""): PmDoc {
  return {
    schemaVersion: PM_DOC_SCHEMA_VERSION,
    blocks: text ? [{ type: "paragraph", inlines: [{ type: "text", text }] }] : [],
  };
}

export default function NotificationCenterPage() {
  const [modal, modalHolder] = Modal.useModal();
  const { registerPageActions } = useAdminLayout();
  const [activeTab, setActiveTab] = useState<"templates" | "send" | "campaigns" | "records">("templates");

  // 1. 模板管理
  const [templates, setTemplates] = useState<AdminNotificationTemplate[]>([]);
  const [templatesLoading, setTemplatesLoading] = useState(false);
  const [templatesError, setTemplatesError] = useState("");
  const [tplCategoryFilter, setTplCategoryFilter] = useState<NotificationCategory | "all">("all");
  const [tplKeyword, setTplKeyword] = useState("");
  const [togglingCode, setTogglingCode] = useState<string | null>(null);
  const [editingTpl, setEditingTpl] = useState<AdminNotificationTemplate | null>(null);
  const [tplSaving, setTplSaving] = useState(false);

  // 2. 手动发送
  const [sendTitle, setSendTitle] = useState("");
  const [sendCategory, setSendCategory] = useState<NotificationCategory>("system");
  const [sendTone, setSendTone] = useState<PmDocCardTone>("brand");
  const [sendTargetType, setSendTargetType] = useState<NotificationTargetType>("users");
  const [selectedUsers, setSelectedUsers] = useState<AdminUserListItem[]>([]);
  const [sendDoc, setSendDoc] = useState<PmDoc>(() => createDefaultDoc(""));
  const [sending, setSending] = useState(false);

  // 3. 发送记录
  const [campaigns, setCampaigns] = useState<AdminNotificationCampaign[]>([]);
  const [campaignsTotal, setCampaignsTotal] = useState(0);
  const [campaignsPage, setCampaignsPage] = useState(1);
  const [campaignsCategory, setCampaignsCategory] = useState<NotificationCategory | "all">("all");
  const [campaignsLoading, setCampaignsLoading] = useState(false);
  const [campaignsError, setCampaignsError] = useState("");
  const [deletingCampaignId, setDeletingCampaignId] = useState<string | null>(null);
  const [previewCampaign, setPreviewCampaign] = useState<AdminNotificationCampaign | null>(null);

  // 4. 用户通知明细
  const [records, setRecords] = useState<AdminNotificationRecord[]>([]);
  const [recordsTotal, setRecordsTotal] = useState(0);
  const [recordsPage, setRecordsPage] = useState(1);
  const [recordsCategory, setRecordsCategory] = useState<NotificationCategory | "all">("all");
  const [recordsReadStatus, setRecordsReadStatus] = useState<"all" | "read" | "unread">("all");
  const [recordsKeyword, setRecordsKeyword] = useState("");
  const [recordsLoading, setRecordsLoading] = useState(false);
  const [recordsError, setRecordsError] = useState("");
  const [deletingRecordId, setDeletingRecordId] = useState<string | null>(null);
  const [previewRecord, setPreviewRecord] = useState<AdminNotificationRecord | null>(null);

  const loadTemplates = useCallback(async () => {
    setTemplatesLoading(true);
    setTemplatesError("");
    try {
      setTemplates(await fetchNotificationTemplates());
    } catch (err) {
      setTemplatesError(err instanceof Error ? err.message : "加载通知模板失败");
    } finally {
      setTemplatesLoading(false);
    }
  }, []);

  const loadCampaigns = useCallback(async (page = campaignsPage, cat = campaignsCategory) => {
    setCampaignsLoading(true);
    setCampaignsError("");
    try {
      const res = await fetchNotificationCampaigns({
        offset: (page - 1) * 15,
        limit: 15,
        category: cat,
      });
      setCampaigns(res.list);
      setCampaignsTotal(res.total);
    } catch (err) {
      setCampaignsError(err instanceof Error ? err.message : "加载发送记录失败");
    } finally {
      setCampaignsLoading(false);
    }
  }, [campaignsCategory, campaignsPage]);

  const loadRecords = useCallback(
    async (
      page = recordsPage,
      cat = recordsCategory,
      readStatus = recordsReadStatus,
      keyword = recordsKeyword,
    ) => {
      setRecordsLoading(true);
      setRecordsError("");
      try {
        const res = await fetchNotificationRecords({
          offset: (page - 1) * 15,
          limit: 15,
          category: cat,
          readStatus,
          keyword,
        });
        setRecords(res.list);
        setRecordsTotal(res.total);
      } catch (err) {
        setRecordsError(err instanceof Error ? err.message : "加载通知明细失败");
      } finally {
        setRecordsLoading(false);
      }
    },
    [recordsCategory, recordsKeyword, recordsPage, recordsReadStatus],
  );

  useEffect(() => {
    void loadTemplates();
    void loadCampaigns(1, "all");
    void loadRecords(1, "all", "all", "");
  }, []);

  useEffect(() => {
    registerPageActions({
      refresh: () => {
        if (activeTab === "templates") void loadTemplates();
        else if (activeTab === "campaigns") void loadCampaigns(campaignsPage, campaignsCategory);
        else if (activeTab === "records") void loadRecords(recordsPage, recordsCategory, recordsReadStatus, recordsKeyword);
      },
    });
    return () => registerPageActions(null);
  }, [
    activeTab,
    campaignsCategory,
    campaignsPage,
    loadCampaigns,
    loadRecords,
    loadTemplates,
    recordsCategory,
    recordsKeyword,
    recordsPage,
    recordsReadStatus,
    registerPageActions,
  ]);

  const templatePreviewData = useMemo(() => {
    if (!editingTpl) return null;
    const vars: Record<string, string> = {};
    for (const v of editingTpl.variables) {
      vars[v.key] = v.example;
    }
    const title = interpolatePmDocText(editingTpl.titleTemplate, vars) || editingTpl.name;
    let doc = editingTpl.bodyDoc;
    try {
      doc = renderPmDocTemplate(editingTpl.bodyDoc, vars, "notification");
    } catch {
      // 编辑中间态不阻塞预览
    }
    return { title, doc };
  }, [editingTpl]);

  async function handleSaveTemplate() {
    if (!editingTpl) return;
    setTplSaving(true);
    try {
      const saved = await saveNotificationTemplate(editingTpl.code, {
        titleTemplate: editingTpl.titleTemplate,
        tone: editingTpl.tone,
        enabled: editingTpl.enabled,
        bodyDoc: editingTpl.bodyDoc,
        ...(editingTpl.code === "firefly_credential_20028"
          ? {
              retry20028ActionEnabled: Boolean(editingTpl.retry20028ActionEnabled),
              retry20028ActionLabel: editingTpl.retry20028ActionLabel || "重新校验并启用",
            }
          : {}),
      });
      setTemplates((prev) => prev.map((t) => (t.code === saved.code ? saved : t)));
      setEditingTpl(null);
      void message.success("通知模板已保存");
    } catch (err) {
      void message.error(err instanceof Error ? err.message : "保存模板失败");
    } finally {
      setTplSaving(false);
    }
  }

  const filteredTemplates = useMemo(() => {
    const kw = tplKeyword.trim().toLowerCase();
    return templates.filter((item) => {
      if (tplCategoryFilter !== "all" && item.category !== tplCategoryFilter) return false;
      if (!kw) return true;
      return (
        item.name.toLowerCase().includes(kw) ||
        item.code.toLowerCase().includes(kw) ||
        item.description.toLowerCase().includes(kw) ||
        item.titleTemplate.toLowerCase().includes(kw)
      );
    });
  }, [templates, tplCategoryFilter, tplKeyword]);

  async function handleToggleTemplateEnabled(row: AdminNotificationTemplate, nextEnabled: boolean) {
    setTogglingCode(row.code);
    try {
      const updated = await setNotificationTemplateEnabled(row.code, nextEnabled);
      setTemplates((prev) => prev.map((t) => (t.code === updated.code ? updated : t)));
      if (editingTpl?.code === updated.code) setEditingTpl(updated);
      void message.success(nextEnabled ? `已开启「${row.name}」自动通知` : `已关闭「${row.name}」自动通知`);
    } catch (err) {
      void message.error(err instanceof Error ? err.message : "切换事件开关失败");
    } finally {
      setTogglingCode(null);
    }
  }

  async function handleResetTemplate(code: string) {
    try {
      const reset = await resetNotificationTemplate(code);
      setTemplates((prev) => prev.map((t) => (t.code === reset.code ? reset : t)));
      if (editingTpl?.code === code) setEditingTpl(reset);
      void message.success("已恢复内置默认模板");
    } catch (err) {
      void message.error(err instanceof Error ? err.message : "恢复默认失败");
    }
  }

  function handleConfirmSend() {
    const title = sendTitle.trim();
    if (!title) {
      void message.warning("请输入通知标题");
      return;
    }
    if (!sendDoc.blocks.length) {
      void message.warning("请填写通知正文");
      return;
    }
    if (sendTargetType === "users" && selectedUsers.length === 0) {
      void message.warning("请至少选择一位接收用户");
      return;
    }

    const targetDesc =
      sendTargetType === "users"
        ? `已选中的 ${selectedUsers.length} 位指定用户`
        : sendTargetType === "vip"
          ? "当前所有有效 VIP 用户"
          : "全站所有注册用户";

    modal.confirm({
      title: "确认发送站内通知？",
      content: `标题：「${title}」，发送范围：${targetDesc}。发送后将立即投递至用户站内通知中心，可在「发送记录」或「用户通知明细」中管理或删除。`,
      okText: "确认发送",
      cancelText: "取消",
      onOk: async () => {
        setSending(true);
        try {
          const result = await sendNotificationCampaign({
            title,
            category: sendCategory,
            tone: sendTone,
            targetType: sendTargetType,
            userIds: sendTargetType === "users" ? selectedUsers.map((u) => u.id) : undefined,
            bodyDoc: sendDoc,
          });
          void message.success(`发送完成，已投递 ${result.sentCount} 位用户`);
          setSendTitle("");
          setSendDoc(createDefaultDoc(""));
          setSelectedUsers([]);
          setActiveTab("campaigns");
          setCampaignsPage(1);
          void loadCampaigns(1, campaignsCategory);
          setRecordsPage(1);
          void loadRecords(1, recordsCategory, recordsReadStatus, recordsKeyword);
        } catch (err) {
          void message.error(err instanceof Error ? err.message : "发送通知失败");
        } finally {
          setSending(false);
        }
      },
    });
  }

  async function handleDeleteCampaign(row: AdminNotificationCampaign) {
    setDeletingCampaignId(row.id);
    try {
      const res = await deleteNotificationCampaign(row.id);
      if (previewCampaign?.id === row.id) setPreviewCampaign(null);
      void message.success(
        `已删除该发送批次，并同步撤回 ${res.deletedNotifications} 条用户通知`,
      );
      const nextPage = campaigns.length === 1 && campaignsPage > 1 ? campaignsPage - 1 : campaignsPage;
      setCampaignsPage(nextPage);
      void loadCampaigns(nextPage, campaignsCategory);
      void loadRecords(recordsPage, recordsCategory, recordsReadStatus, recordsKeyword);
    } catch (err) {
      void message.error(err instanceof Error ? err.message : "删除发送记录失败");
    } finally {
      setDeletingCampaignId(null);
    }
  }

  async function handleDeleteRecord(row: AdminNotificationRecord) {
    setDeletingRecordId(row.id);
    try {
      await deleteNotificationRecord(row.id);
      if (previewRecord?.id === row.id) setPreviewRecord(null);
      void message.success("已删除该条用户通知");
      const nextPage = records.length === 1 && recordsPage > 1 ? recordsPage - 1 : recordsPage;
      setRecordsPage(nextPage);
      void loadRecords(nextPage, recordsCategory, recordsReadStatus, recordsKeyword);
    } catch (err) {
      void message.error(err instanceof Error ? err.message : "删除用户通知失败");
    } finally {
      setDeletingRecordId(null);
    }
  }

  const templateColumns: ColumnsType<AdminNotificationTemplate> = [
    {
      title: "模板名称与事件",
      key: "name",
      render: (_, row) => (
        <div className="space-y-0.5">
          <Space size={6} wrap>
            <span className="font-medium">{row.name}</span>
            <Tag color={CATEGORY_META[row.category].color} style={{ marginInlineEnd: 0 }}>
              {CATEGORY_META[row.category].label}
            </Tag>
            {row.customized && (
              <Tag color="cyan" style={{ marginInlineEnd: 0 }}>
                已自定义
              </Tag>
            )}
          </Space>
          <div className="text-xs pisa-text-secondary">{row.description}</div>
          <div className="text-[11px] font-mono pisa-text-tertiary">{row.code}</div>
        </div>
      ),
    },
    {
      title: "标题模板",
      dataIndex: "titleTemplate",
      ellipsis: true,
    },
    {
      title: "自动发送",
      key: "enabled",
      width: 96,
      align: "center",
      render: (_, row) => (
        <Tooltip title={row.enabled ? "触发该事件时自动发送通知" : "已关闭：触发该事件时静默不发通知"}>
          <Switch
            size="small"
            checked={row.enabled}
            loading={togglingCode === row.code}
            onChange={(checked) => void handleToggleTemplateEnabled(row, checked)}
          />
        </Tooltip>
      ),
    },
    {
      title: "更新时间",
      key: "updatedAt",
      width: 165,
      render: (_, row) => (
        <span className="text-xs pisa-text-secondary">
          {row.updatedAt ? formatTimestamp(row.updatedAt) : "内置默认"}
        </span>
      ),
    },
    {
      title: "操作",
      key: "actions",
      width: 96,
      align: "right",
      render: (_, row) => (
        <Space size={2}>
          <Tooltip title="编辑模板">
            <Button
              type="link"
              size="small"
              icon={<EditOutlined />}
              onClick={() => setEditingTpl(structuredClone(row))}
            />
          </Tooltip>
          {row.customized && (
            <Popconfirm
              title="恢复内置默认模板？"
              okText="恢复"
              cancelText="取消"
              onConfirm={() => void handleResetTemplate(row.code)}
            >
              <Tooltip title="恢复默认">
                <Button type="link" size="small" icon={<RollbackOutlined />} />
              </Tooltip>
            </Popconfirm>
          )}
        </Space>
      ),
    },
  ];

  const campaignColumns: ColumnsType<AdminNotificationCampaign> = [
    {
      title: "通知标题",
      key: "title",
      render: (_, row) => (
        <Space size={6} wrap>
          <Tag color={CATEGORY_META[row.category].color} style={{ marginInlineEnd: 0 }}>
            {CATEGORY_META[row.category].label}
          </Tag>
          <span className="font-medium">{row.title}</span>
        </Space>
      ),
    },
    {
      title: "发送受众",
      key: "target",
      width: 110,
      render: (_, row) => (
        <Tag color={TARGET_META[row.targetType].color} style={{ marginInlineEnd: 0 }}>
          {TARGET_META[row.targetType].label}
        </Tag>
      ),
    },
    {
      title: "送达 / 目标",
      key: "counts",
      width: 120,
      render: (_, row) => (
        <span className="font-mono text-xs">
          {row.sentCount} / {row.targetCount}
        </span>
      ),
    },
    {
      title: "操作人",
      dataIndex: "operator",
      width: 120,
      render: (val: string) => val || "—",
    },
    {
      title: "发送时间",
      dataIndex: "createdAt",
      width: 170,
      render: (ts: number) => <span className="text-xs pisa-text-secondary">{formatTimestamp(ts)}</span>,
    },
    {
      title: "操作",
      key: "actions",
      width: 108,
      align: "right",
      render: (_, row) => (
        <Space size={2}>
          <Tooltip title="查看正文">
            <Button type="link" size="small" icon={<EyeOutlined />} onClick={() => setPreviewCampaign(row)} />
          </Tooltip>
          <Popconfirm
            title="删除该发送记录？"
            description="将同步删除（撤回）该批次下所有用户的对应站内通知。"
            okText="确认删除"
            okButtonProps={{ danger: true }}
            cancelText="取消"
            onConfirm={() => void handleDeleteCampaign(row)}
          >
            <Tooltip title="删除并撤回该批次通知">
              <Button
                type="link"
                size="small"
                danger
                loading={deletingCampaignId === row.id}
                icon={<DeleteOutlined />}
              />
            </Tooltip>
          </Popconfirm>
        </Space>
      ),
    },
  ];

  const recordColumns: ColumnsType<AdminNotificationRecord> = [
    {
      title: "接收用户",
      key: "user",
      width: 185,
      render: (_, row) => (
        <div className="space-y-0.5">
          <div className="font-medium truncate">{row.nickname || row.username || "—"}</div>
          <div className="text-[11px] font-mono pisa-text-tertiary truncate">
            {row.email || row.userId}
          </div>
        </div>
      ),
    },
    {
      title: "通知内容",
      key: "title",
      render: (_, row) => (
        <div className="space-y-0.5 min-w-0">
          <Space size={6} wrap>
            <Tag color={CATEGORY_META[row.category].color} style={{ marginInlineEnd: 0 }}>
              {CATEGORY_META[row.category].label}
            </Tag>
            <span className="font-medium">{row.title}</span>
            {row.templateCode && (
              <Tag style={{ marginInlineEnd: 0 }} className="font-mono text-[11px]">
                {row.templateCode}
              </Tag>
            )}
          </Space>
          {row.summary && (
            <div className="text-xs pisa-text-secondary line-clamp-1">{row.summary}</div>
          )}
        </div>
      ),
    },
    {
      title: "状态",
      key: "read",
      width: 90,
      align: "center",
      render: (_, row) => (
        <Tag color={row.read ? "default" : "processing"} style={{ marginInlineEnd: 0 }}>
          {row.read ? "已读" : "未读"}
        </Tag>
      ),
    },
    {
      title: "发送时间",
      dataIndex: "createdAt",
      width: 165,
      render: (ts: number) => <span className="text-xs pisa-text-secondary">{formatTimestamp(ts)}</span>,
    },
    {
      title: "操作",
      key: "actions",
      width: 108,
      align: "right",
      render: (_, row) => (
        <Space size={2}>
          <Tooltip title="查看正文">
            <Button type="link" size="small" icon={<EyeOutlined />} onClick={() => setPreviewRecord(row)} />
          </Tooltip>
          <Popconfirm
            title="删除该条用户通知？"
            description="删除后用户端收件箱将不再显示，且若未读会同步扣减未读数。"
            okText="确认删除"
            okButtonProps={{ danger: true }}
            cancelText="取消"
            onConfirm={() => void handleDeleteRecord(row)}
          >
            <Tooltip title="删除通知">
              <Button
                type="link"
                size="small"
                danger
                loading={deletingRecordId === row.id}
                icon={<DeleteOutlined />}
              />
            </Tooltip>
          </Popconfirm>
        </Space>
      ),
    },
  ];

  return (
    <div className="pisa-page">
      {modalHolder}
      <section className="pisa-panel">
        <div className="pisa-panel-body">
        <Tabs
          activeKey={activeTab}
          onChange={(key) => setActiveTab(key as typeof activeTab)}
          items={[
            {
              key: "templates",
              label: "事件模板与开关",
              children: (
                <div className="space-y-3">
                  <div className="flex flex-wrap items-center justify-between gap-2">
                    <Space wrap size={8}>
                      <Select
                        style={{ width: 140 }}
                        value={tplCategoryFilter}
                        options={[
                          { value: "all", label: "全部分类" },
                          { value: "benefit", label: "权益与活动" },
                          { value: "interaction", label: "互动与审核" },
                          { value: "system", label: "系统与安全" },
                        ]}
                        onChange={(val) => setTplCategoryFilter(val)}
                      />
                      <Input
                        allowClear
                        style={{ width: 240 }}
                        prefix={<SearchOutlined className="pisa-text-tertiary" />}
                        placeholder="搜索事件名称、代码或标题"
                        value={tplKeyword}
                        onChange={(e) => setTplKeyword(e.target.value)}
                      />
                      <Typography.Text type="secondary" className="text-xs">
                        已启用 {templates.filter((t) => t.enabled).length} / {templates.length} 项事件触发通知
                      </Typography.Text>
                    </Space>
                    <Button icon={<ReloadOutlined />} loading={templatesLoading} onClick={() => void loadTemplates()}>
                      刷新
                    </Button>
                  </div>
                  {templatesError && <Alert type="error" showIcon message={templatesError} />}
                  <Table<AdminNotificationTemplate>
                    rowKey="code"
                    size="middle"
                    bordered
                    loading={templatesLoading}
                    dataSource={filteredTemplates}
                    columns={templateColumns}
                    pagination={false}
                  />
                </div>
              ),
            },
            {
              key: "send",
              label: "发送通知",
              children: (
                <div className="space-y-4">
                  <div className="rounded-lg border border-[var(--pisa-page-line)] bg-[var(--pisa-page-subtle)] p-3">
                    <div className="flex flex-wrap items-center justify-between gap-2">
                      <div>
                        <div className="text-xs font-medium">从模板填充（可选）</div>
                        <div className="text-[11px] pisa-text-tertiary">
                          选择内置或已自定义模板后，自动填入标题、分类、语义色与正文（若模板含 {"{{变量}}"} 请在下方手动替换）。
                        </div>
                      </div>
                      <Select
                        allowClear
                        showSearch
                        optionFilterProp="label"
                        placeholder="选择通知模板…"
                        style={{ minWidth: 260 }}
                        options={templates.map((t) => ({
                          value: t.code,
                          label: `${t.name} (${t.code})`,
                        }))}
                        onChange={(code) => {
                          if (!code) return;
                          const tpl = templates.find((t) => t.code === code);
                          if (!tpl) return;
                          setSendTitle(tpl.titleTemplate);
                          setSendCategory(tpl.category);
                          setSendTone(tpl.tone);
                          setSendDoc(JSON.parse(JSON.stringify(tpl.bodyDoc)) as PmDoc);
                          void message.success(`已载入模板「${tpl.name}」`);
                        }}
                      />
                    </div>
                  </div>
                  <div className="grid grid-cols-1 gap-3 md:grid-cols-3">
                    <div className="space-y-1 md:col-span-2">
                      <label className="block text-xs font-medium">通知标题</label>
                      <Input
                        value={sendTitle}
                        maxLength={200}
                        placeholder="例如：PisaMusic 周末福利已到账"
                        onChange={(e) => setSendTitle(e.target.value)}
                      />
                    </div>
                    <div className="grid grid-cols-2 gap-2">
                      <div className="space-y-1">
                        <label className="block text-xs font-medium">分类</label>
                        <Select
                          className="w-full"
                          value={sendCategory}
                          options={[
                            { value: "system", label: "系统与安全" },
                            { value: "benefit", label: "权益与活动" },
                            { value: "interaction", label: "互动与审核" },
                          ]}
                          onChange={(val) => setSendCategory(val)}
                        />
                      </div>
                      <div className="space-y-1">
                        <label className="block text-xs font-medium">语义色</label>
                        <Select
                          className="w-full"
                          value={sendTone}
                          options={TONE_OPTIONS}
                          onChange={(val) => setSendTone(val)}
                        />
                      </div>
                    </div>
                  </div>

                  <div className="space-y-2">
                    <div className="flex flex-wrap items-center justify-between gap-2">
                      <label className="text-xs font-medium">接收受众</label>
                      <Segmented
                        value={sendTargetType}
                        options={[
                          { label: "指定用户（最多 500 人）", value: "users" },
                          { label: "有效 VIP 用户", value: "vip" },
                          { label: "全部注册用户", value: "all" },
                        ]}
                        onChange={(val) => setSendTargetType(val as NotificationTargetType)}
                      />
                    </div>
                    {sendTargetType === "users" ? (
                      <AdminUserPicker
                        selected={selectedUsers}
                        onChange={setSelectedUsers}
                        maxSelection={500}
                      />
                    ) : (
                      <Alert
                        type="info"
                        showIcon
                        message={
                          sendTargetType === "vip"
                            ? "将投递给当前所有启用且未过期的 VIP 账号。"
                            : "将投递给全站所有已注册账号，请确认标题与正文后再发送。"
                        }
                      />
                    )}
                  </div>

                  <div className="space-y-1.5">
                    <label className="block text-xs font-medium">通知正文（PMDoc v1，支持摘要信息卡与跳转按钮）</label>
                    <PmDocEditor
                      value={sendDoc}
                      preset="notification"
                      disabled={sending}
                      onChange={setSendDoc}
                      previewTitle={sendTitle || "通知标题预览"}
                      previewSubtitle={CATEGORY_META[sendCategory].label}
                    />
                  </div>

                  <div className="flex justify-end">
                    <Button
                      type="primary"
                      icon={<SendOutlined />}
                      loading={sending}
                      onClick={handleConfirmSend}
                    >
                      立即发送通知
                    </Button>
                  </div>
                </div>
              ),
            },
            {
              key: "campaigns",
              label: "发送记录",
              children: (
                <div className="space-y-3">
                  <div className="flex flex-wrap items-center justify-between gap-2">
                    <Select
                      style={{ width: 160 }}
                      value={campaignsCategory}
                      options={[
                        { value: "all", label: "全部分类" },
                        { value: "system", label: "系统与安全" },
                        { value: "benefit", label: "权益与活动" },
                        { value: "interaction", label: "互动与审核" },
                      ]}
                      onChange={(val) => {
                        setCampaignsCategory(val);
                        setCampaignsPage(1);
                        void loadCampaigns(1, val);
                      }}
                    />
                    <Button
                      icon={<ReloadOutlined />}
                      loading={campaignsLoading}
                      onClick={() => void loadCampaigns(campaignsPage, campaignsCategory)}
                    >
                      刷新
                    </Button>
                  </div>
                  {campaignsError && <Alert type="error" showIcon message={campaignsError} />}
                  <Table<AdminNotificationCampaign>
                    rowKey="id"
                    size="middle"
                    bordered
                    loading={campaignsLoading}
                    dataSource={campaigns}
                    columns={campaignColumns}
                    pagination={{
                      current: campaignsPage,
                      pageSize: 15,
                      total: campaignsTotal,
                      showSizeChanger: false,
                      showTotal: (t) => `共 ${t} 条发送记录`,
                      onChange: (p) => {
                        setCampaignsPage(p);
                        void loadCampaigns(p, campaignsCategory);
                      },
                    }}
                  />
                </div>
              ),
            },
            {
              key: "records",
              label: "用户通知明细",
              children: (
                <div className="space-y-3">
                  <div className="flex flex-wrap items-center justify-between gap-2">
                    <Space wrap size={8}>
                      <Select
                        style={{ width: 140 }}
                        value={recordsCategory}
                        options={[
                          { value: "all", label: "全部分类" },
                          { value: "system", label: "系统与安全" },
                          { value: "benefit", label: "权益与活动" },
                          { value: "interaction", label: "互动与审核" },
                        ]}
                        onChange={(val) => {
                          setRecordsCategory(val);
                          setRecordsPage(1);
                          void loadRecords(1, val, recordsReadStatus, recordsKeyword);
                        }}
                      />
                      <Select
                        style={{ width: 120 }}
                        value={recordsReadStatus}
                        options={[
                          { value: "all", label: "全部状态" },
                          { value: "unread", label: "仅未读" },
                          { value: "read", label: "仅已读" },
                        ]}
                        onChange={(val) => {
                          setRecordsReadStatus(val);
                          setRecordsPage(1);
                          void loadRecords(1, recordsCategory, val, recordsKeyword);
                        }}
                      />
                      <Input.Search
                        allowClear
                        style={{ width: 260 }}
                        placeholder="搜索用户、邮箱、标题或摘要"
                        value={recordsKeyword}
                        onChange={(e) => {
                          const next = e.target.value;
                          setRecordsKeyword(next);
                          if (!next) {
                            setRecordsPage(1);
                            void loadRecords(1, recordsCategory, recordsReadStatus, "");
                          }
                        }}
                        onSearch={(val) => {
                          setRecordsKeyword(val);
                          setRecordsPage(1);
                          void loadRecords(1, recordsCategory, recordsReadStatus, val);
                        }}
                      />
                    </Space>
                    <Button
                      icon={<ReloadOutlined />}
                      loading={recordsLoading}
                      onClick={() => void loadRecords(recordsPage, recordsCategory, recordsReadStatus, recordsKeyword)}
                    >
                      刷新
                    </Button>
                  </div>
                  {recordsError && <Alert type="error" showIcon message={recordsError} />}
                  <Table<AdminNotificationRecord>
                    rowKey="id"
                    size="middle"
                    bordered
                    loading={recordsLoading}
                    dataSource={records}
                    columns={recordColumns}
                    pagination={{
                      current: recordsPage,
                      pageSize: 15,
                      total: recordsTotal,
                      showSizeChanger: false,
                      showTotal: (t) => `共 ${t} 条用户通知`,
                      onChange: (p) => {
                        setRecordsPage(p);
                        void loadRecords(p, recordsCategory, recordsReadStatus, recordsKeyword);
                      },
                    }}
                  />
                </div>
              ),
            },
          ]}
        />
        </div>
      </section>

      {/* 模板编辑弹窗 */}
      <Modal
        open={editingTpl !== null}
        centered
        width={MODAL_WIDTH.wide}
        title={
          editingTpl && (
            <ModalTitle
              icon={<BellOutlined className="text-indigo-500" />}
              title={`编辑模板 · ${editingTpl.name}`}
              idText={editingTpl.code}
            />
          )
        }
        onCancel={() => (!tplSaving ? setEditingTpl(null) : undefined)}
        closable={!tplSaving}
        maskClosable={false}
        footer={[
          <Button key="cancel" disabled={tplSaving} onClick={() => setEditingTpl(null)}>
            取消
          </Button>,
          <Button key="save" type="primary" loading={tplSaving} onClick={() => void handleSaveTemplate()}>
            保存模板
          </Button>,
        ]}
        destroyOnClose
      >
        {editingTpl && (
          <div className={`${MODAL_BODY_SCROLL_CLASS} space-y-3`}>
            <div className="grid grid-cols-1 gap-3 md:grid-cols-3">
              <div className="space-y-1 md:col-span-2">
                <label className="block text-xs font-medium">标题模板（支持 {"{{变量名}}"}）</label>
                <Input
                  value={editingTpl.titleTemplate}
                  maxLength={200}
                  onChange={(e) => setEditingTpl({ ...editingTpl, titleTemplate: e.target.value })}
                />
              </div>
              <div className="flex items-end gap-3">
                <div className="flex-1 space-y-1">
                  <label className="block text-xs font-medium">语义色</label>
                  <Select
                    className="w-full"
                    value={editingTpl.tone}
                    options={TONE_OPTIONS}
                    onChange={(tone) => setEditingTpl({ ...editingTpl, tone })}
                  />
                </div>
                <div className="space-y-1 pb-1">
                  <label className="block text-xs font-medium">启用</label>
                  <Switch
                    checked={editingTpl.enabled}
                    onChange={(enabled) => setEditingTpl({ ...editingTpl, enabled })}
                  />
                </div>
              </div>
            </div>

            {editingTpl.variables.length > 0 && (
              <div className="rounded-lg border border-[var(--pisa-page-line)] bg-[var(--pisa-page-subtle)] p-2.5 space-y-1.5">
                <div className="text-xs font-medium">可用变量（点击复制占位符粘贴至标题或正文）</div>
                <Space wrap size={6}>
                  {editingTpl.variables.map((v) => (
                    <Tooltip key={v.key} title={`示例：${v.example}`}>
                      <Button
                        size="small"
                        icon={<CopyOutlined />}
                        onClick={() => {
                          const token = `{{${v.key}}}`;
                          void navigator.clipboard.writeText(token);
                          void message.success(`已复制 ${token}`);
                        }}
                      >
                        {v.label} ({`{{${v.key}}}`})
                      </Button>
                    </Tooltip>
                  ))}
                </Space>
              </div>
            )}

            {editingTpl.code === "firefly_credential_20028" && (
              <div className="rounded-lg border border-amber-500/30 bg-amber-500/5 p-3 space-y-2">
                <div className="flex flex-wrap items-center justify-between gap-2">
                  <div>
                    <div className="text-xs font-medium">20028 重试触发（仅对当前模板有效）</div>
                    <div className="text-[11px] pisa-text-tertiary">
                      开启后用户点击通知动作按钮会调用申诉接口重新校验 20028；通过后恢复启用且按钮显示「已启用」并禁用。
                    </div>
                  </div>
                  <Switch
                    checked={Boolean(editingTpl.retry20028ActionEnabled)}
                    disabled={tplSaving}
                    onChange={(checked) =>
                      setEditingTpl({
                        ...editingTpl,
                        retry20028ActionEnabled: checked,
                        retry20028ActionLabel: editingTpl.retry20028ActionLabel || "重新校验并启用",
                      })
                    }
                  />
                </div>
                {editingTpl.retry20028ActionEnabled && (
                  <div className="space-y-1">
                    <label className="block text-xs font-medium">动作按钮文案</label>
                    <Input
                      value={editingTpl.retry20028ActionLabel ?? "重新校验并启用"}
                      maxLength={100}
                      disabled={tplSaving}
                      placeholder="重新校验并启用"
                      onChange={(e) =>
                        setEditingTpl({ ...editingTpl, retry20028ActionLabel: e.target.value })
                      }
                    />
                  </div>
                )}
              </div>
            )}

            <PmDocEditor
              value={editingTpl.bodyDoc}
              preset="notification"
              disabled={tplSaving}
              onChange={(bodyDoc) => setEditingTpl({ ...editingTpl, bodyDoc })}
              renderPreview={({ platform }) => (
                <PmDocPreview
                  doc={templatePreviewData?.doc ?? editingTpl.bodyDoc}
                  title={templatePreviewData?.title ?? editingTpl.name}
                  subtitle={`${CATEGORY_META[editingTpl.category].label} · 示例变量渲染预览`}
                  platform={platform}
                />
              )}
            />
          </div>
        )}
      </Modal>

      {/* 发送记录正文预览弹窗 */}
      <Modal
        open={previewCampaign !== null}
        centered
        width={MODAL_WIDTH.md}
        title={
          previewCampaign && (
            <ModalTitle
              icon={<BellOutlined className="text-indigo-500" />}
              title={previewCampaign.title}
              idText={previewCampaign.id}
            />
          )
        }
        onCancel={() => setPreviewCampaign(null)}
        footer={[
          <Button key="close" type="primary" onClick={() => setPreviewCampaign(null)}>
            关闭
          </Button>,
        ]}
        destroyOnClose
      >
        {previewCampaign && (
          <div className={MODAL_BODY_SCROLL_CLASS}>
            <PmDocPreview
              doc={previewCampaign.bodyDoc ?? createDefaultDoc("（正文不可用）")}
              title={previewCampaign.title}
              subtitle={`${CATEGORY_META[previewCampaign.category].label} · ${formatTimestamp(previewCampaign.createdAt)}`}
            />
          </div>
        )}
      </Modal>

      {/* 用户通知明细正文预览弹窗 */}
      <Modal
        open={previewRecord !== null}
        centered
        width={MODAL_WIDTH.md}
        title={
          previewRecord && (
            <ModalTitle
              icon={<BellOutlined className="text-indigo-500" />}
              title={previewRecord.title}
              idText={previewRecord.id}
            />
          )
        }
        onCancel={() => setPreviewRecord(null)}
        footer={[
          <Button key="close" type="primary" onClick={() => setPreviewRecord(null)}>
            关闭
          </Button>,
        ]}
        destroyOnClose
      >
        {previewRecord && (
          <div className={MODAL_BODY_SCROLL_CLASS}>
            <PmDocPreview
              doc={previewRecord.bodyDoc ?? createDefaultDoc("（正文不可用）")}
              title={previewRecord.title}
              subtitle={`${CATEGORY_META[previewRecord.category].label} · ${previewRecord.nickname || previewRecord.username || previewRecord.userId} · ${formatTimestamp(previewRecord.createdAt)}`}
            />
          </div>
        )}
      </Modal>
    </div>
  );
}
