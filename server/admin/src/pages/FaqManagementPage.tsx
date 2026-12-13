import RawRecordTable from "../components/table/RawRecordTable";
import { useCallback, useEffect, useRef, useState } from "react";
import { Alert, Button, Input, Modal, Popconfirm, Select, Space, Switch, Tabs, Tag, Tooltip, Typography, message } from "antd";
import {
  CommentOutlined,
  DeleteOutlined,
  EditOutlined,
  EyeOutlined,
  FileTextOutlined,
  PlusOutlined,
  ReloadOutlined,
  SearchOutlined,
  UnorderedListOutlined,
} from "@ant-design/icons";
import type { ColumnsType } from "antd/es/table";
import { discardFaqImages, getFaqV2, listFaqs, removeFaq, saveFaqV2, setFaqStatus, uploadFaqImage } from "../api/faqs";
import type { FaqBatchDraft, QaBlock, QaFaqDetail, QaFaqDraft, FaqFilters, FaqSummary } from "../types/faq";
import { FaqEditModal } from "../components/faqs/FaqEditModal";
import { FaqBatchEditModal } from "../components/faqs/FaqBatchEditModal";
import { FaqMarkdownImportModal } from "../components/faqs/FaqMarkdownImportModal";
import { clearFaqBatchSession, readFaqBatchSession, type FaqBatchSession } from "../utils/faqBatch";
import { FaqV2Preview } from "../components/faqs/FaqV2Preview";
import { FaqQuestionsWorkspace } from "../components/faqs/FaqQuestionsWorkspace";
import { FaqCommentsDrawer } from "../components/faqs/FaqCommentsDrawer";
import { buildQaFaqPayload, createQaFaqDraft, unusedFaqFiles } from "../utils/faqV2";
import { MODAL_BODY_SCROLL_CLASS, MODAL_WIDTH } from "../constants/theme";
import { ModalTitle } from "../components/ui/ModalTitle";
import { useAdminLayout } from "../layouts/AdminLayoutContext";
import { useAdminWorkspaceStore } from "../hooks/useAdminWorkspaceStore";

type FaqSingleDraft = {
  initial: QaFaqDraft;
  value: QaFaqDraft;
  isNew: boolean;
  reservedFileIds: string[];
};

type FaqWorkspace = {
  tab?: "public" | "questions";
  filters: FaqFilters;
  keywordInput: string;
  items?: FaqSummary[];
  total: number;
  loading: boolean;
  error?: string;
  busyId?: string;
  deletingId?: string;
  editing?: FaqSingleDraft;
  saving: boolean;
  uploading: boolean;
  uploadProgress: number;
  saveError?: string;
};

const ROUTE_KEY = "faqs" as const;
const INITIAL_FILTERS: FaqFilters = { offset: 0, limit: 20, keyword: "", type: "all", visible: "all", permission: "all" };

function isEditingDirty(editing?: FaqSingleDraft): boolean {
  if (!editing) return false;
  return editing.reservedFileIds.length > 0 || JSON.stringify(editing.initial) !== JSON.stringify(editing.value);
}

export default function FaqManagementPage() {
  const [modal, modalHolder] = Modal.useModal();
  const { registerPageActions, refreshCurrentPage, setTabDirty } = useAdminLayout();
  const { snapshot, read, update } = useAdminWorkspaceStore<FaqWorkspace>(ROUTE_KEY, {
    filters: INITIAL_FILTERS,
    keywordInput: "",
    total: 0,
    loading: false,
    saving: false,
    uploading: false,
    uploadProgress: 0,
  });

  const {
    tab = "public",
    filters,
    keywordInput,
    items,
    total,
    loading,
    error,
    busyId,
    deletingId,
    editing,
    saving,
    uploading,
    uploadProgress,
    saveError,
  } = snapshot;

  const [preview, setPreview] = useState<QaFaqDetail | null>(null);
  const [commentFaq, setCommentFaq] = useState<FaqSummary | null>(null);
  const [questionRefresh, setQuestionRefresh] = useState(0);
  const [batch, setBatch] = useState<{ mode: "manual" | "import"; restored?: FaqBatchSession; initialDrafts?: FaqBatchDraft[] } | null>(null);
  const [recoverable, setRecoverable] = useState<FaqBatchSession | null>(() => readFaqBatchSession());
  const [importing, setImporting] = useState(false);

  const generation = useRef(0);
  const uploadLock = useRef(false);
  const questionDirty = useRef(false);
  const saveLock = useRef(false);

  const syncDirty = useCallback(() => {
    const current = read();
    setTabDirty(ROUTE_KEY, Boolean(current.uploading) || isEditingDirty(current.editing) || questionDirty.current);
  }, [read, setTabDirty]);

  const syncQuestionDirty = useCallback((dirty: boolean) => {
    questionDirty.current = dirty;
    syncDirty();
  }, [syncDirty]);

  const load = useCallback(async (overrideFilters?: FaqFilters) => {
    const targetFilters = overrideFilters ?? read().filters;
    const id = ++generation.current;
    update({ loading: true, error: undefined });
    try {
      const page = await listFaqs(targetFilters);
      if (id !== generation.current) return;
      if (!page.list.length && targetFilters.offset > 0 && page.total <= targetFilters.offset) {
        const nextOffset = Math.max(0, Math.floor(Math.max(0, page.total - 1) / targetFilters.limit) * targetFilters.limit);
        const adjusted = { ...targetFilters, offset: nextOffset };
        update({ filters: adjusted, items: page.list, total: page.total });
        return;
      }
      update({ items: page.list, total: page.total });
    } catch (e) {
      if (id === generation.current) {
        update({ error: e instanceof Error ? e.message : "加载常见问题失败" });
      }
    } finally {
      if (id === generation.current) {
        update({ loading: false });
      }
    }
  }, [read, update]);

  useEffect(() => {
    void load(filters);
    return () => {
      generation.current++;
    };
  }, [filters, load]);

  const refreshPage = useCallback(async () => {
    const current = read();
    if (current.uploading || current.saving || questionDirty.current) return;
    if (current.tab === "questions") {
      setQuestionRefresh(value => value + 1);
      return;
    }
    if (current.editing) {
      const target = current.editing;
      if (target.reservedFileIds.length) {
        await discardFaqImages(target.value.id, target.reservedFileIds).catch(() => undefined);
      }
      update({ editing: undefined, saveError: undefined });
      setTabDirty(ROUTE_KEY, false);
    }
    await load();
  }, [load, read, setTabDirty, update]);

  useEffect(() => {
    registerPageActions({ refresh: refreshPage });
    return () => registerPageActions(null);
  }, [refreshPage, registerPageActions]);

  function applyFilters(patch: Partial<FaqFilters>) {
    update({ filters: { ...read().filters, ...patch } });
  }

  function handleSearch(value?: string) {
    const nextKeyword = (value ?? read().keywordInput).trim();
    update({
      keywordInput: nextKeyword,
      filters: { ...read().filters, keyword: nextKeyword, offset: 0 },
    });
  }

  function handleResetFilters() {
    update({ keywordInput: "", filters: INITIAL_FILTERS });
  }

  function openBatch() {
    if (recoverable) {
      setBatch({ mode: recoverable.mode, restored: recoverable });
    } else {
      setBatch({ mode: "manual" });
    }
  }

  function openCreate() {
    const current = read();
    if (current.editing || current.saving || current.uploading) return;
    const draft = createQaFaqDraft();
    update({ editing: { initial: draft, value: draft, isNew: true, reservedFileIds: [] }, saveError: undefined });
    syncDirty();
  }

  async function openDetail(item: FaqSummary, mode: "edit" | "preview") {
    const current = read();
    if (current.busyId || current.deletingId) return;
    if (mode === "edit" && (current.editing || current.saving || current.uploading)) return;
    update({ busyId: item.id });
    try {
      const detail = await getFaqV2(item.id);
      if (mode === "edit") {
        const draft = createQaFaqDraft(detail);
        update({ editing: { initial: draft, value: draft, isNew: false, reservedFileIds: [] }, saveError: undefined });
        syncDirty();
      } else {
        setPreview(detail);
      }
    } catch (e) {
      void message.error(e instanceof Error ? e.message : "读取问题详情失败");
    } finally {
      update({ busyId: undefined });
    }
  }

  async function handleToggleVisible(item: FaqSummary, visible: boolean) {
    const current = read();
    if (current.busyId || current.deletingId) return;
    update({ busyId: item.id });
    try {
      await setFaqStatus(item.id, visible ? "published" : "hidden", item.updatedAt);
      setQuestionRefresh(value => value + 1);
      void message.success("显示状态已保存");
    } catch (e) {
      void message.error(e instanceof Error ? e.message : "保存显示状态失败");
    } finally {
      update({ busyId: undefined });
      void load();
    }
  }

  async function handleDelete(item: FaqSummary) {
    const current = read();
    if (current.busyId || current.deletingId) return;
    update({ deletingId: item.id });
    try {
      await removeFaq(item.id, item.updatedAt);
      void message.success("问题已删除");
      await load();
    } catch (e) {
      void message.error(e instanceof Error ? e.message : "删除问题失败");
      await load();
    } finally {
      update({ deletingId: undefined });
    }
  }

  async function discardReserved(faqId: string, ids: string[]) {
    if (!ids.length) return;
    try {
      await discardFaqImages(faqId, ids);
      const current = read().editing;
      if (current && current.value.id === faqId) {
        const dropSet = new Set(ids);
        update({
          editing: {
            ...current,
            reservedFileIds: current.reservedFileIds.filter((id) => !dropSet.has(id)),
          },
        });
        syncDirty();
      }
    } catch {
      void message.warning("未使用图片已保留回收记录，稍后自动清理");
    }
  }

  function handleDraftChange(nextValue: QaFaqDraft) {
    const current = read();
    if (!current.editing || current.saving || current.uploading) return;
    update({ editing: { ...current.editing, value: nextValue }, saveError: undefined });
    syncDirty();
  }

  function handleBlocksChange(nextBlocks: QaBlock[]) {
    const current = read();
    if (!current.editing || current.saving || current.uploading) return;
    const prevBlocks = current.editing.value.content;
    const retained = new Set(nextBlocks.flatMap((block) => (block.type === "image" ? [block.fileId] : [])));
    const reservedSet = new Set(current.editing.reservedFileIds);
    const removed = prevBlocks.flatMap((block) =>
      block.type === "image" && reservedSet.has(block.fileId) && !retained.has(block.fileId) ? [block.fileId] : [],
    );
    update({
      editing: {
        ...current.editing,
        value: { ...current.editing.value, content: nextBlocks },
      },
      saveError: undefined,
    });
    syncDirty();
    if (removed.length) void discardReserved(current.editing.value.id, removed);
  }

  async function handleUploadImage(file: File) {
    const current = read();
    const activeEditing = current.editing;
    if (!activeEditing || uploadLock.current || saveLock.current) return;
    const blocks = activeEditing.value.content;
    if (blocks.length >= 60) return;

    uploadLock.current = true;
    update({ uploading: true, uploadProgress: 0, saveError: undefined });
    syncDirty();
    let fileId = "";
    try {
      const result = await uploadFaqImage(
        activeEditing.value.id,
        file,
        (id) => {
          fileId = id;
          const latest = read().editing;
          if (latest && latest.value.id === activeEditing.value.id) {
            update({
              editing: {
                ...latest,
                reservedFileIds: latest.reservedFileIds.includes(id)
                  ? latest.reservedFileIds
                  : [...latest.reservedFileIds, id],
              },
            });
            syncDirty();
          }
        },
        (progress) => update({ uploadProgress: progress }),
      );
      const latest = read().editing;
      if (latest && latest.value.id === activeEditing.value.id) {
        update({
          editing: {
            ...latest,
            value: {
              ...latest.value,
              content: [...latest.value.content, {
                type: "image", fileId: result.fileId, alt: "", content: result.url,
                sort: latest.value.content.length, end_wrap: 1,
              }],
            },
          },
        });
      }
    } catch (e) {
      update({ saveError: e instanceof Error ? e.message : "图片上传失败" });
      if (fileId) await discardReserved(activeEditing.value.id, [fileId]);
    } finally {
      uploadLock.current = false;
      update({ uploading: false, uploadProgress: 0 });
      syncDirty();
    }
  }

  function closeEditor() {
    const current = read();
    if (!current.editing || uploadLock.current || saveLock.current || current.uploading || current.saving) return;
    const target = current.editing;
    if (!isEditingDirty(target)) {
      update({ editing: undefined, saveError: undefined });
      syncDirty();
      return;
    }
    modal.confirm({
      title: "放弃本次编辑？",
      content: "未保存的内容不会生效，本次未使用的图片将登记回收。",
      okText: "放弃编辑",
      okButtonProps: { danger: true },
      cancelText: "继续编辑",
      onOk: async () => {
        if (target.reservedFileIds.length) {
          await discardReserved(target.value.id, target.reservedFileIds);
        }
        update({ editing: undefined, saveError: undefined });
        syncDirty();
      },
    });
  }

  async function handleSave() {
    const current = read();
    const activeEditing = current.editing;
    if (!activeEditing || uploadLock.current || saveLock.current || current.uploading || current.saving) return;
    saveLock.current = true;
    update({ saving: true, saveError: undefined });
    try {
      const payload = buildQaFaqPayload(activeEditing.value);
      await saveFaqV2(payload);
      setQuestionRefresh(value => value + 1);
      const unused = unusedFaqFiles(payload, activeEditing.reservedFileIds);
      if (unused.length) {
        await discardReserved(payload.id, unused);
      }
      update({ editing: undefined, saveError: undefined });
      syncDirty();
      void message.success("常见问题已保存");
      void load();
    } catch (e) {
      update({ saveError: e instanceof Error ? e.message : "保存失败" });
    } finally {
      saveLock.current = false;
      update({ saving: false });
    }
  }

  const ready = items !== undefined;
  const rowBusy = Boolean(busyId || deletingId);
  const hasCustomFilter = Boolean(filters.keyword || filters.type !== "all" || filters.visible !== "all" || (filters.permission && filters.permission !== "all"));

  const columns: ColumnsType<FaqSummary> = [
    {
      title: "排序",
      dataIndex: "sortOrder",
      width: 74,
      align: "center",
      render: (value: number) => <span className="pisa-mono pisa-text-secondary">{value}</span>,
    },
    {
      title: "问题",
      render: (_, record) => (
        <div className="min-w-0">
          <Typography.Text strong className="block break-words">{record.title}</Typography.Text>
          <div className="mt-1 line-clamp-2 text-xs pisa-text-secondary">
            {record.summary || "暂无文字摘要"}
          </div>
        </div>
      ),
    },
    {
      title: "类型",
      width: 88,
      align: "center",
      render: (_, record) => (
        <Tag color={record.type === "article" ? "blue" : "default"} style={{ marginInlineEnd: 0 }}>
          {record.type === "article" ? "图文" : "文字"}
        </Tag>
      ),
    },
    {
      title: "权限",
      width: 86,
      render: (_, record) => <Tag>{record.permission === "readonly" ? "只读" : "可评论"}</Tag>,
    },
    {
      title: "显示",
      width: 86,
      align: "center",
      render: (_, record) => (
        <Switch
          size="small"
          aria-label={`切换 ${record.title} 显示状态`}
          checked={record.visible}
          loading={busyId === record.id}
          disabled={rowBusy}
          onChange={(visible) => void handleToggleVisible(record, visible)}
        />
      ),
    },
    {
      title: "更新时间",
      width: 176,
      render: (_, record) => (
        <span className="pisa-mono pisa-text-tertiary">
          {new Date(record.updatedAt).toLocaleString("zh-CN", { hour12: false })}
        </span>
      ),
    },
    {
      title: "操作",
      key: "actions",
      fixed: "right",
      width: 158,
      align: "right",
      render: (_, record) => (
        <Space size={4}>
          <Tooltip title="预览问题">
            <Button
              type="link"
              size="small"
              aria-label="预览问题"
              icon={<EyeOutlined />}
              disabled={rowBusy}
              onClick={() => void openDetail(record, "preview")}
            />
          </Tooltip>
          <Tooltip title="编辑问题">
            <Button
              type="link"
              size="small"
              aria-label="编辑问题"
              icon={<EditOutlined />}
              disabled={rowBusy}
              onClick={() => void openDetail(record, "edit")}
            />
          </Tooltip>
          <Tooltip title="评论管理">
            <Button type="link" size="small" aria-label="评论管理" icon={<CommentOutlined />}
              disabled={rowBusy} onClick={() => setCommentFaq(record)} />
          </Tooltip>
          {!record.sourceQuestionId && <Tooltip title="删除问题">
            <Popconfirm
              title="确认删除该常见问题？"
              description="问题及关联图片引用将被删除，无法恢复。"
              disabled={rowBusy}
              onConfirm={() => handleDelete(record)}
              okText="确认删除"
              cancelText="取消"
              okButtonProps={{ danger: true }}
            >
              <Button
                type="link"
                size="small"
                danger
                aria-label="删除问题"
                icon={<DeleteOutlined />}
                loading={deletingId === record.id}
                disabled={rowBusy}
              />
            </Popconfirm>
          </Tooltip>}
        </Space>
      ),
    },
  ];

  return (
    <div className="pisa-page">
      {modalHolder}
      <header className="pisa-page-header">
        <div>
          <div className="pisa-page-title-row">
            <h1 className="pisa-page-title">常见问题</h1>
            {isEditingDirty(editing) && <Tag color="warning" style={{ marginInlineEnd: 0 }}>编辑中</Tag>}
          </div>
          <p className="pisa-page-desc">
            管理公开 FAQ、用户提问和评论。
          </p>
        </div>
        {tab === "public" && <div className="pisa-page-actions">
          <Button icon={<ReloadOutlined />} loading={loading} disabled={rowBusy} onClick={refreshCurrentPage}>
            {error && !ready ? "重试" : "刷新"}
          </Button>
          <Button icon={<UnorderedListOutlined />} onClick={openBatch}>批量添加</Button>
          <Button
            icon={<FileTextOutlined />}
            onClick={() => {
              if (recoverable) {
                openBatch();
                void message.info("请先处理已暂存的批量草稿");
              } else {
                setImporting(true);
              }
            }}
          >
            文件导入
          </Button>
          <Button type="primary" icon={<PlusOutlined />} onClick={openCreate}>新增问题</Button>
        </div>}
      </header>

      <Tabs activeKey={tab} onChange={value => update({ tab: value as "public" | "questions" })}
        items={[{ key: "public", label: "公开 FAQ 管理" }, { key: "questions", label: "用户提问" }]} />
      <div hidden={tab !== "questions"}>
        <FaqQuestionsWorkspace active={tab === "questions"} refresh={questionRefresh} onPublishedChange={() => void load()}
          onDirtyChange={syncQuestionDirty} />
      </div>
      <div hidden={tab !== "public"} className="space-y-3">
      {recoverable && !batch && (
        <Alert
          type="info"
          showIcon
          message="本标签页有未完成的批量编辑"
          action={(
            <Space>
              <Button size="small" onClick={openBatch}>恢复草稿</Button>
              <Button
                size="small"
                onClick={() => {
                  modal.confirm({
                    title: "放弃暂存草稿？",
                    content: "已经保存的问题不会回滚。",
                    okText: "放弃草稿",
                    okButtonProps: { danger: true },
                    cancelText: "取消",
                    onOk: () => {
                      clearFaqBatchSession();
                      setRecoverable(null);
                    },
                  });
                }}
              >
                放弃
              </Button>
            </Space>
          )}
        />
      )}

      {error && (
        <Alert
          type="error"
          showIcon
          message={error}
          action={<Button size="small" onClick={() => void load()}>重试</Button>}
        />
      )}

      <section className="pisa-panel">
        <div className="pisa-panel-head">
          <h2 className="pisa-panel-title">问题列表</h2>
          <span className="text-xs pisa-text-tertiary">共 {total} 条问题</span>
        </div>
        <div className="pisa-panel-body">
          <div className="pisa-toolbar">
            <div className="pisa-toolbar-filters">
              <Input
                allowClear
                aria-label="搜索问题标题或正文"
                prefix={<SearchOutlined className="pisa-text-tertiary" />}
                value={keywordInput}
                maxLength={100}
                onChange={(e) => {
                  const next = e.target.value;
                  update({ keywordInput: next });
                  if (!next) applyFilters({ keyword: "", offset: 0 });
                }}
                onPressEnter={() => handleSearch()}
                onClear={() => handleSearch("")}
                placeholder="搜索标题或正文"
                style={{ width: 260 }}
              />
              <Select
                aria-label="按问题类型筛选"
                value={filters.type}
                onChange={(type) => applyFilters({ type, offset: 0 })}
                options={[
                  { label: "全部类型", value: "all" },
                  { label: "文字", value: "text" },
                  { label: "图文", value: "article" },
                ]}
                style={{ width: 120 }}
              />
              <Select
                aria-label="按显示状态筛选"
                value={filters.visible}
                onChange={(visible) => applyFilters({ visible, offset: 0 })}
                options={[
                  { label: "全部状态", value: "all" },
                  { label: "显示中", value: "true" },
                  { label: "已隐藏", value: "false" },
                ]}
                style={{ width: 120 }}
              />
              <Select aria-label="按评论权限筛选" value={filters.permission ?? "all"} style={{ width: 120 }}
                onChange={permission => applyFilters({ permission, offset: 0 })}
                options={[{ label: "全部权限", value: "all" }, { label: "可评论", value: "commentable" }, { label: "只读", value: "readonly" }]} />
              <Button type="primary" onClick={() => handleSearch()}>查询</Button>
              {hasCustomFilter && <Button onClick={handleResetFilters}>重置</Button>}
            </div>
          </div>

          <RawRecordTable<FaqSummary> rawEntity="faq" rawActions={r=>[{key:"preview",label:"预览问题",run:()=>void openDetail(r,"preview")}]}
            rowKey="id"
            size="middle"
            bordered
            loading={loading}
            columns={columns}
            dataSource={items ?? []}
            scroll={{ x: 820 }}
            locale={{ emptyText: "暂无常见问题" }}
            pagination={{
              total,
              current: Math.floor(filters.offset / filters.limit) + 1,
              pageSize: filters.limit,
              showSizeChanger: true,
              showTotal: (count) => `共 ${count} 条`,
              onChange: (page, limit) => applyFilters({ offset: (page - 1) * limit, limit }),
            }}
          />
        </div>
      </section>
      </div>

      {commentFaq && <FaqCommentsDrawer item={commentFaq} onClose={() => setCommentFaq(null)} />}
      {importing && (
        <FaqMarkdownImportModal
          onClose={() => setImporting(false)}
          onParsed={(drafts) => {
            setImporting(false);
            setBatch({ mode: "import", initialDrafts: drafts });
          }}
        />
      )}

      {batch && (
        <FaqBatchEditModal
          mode={batch.mode}
          restored={batch.restored}
          initialDrafts={batch.initialDrafts}
          onClose={() => {
            setBatch(null);
            setRecoverable(readFaqBatchSession());
          }}
          onSaved={() => void load()}
        />
      )}

      {editing && (
        <FaqEditModal
          draft={editing.value}
          isNew={editing.isNew}
          saving={saving}
          uploading={uploading}
          uploadProgress={uploadProgress}
          error={saveError}
          onChange={handleDraftChange}
          onBlocksChange={handleBlocksChange}
          onUploadImage={handleUploadImage}
          onClose={closeEditor}
          onSave={() => void handleSave()}
        />
      )}

      {preview && (
        <Modal
          open
          centered
          title={<ModalTitle title={preview.title} icon={<EyeOutlined />} idText={preview.id} />}
          width={MODAL_WIDTH.lg}
          onCancel={() => setPreview(null)}
          footer={<Button onClick={() => setPreview(null)}>关闭</Button>}
        >
          <div className={MODAL_BODY_SCROLL_CLASS}>
            <FaqV2Preview title={preview.title} blocks={preview.content} />
          </div>
        </Modal>
      )}
    </div>
  );
}
