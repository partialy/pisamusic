import { ref } from "vue";

export type FeedbackDialogType = "bug" | "suggestion" | "account" | "other";

const feedbackVisible = ref(false);
const feedbackInitialType = ref<FeedbackDialogType>("bug");

export function useFeedbackDialog() {
  function openFeedbackDialog(type: FeedbackDialogType = "bug") {
    feedbackInitialType.value = type;
    feedbackVisible.value = true;
  }

  return {
    feedbackVisible,
    feedbackInitialType,
    openFeedbackDialog,
  };
}
