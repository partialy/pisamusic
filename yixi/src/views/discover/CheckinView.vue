<template>
  <section class="checkin-page">
    <header><h2>每日签到</h2><n-button secondary @click="router.push('/discover')">返回发现</n-button></header>
    <div v-if="loading">正在加载签到状态…</div>
    <div v-if="error">{{ error }} <n-button size="small" @click="refresh">重试</n-button></div>
    <div class="panel">
      <header><div><strong>连续签到 {{ status?.currentStreak ?? "—" }} 天</strong><p>累计签到 {{ status?.totalDays ?? "—" }} 天</p></div>
        <n-button v-if="!user.isLogin" type="primary" @click="openAccountLogin()">去登录</n-button>
        <n-button v-else type="primary" :loading="submitting" :disabled="!status?.enabled || status.checkedInToday || loading" @click="checkin">{{ status?.checkedInToday ? "今日已签到" : "立即签到" }}</n-button>
      </header>
      <div class="rewards">
        <button v-for="reward in status?.rewards ?? []" :key="reward.day" class="reward" :class="{done: user.isLogin && reward.day <= (status?.completedCycleDays ?? 0), today: reward.day === (status?.checkedInToday ? status.completedCycleDays : status?.nextCycleDay)}" @click="detail = '第 '+reward.day+' 天 · '+rewardText(reward); rewardVisible = true">
          <span>第 {{ reward.day }} 天</span><strong>{{ rewardText(reward) }}</strong>
          <span v-if="user.isLogin && reward.day <= (status?.completedCycleDays ?? 0)">✓</span>
        </button>
      </div>
      <p>{{ status?.rulesNote }}</p>
    </div>
    <div class="panel">
      <header><strong>{{ status?.monthKey || "当月" }} 签到日历</strong><n-button size="small" secondary :disabled="!user.isLogin" @click="historyVisible = true">签到记录</n-button></header>
      <div class="calendar">
        <span v-for="day in ['一','二','三','四','五','六','日']" :key="day" class="weekday">{{ day }}</span>
        <span v-for="n in monthPadding" :key="'pad'+n"></span>
        <button v-for="day in monthDays" :key="day" class="day" :class="{done: logs.has(day), today: day === status?.serverDay}" @click="openDay(day)">
          <span>{{ Number(day.slice(-2)) }}</span><small v-if="logs.has(day)">✓</small>
        </button>
      </div>
      <p v-if="!user.isLogin">登录后查看个人签到记录。</p>
      <p v-else-if="status && !status.monthLogs">当前服务端仅提供近期记录。</p>
    </div>
    <button class="panel balance" @click="openLedger">
      <span>永久额外配额</span><strong>{{ user.isLogin ? status?.extraRemaining ?? "—" : "—" }} 次 ›</strong>
    </button>
    <CheckinHistoryModal v-model:show="historyVisible" :rules-note="status?.rulesNote" :revision="revision" />
    <ExtraQuotaHistoryModal v-model:show="ledgerVisible" :balance="user.isLogin ? status?.extraRemaining ?? null : null" :revision="revision" />
    <AppModal v-model:show="rewardVisible" title="签到奖励详情"><p>{{ detail }}</p></AppModal>
  </section>
</template>
<script setup lang="ts">
import { computed, ref, watch, onBeforeUnmount } from "vue";
import { NButton } from "naive-ui";
import { useRouter } from "vue-router";
import { useUserStore } from "@/store";
import { useAccountLoginDialog } from "@/composables/useAccountLoginDialog";
import type { CheckinStatus, CheckinRewardItem } from "@/types/discoverNative";
import AppModal from "@/components/common/AppModal.vue";
import CheckinHistoryModal from "@/components/discover/CheckinHistoryModal.vue";
import ExtraQuotaHistoryModal from "@/components/discover/ExtraQuotaHistoryModal.vue";
import electronAPI from "@/utils/electron";
defineOptions({name:"CheckinView"});
const router = useRouter();
const user = useUserStore();
const { openAccountLogin } = useAccountLoginDialog();
const status = ref<CheckinStatus | null>(null);
const loading = ref(false), submitting = ref(false), error = ref("");
const historyVisible = ref(false), ledgerVisible = ref(false), rewardVisible = ref(false), detail = ref("");
const revision = ref(0);
let generation = 0, request = 0;
const logs = computed(() => new Map((status.value?.monthLogs ?? status.value?.recentLogs ?? []).map(log => [log.checkinDay, log])));
const month = computed(() => /^\d{4}-\d{2}$/.test(status.value?.monthKey ?? "") ? status.value!.monthKey : "");
const monthPadding = computed(() => month.value ? (new Date(month.value + "-01T00:00:00Z").getUTCDay()+6)%7 : 0);
const monthDays = computed(() => {
  if (!month.value) return [];
  const [y,m] = month.value.split("-").map(Number);
  return Array.from({length: new Date(Date.UTC(y,m,0)).getUTCDate()}, (_,i) => month.value+"-"+String(i+1).padStart(2,"0"));
});
function rewardText(reward: CheckinRewardItem) {
  return reward.label || [reward.extraQuota > 0 ? `额外配额 +${reward.extraQuota} 次` : "", reward.vipDays > 0 ? `VIP +${reward.vipDays} 天` : ""].filter(Boolean).join(" · ") || "签到奖励";
}
function openDay(day: string) {
  const log = logs.value.get(day);
  detail.value = day + " · " + (log ? log.rewardLabel || `额外配额 +${log.extraQuotaGranted ?? log.extraQuota ?? 0} 次 · VIP +${log.vipDaysGranted ?? log.vipDays ?? 0} 天` : "暂无签到记录");
  rewardVisible.value = true;
}
async function refresh() {
  const ticket = ++request;
  loading.value = true; error.value = "";
  try {
    const data = await electronAPI.getCheckinStatus();
    if (ticket === request) status.value = data;
  } catch { if (ticket === request) error.value = "签到状态加载失败"; }
  finally { if (ticket === request) loading.value = false; }
}
function openLedger() {
  if (!user.isLogin) { openAccountLogin(); return; }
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
    status.value = {...status.value!, checkedInToday: true, extraRemaining: result.extraRemaining};
    await refresh();
    if (ticket === generation) revision.value++;
    if (ticket === generation && (result.reward?.vipDays ?? result.todayReward?.vipDays ?? 0) > 0) {
      try { const session = await electronAPI.refreshAccountSession({forceNetwork:true}); if (ticket === generation) user.applySession(session); } catch { /* 个人权益稍后刷新 */ }
    }
  } catch (err) { if (ticket === generation) window.$message?.error?.(err instanceof Error ? err.message : "签到失败"); }
  finally { if (ticket === generation) submitting.value = false; }
}
watch(() => [user.isLogin,user.userInfo?.id], () => {
  generation++; request++; status.value = null; submitting.value = false;
  historyVisible.value = ledgerVisible.value = rewardVisible.value = false;
  void refresh();
}, {immediate:true, flush:"sync"});
onBeforeUnmount(() => { generation++; request++; });
</script>
<style scoped>
.checkin-page { flex:1; min-width:0; overflow:auto; padding:20px 24px; display:flex; flex-direction:column; gap:16px; max-width:960px; width:100%; margin:0 auto; box-sizing:border-box; }
header,.balance { display:flex; align-items:center; justify-content:space-between; gap:12px; }
h2,p { margin:0; }
p { color:var(--text-secondary); font-size:13px; margin-top:8px; }
.panel { padding:16px; background:var(--surface-card); border:1px solid var(--border-subtle); border-radius:var(--radius-control); color:var(--text-primary); }
.rewards,.calendar { display:grid; grid-template-columns:repeat(7,minmax(0,1fr)); gap:6px; margin-top:16px; }
.reward,.day { min-width:0; border:1px solid var(--border-subtle); border-radius:var(--radius-control); background:var(--surface-input); color:var(--text-primary); cursor:pointer; padding:8px 3px; display:flex; align-items:center; justify-content:center; flex-direction:column; gap:4px; overflow-wrap:anywhere; }
.reward { font-size:12px; min-height:74px; }
.day { min-height:44px; }
.weekday { text-align:center; color:var(--text-secondary); font-size:12px; }
.done { color:var(--text-accent); }
.today { border-color:var(--text-accent); }
.balance { cursor:pointer; text-align:left; }
@media(max-width:650px){.checkin-page{padding:12px}.panel{padding:10px}.rewards,.calendar{gap:3px}}
</style>
