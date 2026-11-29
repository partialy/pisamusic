import { ref } from "vue";
import { useFeedbackLoginGate } from "./useFeedbackLoginGate";

export type FeedbackDialogType = string;

const feedbackVisible = ref(false);
const feedbackInitialType = ref<FeedbackDialogType>("bug");

/**
 * 提交反馈统一入口：未登录先弹登录，登录成功后自动打开反馈弹窗。
 */
export function useFeedbackDialog() {
  const { requireLogin } = useFeedbackLoginGate();

  function openFeedbackDialog(type: FeedbackDialogType = "bug") {
    feedbackInitialType.value = type;
    requireLogin(() => {
      feedbackVisible.value = true;
    });
  }

  return {
    feedbackVisible,
    feedbackInitialType,
    openFeedbackDialog,
  };
}
