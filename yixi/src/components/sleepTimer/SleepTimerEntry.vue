<template>
  <div class="sleep-timer-entry-wrapper" :class="{ 'entry-hidden': !showEntry }">
    <n-tooltip v-if="showEntry" trigger="hover" placement="bottom">
      <template #trigger>
        <!-- 定时进行中：胶囊形状按钮 (主色) -->
        <button
          v-if="sleepTimerStore.isActive"
          type="button"
          :aria-label="entryLabel"
          class="sleep-timer-pill"
          :class="{ 'waiting-song': sleepTimerStore.isWaitingForSongEnd }"
          @click="openModal"
        >
          <n-icon v-if="builtin?.iconType !== 'none'" :component="entryIcon" :size="16" class="pill-icon" />
          <span class="pill-time">{{ sleepTimerStore.formattedRemaining }}</span>
        </button>

        <!-- 未开启定时：仅显示圆形图标按钮 -->
        <n-button
          v-else
          secondary
          :circle="builtin?.iconType !== 'none'"
          :aria-label="entryLabel"
          class="sleep-timer-btn"
          @click="openModal"
        >
          <template v-if="builtin?.iconType !== 'none'" #icon>
            <n-icon :component="entryIcon" class="icon" />
          </template>
          <span v-if="builtin?.iconType === 'none'">{{ entryLabel }}</span>
        </n-button>
      </template>
      <span>{{ tooltipText }}</span>
    </n-tooltip>

    <!-- 配置弹窗 -->
    <SleepTimerModal v-model:show="showModal" />
  </div>
</template>

<script setup lang="ts">
import { computed } from "vue";
import { useActionDialogs } from "@/action/actionDialogs";
import { NButton, NIcon, NTooltip } from "naive-ui";
import { SleepTimerIcon } from "@/icons";
import { useSleepTimerStore, useSidebarMenuStore } from "@/store";
import { sidebarBuiltinLabel } from "@/utils/sidebarBuiltin";
import { sidebarBuiltinIcon } from "@/components/sidebar/sidebarBuiltinIcon";
import SleepTimerModal from "./SleepTimerModal.vue";

defineOptions({ name: "SleepTimerEntry" });

const sleepTimerStore = useSleepTimerStore();
const sidebarMenuStore = useSidebarMenuStore();
const builtin = computed(() => sidebarMenuStore.builtinItem("sleep_timer"));
const entryLabel = computed(() => sidebarBuiltinLabel(builtin.value, "定时关闭"));
const entryIcon = computed(() => sidebarBuiltinIcon(builtin.value, SleepTimerIcon, 16));
// 已运行的定时器必须保留查看/取消入口；空闲时才遵守远端隐藏配置。
// Modal 不随入口卸载，独立 pm:// 动作仍可打开它。
const showEntry = computed(() => sleepTimerStore.isActive || sidebarMenuStore.showBuiltinEntry("sleep_timer"));
const { sleepTimerVisible: showModal } = useActionDialogs();

const tooltipText = computed(() => {
  if (sleepTimerStore.isWaitingForSongEnd) {
    return "定时倒计时已结束，将在当前歌曲播完后停止（点击查看）";
  }
  if (sleepTimerStore.enabled) {
    return `定时关闭中：剩余 ${sleepTimerStore.formattedRemainingFull}（点击查看）`;
  }
  return entryLabel.value;
});

function openModal() {
  showModal.value = true;
}
</script>

<style scoped lang="scss">
.sleep-timer-entry-wrapper {
  display: inline-flex;
  align-items: center;
  margin-right: 16px;
  -webkit-app-region: no-drag;
}

.entry-hidden { margin-right: 0; }

.sleep-timer-btn {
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

/* 主色胶囊按钮 */
.sleep-timer-pill {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  height: 34px;
  padding: 0 12px;
  border-radius: 999px;
  border: 1px solid color-mix(in srgb, var(--color-primary) 35%, transparent);
  background: color-mix(in srgb, var(--color-primary) 12%, var(--color-bg-default));
  color: var(--color-primary);
  font-size: 13px;
  font-weight: 700;
  font-variant-numeric: tabular-nums;
  cursor: pointer;
  -webkit-app-region: no-drag;
  transition: all 0.2s ease;
  box-shadow: 0 2px 8px color-mix(in srgb, var(--color-primary) 15%, transparent);

  &:hover {
    border-color: var(--color-primary);
    background: color-mix(in srgb, var(--color-primary) 18%, var(--color-bg-default));
    transform: translateY(-1px);
    box-shadow: 0 4px 12px color-mix(in srgb, var(--color-primary) 25%, transparent);
  }

  .pill-icon {
    flex-shrink: 0;
  }

  .pill-time {
    line-height: 1;
    letter-spacing: 0.3px;
  }

  &.waiting-song {
    border-color: #f59e0b;
    background: color-mix(in srgb, #f59e0b 14%, var(--color-bg-default));
    color: #d97706;
    animation: pill-glow 2s infinite ease-in-out;
  }
}

@keyframes pill-glow {
  0%, 100% {
    box-shadow: 0 0 4px rgba(245, 158, 11, 0.2);
  }
  50% {
    box-shadow: 0 0 10px rgba(245, 158, 11, 0.45);
  }
}
</style>
