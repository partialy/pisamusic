<template>
  <AppModal :show="panel === 'code' && visible" title="兑换码" :icon="Gift" :width="440"
    :close-disabled="busy" @update:show="closeCode" @after-leave="afterLeave('code')">
    <form class="redemption-form" @submit.prevent="submit">
      <n-input v-model:value="code" placeholder="请输入兑换码" :maxlength="64" :disabled="busy"
        aria-label="兑换码" autocomplete="off" spellcheck="false" @blur="code = normalizeRedemptionCode(code)">
        <template #suffix>
          <div class="input-actions">
            <button v-if="code.length" type="button" class="input-action" title="清空" aria-label="清空兑换码"
              :disabled="busy" @click="code = ''; message = null"><X :size="17" /></button>
            <button type="button" class="input-action" title="粘贴" aria-label="粘贴兑换码" :disabled="busy"
              @click="paste"><ClipboardPaste :size="17" /></button>
          </div>
        </template>
      </n-input>
      <n-button type="primary" round block attr-type="submit" :loading="busy" :disabled="busy">
        {{ busy ? "正在兑换…" : "立即兑换" }}
      </n-button>
      <p v-if="message" role="status" class="feedback">{{ message }}</p>
      <div class="redemption-links">
        <n-button text type="primary" attr-type="button" :disabled="busy" @click="switchPanel('rules')">兑换说明</n-button>
        <n-button text type="primary" attr-type="button" :disabled="busy" @click="openHistory">兑换记录</n-button>
      </div>
    </form>
  </AppModal>
  <RedemptionRulesModal :show="panel === 'rules' && visible"
    @update:show="closeChild('rules', $event)" @after-leave="afterLeave('rules')" />
  <RedemptionHistoryModal :show="panel === 'history' && visible"
    @update:show="closeChild('history', $event)" @after-leave="afterLeave('history')" />
</template>

<script setup lang="ts">
import { ref, watch, onBeforeUnmount } from "vue";
import { NButton, NInput } from "naive-ui";
import { ClipboardPaste, Gift, X } from "lucide-vue-next";
import AppModal from "@/components/common/AppModal.vue";
import { useUserStore } from "@/store";
import { useAccountLoginDialog } from "@/composables/useAccountLoginDialog";
import { useRedemptionDialog } from "@/composables/useRedemptionDialog";
import { normalizeRedemptionCode, validRedemptionCode } from "@/types/redemption";
import RedemptionRulesModal from "./RedemptionRulesModal.vue";
import RedemptionHistoryModal from "./RedemptionHistoryModal.vue";
import electronAPI from "@/utils/electron";

const user = useUserStore();
const { openAccountLogin } = useAccountLoginDialog();
const { panel, visible, busy, generation, returnToCodeAfterChild, switchPanel, afterLeave, invalidate, closeRedemptionDialog } = useRedemptionDialog();
const code = ref("");
const message = ref<string | null>(null);
let loginDialogOpen = false;
const identity = () => user.isLogin ? user.userInfo.id : "";
const clearForm = () => { code.value = ""; message.value = null; };

watch(generation, clearForm, { flush: "sync" });
// identityRevision also advances for ordinary token refresh; only an actual
// account transition should discard the form. The main process guards IPC identity.
watch(identity, (owner, previous) => {
  if (owner === previous || !previous && owner && (panel.value === "login" || !busy.value)) return;
  invalidate();
}, { flush: "sync" });
watch(() => [panel.value, visible.value] as const, ([current, show]) => {
  if (current !== "login" || !show || loginDialogOpen) return;
  loginDialogOpen = true;
  const finish = () => {
    loginDialogOpen = false;
    if (panel.value !== "login") return;
    if (visible.value) switchPanel(returnToCodeAfterChild.value ? "code" : "history");
    afterLeave("login");
  };
  try { openAccountLogin({ onAfterLeave: finish }); }
  catch { finish(); message.value = "无法打开登录窗口，请稍后重试"; }
});
onBeforeUnmount(() => { invalidate(); if (panel.value) afterLeave(panel.value); });

function closeCode(show: boolean) { if (!show) closeRedemptionDialog(); }
function closeChild(from: "rules" | "history", show: boolean) {
  if (!show && panel.value === from) {
    switchPanel(returnToCodeAfterChild.value ? "code" : "closed");
  }
}
function openHistory() { switchPanel(user.isLogin ? "history" : "login"); }

async function paste() {
  if (busy.value) return;
  const request = generation.value;
  const owner = identity();
  const current = () => request === generation.value && owner === identity() && panel.value === "code" && visible.value && !busy.value;
  try {
    const text = normalizeRedemptionCode(await navigator.clipboard.readText());
    if (!current()) return;
    if (!text) { message.value = "剪贴板为空"; return; }
    code.value = text.slice(0, 64);
    message.value = null;
  } catch { if (current()) message.value = "读取剪贴板失败，请手动粘贴"; }
}

async function submit() {
  if (busy.value || panel.value !== "code" || !visible.value) return;
  code.value = normalizeRedemptionCode(code.value);
  if (!validRedemptionCode(code.value)) {
    message.value = "兑换码须为 4–32 位字母、数字、下划线或短横线";
    return;
  }
  if (!user.isLogin) { switchPanel("login"); return; }
  const owner = identity();
  const request = generation.value;
  const current = () => generation.value === request && identity() === owner;
  busy.value = true;
  message.value = null;
  try {
    const result = await electronAPI.redeemCode(code.value);
    if (!current()) return;
    const success = "兑换成功，已获得 " + result.rewardAmount + (result.rewardType === "vip" ? " 天 VIP" : " 次额外下载次数");
    code.value = "";
    message.value = success;
    window.$message?.success(success);
    let refreshed = true;
    try {
      const session = await electronAPI.refreshAccountSession({ forceNetwork: true });
      if (!current()) return;
      if (session.loggedIn && session.user.id === owner) user.applySession(session);
      else refreshed = false;
    } catch { refreshed = false; }
    if (!current()) return;
    try { const quota = await electronAPI.getSongDownloadQuota(); if (quota.extraRemaining == null) refreshed = false; }
    catch { refreshed = false; }
    if (current() && !refreshed) message.value = success + "（部分权益暂未刷新，请稍后查看）";
  } catch (error) {
    if (current()) message.value = error instanceof Error ? error.message : "兑换失败，请稍后重试";
  } finally {
    if (generation.value === request) busy.value = false;
  }
}
</script>

<style scoped>
.redemption-form { display: grid; gap: 12px; }
.input-actions { display: inline-flex; align-items: center; gap: 4px; }
.input-action { display: grid; place-items: center; width: 26px; height: 28px; padding: 0; border: 0; border-radius: var(--radius-pill); background: transparent; color: var(--text-secondary); cursor: pointer; }
.input-action:hover:not(:disabled) { background: var(--surface-control-hover); color: var(--text-primary); }
.input-action:focus-visible { outline: 2px solid var(--text-accent); }
.input-action:disabled { opacity: .5; cursor: default; }
.redemption-links { display: grid; grid-template-columns: 1fr 1fr; gap: 8px; padding: 4px 0; justify-items: center; }
.feedback { margin: 0; color: var(--text-primary); font-size: 13px; overflow-wrap: anywhere; }
</style>
