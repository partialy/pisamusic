<template>
  <section class="discover-checkin-panel" aria-label="每日签到">
    <div v-if="loading && !status" class="checkin-state">正在加载签到状态…</div>
    <div v-else-if="error && !status" class="checkin-state">
      <span>{{ error }}</span>
      <n-button size="small" secondary @click="refresh">重试</n-button>
    </div>

    <div class="checkin-card">
      <div class="checkin-card-head">
        <div>
          <strong class="streak-title">连续签到 {{ status?.currentStreak ?? "—" }} 天</strong>
          <p class="streak-sub">累计签到 {{ status?.totalDays ?? "—" }} 天</p>
        </div>
        <n-button v-if="!user.isLogin" type="primary" @click="openAccountLogin()">去登录</n-button>
        <n-button
          v-else
          type="primary"
          :loading="submitting"
          :disabled="!status?.enabled || status.checkedInToday || loading"
          @click="checkin">
          {{ status?.checkedInToday ? "今日已签到" : "立即签到" }}
        </n-button>
      </div>

      <div class="checkin-rewards">
        <button
          v-for="reward in status?.rewards ?? []"
          :key="reward.day"
          type="button"
          class="reward-cell"
          :class="{
            done: user.isLogin && reward.day <= (status?.completedCycleDays ?? 0),
            today: reward.day === (status?.checkedInToday ? status.completedCycleDays : status?.nextCycleDay),
          }"
          @click="openReward(reward)">
          <span>第 {{ reward.day }} 天</span>
          <strong>{{ rewardText(reward) }}</strong>
          <span v-if="user.isLogin && reward.day <= (status?.completedCycleDays ?? 0)" class="reward-check">✓</span>
        </button>
      </div>

      <p v-if="status?.rulesNote" class="checkin-note">{{ status.rulesNote }}</p>
    </div>

    <div class="checkin-card">
      <div class="checkin-card-head">
        <strong class="section-subtitle">{{ status?.monthKey || "当月" }} 签到日历</strong>
        <n-button size="small" secondary :disabled="!user.isLogin" @click="historyVisible = true">签到记录</n-button>
      </div>
      <div class="checkin-calendar">
        <span v-for="day in ['一', '二', '三', '四', '五', '六', '日']" :key="day" class="weekday">{{ day }}</span>
        <span v-for="n in monthPadding" :key="'pad-' + n" />
        <button
          v-for="day in monthDays"
          :key="day"
          type="button"
          class="day-cell"
          :class="{ done: logs.has(day), today: day === status?.serverDay }"
          @click="openDay(day)">
          <span>{{ Number(day.slice(-2)) }}</span>
          <small v-if="logs.has(day)">✓</small>
        </button>
      </div>
      <p v-if="!user.isLogin" class="checkin-note">登录后查看个人签到记录。</p>
      <p v-else-if="status && !status.monthLogs" class="checkin-note">当前服务端仅提供近期记录。</p>
    </div>

    <button type="button" class="checkin-card checkin-balance" @click="openLedger">
      <span>永久额外下载次数</span>
      <strong>{{ user.isLogin ? (status?.extraRemaining ?? "—") : "—" }} 次 ›</strong>
    </button>

    <CheckinHistoryModal v-model:show="historyVisible" :rules-note="status?.rulesNote" :revision="revision" />
    <ExtraQuotaHistoryModal
      v-model:show="ledgerVisible"
      :balance="user.isLogin ? (status?.extraRemaining ?? null) : null"
      :revision="revision" />
    <AppModal v-model:show="rewardVisible" title="签到奖励详情">
      <p class="reward-modal-text">{{ detail }}</p>
    </AppModal>
  </section>
</template>

<script setup lang="ts">
import { computed, onBeforeUnmount, ref, watch } from "vue";
import { NButton } from "naive-ui";
import { useUserStore } from "@/store";
import { useAccountLoginDialog } from "@/composables/useAccountLoginDialog";
import type { CheckinRewardItem, CheckinStatus } from "@/types/discoverNative";
import AppModal from "@/components/common/AppModal.vue";
import CheckinHistoryModal from "@/components/discover/CheckinHistoryModal.vue";
import ExtraQuotaHistoryModal from "@/components/discover/ExtraQuotaHistoryModal.vue";
import electronAPI from "@/utils/electron";

defineOptions({ name: "DiscoverCheckinPanel" });

const emit = defineEmits<{
  statusChange: [status: CheckinStatus | null];
}>();

const user = useUserStore();
const { openAccountLogin } = useAccountLoginDialog();

const status = ref<CheckinStatus | null>(null);
const loading = ref(false);
const submitting = ref(false);
const error = ref("");
const historyVisible = ref(false);
const ledgerVisible = ref(false);
const rewardVisible = ref(false);
const detail = ref("");
const revision = ref(0);

let generation = 0;
let request = 0;

const logs = computed(
  () => new Map((status.value?.monthLogs ?? status.value?.recentLogs ?? []).map((log) => [log.checkinDay, log])),
);
const month = computed(() =>
  /^\d{4}-\d{2}$/.test(status.value?.monthKey ?? "") ? status.value!.monthKey : "",
);
const monthPadding = computed(() =>
  month.value ? (new Date(`${month.value}-01T00:00:00Z`).getUTCDay() + 6) % 7 : 0,
);
const monthDays = computed(() => {
  if (!month.value) return [];
  const [y, m] = month.value.split("-").map(Number);
  return Array.from(
    { length: new Date(Date.UTC(y, m, 0)).getUTCDate() },
    (_, i) => `${month.value}-${String(i + 1).padStart(2, "0")}`,
  );
});

function rewardText(reward: CheckinRewardItem) {
  return (
    reward.label ||
    [
      reward.extraQuota > 0 ? `额外配额 +${reward.extraQuota} 次` : "",
      reward.vipDays > 0 ? `VIP +${reward.vipDays} 天` : "",
    ]
      .filter(Boolean)
      .join(" · ") ||
    "签到奖励"
  );
}

function openReward(reward: CheckinRewardItem) {
  detail.value = `第 ${reward.day} 天 · ${rewardText(reward)}`;
  rewardVisible.value = true;
}

function openDay(day: string) {
  const log = logs.value.get(day);
  detail.value =
    `${day} · ` +
    (log
      ? log.rewardLabel ||
        `额外配额 +${log.extraQuotaGranted ?? log.extraQuota ?? 0} 次 · VIP +${log.vipDaysGranted ?? log.vipDays ?? 0} 天`
      : "暂无签到记录");
  rewardVisible.value = true;
}

async function refresh() {
  const ticket = ++request;
  loading.value = true;
  error.value = "";
  try {
    const data = await electronAPI.getCheckinStatus();
    if (ticket === request) {
      status.value = data;
      emit("statusChange", data);
    }
  } catch {
    if (ticket === request) {
      error.value = "签到状态加载失败";
    }
  } finally {
    if (ticket === request) {
      loading.value = false;
    }
  }
}

function openLedger() {
  if (!user.isLogin) {
    openAccountLogin();
    return;
  }
  ledgerVisible.value = true;
  void refresh();
}

async function checkin() {
  if (!user.isLogin || submitting.value || !status.value?.enabled || status.value.checkedInToday) return;
  const ticket = generation;
  submitting.value = true;
  try {
    const result = await electronAPI.submitCheckin();
    if (ticket !== generation) return;
    window.$message?.success?.(result.reward?.label || "签到成功");
    status.value = {
      ...status.value!,
      checkedInToday: true,
      extraRemaining: result.extraRemaining,
    };
    emit("statusChange", status.value);
    await refresh();
    if (ticket === generation) revision.value++;
    if (ticket === generation && (result.reward?.vipDays ?? result.todayReward?.vipDays ?? 0) > 0) {
      try {
        const session = await electronAPI.refreshAccountSession({ forceNetwork: true });
        if (ticket === generation) user.applySession(session);
      } catch {
        // 个人权益稍后刷新
      }
    }
  } catch (err) {
    if (ticket === generation) {
      window.$message?.error?.(err instanceof Error ? err.message : "签到失败");
    }
  } finally {
    if (ticket === generation) submitting.value = false;
  }
}

watch(
  () => [user.isLogin, user.userInfo?.id],
  () => {
    generation++;
    request++;
    status.value = null;
    submitting.value = false;
    historyVisible.value = false;
    ledgerVisible.value = false;
    rewardVisible.value = false;
    emit("statusChange", null);
    void refresh();
  },
  { immediate: true, flush: "sync" },
);

onBeforeUnmount(() => {
  generation++;
  request++;
});

defineExpose({ refresh });
</script>

<style scoped>
.discover-checkin-panel {
  display: flex;
  flex-direction: column;
  gap: 14px;
}

.checkin-state {
  display: flex;
  align-items: center;
  gap: 10px;
  font-size: 13px;
  color: var(--text-secondary);
}

.checkin-card {
  padding: 18px 20px;
  border-radius: var(--radius-control);
  background: var(--surface-card);
  border: 1px solid var(--border-subtle);
  color: var(--text-primary);
}

.checkin-card-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
}

.streak-title {
  font-size: 16px;
  font-weight: 700;
}

.streak-sub {
  margin: 4px 0 0;
  font-size: 12.5px;
  color: var(--text-secondary);
}

.section-subtitle {
  font-size: 15px;
  font-weight: 700;
}

.checkin-rewards,
.checkin-calendar {
  display: grid;
  grid-template-columns: repeat(7, minmax(0, 1fr));
  gap: 8px;
  margin-top: 14px;
}

.reward-cell,
.day-cell {
  min-width: 0;
  border: 1px solid var(--border-subtle);
  border-radius: var(--radius-control);
  background: var(--surface-input);
  color: var(--text-primary);
  cursor: pointer;
  padding: 10px 4px;
  display: flex;
  align-items: center;
  justify-content: center;
  flex-direction: column;
  gap: 4px;
  overflow-wrap: anywhere;
  transition: border-color 0.15s ease, background-color 0.15s ease;
}

.reward-cell {
  font-size: 12px;
  min-height: 76px;
}

.reward-cell strong {
  font-size: 13px;
}

.day-cell {
  min-height: 44px;
  font-size: 13px;
}

.weekday {
  text-align: center;
  color: var(--text-secondary);
  font-size: 12px;
  padding-bottom: 4px;
}

.done {
  color: var(--color-primary);
  border-color: color-mix(in srgb, var(--color-primary) 35%, transparent);
}

.today {
  border-color: var(--color-primary);
  background: color-mix(in srgb, var(--color-primary) 10%, transparent);
}

.reward-check {
  font-size: 11px;
  font-weight: 700;
}

.checkin-note {
  margin: 12px 0 0;
  font-size: 12.5px;
  color: var(--text-secondary);
}

.checkin-balance {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  width: 100%;
  cursor: pointer;
  text-align: left;
  font: inherit;
}

.checkin-balance span {
  font-size: 13.5px;
  color: var(--text-secondary);
}

.checkin-balance strong {
  font-size: 15.5px;
  font-weight: 700;
}

.reward-modal-text {
  margin: 0;
  font-size: 13.5px;
  color: var(--text-primary);
}
</style>
