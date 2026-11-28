import { readonly, ref } from "vue";
import { StartupPopupArbitrator } from "./startupPopupArbitration";

const directMessagesSettled = ref(false);
const announcementVisible = ref(false);
const hotRefreshVersion = ref(0);
const arbitrator = new StartupPopupArbitrator();

export function useStartupPopupGate() {
  function setDirectMessagesSettled(settled: boolean) {
    arbitrator.setDirectMessagesSettled(settled);
    directMessagesSettled.value = settled;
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
    announcementVisible: readonly(announcementVisible),
    hotRefreshVersion: readonly(hotRefreshVersion),
    setDirectMessagesSettled,
    setAnnouncementVisible,
    triggerStartupPopupHotRefresh,
    canScheduleAnnouncement: () => arbitrator.canScheduleAnnouncement(),
    canPresentDirectMessages: () => arbitrator.canPresentDirectMessages(),
  };
}
