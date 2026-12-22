<template>
  <section class="announcement-setting">
    <div class="setting-heading">
      <div>
        <div class="eyebrow">NOTICE</div>
        <h2>系统公告</h2>
      </div>
      <div class="announcement-actions">
        <n-button v-if="unreadCount" secondary round size="small" :loading="markingAll" :disabled="loading" @click="markAll">全部已读（{{ unreadCount }}）</n-button>
        <n-button secondary round size="small" :loading="loading" :disabled="markingAll" @click="fetchAnnouncements">刷新</n-button>
      </div>
    </div>

    <div v-if="loading && !announcements.length" class="announcement-loading">
      <n-skeleton v-for="index in 3" :key="index" text :repeat="3" :sharp="false" />
    </div>

    <div v-else-if="announcements.length" class="announcement-list">
      <article v-for="notice in announcements" :key="notice.id" class="announcement-item">
        <div class="announcement-item-main">
          <div class="announcement-item-meta">
            <span>{{ notice.publisher || "PisaMusic Team" }}</span>
            <span>{{ notice.time || "刚刚" }}</span>
            <n-tag size="small" :type="isAnnouncementRead(notice) ? 'default' : 'warning'" :bordered="false">{{ isAnnouncementRead(notice) ? "已读" : "未读" }}</n-tag>
          </div>
          <div class="announcement-item-preview">
            {{ getAnnouncementPreview(notice.content) }}
          </div>
        </div>
        <n-button size="small" round type="primary" @click="openDetail(notice)">查看详情</n-button>
      </article>
    </div>

    <div v-else class="announcement-empty">暂无公告</div>

    <HomeAnnouncementDetailModal
      :show="detailVisible"
      :announcement="selectedAnnouncement"
      :confirm="handleConfirmed"
      @update:show="detailVisible = $event"
      @after-leave="clearSelectedAnnouncement" />
  </section>
</template>

<script setup lang="ts">
import { computed, onMounted, ref } from "vue";
import { NButton, NSkeleton, NTag } from "naive-ui";
import { showLimitedWarning } from "@/utils/limitedMessage";
import HomeAnnouncementDetailModal from "@/components/home/HomeAnnouncementDetailModal.vue";
import {
  getAnnouncementPreview,
  normalizeAnnouncementContent,
  type Announcement,
} from "@/components/home/homeAnnouncement";
import { confirmAnnouncementRead, isAnnouncementRead, loadAnnouncementReadState, markAllAnnouncementsRead } from "@/components/home/announcementRead";
import electronAPI from "@/utils/electron";
const loading = ref(false);
const announcements = ref<Announcement[]>([]);
const selectedAnnouncement = ref<Announcement | null>(null);
const detailVisible = ref(false);
const markingAll = ref(false);
const unreadCount = computed(() => announcements.value.filter(notice => !isAnnouncementRead(notice)).length);

async function fetchAnnouncements() {
  loading.value = true;
  try {
    const [, list] = await Promise.all([
      loadAnnouncementReadState(),
      electronAPI.getAnnouncements({ forceRefresh: true }),
    ]);
    announcements.value = Array.isArray(list)
      ? list.map((notice) => ({ ...notice, content: normalizeAnnouncementContent(notice.content) }))
      : [];
  } catch (error) {
    showLimitedWarning("公告加载失败");
    void electronAPI.reportError(error, {
      scope: "setting",
      action: "fetchAnnouncements",
    });
  } finally {
    loading.value = false;
  }
}

function openDetail(notice: Announcement) {
  selectedAnnouncement.value = notice;
  detailVisible.value = true;
}

async function handleConfirmed(notice: Announcement) {
  if (await confirmAnnouncementRead(notice)) {
    if (selectedAnnouncement.value?.id === notice.id) detailVisible.value = false;
  } else {
    showLimitedWarning("公告标记已读失败，请重试");
  }
}

async function markAll() {
  if (markingAll.value || loading.value || !unreadCount.value) return;
  markingAll.value = true;
  try {
    const { marked, failed } = await markAllAnnouncementsRead([...announcements.value]);
    if (failed) showLimitedWarning("已读 " + marked + " 条，" + failed + " 条失败，可再次尝试");
    else window.$message?.success("系统公告已全部标记为已读");
  } finally {
    markingAll.value = false;
  }
}

function clearSelectedAnnouncement() {
  if (!detailVisible.value) selectedAnnouncement.value = null;
}

onMounted(() => {
  void fetchAnnouncements();
});
</script>

<style lang="scss" scoped>
.announcement-setting {
  display: flex;
  min-height: 100%;
  flex-direction: column;
  gap: 16px;
}

.setting-heading {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 16px;

  h2 {
    margin: 0;
    color: var(--text-primary);
    font-size: 16px;
    line-height: 1.3;
  }
}

.eyebrow {
  color: var(--color-primary);
  font-size: 11px;
  font-weight: 700;
  letter-spacing: 0.08em;
}

.announcement-actions { display: flex; gap: 8px; align-items: center; flex-wrap: wrap; }

.announcement-loading {
  display: grid;
  gap: 16px;
  padding: 20px;
  border: 1px solid var(--border-subtle);
  border-radius: var(--radius-control);
  background: var(--surface-card);
}

.announcement-list {
  display: grid;
  gap: 10px;
}

.announcement-item {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 18px;
  flex-wrap: wrap;
  padding: 16px;
  border: 1px solid var(--border-subtle);
  border-radius: var(--radius-control);
  background: var(--surface-card);
}

.announcement-item-main {
  min-width: 0;
}

.announcement-item-meta {
  display: flex;
  gap: 12px;
  margin-bottom: 6px;
  color: var(--text-secondary);
  font-size: 12px;
}

.announcement-item-preview {
  overflow: hidden;
  color: var(--text-primary);
  font-size: 14px;
  line-height: 1.55;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.announcement-empty {
  display: grid;
  min-height: 180px;
  place-items: center;
  color: var(--text-secondary);
}
</style>
