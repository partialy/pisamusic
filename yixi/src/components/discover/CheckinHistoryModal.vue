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

      <div v-else-if="error && list.length === 0" class="history-empty">{{ error }} <n-button @click="fetchPage(true)">重试</n-button></div>
      <div v-else-if="list.length === 0" class="history-empty">
        暂无签到记录，完成今日签到后将在这里展示。
      </div>

      <div v-else class="history-list">
        <div v-for="item in list" :key="item.id" class="history-row">
          <div class="history-left">
            <div class="history-day">{{ item.checkinDay }}</div>
            <div class="history-meta">第 {{ item.cycleDay }} 天 · 连续 {{ item.streakDays }} 天</div>
          </div>
          <div class="history-reward">{{ item.rewardLabel || [ (item.extraQuotaGranted ?? item.extraQuota ?? 0) > 0 ? `额外配额 +${item.extraQuotaGranted ?? item.extraQuota} 次` : "", (item.vipDaysGranted ?? item.vipDays ?? 0) > 0 ? `VIP +${item.vipDaysGranted ?? item.vipDays} 天` : "" ].filter(Boolean).join(" · ") || "签到奖励" }}</div>
        </div>
      </div>

      <div v-if="error && list.length" class="history-more"><n-button @click="loadMore">重试</n-button></div>
      <div v-else-if="hasMore" class="history-more">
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
import { ref, watch, onBeforeUnmount } from "vue";
import { useUserStore } from "@/store";
import { NButton, NSpin } from "naive-ui";
import { CalendarCheck2 } from "lucide-vue-next";
import AppModal from "@/components/common/AppModal.vue";
import type { CheckinLogItem } from "@/types/discoverNative";
import electronAPI from "@/utils/electron";

const props = defineProps<{
  show: boolean;
  rulesNote?: string;
  revision?: number;
}>();

const emit = defineEmits<{
  "update:show": [value: boolean];
}>();

const loading = ref(false);
const list = ref<CheckinLogItem[]>([]);
const hasMore = ref(false);
const offset = ref(0);
const user = useUserStore();
const error = ref("");
let generation = 0;
function reset() { generation++; list.value = []; offset.value = 0; hasMore.value = false; loading.value = false; error.value = ""; }

async function fetchPage(reset: boolean) {
  if (loading.value || !props.show || !user.isLogin) return;
  const ticket = ++generation;
  loading.value = true; error.value = "";
  try {
    const nextOffset = reset ? 0 : offset.value;
    const page = await electronAPI.getCheckinHistory({ offset: nextOffset, limit: 20 });
    if (ticket !== generation) return;
    const incoming = Array.isArray(page?.list) ? page.list : [];
    list.value = reset ? incoming : [...list.value, ...incoming];
    offset.value = nextOffset + incoming.length;
    hasMore.value = Boolean(page?.hasMore) && incoming.length > 0;
  } catch (err) {
    if (ticket === generation) error.value = "加载签到记录失败";
  } finally {
    if (ticket === generation) loading.value = false;
  }
}

function loadMore() {
  void fetchPage(false);
}

watch(() => [user.isLogin, user.userInfo?.id], () => { reset(); if (props.show) emit("update:show", false); }, {flush:"sync"});
watch(() => [props.show, props.revision], () => { reset(); if (props.show) void fetchPage(true); }, {immediate:true, flush:"sync"});
onBeforeUnmount(reset);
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
