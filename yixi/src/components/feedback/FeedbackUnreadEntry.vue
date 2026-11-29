<template>
  <div class="feedback-unread-entry">
    <n-tooltip trigger="hover" placement="bottom">
      <template #trigger>
        <n-button secondary circle class="feedback-unread-btn" @click="handleClick">
          <template #icon>
            <span class="icon-wrap">
              <n-icon :component="MessageSquareText" class="icon" />
              <span class="unread-dot" />
            </span>
          </template>
        </n-button>
      </template>
      <span>有反馈回复未查看</span>
    </n-tooltip>
  </div>
</template>

<script setup lang="ts">
import { NButton, NIcon, NTooltip } from "naive-ui";
import { MessageSquareText } from "lucide-vue-next";
import { useFeedbackUnreadStore } from "@/store/feedbackUnread";
import { useFeedbackHistoryDialog } from "@/composables/useFeedbackHistoryDialog";
import { useFeedbackLoginGate } from "@/composables/useFeedbackLoginGate";

defineOptions({ name: "FeedbackUnreadEntry" });

const { markAllRead } = useFeedbackUnreadStore();
const { openFeedbackHistory } = useFeedbackHistoryDialog();
const { requireLogin } = useFeedbackLoginGate();

// 无未读时组件在 Header 中整体不渲染，这里只处理已展示的点击
function handleClick() {
  requireLogin(() => {
    openFeedbackHistory();
    void markAllRead();
  });
}
</script>

<style scoped lang="scss">
/* 与定时关闭入口保持一致：根节点声明 no-drag，右侧间距 16px */
.feedback-unread-entry {
  display: inline-flex;
  align-items: center;
  margin-right: 16px;
  -webkit-app-region: no-drag;
}

.feedback-unread-btn {
  -webkit-app-region: no-drag;
  cursor: pointer;

  .icon {
    transition: color 0.2s ease-in-out;
  }

  &:hover {
    .icon {
      color: var(--color-primary);
    }
  }
}

.icon-wrap {
  position: relative;
  display: inline-flex;
  align-items: center;
  justify-content: center;
}

.unread-dot {
  position: absolute;
  top: -2px;
  right: -2px;
  width: 7px;
  height: 7px;
  border-radius: 999px;
  background: #ef4444;
  box-shadow: 0 0 0 2px var(--color-bg-default);
}
</style>
