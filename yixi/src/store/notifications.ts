import { defineStore } from "pinia";
import { ref } from "vue";
import type {
  NotificationCategory,
  NotificationDetail,
  NotificationListItem,
} from "@/types/notification";
import { getUserErrorMessage } from "@/utils/userErrorMessage";

export type NotificationFilterCategory = NotificationCategory | "all";

export const useNotificationStore = defineStore("notifications", () => {
  const drawerOpen = ref(false);
  const unreadCount = ref(0);
  const latestAt = ref<number | null>(null);

  const category = ref<NotificationFilterCategory>("all");
  const unreadOnly = ref(false);
  const items = ref<NotificationListItem[]>([]);
  const total = ref(0);
  const hasMore = ref(false);
  const loading = ref(false);
  const loadingMore = ref(false);
  const error = ref("");

  const activeId = ref<string | null>(null);
  const detail = ref<NotificationDetail | null>(null);
  const detailLoading = ref(false);
  const detailError = ref("");

  const markingAll = ref(false);
  const deletingId = ref<string | null>(null);

  let currentUserId = "";
  let sessionRevision = 0;

  function resetAll() {
    sessionRevision += 1;
    drawerOpen.value = false;
    unreadCount.value = 0;
    latestAt.value = null;
    items.value = [];
    total.value = 0;
    hasMore.value = false;
    loading.value = false;
    loadingMore.value = false;
    error.value = "";
    activeId.value = null;
    detail.value = null;
    detailLoading.value = false;
    detailError.value = "";
    markingAll.value = false;
    deletingId.value = null;
  }

  async function initForUser(loggedIn: boolean, userId: string, online: boolean) {
    if (!loggedIn || !userId || !online) {
      currentUserId = "";
      resetAll();
      return;
    }
    const changed = currentUserId !== userId;
    currentUserId = userId;
    if (changed) {
      resetAll();
    }
    await refreshSummary(false);
  }

  async function refreshSummary(fresh = true) {
    const rev = sessionRevision;
    try {
      const summary = await window.electronAPI.getNotificationSummary(fresh);
      if (rev !== sessionRevision) return;
      unreadCount.value = Number(summary?.unreadCount) || 0;
      latestAt.value = summary?.latestAt ?? null;
    } catch {
      // 未读摘要静默降级，不打扰主流程
    }
  }

  async function loadList(reset = true) {
    if (reset) {
      if (loading.value) return;
      loading.value = true;
      error.value = "";
    } else {
      if (loadingMore.value || !hasMore.value) return;
      loadingMore.value = true;
    }
    const rev = sessionRevision;
    const offset = reset ? 0 : items.value.length;
    try {
      const res = await window.electronAPI.listNotifications({
        offset,
        limit: 20,
        category: category.value,
        unreadOnly: unreadOnly.value,
      });
      if (rev !== sessionRevision) return;
      items.value = reset ? res.list : [...items.value, ...res.list];
      total.value = res.total;
      hasMore.value = res.hasMore;
      unreadCount.value = res.unreadCount;
    } catch (err) {
      if (rev !== sessionRevision) return;
      error.value = getUserErrorMessage(err);
    } finally {
      if (rev === sessionRevision) {
        loading.value = false;
        loadingMore.value = false;
      }
    }
  }

  async function openDrawer(options?: {
    category?: NotificationFilterCategory;
    notificationId?: string;
  }) {
    if (options?.category) {
      category.value = options.category;
    }
    drawerOpen.value = true;
    if (options?.notificationId) {
      void loadList(true);
      await openDetail(options.notificationId);
      return;
    }
    activeId.value = null;
    detail.value = null;
    detailError.value = "";
    await loadList(true);
  }

  function closeDrawer() {
    drawerOpen.value = false;
    activeId.value = null;
    detail.value = null;
    detailError.value = "";
  }

  function backToList() {
    activeId.value = null;
    detail.value = null;
    detailError.value = "";
  }

  async function setCategory(next: NotificationFilterCategory) {
    if (category.value === next) return;
    category.value = next;
    activeId.value = null;
    detail.value = null;
    await loadList(true);
  }

  async function setUnreadOnly(next: boolean) {
    if (unreadOnly.value === next) return;
    unreadOnly.value = next;
    activeId.value = null;
    detail.value = null;
    await loadList(true);
  }

  async function openDetail(id: string) {
    const rev = sessionRevision;
    activeId.value = id;
    detail.value = null;
    detailError.value = "";
    detailLoading.value = true;
    try {
      const target = items.value.find((item) => item.id === id);
      const wasUnread = target ? !target.read : false;
      const loaded = await window.electronAPI.getNotificationDetail(id, true);
      if (rev !== sessionRevision || activeId.value !== id) return;
      detail.value = loaded;
      if (target && !target.read) {
        target.read = true;
        target.readAt = loaded.readAt ?? Date.now();
      }
      if (wasUnread) {
        unreadCount.value = Math.max(0, unreadCount.value - 1);
      } else {
        void refreshSummary(true);
      }
    } catch (err) {
      if (rev !== sessionRevision) return;
      detailError.value = getUserErrorMessage(err);
    } finally {
      if (rev === sessionRevision) {
        detailLoading.value = false;
      }
    }
  }

  async function markAllRead() {
    if (markingAll.value) return;
    markingAll.value = true;
    const rev = sessionRevision;
    try {
      const res = await window.electronAPI.markAllNotificationsRead(category.value);
      if (rev !== sessionRevision) return;
      unreadCount.value = res.unreadCount;
      latestAt.value = res.latestAt;
      const now = Date.now();
      items.value.forEach((item) => {
        if (!item.read && (category.value === "all" || item.category === category.value)) {
          item.read = true;
          item.readAt = now;
        }
      });
      if (unreadOnly.value) {
        items.value = items.value.filter((item) => !item.read);
        total.value = items.value.length;
        hasMore.value = false;
      }
      if (detail.value && !detail.value.read) {
        detail.value.read = true;
        detail.value.readAt = now;
      }
      window.$message?.success(res.markedCount > 0 ? `已标记 ${res.markedCount} 条通知为已读` : "当前暂无未读通知");
    } catch (err) {
      window.$message?.error(getUserErrorMessage(err));
    } finally {
      if (rev === sessionRevision) {
        markingAll.value = false;
      }
    }
  }

  async function removeItem(id: string) {
    if (deletingId.value) return;
    deletingId.value = id;
    const rev = sessionRevision;
    try {
      const res = await window.electronAPI.deleteNotification(id);
      if (rev !== sessionRevision) return;
      unreadCount.value = res.unreadCount;
      latestAt.value = res.latestAt;
      items.value = items.value.filter((item) => item.id !== id);
      total.value = Math.max(0, total.value - 1);
      if (activeId.value === id) {
        backToList();
      }
      window.$message?.success("已删除通知");
    } catch (err) {
      window.$message?.error(getUserErrorMessage(err));
    } finally {
      if (rev === sessionRevision) {
        deletingId.value = null;
      }
    }
  }

  return {
    drawerOpen,
    unreadCount,
    latestAt,
    category,
    unreadOnly,
    items,
    total,
    hasMore,
    loading,
    loadingMore,
    error,
    activeId,
    detail,
    detailLoading,
    detailError,
    markingAll,
    deletingId,
    initForUser,
    refreshSummary,
    openDrawer,
    closeDrawer,
    backToList,
    setCategory,
    setUnreadOnly,
    loadList,
    openDetail,
    markAllRead,
    removeItem,
    resetAll,
  };
});
