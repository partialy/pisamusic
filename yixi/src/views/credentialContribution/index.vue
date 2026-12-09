<template>
  <main class="contribution-page">
    <header>
      <h1>萤火计划</h1>
      <p>独立授权投稿，审核通过后按规则结算永久下载次数，不影响个人音乐账号。</p>
    </header>
    <n-button v-if="!user.isLogin" type="primary" @click="login.openAccountLogin()">登录后参与</n-button>
    <template v-else>
      <n-alert v-if="error" type="error">{{ error }}</n-alert>
      <section class="contribution-section">
        <div class="section-heading"><h2>账号投稿</h2><n-button secondary size="small" :loading="loading" @click="refresh">刷新</n-button></div>
        <p v-if="!capabilities?.sources.some(s => s.qr || s.sms) && !loading">暂无开放投稿的音源</p>
        <div v-for="source in capabilities?.sources.filter(s => s.qr || s.sms)" :key="source.source" class="source-row">
          <strong>{{ sourceName(source.source) }}</strong>
          <n-space>
            <n-button v-if="source.qr" secondary :disabled="busy || !!session" @click="prepare(source.source, 'qr')">扫码授权</n-button>
            <n-button v-if="source.sms" secondary :disabled="busy || !!session" @click="prepare(source.source, 'sms')">短信授权</n-button>
          </n-space>
        </div>
        <details v-if="capabilities?.rulesText" class="consent"><summary>活动规则</summary><p style="white-space: pre-wrap">{{ capabilities.rulesText }}</p></details>
        <div v-if="pending" class="authorization">
          <h3>{{ sourceName(pending.source) }} · 授权说明</h3>
          <p class="consent">{{ capabilities?.consentText }}</p>
          <n-checkbox v-model:checked="agreed">已阅读并同意授权说明</n-checkbox>
          <n-space><n-button :disabled="busy" @click="pending = undefined">取消</n-button><n-button type="primary" :disabled="!agreed" :loading="busy" @click="start">确认授权</n-button></n-space>
        </div>
        <div v-if="session" class="authorization">
          <h3>{{ sourceName(session.source) }} · {{ stateLabel(session.state) }}</h3>
          <img v-if="qrImage" :src="qrImage" alt="请使用对应音乐应用扫码" class="qr-image" />
          <template v-if="session.method === 'sms' && !isTerminal(session.state)">
            <n-input v-model:value="phone" placeholder="手机号" :disabled="busy || session.state !== 'READY'" />
            <n-button :disabled="!phone || busy || session.state !== 'READY'" @click="sendSms">发送验证码</n-button>
            <template v-if="session.state === 'SMS_SENT'"><n-input v-model:value="code" placeholder="验证码" /><n-button type="primary" :disabled="!code || busy" @click="verifySms">验证</n-button></template>
          </template>
          <p v-if="session.reason || session.result?.reason">{{ session.reason || session.result?.reason }}</p>
          <p v-if="session.result">{{ decisionLabel(session.result.decision, session.result.enabled) }}</p>
          <n-button :disabled="busy" @click="closeSession">{{ isTerminal(session.state) ? "关闭" : "取消授权" }}</n-button>
        </div>
      </section>
      <section class="contribution-section">
        <div class="section-heading"><h2>我的投稿</h2><n-button secondary size="small" @click="loadHistory(historyOffset)">刷新</n-button></div>
        <p v-if="history">累计获得 {{ history.summary.totalDownloadsEarned }} 次 · 有效账号 {{ history.summary.activeAccountCount }} 个</p>
        <p v-if="!history?.list.length">暂无投稿账号</p>
        <div v-for="item in history?.list" :key="item.id" class="source-row">
          <span>{{ sourceName(item.source) }} · {{ item.withdrawn_at ? "已撤回" : item.enabled ? "使用中" : "已停用" }}</span>
          <n-button v-if="!item.withdrawn_at" size="small" secondary type="error" @click="withdraw(item.id)">撤回</n-button>
        </div>
        <div v-for="item in history?.submissions" :key="item.submissionId" class="source-row">
          <span>{{ sourceName(item.source) }} · {{ decisionLabel(item.decision) }}</span><span>{{ item.reason }}</span>
        </div>
        <n-space><n-button :disabled="historyOffset === 0" @click="loadHistory(Math.max(0, historyOffset - 100))">上一页</n-button><n-button :disabled="!history?.hasMore && (history?.submissions.length ?? 0) < 100" @click="loadHistory(historyOffset + 100)">下一页</n-button></n-space>
      </section>
      <section class="contribution-section">
        <div class="section-heading"><h2>奖励记录</h2><n-button secondary size="small" @click="loadRewards(rewardOffset)">刷新</n-button></div>
        <p v-if="!rewards?.list.length">暂无已发放奖励</p>
        <div v-for="item in rewards?.list" :key="item.credential_id + ':' + item.day_key" class="source-row">
          <span>{{ sourceName(item.source) }} · {{ item.day_key }} · 有效请求 {{ item.eligible_count }} 次 · {{ item.updated_at ? new Date(item.updated_at).toLocaleString("zh-CN") : "" }}</span><strong>+{{ item.amount }} 次</strong>
        </div>
        <n-space><n-button :disabled="rewardOffset === 0" @click="loadRewards(Math.max(0, rewardOffset - 20))">上一页</n-button><n-button :disabled="!rewards?.hasMore" @click="loadRewards(rewardOffset + 20)">下一页</n-button></n-space>
      </section>
    </template>
  </main>
</template>

<script setup lang="ts">
import { computed, onBeforeUnmount, ref, watch } from "vue";
import { NAlert, NButton, NCheckbox, NInput, NSpace } from "naive-ui";
import { useUserStore } from "@/store/user";
import { useAccountLoginDialog } from "@/composables/useAccountLoginDialog";
import { appDialog } from "@/utils/appDialog";
import { getUserErrorMessage } from "@/utils/userErrorMessage";
import type { ContributionCapabilities, ContributionMethod, ContributionSession, ContributionSource, RewardPage } from "@/types/credentialContribution";

const user = useUserStore(), login = useAccountLoginDialog(), api = window.electronAPI;
const capabilities = ref<ContributionCapabilities>();
const session = ref<ContributionSession>();
const pending = ref<{ source: ContributionSource; method: ContributionMethod }>();
const history = ref<Awaited<ReturnType<typeof api.listMyCookieContributions>>>();
const rewards = ref<RewardPage>();
const historyOffset = ref(0), rewardOffset = ref(0);
const agreed = ref(false), loading = ref(false), busy = ref(false);
const phone = ref(""), code = ref(""), error = ref("");
let generation = 0, historyGeneration = 0, rewardGeneration = 0;
let timer: ReturnType<typeof setTimeout> | undefined;
const terminal = new Set(["COMPLETED", "EXPIRED", "FAILED", "REJECTED", "ACTION_REQUIRED"]);
const isTerminal = (state: string) => terminal.has(state);
const sourceName = (source: string) => ({kg:"酷狗音乐", wy:"网易云音乐", qq:"QQ 音乐"} as Record<string,string>)[source] || "未知音源";
const stateLabel = (state: string) => ({READY:"准备授权", WAIT_SCAN:"等待扫码", WAIT_CONFIRM:"等待确认", SMS_SENT:"验证码已发送", AUTHORIZED:"授权成功", VALIDATING:"正在审核", COMPLETED:"授权流程完成", EXPIRED:"授权已过期", FAILED:"授权失败", REJECTED:"授权被拒绝", ACTION_REQUIRED:"需要额外操作"} as Record<string,string>)[state] || "正在授权";
const decisionLabel = (decision?: string, enabled?: boolean) => decision === "approved" ? (enabled === false ? "已通过审核，账号停用" : "审核通过") : ({pending:"等待审核", no_vip:"账号未开通 VIP", expired:"账号已失效", rejected:"审核未通过", failed:"审核失败"} as Record<string,string>)[decision || ""] || "等待审核结果";
const qrImage = computed(() => {
  const s = session.value;
  return s && ["WAIT_SCAN", "WAIT_CONFIRM"].includes(s.state) && /^data:image\/(png|jpeg|gif);base64,[A-Za-z0-9+/=]+$/.test(s.qrImage || "") ? s.qrImage : undefined;
});
function stopTimer() { if (timer !== undefined) clearTimeout(timer); timer = undefined; }
function showError(e: unknown) { error.value = getUserErrorMessage(e); }
function prepare(source: ContributionSource, method: ContributionMethod) {
  pending.value = { source, method }; agreed.value = false; error.value = "";
}
async function loadHistory(offset: number) {
  const g = generation, h = ++historyGeneration;
  try { const page = await api.listMyCookieContributions(offset); if (g === generation && h === historyGeneration) { history.value = page; historyOffset.value = offset; } }
  catch(e) { if (g === generation && h === historyGeneration) showError(e); }
}
async function loadRewards(offset: number) {
  const g = generation, h = ++rewardGeneration;
  try { const page = await api.contributionRewards(offset); if (g === generation && h === rewardGeneration) { rewards.value = page; rewardOffset.value = offset; } }
  catch(e) { if (g === generation && h === rewardGeneration) showError(e); }
}
async function refresh() {
  if (loading.value || !user.isLogin) return;
  const g = generation; loading.value = true; error.value = "";
  try {
    const c = await api.contributionCapabilities();
    if (g !== generation) return;
    if (capabilities.value?.consentVersion !== c.consentVersion) agreed.value = false;
    capabilities.value = c;
    await Promise.all([loadHistory(0), loadRewards(0)]);
  } catch(e) { if (g === generation) showError(e); }
  finally { if (g === generation) loading.value = false; }
}
function schedule() {
  stopTimer();
  if (!session.value || isTerminal(session.value.state)) return;
  timer = setTimeout(() => { void poll(); }, 2000);
}
async function applySession(next: ContributionSession, g: number) {
  if (g !== generation) return;
  session.value = next;
  if (isTerminal(next.state)) {
    stopTimer(); phone.value = ""; code.value = "";
    if (next.state === "COMPLETED") {
      await Promise.all([loadHistory(0), loadRewards(0)]);
      if (g === generation) void api.refreshAccountSession().then(s => { if (g === generation) user.applySession(s); }).catch(() => {});
    }
  } else schedule();
}
async function poll() {
  if (!session.value || isTerminal(session.value.state)) return;
  if (busy.value) { schedule(); return; }
  const g = generation, id = session.value.sessionId; busy.value = true;
  try { await applySession(await api.contributionStatus(id), g); }
  catch(e) { if (g === generation) { showError(e); session.value = { ...session.value!, state: "FAILED", qrImage: undefined }; } }
  finally { if (g === generation) busy.value = false; }
}
async function start() {
  if (!pending.value || !capabilities.value || !agreed.value || busy.value) return;
  const g = generation, owner = user.userInfo.id; busy.value = true; error.value = "";
  try {
    const accepted = capabilities.value.consentVersion;
    const latest = await api.contributionCapabilities();
    if (g !== generation) return;
    if (latest.consentVersion !== accepted) { capabilities.value = latest; agreed.value = false; return; }
    const s = await api.contributionStart({ ...pending.value, consentVersion: accepted, consentAccepted: true });
    if (g !== generation) { if (user.isLogin && user.userInfo.id === owner && !isTerminal(s.state)) void api.contributionCancel(s.sessionId).catch(() => {}); return; }
    pending.value = undefined; agreed.value = false; await applySession(s,g);
  } catch(e) { if (g === generation) showError(e); }
  finally { if (g === generation) busy.value = false; }
}
async function sms(action: "send" | "verify") {
  if (!session.value || busy.value) return;
  const g = generation, id = session.value.sessionId; busy.value = true; stopTimer(); error.value = "";
  try {
    const next = action === "send" ? await api.contributionSendSms(id,phone.value) : await api.contributionVerifySms(id,code.value);
    await applySession(next,g);
  } catch(e) { if (g === generation) { showError(e); schedule(); } }
  finally { if (g === generation) { code.value = ""; busy.value = false; } }
}
const sendSms = () => sms("send");
const verifySms = () => sms("verify");
async function closeSession() {
  if (busy.value || !session.value) return;
  const g = generation, s = session.value;
  stopTimer(); busy.value = true;
  try {
    if (!isTerminal(s.state)) {
      const result = await api.contributionCancel(s.sessionId);
      if (g !== generation) return;
      if ("state" in result && !isTerminal(result.state)) { await applySession(result,g); return; }
      if ("state" in result && result.state === "COMPLETED") await applySession(result,g);
    }
    if (g === generation) { session.value = undefined; phone.value = ""; code.value = ""; }
  } catch(e) { if (g === generation) { showError(e); schedule(); } }
  finally { if (g === generation) busy.value = false; }
}
function withdraw(id: string) {
  const owner = history.value?.userId, g = generation;
  if (!owner) return;
  appDialog.warning({ title:"撤回投稿", content:"撤回后账号停止参与号池，已发放奖励不追回。", positiveText:"撤回", negativeText:"取消", onPositiveClick:async () => {
    if (g !== generation || user.userInfo.id !== owner) return;
    try { await api.withdrawCookieContribution(id,owner); if (g === generation) { await loadHistory(historyOffset.value); user.applySession(await api.getAccountSession()); } }
    catch(e) { if (g === generation) showError(e); }
  }});
}
function clear() {
  ++generation; stopTimer(); capabilities.value = undefined; session.value = undefined; pending.value = undefined;
  history.value = undefined; rewards.value = undefined; historyOffset.value = 0; rewardOffset.value = 0;
  agreed.value = false; busy.value = false; loading.value = false; phone.value = ""; code.value = ""; error.value = "";
}
watch(() => [user.isLogin,user.userInfo.id] as const, () => { clear(); if (user.isLogin) void refresh(); }, { immediate:true });
onBeforeUnmount(() => { const s = session.value; if (s && !isTerminal(s.state) && user.isLogin) void api.contributionCancel(s.sessionId).catch(() => {}); clear(); });
</script>

<style scoped>
.contribution-page { padding: 24px; display: flex; flex-direction: column; gap: 18px; color: var(--text-primary); }
header h1 { font-size: 24px; font-weight: 600; }
header p, .consent { line-height: 1.7; color: var(--text-secondary); }
.contribution-section { border: 1px solid var(--border-default); border-radius: 14px; background: var(--surface-card); padding: 18px; display: flex; flex-direction: column; gap: 12px; }
.section-heading, .source-row { display: flex; align-items: center; justify-content: space-between; gap: 12px; }
.section-heading h2 { font-size: 18px; font-weight: 600; }
.source-row { border-bottom: 1px solid var(--border-default); padding: 10px 0; }
.authorization { display: flex; flex-direction: column; align-items: flex-start; gap: 12px; padding: 16px; background: var(--surface-secondary); border-radius: 10px; }
.qr-image { width: 200px; height: 200px; object-fit: contain; background: white; padding: 8px; border-radius: 8px; }
</style>
