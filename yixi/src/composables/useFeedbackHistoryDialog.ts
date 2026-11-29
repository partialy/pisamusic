import { ref } from "vue";

/** 全局唯一的反馈记录弹窗状态，便于顶栏入口、反馈弹窗与启动提示共用 */
const historyVisible = ref(false);
const focusedFeedbackId = ref<string | null>(null);

export function useFeedbackHistoryDialog() {
  function openFeedbackHistory(feedbackId?: string) {
    focusedFeedbackId.value = feedbackId ?? null;
    historyVisible.value = true;
  }

  return {
    historyVisible,
    focusedFeedbackId,
    openFeedbackHistory,
  };
}
