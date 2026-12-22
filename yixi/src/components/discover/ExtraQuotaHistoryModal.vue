<template>
  <AppModal :show="show" title="永久额外配额流水" :width="560" @update:show="emit('update:show', $event)">
    <div class="ledger">
      <div class="balance">当前余额 <strong>{{ displayBalance ?? "—" }}</strong> 次</div>
      <div v-if="!user.isLogin">请先登录后查看个人流水。</div>
      <div v-else-if="loading && !rows.length">正在加载…</div>
      <div v-else-if="!rows.length && !error">暂无永久额外配额流水</div>
      <div v-for="row in rows" :key="row.id" class="entry">
        <div><strong>{{ extraQuotaSourceLabel(row.sourceType) }}</strong><small>{{ date(row.createdAt) }}</small></div>
        <div class="right"><strong :class="{ positive: row.delta > 0 }">{{ row.delta > 0 ? "+" : "" }}{{ row.delta }}</strong><small>余额 {{ row.balanceAfter }} 次</small></div>
      </div>
      <div v-if="error" class="status">{{ error }} <n-button size="small" @click="load()">重试</n-button></div>
      <n-button v-else-if="more" secondary :loading="loading" @click="load()">加载更多</n-button>
      <small v-else-if="rows.length" class="status">已展示全部流水</small>
    </div>
  </AppModal>
</template>

<script setup lang="ts">
import { computed, ref, watch, onBeforeUnmount } from "vue";
import { NButton } from "naive-ui";
import AppModal from "@/components/common/AppModal.vue";
import { useUserStore } from "@/store";
import { extraQuotaSourceLabel, type ExtraQuotaLog } from "@/types/discoverNative";
import electronAPI from "@/utils/electron";
const props = defineProps<{show: boolean; balance: number | null; revision: number}>();
const emit = defineEmits<{"update:show": [value: boolean]}>();
const user = useUserStore();
const rows = ref<ExtraQuotaLog[]>([]);
const fetchedBalance = ref<number | null>(null);
const displayBalance = computed(() => props.balance ?? fetchedBalance.value);
const loading = ref(false);
const more = ref(false);
const error = ref("");
let generation = 0;
let offset = 0;
function reset() {
  generation++;
  rows.value = []; offset = 0; more.value = false; loading.value = false; error.value = ""; fetchedBalance.value = null;
}
async function load() {
  if (!props.show || !user.isLogin || loading.value) return;
  const ticket = ++generation;
  loading.value = true; error.value = "";
  try {
    if (props.balance === null) {
      void electronAPI.getCheckinStatus().then((status) => {
        if (ticket === generation && status && typeof status.extraRemaining === "number") {
          fetchedBalance.value = status.extraRemaining;
        }
      }).catch(() => undefined);
    }
    const page = await electronAPI.getExtraQuotaHistory({offset, limit: 20});
    if (ticket !== generation) return;
    rows.value.push(...page.list); offset += page.list.length;
    more.value = page.hasMore && page.list.length > 0;
  } catch { if (ticket === generation) error.value = "流水加载失败，请重试"; }
  finally { if (ticket === generation) loading.value = false; }
}
function date(ms: number) {
  return new Date(ms).toLocaleString("zh-CN", { timeZone: "Asia/Shanghai", hour12: false });
}
watch(() => [user.isLogin, user.userInfo?.id], () => {
  reset();
  if (props.show) emit("update:show", false);
}, {flush: "sync"});
watch(() => [props.show, props.revision], () => { reset(); if (props.show) void load(); }, {immediate: true, flush: "sync"});
onBeforeUnmount(reset);
</script>

<style scoped>
.ledger { display:flex; flex-direction:column; gap:10px; max-height:55vh; overflow:auto; }
.balance,.entry { padding:12px; background:var(--surface-card); border:1px solid var(--border-subtle); border-radius:var(--radius-control); }
.balance strong { font-size:24px; }
.entry { display:flex; justify-content:space-between; align-items:center; gap:12px; }
.entry div { display:flex; flex-direction:column; gap:4px; }
.right { text-align:right; }
small,.status { color:var(--text-secondary); }
.positive { color:var(--text-accent); }
</style>
