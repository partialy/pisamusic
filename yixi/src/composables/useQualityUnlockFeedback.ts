import { useSettingsDialog } from "@/composables/useSettingsDialog";

export const QUALITY_UNLOCK_FEEDBACK_QUERY_VALUE = "quality-unlock";

export function useQualityUnlockFeedback() {
  const { openSettingsDialog } = useSettingsDialog();

  function openQualityUnlockFeedback() {
    openSettingsDialog({
      group: "about",
      feedback: QUALITY_UNLOCK_FEEDBACK_QUERY_VALUE,
    });
  }

  return {
    openQualityUnlockFeedback,
  };
}
