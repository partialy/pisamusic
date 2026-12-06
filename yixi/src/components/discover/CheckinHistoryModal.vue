<template>
  <AppModal
    :show="show"
    title="签到记录"
    :icon="CalendarCheck2"
    :width="500"
    @update:show="emit('update:show', $event)">
    <div class="checkin-history-body">
      <div v-if="rulesNote" class="rules-note">{{ rulesNote }}</div>

      <div v-if="loading && list.length === 0" class="history-empty">
        <n-spin size="small" />
        <span>正在加载签到记录…</span>
      </div>

      <div v-else-if="list.length === 0" class="history-empty">
        暂无签到记录，完成今日签到后将在这里展示。
      </div>

      <div v-else class="history-list">
        <div v-for="item in list" :key="item.id" class="history-row">
          <div class="history-left">
            <div class="history-day">{{ item.checkinDay }}</div>
            <div class="history-meta">第 {{ item.cycleDay }} 天 · 连续 {{ item.streakDays }} 天</div>
          </div>
          <div class="history-reward">{{ item.rewardLabel || `+${item.extraQuota} 首配额` }}</div>
        </div>
      </div>

      <div v-if="hasMore" class="history-more">
        <n-button size="small" secondary :loading="loading" @click="loadMore">
          加载更多
        </n-button>
      </div>
    </div>

    <template #footer>
      <n-button type="primary" @click="emit('update:show', false)">关闭</n-button>
    </template>
  </AppModal>
</template>

<script setup lang="ts">
import { ref, watch } from "vue";
import { NButton, NSpin } from "naive-ui";
import { CalendarCheck2 } from "lucide-vue-next";
import AppModal from "@/components/common/AppModal.vue";
import type { CheckinLogItem } from "@/types/discoverNative";

const props = defineProps<{
  show: boolean;
  rulesNote?: string;
}>();

const emit = defineEmits<{
  "update:show": [value: boolean];
}>();

const loading = ref(false);
const list = ref<CheckinLogItem[]>([]);
const hasMore = ref(false);
const offset = ref(0);

async function fetchPage(reset: boolean) {
  if (loading.value) return;
  loading.value = true;
  try {
    const nextOffset = reset ? 0 : offset.value;
    const page = await window.electronAPI.getCheckinHistory({ offset: nextOffset, limit: 20 });
    const incoming = Array.isArray(page?.list) ? page.list : [];
    list.value = reset ? incoming : [...list.value, ...incoming];
    offset.value = nextOffset + incoming.length;
    hasMore.value = Boolean(page?.hasMore);
  } catch (err) {
    window.$message?.error?.(err instanceof Error ? err.message : "加载签到记录失败");
  } finally {
    loading.value = false;
  }
}

function loadMore() {
  void fetchPage(false);
}

watch(
  () => props.show,
  (visible) => {
    if (visible) {
      void fetchPage(true);
    }
  },
);
</script>

<style scoped>
.checkin-history-body {
  display: flex;
  flex-direction: column;
  gap: 12px;
  max-height: 420px;
  overflow-y: auto;
}

.rules-note {
  padding: 10px 12px;
  border-radius: var(--radius-control);
  background: var(--surface-card);
  border: 1px solid var(--border-subtle);
  color: var(--text-secondary);
  font-size: 12px;
  line-height: 1.5;
}

.history-empty {
  display: flex;
  align-items: center;
  justify-content: center;
  gap: 8px;
  padding: 36px 16px;
  color: var(--text-secondary);
  font-size: 13px;
}

.history-list {
  display: flex;
  flex-direction: column;
  gap: 8px;
}

.history-row {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  padding: 10px 12px;
  border-radius: var(--radius-control);
  background: var(--surface-card);
  border: 1px solid var(--border-subtle);
}

.history-left {
  display: flex;
  flex-direction: column;
  gap: 2px;
}

.history-day {
  font-size: 13px;
  font-weight: 600;
  color: var(--text-primary);
}

.history-meta {
  font-size: 12px;
  color: var(--text-secondary);
}

.history-reward {
  flex-shrink: 0;
  padding: 3px 10px;
  border-radius: var(--radius-pill);
  background: rgba(16, 185, 129, 0.14);
  color: #10b981;
  font-size: 12px;
  font-weight: 600;
}

.history-more {
  display: flex;
  justify-content: center;
  padding-top: 4px;
}
</style>
