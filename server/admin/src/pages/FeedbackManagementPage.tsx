import { useCallback, useEffect, useState } from "react";
import { message } from "antd";
import type {
  AdminFeedbackDetail,
  AdminFeedbackFilter,
  AdminFeedbackListItem,
  FeedbackFormConfig,
  FeedbackReplyPayload,
  FeedbackStatus,
} from "../types/config";
import {
  deleteAdminFeedback,
  fetchAdminFeedback,
  fetchAdminFeedbackDetail,
  fetchFeedbackFormConfig,
  submitFeedbackReply,
  updateAdminFeedbackStatus,
} from "../api/client";
import { useAdminLayout } from "../layouts/AdminLayoutContext";
import FeedbackManagementTab from "../components/tabs/FeedbackManagementTab";
import FeedbackDetailModal from "../components/modals/FeedbackDetailModal";

export default function FeedbackManagementPage() {
  const { themeColor } = useAdminLayout();
  const [messageApi, contextHolder] = message.useMessage();

  const [feedbackItems, setFeedbackItems] = useState<AdminFeedbackListItem[]>([]);
  const [feedbackTotal, setFeedbackTotal] = useState(0);
  const [feedbackOffset, setFeedbackOffset] = useState(0);
  const [feedbackLimit] = useState(20);
  const [feedbackFilter, setFeedbackFilter] = useState<AdminFeedbackFilter>({});
  const [feedbackLoading, setFeedbackLoading] = useState(false);
  const [updatingFeedbackId, setUpdatingFeedbackId] = useState<string | null>(null);
  const [deletingFeedbackId, setDeletingFeedbackId] = useState<string | null>(null);
  const [replyingFeedbackId, setReplyingFeedbackId] = useState<string | null>(null);
  const [selectedFeedback, setSelectedFeedback] = useState<AdminFeedbackDetail | null>(null);
  const [feedbackForm, setFeedbackForm] = useState<FeedbackFormConfig | null>(null);

  useEffect(() => {
    void (async () => {
      try {
        setFeedbackForm(await fetchFeedbackFormConfig());
      } catch {
        // 配置读取失败时使用内置兜底文案，不阻塞列表
        setFeedbackForm(null);
      }
    })();
  }, []);

  const loadFeedback = useCallback(async () => {
    setFeedbackLoading(true);
    try {
      const result = await fetchAdminFeedback({
        ...feedbackFilter,
        offset: feedbackOffset,
        limit: feedbackLimit,
      });
      setFeedbackItems(result.list);
      setFeedbackTotal(result.total);
    } catch (e) {
      void messageApi.error(e instanceof Error ? e.message : "加载反馈列表失败");
    } finally {
      setFeedbackLoading(false);
    }
  }, [feedbackFilter, feedbackOffset, feedbackLimit, messageApi]);

  useEffect(() => {
    void loadFeedback();
  }, [loadFeedback]);

  const handleFeedbackFilterChange = (next: AdminFeedbackFilter) => {
    setFeedbackFilter(next);
    setFeedbackOffset(0);
  };

  const handleViewFeedback = async (feedback: AdminFeedbackListItem) => {
    try {
      setSelectedFeedback(await fetchAdminFeedbackDetail(feedback.id));
    } catch (e) {
      void messageApi.error(e instanceof Error ? e.message : "加载反馈详情失败");
    }
  };

  const handleFeedbackStatusChange = async (id: string, status: FeedbackStatus) => {
    setUpdatingFeedbackId(id);
    try {
      const updated = await updateAdminFeedbackStatus(id, status);
      if (selectedFeedback?.id === id) setSelectedFeedback(updated);
      void messageApi.success(status === "processed" ? "反馈已关闭" : "反馈已恢复为进行中");
      await loadFeedback();
    } catch (e) {
      void messageApi.error(e instanceof Error ? e.message : "更新反馈状态失败");
    } finally {
      setUpdatingFeedbackId(null);
    }
  };

  const handleReplyFeedback = async (id: string, payload: FeedbackReplyPayload): Promise<boolean> => {
    setReplyingFeedbackId(id);
    try {
      const updated = await submitFeedbackReply(id, payload);
      if (selectedFeedback?.id === id) setSelectedFeedback(updated);
      void messageApi.success("回复已发送，用户下次启动会收到提醒");
      await loadFeedback();
      return true;
    } catch (e) {
      void messageApi.error(e instanceof Error ? e.message : "回复反馈失败");
      return false;
    } finally {
      setReplyingFeedbackId(null);
    }
  };

  const handleDeleteFeedback = async (feedback: AdminFeedbackListItem) => {
    setDeletingFeedbackId(feedback.id);
    try {
      await deleteAdminFeedback(feedback.id);
      if (selectedFeedback?.id === feedback.id) {
        setSelectedFeedback(null);
      }
      void messageApi.success("反馈已删除");
      await loadFeedback();
    } catch (e) {
      void messageApi.error(e instanceof Error ? e.message : "删除反馈失败");
    } finally {
      setDeletingFeedbackId(null);
    }
  };

  return (
    <>
      {contextHolder}
      <FeedbackManagementTab
        items={feedbackItems}
        total={feedbackTotal}
        offset={feedbackOffset}
        limit={feedbackLimit}
        filter={feedbackFilter}
        loading={feedbackLoading}
        updatingId={updatingFeedbackId}
        deletingId={deletingFeedbackId}
        themeColor={themeColor}
        typeOptions={feedbackForm?.types}
        onFilterChange={handleFeedbackFilterChange}
        onPageChange={setFeedbackOffset}
        onRefresh={() => void loadFeedback()}
        onView={(feedback) => void handleViewFeedback(feedback)}
        onStatusChange={(feedback, status) => void handleFeedbackStatusChange(feedback.id, status)}
        onDelete={(feedback) => void handleDeleteFeedback(feedback)}
      />

      {selectedFeedback && (
        <FeedbackDetailModal
          feedback={selectedFeedback}
          updating={updatingFeedbackId === selectedFeedback.id}
          replying={replyingFeedbackId === selectedFeedback.id}
          themeColor={themeColor}
          typeOptions={feedbackForm?.types}
          onStatusChange={(status) => void handleFeedbackStatusChange(selectedFeedback.id, status)}
          onReply={(payload) => handleReplyFeedback(selectedFeedback.id, payload)}
          onClose={() => setSelectedFeedback(null)}
        />
      )}
    </>
  );
}
