import { useCallback, useEffect, useState } from "react";
import { useNavigate } from "react-router-dom";
import { Button, Modal, message } from "antd";
import { ReloadOutlined } from "@ant-design/icons";
import type {
  AdminFeedbackDetail, AdminFeedbackFilter, AdminFeedbackListItem, FeedbackFormConfig, FeedbackReplyPayload, FeedbackStatus,
} from "../types/config";
import {
  deleteAdminFeedback, fetchAdminFeedback, fetchAdminFeedbackDetail,
  fetchFeedbackFormConfig, submitFeedbackReply, updateAdminFeedbackStatus,
} from "../api/client";
import { useAdminLayout } from "../layouts/AdminLayoutContext";
import { useAdminWorkspaceStore } from "../hooks/useAdminWorkspaceStore";
import FeedbackManagementTab from "../components/tabs/FeedbackManagementTab";
import FeedbackDetailDrawer, { type FeedbackReplyDraft } from "../components/modals/FeedbackDetailDrawer";

const PAGE_SIZE = 20;
const EMPTY_DRAFT: FeedbackReplyDraft = { content: "", images: [] };
type Workspace = {
  filter: AdminFeedbackFilter;
  offset: number;
  replies: Record<string, FeedbackReplyDraft>;
  listRevision: number;
  operation?: Operation;
  uploadingId?: string;
};
type Operation = { id: string; type: "status" | "reply" | "delete" };

function hasContent(draft?: FeedbackReplyDraft) {
  return !!(draft?.content.length || draft?.images.length);
}

export default function FeedbackManagementPage() {
  const { registerPageActions, refreshCurrentPage, setTabDirty } = useAdminLayout();
  const { snapshot, read, update } = useAdminWorkspaceStore<Workspace>("feedback", { filter: {}, offset: 0, replies: {}, listRevision: 0 });
  const { filter, offset, replies, listRevision, operation, uploadingId } = snapshot;
  const navigate = useNavigate();
  const [messageApi, contextHolder] = message.useMessage();
  const [modal, modalHolder] = Modal.useModal();
  const [items, setItems] = useState<AdminFeedbackListItem[]>([]);
  const [total, setTotal] = useState(0);
  const [loading, setLoading] = useState(true);
  const [listError, setListError] = useState<string>();
  const [feedbackForm, setFeedbackForm] = useState<FeedbackFormConfig>();
  const [selectedId, setSelectedId] = useState<string>();
  const [detail, setDetail] = useState<AdminFeedbackDetail>();
  const [detailError, setDetailError] = useState<string>();
  const [detailRevision, setDetailRevision] = useState(0);

  useEffect(() => {
    let active = true;
    void fetchFeedbackFormConfig().then((form) => { if (active) setFeedbackForm(form); }).catch(() => {});
    return () => { active = false; };
  }, []);

  useEffect(() => {
    let active = true;
    setLoading(true);
    setListError(undefined);
    setItems([]);
    void fetchAdminFeedback({ ...filter, offset, limit: PAGE_SIZE }).then((data) => {
      if (!active) return;
      if (offset > 0 && offset >= data.total) {
        update({ offset: Math.max(0, Math.ceil(data.total / PAGE_SIZE) - 1) * PAGE_SIZE });
        return;
      }
      setItems(data.list);
      setTotal(data.total);
    }).catch((error) => {
      if (active) setListError(error instanceof Error ? error.message : "加载反馈列表失败");
    }).finally(() => { if (active) setLoading(false); });
    return () => { active = false; };
  }, [filter, offset, listRevision, update]);

  const setReplyDraft = useCallback((id: string, edit?: (draft: FeedbackReplyDraft) => FeedbackReplyDraft) => {
    const next = { ...read().replies };
    const draft = edit?.(next[id] ?? EMPTY_DRAFT);
    if (hasContent(draft) && draft) next[id] = draft;
    else delete next[id];
    if (update({ replies: next })) setTabDirty("feedback", !!read().uploadingId || Object.keys(next).length > 0);
  }, [read, setTabDirty, update]);

  useEffect(() => {
    if (!selectedId) return;
    let active = true;
    setDetailError(undefined);
    void fetchAdminFeedbackDetail(selectedId).then((detail) => {
      if (!active) return;
      setDetail(detail);
      if (detail.status !== "pending" || detail.hasReply) setReplyDraft(detail.id);
    }).catch((error) => {
      if (active) setDetailError(error instanceof Error ? error.message : "加载反馈详情失败");
    });
    return () => { active = false; };
  }, [selectedId, detailRevision, setReplyDraft]);

  const refreshList = useCallback(() => { update({ listRevision: read().listRevision + 1 }); }, [read, update]);

  useEffect(() => {
    registerPageActions({ refresh: () => {
      if (read().operation || read().uploadingId) return;
      if (update({ replies: {} })) setTabDirty("feedback", false);
      refreshList();
      if (selectedId) {
        setDetail(undefined);
        setDetailRevision((value) => value + 1);
      }
    } });
    return () => registerPageActions(null);
  }, [read, refreshList, registerPageActions, selectedId, setTabDirty, update]);

  function beginOperation(id: string, type: Operation["type"]) {
    if (read().operation || read().uploadingId) return false;
    return update({ operation: { id, type } });
  }

  function endOperation() {
    update({ operation: undefined });
  }

  function openFeedback(id: string) {
    if (read().operation || read().uploadingId) return;
    setDetail(undefined);
    setDetailError(undefined);
    setSelectedId(id);
  }

  function closeFeedback() {
    if (read().operation || read().uploadingId) return;
    setSelectedId(undefined);
    setDetail(undefined);
  }

  async function changeStatus(id: string, status: FeedbackStatus) {
    if (!beginOperation(id, "status")) return;
    try {
      const updated = await updateAdminFeedbackStatus(id, status);
      setDetail((current) => current?.id === id ? updated : current);
      if (status === "processed") setReplyDraft(id);
      refreshList();
      void messageApi.success(status === "processed" ? "反馈已关闭" : "反馈已恢复为进行中");
    } catch (error) {
      void messageApi.error(error instanceof Error ? error.message : "更新反馈状态失败");
    } finally {
      endOperation();
    }
  }

  function requestStatusChange(item: Pick<AdminFeedbackListItem, "id" | "hasReply">, status: FeedbackStatus) {
    const hasDraft = hasContent(read().replies[item.id]);
    if (status === "processed" && (item.hasReply || hasDraft)) {
      modal.confirm({
        title: item.hasReply ? "关闭已回复的反馈？" : "关闭有未发送回复的反馈？",
        content: item.hasReply
          ? "关闭后用户不再收到回复提醒，仍可在反馈记录中查看回复。"
          : "关闭后会丢弃这条反馈的未发送回复。",
        okText: "确认关闭",
        cancelText: "取消",
        okButtonProps: { danger: true },
        autoFocusButton: "cancel",
        onOk: () => changeStatus(item.id, status),
      });
      return;
    }
    void changeStatus(item.id, status);
  }

  async function sendReply(id: string, payload: FeedbackReplyPayload): Promise<boolean> {
    if (!beginOperation(id, "reply")) return false;
    try {
      const updated = await submitFeedbackReply(id, payload);
      setDetail((current) => current?.id === id ? updated : current);
      setReplyDraft(id);
      refreshList();
      void messageApi.success("回复已发送，用户下次启动会收到提醒");
      return true;
    } catch (error) {
      void messageApi.error(error instanceof Error ? error.message : "回复反馈失败");
      return false;
    } finally {
      endOperation();
    }
  }

  async function removeFeedback(id: string) {
    if (!beginOperation(id, "delete")) return;
    try {
      await deleteAdminFeedback(id);
      if (selectedId === id) {
        setSelectedId(undefined);
        setDetail(undefined);
      }
      setReplyDraft(id);
      refreshList();
      void messageApi.success("反馈已删除");
    } catch (error) {
      void messageApi.error(error instanceof Error ? error.message : "删除反馈失败");
    } finally {
      endOperation();
    }
  }

  return (
    <div className="pisa-page">
      {contextHolder}{modalHolder}
      <header className="pisa-page-header">
        <div>
          <h1 className="pisa-page-title">反馈管理</h1>
          <p className="pisa-page-desc">查看用户反馈与附件，发送回复或更新处理状态。</p>
        </div>
        <div className="pisa-page-actions">
          <Button onClick={() => navigate("/system/feedback-form")}>反馈表单配置</Button>
          <Button icon={<ReloadOutlined />} loading={loading} disabled={!!operation || !!uploadingId} onClick={refreshCurrentPage}>刷新</Button>
        </div>
      </header>
      <FeedbackManagementTab
        items={items} total={total} offset={offset} limit={PAGE_SIZE} filter={filter} loading={loading} error={listError}
        updatingId={operation?.type === "status" ? operation.id : null}
        deletingId={operation?.type === "delete" ? operation.id : null}
        busy={!!operation || !!uploadingId}
        typeOptions={feedbackForm?.types}
        onFilterChange={(filter) => update({ filter, offset: 0 })}
        onPageChange={(offset) => update({ offset })}
        onRefresh={refreshList}
        onView={(item) => openFeedback(item.id)}
        onStatusChange={requestStatusChange}
        onDelete={(item) => removeFeedback(item.id)}
      />
      {selectedId && (
        <FeedbackDetailDrawer
          key={selectedId}
          id={selectedId}
          feedback={detail}
          error={detailError}
          onRetry={() => setDetailRevision((value) => value + 1)}
          updating={operation?.type === "status" && operation.id === selectedId}
          replying={operation?.type === "reply" && operation.id === selectedId}
          uploading={uploadingId === selectedId}
          typeOptions={feedbackForm?.types}
          draft={replies[selectedId] ?? EMPTY_DRAFT}
          onDraftChange={(edit) => setReplyDraft(selectedId, edit)}
          onUploadingChange={(uploading) => {
            if (update({ uploadingId: uploading ? selectedId : undefined })) {
              setTabDirty("feedback", uploading || Object.keys(read().replies).length > 0);
            }
          }}
          onStatusChange={(status) => { if (detail) requestStatusChange(detail, status); }}
          onReply={(payload) => sendReply(selectedId, payload)}
          onClose={closeFeedback}
        />
      )}
    </div>
  );
}
