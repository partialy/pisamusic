import { ref, watch } from "vue";
import type { PlayerSettingsSection } from "@/components/setting/lyric/lyricSettingOptions";

const sleepTimerVisible = ref(false);
const linkImportVisible = ref(false);
const themeVisible = ref(false);
const listenTogetherVisible = ref(false);
const lanLinkVisible = ref(false);
const playQueueVisible = ref(false);
const lyricSettingVisible = ref(false);
const lyricSettingSection = ref<PlayerSettingsSection>("style");
const checkinHistoryVisible = ref(false);
const checkinHistoryRevision = ref(0);
const extraQuotaHistoryVisible = ref(false);
const extraQuotaHistoryRevision = ref(0);
const mediaCacheSongsVisible = ref(false);
const settingsVisible = ref(false);

const overlayDismissCallbacks: Array<() => void> = [];

function notifyOverlayDismiss() {
  const anyOpen =
    sleepTimerVisible.value ||
    linkImportVisible.value ||
    themeVisible.value ||
    listenTogetherVisible.value ||
    lanLinkVisible.value ||
    playQueueVisible.value ||
    lyricSettingVisible.value ||
    checkinHistoryVisible.value ||
    extraQuotaHistoryVisible.value ||
    mediaCacheSongsVisible.value ||
    settingsVisible.value;
  if (anyOpen) return;
  while (overlayDismissCallbacks.length > 0) {
    const cb = overlayDismissCallbacks.pop();
    try {
      cb?.();
    } catch {
      // 忽略单次恢复回调异常，避免阻塞后续队列
    }
  }
}

for (const state of [
  sleepTimerVisible,
  linkImportVisible,
  themeVisible,
  listenTogetherVisible,
  lanLinkVisible,
  playQueueVisible,
  lyricSettingVisible,
  checkinHistoryVisible,
  extraQuotaHistoryVisible,
  mediaCacheSongsVisible,
  settingsVisible,
]) {
  watch(state, (next, prev) => {
    if (prev && !next) {
      notifyOverlayDismiss();
    }
  });
}

/** Existing mounted Header/Player/MainLayout own the dialogs. */
export function useActionDialogs() {
  return {
    sleepTimerVisible,
    linkImportVisible,
    themeVisible,
    listenTogetherVisible,
    lanLinkVisible,
    playQueueVisible,
    lyricSettingVisible,
    lyricSettingSection,
    checkinHistoryVisible,
    checkinHistoryRevision,
    extraQuotaHistoryVisible,
    extraQuotaHistoryRevision,
    mediaCacheSongsVisible,
    settingsVisible,
    openSleepTimer: () => {
      sleepTimerVisible.value = true;
    },
    openLinkImport: () => {
      linkImportVisible.value = true;
    },
    openTheme: () => {
      themeVisible.value = true;
    },
    openListenTogether: () => {
      listenTogetherVisible.value = true;
    },
    openLanLink: () => {
      lanLinkVisible.value = true;
    },
    openPlayQueue: () => {
      playQueueVisible.value = true;
    },
    openLyricSetting: (section: PlayerSettingsSection = "style") => {
      lyricSettingSection.value = section;
      lyricSettingVisible.value = true;
    },
    openCheckinHistory: () => {
      checkinHistoryRevision.value++;
      checkinHistoryVisible.value = true;
    },
    openExtraQuotaHistory: () => {
      extraQuotaHistoryRevision.value++;
      extraQuotaHistoryVisible.value = true;
    },
    openMediaCacheSongs: () => {
      mediaCacheSongsVisible.value = true;
    },
    openSettings: () => {
      settingsVisible.value = true;
    },
    pushOverlayDismiss: (cb: () => void) => {
      overlayDismissCallbacks.push(cb);
    },
  };
}
