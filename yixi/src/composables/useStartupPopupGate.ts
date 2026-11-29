import { readonly, ref } from "vue";
import { StartupPopupArbitrator } from "./startupPopupArbitration";

const directMessagesSettled = ref(false);
const feedbackReplySettled = ref(false);
const announcementVisible = ref(false);
const hotRefreshVersion = ref(0);
const arbitrator = new StartupPopupArbitrator();

export function useStartupPopupGate() {
  function setDirectMessagesSettled(settled: boolean) {
    arbitrator.setDirectMessagesSettled(settled);
    directMessagesSettled.value = settled;
  }

  function setFeedbackReplySettled(settled: boolean) {
    arbitrator.setFeedbackReplySettled(settled);
    feedbackReplySettled.value = settled;
  }

  function setAnnouncementVisible(visible: boolean) {
    arbitrator.setAnnouncementVisible(visible);
    announcementVisible.value = visible;
  }

  function triggerStartupPopupHotRefresh() {
    hotRefreshVersion.value += 1;
  }

  return {
    directMessagesSettled: readonly(directMessagesSettled),
    feedbackReplySettled: readonly(feedbackReplySettled),
    announcementVisible: readonly(announcementVisible),
    hotRefreshVersion: readonly(hotRefreshVersion),
    setDirectMessagesSettled,
    setFeedbackReplySettled,
    setAnnouncementVisible,
    triggerStartupPopupHotRefresh,
    canScheduleAnnouncement: () => arbitrator.canScheduleAnnouncement(),
    canPresentDirectMessages: () => arbitrator.canPresentDirectMessages(),
    canPresentFeedbackReply: () => arbitrator.canPresentFeedbackReply(),
  };
}
