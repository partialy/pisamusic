<template>
  <div v-if="visible" class="notification-header-entry">
    <n-tooltip trigger="hover" placement="bottom">
      <template #trigger>
        <n-button
          secondary
          circle
          class="notification-entry-btn"
          :aria-label="tooltipText"
          @click="handleClick"
        >
          <template #icon>
            <span class="icon-wrap">
              <n-icon :component="Bell" class="icon" />
              <span v-if="unreadCount > 0" class="unread-badge">
                {{ unreadLabel }}
              </span>
            </span>
          </template>
        </n-button>
      </template>
      <span>{{ tooltipText }}</span>
    </n-tooltip>
  </div>
</template>

<script setup lang="ts">
import { computed } from "vue";
import { NButton, NIcon, NTooltip } from "naive-ui";
import { Bell } from "lucide-vue-next";
import { useNotificationStore, useRuntimeConfigStore, useUserStore } from "@/store";
import { useFeedbackLoginGate } from "@/composables/useFeedbackLoginGate";

defineOptions({ name: "NotificationHeaderEntry" });

const notificationStore = useNotificationStore();
const runtimeConfig = useRuntimeConfigStore();
const userStore = useUserStore();
const { requireLogin } = useFeedbackLoginGate();

const visible = computed(() => userStore.isLogin && !runtimeConfig.localMode);
const unreadCount = computed(() => notificationStore.unreadCount);
const unreadLabel = computed(() => (unreadCount.value > 99 ? "99+" : String(unreadCount.value)));
const tooltipText = computed(() =>
  unreadCount.value > 0 ? `站内通知（${unreadLabel.value} 条未读）` : "站内通知",
);

function handleClick() {
  requireLogin(() => {
    void notificationStore.openDrawer();
  });
}
</script>

<style scoped lang="scss">
.notification-header-entry {
  display: inline-flex;
  align-items: center;
  margin-right: 16px;
  -webkit-app-region: no-drag;
}

.notification-entry-btn {
  -webkit-app-region: no-drag;
  cursor: pointer;

  .icon {
    transition: color 0.2s ease-in-out;
  }

  &:hover .icon {
    color: var(--color-primary);
  }
}

.icon-wrap {
  position: relative;
  display: inline-flex;
  align-items: center;
  justify-content: center;
}

.unread-badge {
  position: absolute;
  top: -7px;
  right: -9px;
  min-width: 15px;
  height: 15px;
  padding: 0 4px;
  border-radius: 999px;
  background: #ef4444;
  color: #ffffff;
  font-size: 10px;
  font-weight: 700;
  line-height: 15px;
  text-align: center;
  box-sizing: border-box;
  box-shadow: 0 0 0 2px var(--color-bg-default);
  pointer-events: none;
}
</style>
