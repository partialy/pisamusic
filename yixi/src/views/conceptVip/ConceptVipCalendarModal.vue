<template>
  <AppModal
    :show="!!account"
    :title="account ? `${account.nickname || '概念版账号'} · 领取日历` : '领取日历'"
    :width="500"
    @update:show="onShowChange"
  >
    <div v-if="account" class="cal-panel">
      <div class="cal-nav">
        <n-button secondary size="small" :disabled="loading || syncing" @click="shiftMonth(-1)">上月</n-button>
        <strong>{{ monthLabel }}</strong>
        <n-button secondary size="small" :disabled="loading || syncing" @click="shiftMonth(1)">下月</n-button>
      </div>

      <p class="cal-stats">
        本月成功领取 {{ successCount }} 天（北京时间 · 绿=成功 / 红=失败）
      </p>

      <div class="cal-weekdays">
        <span v-for="w in ['一', '二', '三', '四', '五', '六', '日']" :key="w">{{ w }}</span>
      </div>

      <div class="cal-grid">
        <div v-for="blank in leadingBlanks" :key="'b-' + blank" class="cal-cell is-blank" />
        <button
          v-for="cell in dayCells"
          :key="cell.day"
          type="button"
          class="cal-cell"
          :class="{
            'is-success': cell.record?.success === true,
            'is-fail': cell.record?.success === false,
            'is-today': cell.day === todayStr,
            'is-selected': cell.day === selectedDay,
          }"
          @click="selectedDay = cell.day"
        >
          <span>{{ cell.num }}</span>
        </button>
      </div>

      <div class="cal-detail">
        <strong>{{ selectedDay }}</strong>
        <p v-if="!selectedRecord">暂无本地领取记录</p>
        <p v-else>
          {{ selectedRecord.success ? "已成功领取" : "未完全成功" }} · {{ selectedRecord.summary }}
        </p>
      </div>

      <n-alert v-if="errText" type="warning" :bordered="false">{{ errText }}</n-alert>
    </div>

    <template #footer>
      <n-button type="primary" :loading="syncing" :disabled="loading" @click="syncFromServer">
        同步官方记录
      </n-button>
      <n-button secondary @click="emit('close')">关闭</n-button>
    </template>
  </AppModal>
</template>

<script setup lang="ts">
import { computed, ref, watch } from "vue";
import { NAlert, NButton } from "naive-ui";
import AppModal from "@/components/common/AppModal.vue";
import electronAPI from "@/utils/electron";
import type { ConceptVipAccountView, ConceptVipDailyRecord } from "@/types/conceptVip";

const props = defineProps<{
  account?: ConceptVipAccountView;
}>();

const emit = defineEmits<{
  close: [];
  synced: [];
}>();

function beijingToday(): string {
  const parts = new Intl.DateTimeFormat("en-CA", {
    timeZone: "Asia/Shanghai",
    year: "numeric",
    month: "2-digit",
    day: "2-digit",
  }).formatToParts(new Date());
  const p = (t: string) => parts.find((x) => x.type === t)?.value ?? "01";
  return `${p("year")}-${p("month")}-${p("day")}`;
}

const todayStr = ref(beijingToday());
const currentMonth = ref(todayStr.value.slice(0, 7));
const selectedDay = ref(todayStr.value);
const records = ref<Record<string, ConceptVipDailyRecord>>({});
const loading = ref(false);
const syncing = ref(false);
const errText = ref("");

const monthLabel = computed(() => {
  const [y, m] = currentMonth.value.split("-").map(Number);
  return `${y} 年 ${m} 月`;
});

const successCount = computed(() => Object.values(records.value).filter((r) => r.success).length);

const leadingBlanks = computed(() => {
  const [y, m] = currentMonth.value.split("-").map(Number);
  const dow = new Date(Date.UTC(y, m - 1, 1)).getUTCDay(); // 0=Sun..6=Sat
  return (dow + 6) % 7; // 0=Mon..6=Sun
});

const dayCells = computed(() => {
  const [y, m] = currentMonth.value.split("-").map(Number);
  const total = new Date(Date.UTC(y, m, 0)).getUTCDate();
  return Array.from({ length: total }, (_, idx) => {
    const num = idx + 1;
    const day = `${currentMonth.value}-${String(num).padStart(2, "0")}`;
    return { num, day, record: records.value[day] };
  });
});

const selectedRecord = computed(() => records.value[selectedDay.value]);

async function loadMonth() {
  if (!props.account) return;
  loading.value = true;
  errText.value = "";
  try {
    const list = await electronAPI.conceptVipCalendarMonth(props.account.userid, currentMonth.value);
    const map: Record<string, ConceptVipDailyRecord> = {};
    for (const item of list) map[item.day] = item;
    records.value = map;
    if (!selectedDay.value.startsWith(`${currentMonth.value}-`)) {
      selectedDay.value = `${currentMonth.value}-01`;
    }
  } catch {
    errText.value = "领取记录加载失败";
  } finally {
    loading.value = false;
  }
}

watch(
  () => props.account?.userid,
  (uid) => {
    if (!uid) return;
    todayStr.value = beijingToday();
    currentMonth.value = todayStr.value.slice(0, 7);
    selectedDay.value = todayStr.value;
    void loadMonth();
  },
  { immediate: true },
);

function shiftMonth(delta: number) {
  const [y, m] = currentMonth.value.split("-").map(Number);
  const d = new Date(Date.UTC(y, m - 1 + delta, 1));
  currentMonth.value = `${d.getUTCFullYear()}-${String(d.getUTCMonth() + 1).padStart(2, "0")}`;
  void loadMonth();
}

async function syncFromServer() {
  if (!props.account || syncing.value) return;
  syncing.value = true;
  errText.value = "";
  try {
    const nowMonth = beijingToday().slice(0, 7);
    const target = currentMonth.value === nowMonth ? undefined : currentMonth.value;
    const added = await electronAPI.conceptVipCalendarSync(props.account.userid, target);
    await loadMonth();
    emit("synced");
    window.$notification?.success({
      title: "领取日历",
      content: added > 0 ? `已从官方同步补齐 ${added} 条记录` : "已刷新，无新增记录",
    });
  } catch {
    errText.value = "同步官方记录失败，请稍后重试";
  } finally {
    syncing.value = false;
  }
}

function onShowChange(visible: boolean) {
  if (!visible) emit("close");
}
</script>

<style scoped>
.cal-panel {
  display: flex;
  flex-direction: column;
  gap: 12px;
}
.cal-nav {
  display: flex;
  justify-content: space-between;
  align-items: center;
}
.cal-stats {
  margin: 0;
  font-size: 12px;
  color: var(--text-secondary);
}
.cal-weekdays {
  display: grid;
  grid-template-columns: repeat(7, minmax(0, 1fr));
  text-align: center;
  font-size: 12px;
  color: var(--text-secondary);
}
.cal-grid {
  display: grid;
  grid-template-columns: repeat(7, minmax(0, 1fr));
  gap: 6px;
}
.cal-cell {
  height: 36px;
  border-radius: 10px;
  border: 1px solid transparent;
  background: var(--surface-panel);
  color: var(--text-primary);
  font-size: 13px;
  cursor: pointer;
  display: flex;
  align-items: center;
  justify-content: center;
}
.cal-cell.is-blank {
  background: transparent;
  cursor: default;
}
.cal-cell.is-success {
  background: rgba(16, 185, 129, 0.16);
  color: #10b981;
  font-weight: 600;
}
.cal-cell.is-fail {
  background: rgba(239, 68, 68, 0.16);
  color: #ef4444;
  font-weight: 600;
}
.cal-cell.is-today:not(.is-success):not(.is-fail) {
  color: var(--text-accent);
  font-weight: 600;
}
.cal-cell.is-selected {
  border-color: var(--color-primary);
}
.cal-detail {
  background: var(--surface-panel);
  border: 1px solid var(--border-subtle);
  border-radius: 12px;
  padding: 10px 12px;
  font-size: 13px;
}
.cal-detail p {
  margin: 4px 0 0;
  color: var(--text-secondary);
}
</style>
