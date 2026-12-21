import { ref } from "vue";
import { useImStore, useRuntimeConfigStore } from "@/store";
import {
  isFeedbackRealtimeGuideDismissed,
  setFeedbackRealtimeGuideDismissed,
  shouldShowFeedbackRealtimeGuide,
} from "@/feedback/feedbackRealtimeGuide";
import { useFeedbackLoginGate } from "./useFeedbackLoginGate";

export type FeedbackDialogType = string;

const feedbackVisible = ref(false);
const feedbackGuideVisible = ref(false);
const feedbackInitialType = ref<FeedbackDialogType>("bug");
let guideResolveToken = 0;

/**
 * 提交反馈统一入口：未登录先弹登录，登录成功后按需先弹实时反馈引导，取消后再打开原表单弹窗。
 */
export function useFeedbackDialog() {
  const { requireLogin } = useFeedbackLoginGate();
  const imStore = useImStore();
  const runtimeConfig = useRuntimeConfigStore();

  async function openAfterLogin() {
    if (runtimeConfig.localMode || isFeedbackRealtimeGuideDismissed()) {
      feedbackVisible.value = true;
      return;
    }
    const token = ++guideResolveToken;
    if (!imStore.config && !imStore.configLoading) {
      await imStore.refreshConfig();
    }
    if (token !== guideResolveToken) return;
    const shouldGuide = shouldShowFeedbackRealtimeGuide({
      localMode: runtimeConfig.localMode,
      imEnabled: imStore.isEnabled,
      isAuthor: imStore.isAuthor,
      dismissed: isFeedbackRealtimeGuideDismissed(),
    });
    if (shouldGuide) {
      feedbackGuideVisible.value = true;
    } else {
      feedbackVisible.value = true;
    }
  }

  function openFeedbackDialog(type: FeedbackDialogType = "bug") {
    feedbackInitialType.value = type;
    requireLogin(() => {
      void openAfterLogin();
    });
  }

  function confirmFeedbackGuideGoNow(dontShowAgain: boolean) {
    if (dontShowAgain) {
      setFeedbackRealtimeGuideDismissed(true);
    }
    feedbackGuideVisible.value = false;
    void imStore.openImModal();
  }

  function cancelFeedbackGuide(dontShowAgain: boolean) {
    if (dontShowAgain) {
      setFeedbackRealtimeGuideDismissed(true);
    }
    feedbackGuideVisible.value = false;
    feedbackVisible.value = true;
  }

  return {
    feedbackVisible,
    feedbackGuideVisible,
    feedbackInitialType,
    openFeedbackDialog,
    confirmFeedbackGuideGoNow,
    cancelFeedbackGuide,
  };
}
