<template>
  <n-drawer
    :show="store.drawerOpen"
    :width="500"
    placement="right"
    :close-on-esc="true"
    :mask-closable="true"
    @update:show="handleVisibleChange"
  >
    <div class="notif-shell">
      <header class="notif-head">
        <div class="notif-head-row">
          <div class="notif-title-group">
            <button
              v-if="store.activeId"
              type="button"
              class="notif-icon-btn"
              aria-label="返回列表"
              @click="store.backToList()"
            >
              <ArrowLeft :size="17" />
            </button>
            <Bell v-else :size="17" class="notif-head-icon" />
            <h3 class="notif-title">
              {{ store.activeId ? (store.detail?.title || "通知详情") : "站内通知" }}
            </h3>
            <span v-if="!store.activeId && store.unreadCount > 0" class="notif-unread-pill">
              {{ store.unreadCount > 99 ? "99+" : store.unreadCount }} 未读
            </span>
          </div>

          <div class="notif-head-actions">
            <n-tooltip v-if="!store.activeId" trigger="hover" placement="bottom">
              <template #trigger>
                <button
                  type="button"
                  class="notif-icon-btn"
                  :disabled="store.loading"
                  aria-label="刷新"
                  @click="store.loadList(true)"
                >
                  <RefreshCw :size="15" :class="{ spinning: store.loading }" />
                </button>
              </template>
              <span>刷新</span>
            </n-tooltip>
            <n-tooltip v-if="!store.activeId && store.unreadCount > 0" trigger="hover" placement="bottom">
              <template #trigger>
                <button
                  type="button"
                  class="notif-icon-btn"
                  :disabled="store.markingAll"
                  aria-label="全部已读"
                  @click="store.markAllRead()"
                >
                  <CheckCheck :size="16" />
                </button>
              </template>
              <span>当前分类全部已读</span>
            </n-tooltip>
            <n-tooltip v-if="store.activeId && store.detail" trigger="hover" placement="bottom">
              <template #trigger>
                <button
                  type="button"
                  class="notif-icon-btn danger"
                  :disabled="store.deletingId === store.activeId"
                  aria-label="删除通知"
                  @click="store.removeItem(store.activeId)"
                >
                  <Trash2 :size="15" />
                </button>
              </template>
              <span>删除通知</span>
            </n-tooltip>
            <button
              type="button"
              class="notif-icon-btn"
              aria-label="关闭"
              @click="store.closeDrawer()"
            >
              <X :size="17" />
            </button>
          </div>
        </div>

        <!-- 列表态筛选条 -->
        <div v-if="!store.activeId" class="notif-filter-bar">
          <div class="notif-seg-pills">
            <button
              v-for="tab in CATEGORY_TABS"
              :key="tab.value"
              type="button"
              class="notif-seg-btn"
              :class="{ active: store.category === tab.value }"
              @click="store.setCategory(tab.value)"
            >
              {{ tab.label }}
            </button>
          </div>

          <button
            type="button"
            class="notif-unread-toggle"
            :class="{ active: store.unreadOnly }"
            @click="store.setUnreadOnly(!store.unreadOnly)"
          >
            仅看未读
          </button>
        </div>

        <!-- 详情态元信息 -->
        <div v-else-if="store.detail" class="notif-detail-meta">
          <span class="notif-cat-tag" :data-cat="store.detail.category">
            {{ CATEGORY_LABEL[store.detail.category] }}
          </span>
          <span>{{ formatDetailTime(store.detail.createdAt) }}</span>
        </div>
      </header>

      <div class="notif-body">
        <!-- 详情视图 -->
        <template v-if="store.activeId">
          <div v-if="store.detailLoading" class="notif-state">
            <n-spin size="medium" />
            <span>正在加载通知详情…</span>
          </div>
          <div v-else-if="store.detailError" class="notif-state">
            <span>{{ store.detailError }}</span>
            <n-button size="small" secondary @click="store.openDetail(store.activeId!)">
              重试
            </n-button>
          </div>
          <div v-else-if="store.detail" class="notif-detail-doc">
            <PmDocViewer
              :doc="store.detail.body"
              :disabled="executingAction"
              @action="handleDocAction"
            />
          </div>
        </template>

        <!-- 列表视图 -->
        <template v-else>
          <div v-if="store.loading && store.items.length === 0" class="notif-state">
            <n-spin size="medium" />
            <span>正在加载站内通知…</span>
          </div>
          <div v-else-if="store.error && store.items.length === 0" class="notif-state">
            <span>{{ store.error }}</span>
            <n-button size="small" secondary @click="store.loadList(true)">重试</n-button>
          </div>
          <div v-else-if="store.items.length === 0" class="notif-state">
            <BellOff :size="28" class="notif-empty-icon" />
            <span>{{ store.unreadOnly ? "暂无未读通知" : "暂无站内通知" }}</span>
          </div>
          <div v-else class="notif-list">
            <article
              v-for="item in store.items"
              :key="item.id"
              class="notif-card"
              :class="{ unread: !item.read }"
              @click="store.openDetail(item.id)"
            >
              <div class="notif-card-top">
                <div class="notif-card-badges">
                  <span v-if="!item.read" class="notif-dot" />
                  <span class="notif-cat-tag" :data-cat="item.category">
                    {{ CATEGORY_LABEL[item.category] }}
                  </span>
                </div>
                <div class="notif-card-right">
                  <span class="notif-time">{{ formatQaRelativeTime(item.createdAt) }}</span>
                  <button
                    type="button"
                    class="notif-card-del"
                    aria-label="删除"
                    :disabled="store.deletingId === item.id"
                    @click.stop="store.removeItem(item.id)"
                  >
                    <Trash2 :size="13" />
                  </button>
                </div>
              </div>
              <div class="notif-card-title">{{ item.title }}</div>
              <div v-if="item.summary" class="notif-card-summary">{{ item.summary }}</div>
            </article>

            <div v-if="store.hasMore" class="notif-load-more">
              <n-button
                size="small"
                secondary
                :loading="store.loadingMore"
                @click="store.loadList(false)"
              >
                加载更多
              </n-button>
            </div>
          </div>
        </template>
      </div>
    </div>
  </n-drawer>
</template>

<script setup lang="ts">
import { ref } from "vue";
import { useRouter } from "vue-router";
import { NButton, NDrawer, NSpin, NTooltip } from "naive-ui";
import { ArrowLeft, Bell, BellOff, CheckCheck, RefreshCw, Trash2, X } from "lucide-vue-next";
import PmDocViewer from "@/components/pmDoc/PmDocViewer.vue";
import { executeDesktopAction } from "@/action/desktopDispatcher";
import { selectAction, type ActionBinding } from "@/action/protocol";
import { useNotificationStore, type NotificationFilterCategory } from "@/store/notifications";
import type { NotificationCategory } from "@/types/notification";
import { formatQaDate, formatQaRelativeTime } from "@/utils/qaContent";
import { getUserErrorMessage } from "@/utils/userErrorMessage";

defineOptions({ name: "NotificationCenterDrawer" });

const CATEGORY_TABS: Array<{ value: NotificationFilterCategory; label: string }> = [
  { value: "all", label: "全部" },
  { value: "system", label: "系统" },
  { value: "benefit", label: "权益" },
  { value: "interaction", label: "互动" },
];

const CATEGORY_LABEL: Record<NotificationCategory, string> = {
  system: "系统",
  benefit: "权益",
  interaction: "互动",
};

const router = useRouter();
const store = useNotificationStore();
const executingAction = ref(false);

function handleVisibleChange(visible: boolean) {
  if (!visible) store.closeDrawer();
}

function formatDetailTime(ts: number): string {
  return formatQaDate(ts, true);
}

async function handleDocAction(binding: ActionBinding) {
  if (executingAction.value) return;
  executingAction.value = true;
  try {
    const uri = selectAction(binding, "desktop");
    const result = await executeDesktopAction(uri, router);
    if (!result.success) {
      if (result.message) window.$message?.warning?.(result.message);
      return;
    }
    if (!uri.startsWith("pm://action/copy_text") && !uri.startsWith("pm://action/show_message")) {
      store.closeDrawer();
    }
  } catch (err) {
    window.$message?.warning?.(getUserErrorMessage(err));
  } finally {
    executingAction.value = false;
  }
}
</script>

<style scoped lang="scss">
.notif-shell {
  height: 100%;
  display: flex;
  flex-direction: column;
  background: var(--surface-elevated, var(--surface-card));
  color: var(--text-primary);
}

.notif-head {
  padding: 18px 20px 14px;
  border-bottom: 1px solid var(--border-subtle);
  flex-shrink: 0;
  display: flex;
  flex-direction: column;
  gap: 12px;
}

.notif-head-row {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
}

.notif-title-group {
  display: flex;
  align-items: center;
  gap: 8px;
  min-width: 0;
  flex: 1;
}

.notif-head-icon {
  color: var(--color-primary);
  flex-shrink: 0;
}

.notif-title {
  margin: 0;
  font-size: 16px;
  font-weight: 800;
  line-height: 1.35;
  color: var(--text-primary);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.notif-unread-pill {
  padding: 1px 7px;
  border-radius: 999px;
  font-size: 11px;
  font-weight: 700;
  background: color-mix(in srgb, #ef4444 14%, transparent);
  color: #ef4444;
  flex-shrink: 0;
}

.notif-head-actions {
  display: flex;
  align-items: center;
  gap: 4px;
  flex-shrink: 0;
}

.notif-icon-btn {
  width: 30px;
  height: 30px;
  border-radius: 9px;
  border: none;
  background: transparent;
  color: var(--text-secondary);
  display: inline-flex;
  align-items: center;
  justify-content: center;
  cursor: pointer;
  transition: background-color 0.14s ease, color 0.14s ease;

  &:hover:not(:disabled) {
    background: var(--surface-muted, var(--surface-input));
    color: var(--text-primary);
  }

  &.danger:hover:not(:disabled) {
    color: #ef4444;
  }

  &:disabled {
    opacity: 0.45;
    cursor: default;
  }
}

.spinning {
  animation: notif-spin 0.9s linear infinite;
}

@keyframes notif-spin {
  to {
    transform: rotate(360deg);
  }
}

.notif-filter-bar {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
}

.notif-seg-pills {
  display: inline-flex;
  align-items: center;
  gap: 3px;
  padding: 3px;
  border-radius: 999px;
  background: var(--surface-muted, var(--surface-input));
}

.notif-seg-btn {
  border: none;
  background: transparent;
  color: var(--text-secondary);
  font: inherit;
  font-size: 12px;
  font-weight: 600;
  padding: 4px 11px;
  border-radius: 999px;
  cursor: pointer;
  transition: background-color 0.14s ease, color 0.14s ease;

  &.active {
    background: var(--surface-card);
    color: var(--text-primary);
    box-shadow: 0 1px 3px rgba(0, 0, 0, 0.08);
  }
}

.notif-unread-toggle {
  border: 1px solid var(--border-subtle);
  background: transparent;
  color: var(--text-secondary);
  font: inherit;
  font-size: 12px;
  font-weight: 600;
  padding: 4px 10px;
  border-radius: 999px;
  cursor: pointer;
  transition: all 0.14s ease;

  &.active {
    border-color: color-mix(in srgb, var(--color-primary) 45%, transparent);
    background: color-mix(in srgb, var(--color-primary) 12%, transparent);
    color: var(--color-primary);
  }
}

.notif-detail-meta {
  display: flex;
  align-items: center;
  gap: 8px;
  font-size: 12px;
  color: var(--text-secondary);
}

.notif-body {
  flex: 1;
  min-height: 0;
  overflow-y: auto;
  padding: 16px 20px 24px;
}

.notif-state {
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  gap: 10px;
  padding: 76px 20px;
  text-align: center;
  font-size: 13px;
  color: var(--text-secondary);
}

.notif-empty-icon {
  opacity: 0.45;
}

.notif-list {
  display: flex;
  flex-direction: column;
  gap: 10px;
}

.notif-card {
  padding: 13px 15px;
  border-radius: 16px;
  border: 1px solid var(--border-subtle);
  background: var(--surface-card);
  cursor: pointer;
  transition: border-color 0.15s ease, transform 0.15s ease, background-color 0.15s ease;

  &:hover {
    border-color: color-mix(in srgb, var(--color-primary) 35%, var(--border-subtle));
  }

  &.unread {
    background: color-mix(in srgb, var(--color-primary) 5%, var(--surface-card));
    border-color: color-mix(in srgb, var(--color-primary) 22%, var(--border-subtle));
  }
}

.notif-card-top {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  margin-bottom: 6px;
}

.notif-card-badges {
  display: inline-flex;
  align-items: center;
  gap: 6px;
}

.notif-dot {
  width: 7px;
  height: 7px;
  border-radius: 999px;
  background: #ef4444;
  flex-shrink: 0;
}

.notif-cat-tag {
  font-size: 11px;
  font-weight: 700;
  padding: 1px 7px;
  border-radius: 6px;
  background: color-mix(in srgb, #0ea5e9 14%, transparent);
  color: #0284c7;

  &[data-cat="benefit"] {
    background: color-mix(in srgb, #10b981 14%, transparent);
    color: #059669;
  }

  &[data-cat="interaction"] {
    background: color-mix(in srgb, #8b5cf6 14%, transparent);
    color: #7c3aed;
  }
}

.notif-card-right {
  display: inline-flex;
  align-items: center;
  gap: 6px;
}

.notif-time {
  font-size: 11.5px;
  color: var(--text-tertiary, var(--text-secondary));
}

.notif-card-del {
  width: 24px;
  height: 24px;
  border-radius: 6px;
  border: none;
  background: transparent;
  color: var(--text-tertiary, var(--text-secondary));
  display: inline-flex;
  align-items: center;
  justify-content: center;
  cursor: pointer;
  opacity: 0;
  transition: opacity 0.14s ease, color 0.14s ease, background-color 0.14s ease;

  &:hover:not(:disabled) {
    color: #ef4444;
    background: color-mix(in srgb, #ef4444 10%, transparent);
  }
}

.notif-card:hover .notif-card-del {
  opacity: 1;
}

.notif-card-title {
  font-size: 14px;
  font-weight: 700;
  line-height: 1.42;
  color: var(--text-primary);
}

.notif-card-summary {
  margin-top: 4px;
  font-size: 12.5px;
  line-height: 1.55;
  color: var(--text-secondary);
  display: -webkit-box;
  -webkit-line-clamp: 2;
  -webkit-box-orient: vertical;
  overflow: hidden;
}

.notif-load-more {
  display: flex;
  justify-content: center;
  padding-top: 8px;
}

.notif-detail-doc {
  padding-top: 4px;
}
</style>
