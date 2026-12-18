<template>
  <div v-if="visible" class="im-header-entry">
    <n-tooltip trigger="hover" placement="bottom">
      <template #trigger>
        <n-button
          secondary
          circle
          class="im-entry-btn"
          :aria-label="tooltipText"
          @click="handleClick"
        >
          <template #icon>
            <span class="icon-wrap">
              <n-icon :component="MessageCircle" class="icon" />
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
import { MessageCircle } from "lucide-vue-next";
import { useImStore, useUserStore } from "@/store";
import { useFeedbackLoginGate } from "@/composables/useFeedbackLoginGate";

defineOptions({ name: "ImHeaderEntry" });

const imStore = useImStore();
const userStore = useUserStore();
const { requireLogin } = useFeedbackLoginGate();

const visible = computed(() => userStore.isLogin && imStore.isEnabled);
const unreadCount = computed(() => imStore.totalUnreadCount);
const unreadLabel = computed(() => (unreadCount.value > 99 ? "99+" : String(unreadCount.value)));
const tooltipText = computed(() => {
  const base = imStore.isAuthor ? "作者消息" : "联系作者";
  return unreadCount.value > 0 ? `${base}（${unreadLabel.value} 条未读）` : base;
});

function handleClick() {
  requireLogin(() => {
    void imStore.openImModal();
  });
}
</script>

<style scoped lang="scss">
.im-header-entry {
  display: inline-flex;
  align-items: center;
  margin-right: 16px;
  -webkit-app-region: no-drag;
}

.im-entry-btn {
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
