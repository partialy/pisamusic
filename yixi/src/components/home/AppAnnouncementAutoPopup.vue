<template>
  <HomeAnnouncementDetailModal
    :show="announcementVisible"
    :announcement="announcement"
    :confirm="handleConfirmed"
    automatic
    @after-leave="clearAnnouncement" />
</template>

<script setup lang="ts">
import { onBeforeUnmount, ref, watch } from "vue";
import HomeAnnouncementDetailModal from "./HomeAnnouncementDetailModal.vue";
import { normalizeAnnouncementContent, type Announcement } from "./homeAnnouncement";
import { confirmAnnouncementRead, isAnnouncementRead, loadAnnouncementReadState } from "./announcementRead";
import { showLimitedWarning } from "@/utils/limitedMessage";
import { useStartupPopupGate } from "@/composables/useStartupPopupGate";
import { AnnouncementAutoPopupScheduler } from "@/composables/startupPopupArbitration";
import electronAPI from "@/utils/electron";

const AUTO_POPUP_SESSION_KEY = "home-announcement-auto-popup-shown";
const announcement = ref<Announcement | null>(null);
const announcementVisible = ref(false);
const {
  directMessagesSettled,
  hotRefreshVersion,
  canScheduleAnnouncement,
  setAnnouncementVisible,
} = useStartupPopupGate();
const hotRefreshPending = ref(false);

const autoPopupScheduler = new AnnouncementAutoPopupScheduler({
  delayMs: 2000,
  isEligible: () => (
    canScheduleAnnouncement()
    && (hotRefreshPending.value || sessionStorage.getItem(AUTO_POPUP_SESSION_KEY) !== "1")
  ),
  load: loadLatestAnnouncement,
  onError: (error) => {
    // 与原有行为一致：本次会话的自动公告只尝试一次。
    hotRefreshPending.value = false;
    sessionStorage.setItem(AUTO_POPUP_SESSION_KEY, "1");
    showLimitedWarning("公告加载失败");
    void electronAPI.reportError(error, {
      scope: "startup",
      action: "fetchLatestAnnouncement",
    });
  },
});

async function loadLatestAnnouncement(): Promise<(() => void) | null> {
  const [, list] = await Promise.all([
    loadAnnouncementReadState(),
    electronAPI.getAnnouncements(),
  ]);
  const notices = Array.isArray(list)
    ? list.map((notice) => ({ ...notice, content: normalizeAnnouncementContent(notice.content) }))
    : [];
  const nextAnnouncement = notices.find(
    (notice) => notice.showEveryTime || !isAnnouncementRead(notice),
  ) || null;

  return () => {
    hotRefreshPending.value = false;
    sessionStorage.setItem(AUTO_POPUP_SESSION_KEY, "1");
    announcement.value = nextAnnouncement;
    announcementVisible.value = Boolean(nextAnnouncement);
    setAnnouncementVisible(Boolean(nextAnnouncement));
  };
}

async function handleConfirmed(notice: Announcement) {
  if (announcement.value?.id === notice.id) announcementVisible.value = false;
  if (!await confirmAnnouncementRead(notice)) showLimitedWarning("公告已读提交失败，可在公告列表重试");
}

function clearAnnouncement() {
  if (announcementVisible.value) return;
  announcement.value = null;
  setAnnouncementVisible(false);
}

watch(directMessagesSettled, () => {
  autoPopupScheduler.reconcile();
}, { immediate: true });

watch(hotRefreshVersion, (version) => {
  if (version <= 0) return;
  hotRefreshPending.value = true;
  if (directMessagesSettled.value) {
    autoPopupScheduler.reconcile();
  }
});

onBeforeUnmount(() => {
  autoPopupScheduler.stop();
  setAnnouncementVisible(false);
});
</script>
