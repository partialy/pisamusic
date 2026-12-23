<template>
  <AppModal :show="show" title="兑换记录" :icon="History" :width="500" @update:show="emit('update:show', $event)" @after-leave="handleAfterLeave">
    <div class="history-body" @scroll.passive="onScroll">
      <p class="history-summary" v-if="total !== null">共 {{ total }} 条</p>
      <div v-for="item in items" :key="item.id" class="history-row">
        <div class="history-left">
          <strong>{{ item.rewardType === "vip" ? "VIP 时长" : "额外下载次数" }}</strong>
          <span>{{ item.code }}</span>
        </div>
        <div class="history-right">
          <strong>+{{ item.rewardAmount }} {{ item.rewardType === "vip" ? "天" : "次" }}</strong>
          <time>{{ formatTime(item.createdAt) }}</time>
        </div>
      </div>
      <div class="history-status" v-if="loading"><n-spin size="small" /> 正在加载…</div>
      <div class="history-status" v-else-if="error"><span>{{ error }}</span><n-button text @click="load">重试</n-button></div>
      <div class="history-status" v-else-if="!items.length">暂无兑换记录</div>
      <div class="history-status" v-else-if="hasMore"><n-button text @click="load">加载更多</n-button></div>
      <div class="history-status" v-else>没有更多记录了</div>
    </div>
    <template #footer><n-button round @click="emit('update:show', false)">关闭</n-button></template>
  </AppModal>
</template>

<script setup lang="ts">
import { ref, watch, onBeforeUnmount } from "vue";
import { NButton, NSpin } from "naive-ui";
import { History } from "lucide-vue-next";
import AppModal from "@/components/common/AppModal.vue";
import { useUserStore } from "@/store";
import type { RedemptionHistoryItem } from "@/types/redemption";
import electronAPI from "@/utils/electron";

const props = defineProps<{ show: boolean }>();
const emit = defineEmits<{ "update:show": [value: boolean]; afterLeave: [] }>();
const user = useUserStore();
const items = ref<RedemptionHistoryItem[]>([]);
const total = ref<number | null>(null);
const loading = ref(false);
const hasMore = ref(true);
const error = ref("");
let generation = 0;
let offset = 0;
const formatter = new Intl.DateTimeFormat("sv-SE", { timeZone: "Asia/Shanghai", year: "numeric", month: "2-digit", day: "2-digit", hour: "2-digit", minute: "2-digit", hour12: false });
function formatTime(value: number) { return formatter.format(new Date(value)); }

function reset() {
  generation++;
  items.value = [];
  total.value = null;
  loading.value = false;
  hasMore.value = true;
  error.value = "";
  offset = 0;
}
async function load() {
  if (!props.show || loading.value || !hasMore.value || !user.isLogin) return;
  const request = generation;
  const owner = user.userInfo.id;
  const current = () => generation === request && props.show && user.isLogin && user.userInfo.id === owner;
  loading.value = true;
  error.value = "";
  try {
    const page = await electronAPI.getRedemptionHistory({ offset, limit: 20 });
    if (!current()) return;
    const seen = new Set(items.value.map(item => item.id));
    items.value = [...items.value, ...page.list.filter(item => !seen.has(item.id))];
    total.value = page.total;
    offset = page.offset + page.list.length;
    hasMore.value = page.hasMore && page.list.length > 0;
  } catch (err) {
    if (current()) error.value = err instanceof Error ? err.message : "加载兑换记录失败";
  } finally { if (current()) loading.value = false; }
}
function onScroll(event: Event) {
  const el = event.currentTarget as HTMLElement;
  if (!error.value && el.scrollHeight - el.scrollTop - el.clientHeight < 48) void load();
}
function handleAfterLeave() {
  if (!props.show) reset();
  emit("afterLeave");
}
watch(() => props.show, visible => {
  if (visible) { reset(); void load(); }
  else generation++;
}, { immediate: true });
watch(() => [user.isLogin, user.userInfo.id], () => { reset(); emit("update:show", false); }, { flush: "sync" });
onBeforeUnmount(reset);
</script>

<style scoped>
.history-body { max-height: min(420px, 55vh); overflow-y: auto; color: var(--text-primary); }
.history-summary { margin: 0 0 8px; font-size: 12px; color: var(--text-secondary); }
.history-row { display: flex; justify-content: space-between; gap: 16px; padding: 12px 0; border-bottom: 1px solid var(--border-subtle); }
.history-left, .history-right { display: flex; flex-direction: column; gap: 5px; min-width: 0; font-size: 14px; }
.history-left span { overflow-wrap: anywhere; }
.history-right { align-items: flex-end; flex-shrink: 0; }
.history-right strong { color: var(--text-accent); }
.history-left span, .history-right time, .history-status { font-size: 12px; color: var(--text-secondary); }
.history-right time { text-align: right; }
.history-status { display: flex; align-items: center; justify-content: center; gap: 8px; padding: 16px 0; }
</style>
