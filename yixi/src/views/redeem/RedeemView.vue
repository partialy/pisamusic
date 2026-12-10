<template>
  <main class="redeem-page">
    <header><h1>兑换码中心</h1><p>输入兑换码以兑换奖励</p></header>
    <section class="redeem-card account">
      <n-avatar round :size="48" :src="user.isLogin ? (user.userInfo.avatarUrl || user.userInfo.avatar || avatar) : avatar" />
      <div class="account-text">
        <strong>{{ user.isLogin ? getAccountDisplayName(user.userInfo) : "游客模式" }}</strong>
        <span>{{ user.isLogin ? (isSystemVipActive(user) ? "特权有效" : "普通账号") : "登录后兑换奖励" }}</span>
        <span v-if="user.isLogin">额外下载次数：{{ quota === null ? "—" : quota }}</span>
      </div>
      <n-button v-if="!user.isLogin" round secondary @click="login">去登录</n-button>
    </section>
    <form class="redeem-card" @submit.prevent="submit">
      <label for="redemption-code">兑换码</label>
      <input id="redemption-code" v-model="code" autocomplete="off" spellcheck="false" maxlength="64" placeholder="请输入兑换码" :disabled="busy" @blur="code = normalizeRedemptionCode(code)" />
      <n-button type="primary" round block attr-type="submit" :loading="busy" :disabled="user.isLogin && !code.trim()">立即兑换</n-button>
      <n-button text type="primary" attr-type="button" @click="openHistory">兑换记录 ›</n-button>
      <p v-if="message" class="feedback" :class="{ failed: !message.ok }" role="status">{{ message.text }}</p>
    </form>
    <section class="redeem-card">
      <h2>兑换规则</h2>
      <p v-if="rulesLoading">正在加载…</p>
      <p v-else-if="rulesError">规则加载失败 <n-button text @click="loadRules">重试</n-button></p>
      <p v-else-if="!rules.length">暂无兑换规则</p>
      <p v-for="(line, index) in rules" :key="index" class="rule-line">{{ line }}</p>
    </section>
    <RedemptionHistoryModal v-model:show="historyVisible" />
  </main>
</template>

<script setup lang="ts">
import { onMounted, onBeforeUnmount, ref, watch } from "vue";
import { NAvatar, NButton } from "naive-ui";
import { useUserStore, useDiscoverStore } from "@/store";
import { getAccountDisplayName, isSystemVipActive } from "@/types/account";
import { useAccountLoginDialog } from "@/composables/useAccountLoginDialog";
import { normalizeRedemptionCode, validRedemptionCode } from "@/types/redemption";
import { redemptionRuleLines } from "@/utils/redemptionRules";
import avatar from "@/assets/defaultAdminAvatar.jpg";
import RedemptionHistoryModal from "./RedemptionHistoryModal.vue";

const user = useUserStore();
const discover = useDiscoverStore();
const { openAccountLogin } = useAccountLoginDialog();
const code = ref("");
const busy = ref(false);
const historyVisible = ref(false);
function openHistory() {
  if (!user.isLogin) { login(); return; }
  historyVisible.value = true;
}
const quota = ref<number | null>(null);
const message = ref<{ ok: boolean; text: string } | null>(null);
const rules = ref<string[]>([]);
const rulesLoading = ref(false);
const rulesError = ref(false);
let alive = true;
let quotaRequest = 0;
let loginPending = false;
onBeforeUnmount(() => { alive = false; });

async function loadRules() {
  if (rulesLoading.value) return;
  rulesLoading.value = true;
  rulesError.value = false;
  try { const raw = await window.electronAPI.getRedeemRule(); if (alive) rules.value = redemptionRuleLines(raw); }
  catch { if (alive) rulesError.value = true; }
  finally { if (alive) rulesLoading.value = false; }
}

async function loadQuota() {
  const request = ++quotaRequest;
  const owner = user.userInfo.id;
  quota.value = null;
  if (!user.isLogin) return;
  try {
    const result = await window.electronAPI.getSongDownloadQuota();
    if (alive && request === quotaRequest && user.userInfo.id === owner) quota.value = result.extraRemaining ?? null;
  } catch { /* 余额未知，不显示为零 */ }
}

function login() {
  if (loginPending) return;
  loginPending = true;
  openAccountLogin({ onAfterLeave: () => { loginPending = false; } });
}

watch(() => [user.isLogin, user.userInfo.id], () => { historyVisible.value = false; message.value = null; void loadQuota(); });
onMounted(() => { void loadRules(); void loadQuota(); });

async function submit() {
  if (busy.value) return;
  if (!user.isLogin) { login(); return; }
  code.value = normalizeRedemptionCode(code.value);
  if (!validRedemptionCode(code.value)) {
    message.value = { ok: false, text: "兑换码须为 4–32 位字母、数字、下划线或短横线" };
    return;
  }
  busy.value = true;
  message.value = null;
  const owner = user.userInfo.id;
  try {
    const result = await window.electronAPI.redeemCode(code.value);
    if (!alive || user.userInfo.id !== owner) return;
    message.value = { ok: true, text: "兑换成功，已获得 " + result.rewardAmount + (result.rewardType === "vip" ? " 天 VIP" : " 次额外下载次数") };
    code.value = "";
    let accountRefreshed = true;
    try {
      user.applySession(await window.electronAPI.refreshAccountSession({ forceNetwork: true }));
    } catch { accountRefreshed = false; }
    if (user.userInfo.id === owner) {
      await Promise.all([discover.loadQuotaPart(), loadQuota()]);
      if (alive && user.userInfo.id === owner && message.value?.ok && (!accountRefreshed || quota.value === null)) {
        message.value = { ok: true, text: message.value.text + "（部分权益信息暂未刷新，请稍后重试查看）" };
      }
    }
  } catch (err) {
    if (alive && user.userInfo.id === owner) message.value = { ok: false, text: err instanceof Error ? err.message : "兑换失败，请稍后重试" };
  } finally { busy.value = false; }
}
</script>

<style scoped>
.redeem-page { max-width: 560px; margin: 0 auto; padding: 28px 20px; display: grid; gap: 16px; color: var(--text-primary); }
header h1 { margin: 0; font-size: 24px; }
header p { color: var(--text-secondary); margin: 6px 0 0; }
.redeem-card { display: grid; gap: 12px; padding: 18px; border: 1px solid var(--border-subtle); border-radius: var(--radius-control); background: var(--surface-card); }
.account { display: flex; align-items: center; }
.account-text { display: grid; gap: 4px; flex: 1; }
.account-text span, .rule-line { color: var(--text-secondary); font-size: 13px; }
h2 { margin: 0; font-size: 16px; }
input { width: 100%; box-sizing: border-box; padding: 12px; color: var(--text-primary); background: var(--surface-input); border: 1px solid var(--border-strong); border-radius: var(--radius-control); text-transform: uppercase; font: inherit; }
.feedback, .rule-line { margin: 0; white-space: pre-wrap; overflow-wrap: anywhere; }
.feedback { font-weight: 600; }
.feedback.failed { color: var(--text-secondary); }
</style>
