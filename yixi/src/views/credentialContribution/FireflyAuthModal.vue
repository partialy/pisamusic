<template>
  <AppModal
    :show="show"
    :title="modalTitle"
    :icon="Sparkles"
    :width="520"
    :close-disabled="submitting"
    :mask-closable="false"
    @update:show="handleModalShowUpdate"
    @after-leave="handleAfterLeave"
  >
    <div class="auth-modal-body">
      <n-alert v-if="errorMessage" type="error" :bordered="false" closable @close="errorMessage = ''">
        {{ errorMessage }}
      </n-alert>

      <div v-if="loadingCaps && !localCaps" class="loading-box">
        <n-spin size="medium" />
        <p>正在获取可用授权能力…</p>
      </div>

      <div v-else-if="!localCaps" class="empty-box">
        <p>加载授权配置失败，请重试</p>
        <n-button secondary @click="loadLatestCapabilities">
          <template #icon><n-icon :component="RefreshCw" /></template>
          重新加载
        </n-button>
      </div>

      <template v-else>
        <!-- 音源选择 -->
        <div class="field-group">
          <span class="field-label">选择音源</span>
          <div class="segment-row" role="radiogroup" aria-label="投稿音源">
            <button
              v-for="item in FIREFLY_SOURCES"
              :key="item.id"
              type="button"
              role="radio"
              class="segment-pill"
              :class="{
                'is-active': selectedSource === item.id,
                'is-disabled': !isSourceEnabled(item.id) || isSourceLocked,
              }"
              :aria-checked="selectedSource === item.id"
              :disabled="!isSourceEnabled(item.id) || isSourceLocked || busy"
              @click="selectSource(item.id)"
            >
              <span class="source-dot" :style="{ background: item.color }" aria-hidden="true" />
              <span>{{ item.shortLabel }} · {{ item.name }}</span>
            </button>
          </div>
        </div>

        <div v-if="availableModes.length" class="field-group">
          <span class="field-label">登录模式</span>
          <div class="segment-row" role="radiogroup" aria-label="登录模式">
            <button v-for="mode in availableModes" :key="mode" type="button" role="radio"
              class="segment-pill" :class="{'is-active':selectedMode===mode}"
              :aria-checked="selectedMode===mode" :disabled="busy" @click="selectMode(mode)">
              {{ mode === "client_login" ? "本地登录" : "服务端登录" }}
            </button>
          </div>
          <p v-if="selectedMode==='client_login'" class="unavailable-hint">在本机完成登录及设备绑定，仅在本次明确授权后提交投稿。</p>
        </div>

        <!-- 认证方式切换（仅当该音源支持短信时显示） -->
        <div v-if="selectedCapability?.sms" class="field-group">
          <span class="field-label">授权方式</span>
          <div class="segment-row" role="radiogroup" aria-label="授权方式">
            <button
              type="button"
              role="radio"
              class="segment-pill"
              :class="{ 'is-active': selectedMethod === 'qr' }"
              :aria-checked="selectedMethod === 'qr'"
              :disabled="!selectedCapability.qr || busy"
              @click="selectMethod('qr')"
            >
              <n-icon :component="QrCode" :size="15" />
              <span>扫码授权</span>
            </button>
            <button
              type="button"
              role="radio"
              class="segment-pill"
              :class="{ 'is-active': selectedMethod === 'sms' }"
              :aria-checked="selectedMethod === 'sms'"
              :disabled="!selectedCapability.sms || busy"
              @click="selectMethod('sms')"
            >
              <n-icon :component="Smartphone" :size="15" />
              <span>短信授权</span>
            </button>
          </div>
        </div>

        <p v-if="!hasAnyAvailableSource" class="unavailable-hint">
          当前暂无开放投稿的音源，请稍后再试。
        </p>
        <p v-else-if="!isSelectedMethodAvailable" class="unavailable-hint">
          该音源的当前授权方式暂未开放，请切换其他选项。
        </p>

        <!-- 会话进行中或已结束展示区 -->
        <div v-if="session" class="session-panel">
          <div class="session-status-line">
            <strong>{{ sessionStatusText }}</strong>
            <span v-if="showCountdown && !countdown.expired" class="countdown-pill">
              剩余 {{ countdown.text }}
            </span>
          </div>

          <!-- 二维码容器：浅色/深色双主题均强制固定 #FFFFFF 静区 -->
          <div v-if="displayQrImage || displayLocalQr" class="qr-stage">
            <div class="qr-quiet-zone">
              <QrcodeVue v-if="displayLocalQr" :value="displayLocalQr" :size="220" :margin="3" />
              <img v-else
                :src="displayQrImage"
                alt="请使用对应音乐应用扫描二维码"
                class="qr-image"
              />
            </div>
            <p class="qr-tip">请使用对应音乐官方 App 扫码并确认授权，请勿转发给他人。</p>
            <n-button secondary size="small" :disabled="busy" @click="restartQrSession">
              <template #icon><n-icon :component="RefreshCw" /></template>
              重新获取二维码
            </n-button>
          </div>

          <!-- 二维码过期后的快捷重获 -->
          <div v-else-if="session.method === 'qr' && isQrExpired" class="qr-expired-box">
            <p>二维码已过期，请重新获取。</p>
            <n-button type="warning" size="small" :loading="busy" @click="restartQrSession">
              <template #icon><n-icon :component="RefreshCw" /></template>
              重新获取二维码
            </n-button>
          </div>

          <!-- 短信授权输入区 -->
          <div
            v-if="session.method === 'sms' && !isSessionTerminal && !countdown.expired"
            class="sms-panel"
          >
            <div class="sms-row">
              <n-input
                v-model:value="phone"
                placeholder="请输入 11 位手机号"
                :maxlength="11"
                :disabled="busy || session.state !== 'READY'"
              />
              <n-button
                secondary
                :loading="busy && smsAction === 'send'"
                :disabled="!canSendSms"
                @click="handleSendSms"
              >
                <template #icon><n-icon :component="Send" /></template>
                发送验证码
              </n-button>
            </div>
            <div v-if="session.state === 'SMS_SENT'" class="sms-row">
              <n-input
                v-model:value="code"
                placeholder="请输入短信验证码"
                :maxlength="8"
                :disabled="busy"
              />
              <n-button
                type="primary"
                :loading="busy && smsAction === 'verify'"
                :disabled="!canVerifySms"
                @click="handleVerifySms"
              >
                <template #icon><n-icon :component="Check" /></template>
                验证并投稿
              </n-button>
            </div>
          </div>

          <div v-if="session.state === 'SELECT_ACCOUNT'" class="field-group">
            <span class="field-label">请选择本次授权账号</span>
            <n-button v-for="item in session.candidates" :key="item.userid" :disabled="busy"
              @click="runSmsAction('verify',item.userid)">
              {{ item.nickname || "账号" }} · {{ item.userid }}
            </n-button>
          </div>
          <n-button v-if="session.state==='SUBMIT_UNCERTAIN'" :loading="busy" :disabled="busy" @click="pollOnce(true)">
            重试本次投稿
          </n-button>

          <!-- 校验中 -->
          <div v-if="isValidating" class="validating-box">
            <n-spin size="small" />
            <span>正在校验会员资格并提交投稿…</span>
          </div>

          <!-- 结果说明 -->
          <p v-if="session.result" class="result-decision" :class="decisionToneClass">
            {{ formatDecisionLabel(session.result.decision, session.result.enabled) }}
          </p>
          <p v-if="session.result?.reason || session.reason" class="result-reason">
            {{ session.result?.reason || session.reason }}
          </p>
        </div>
      </template>
    </div>

    <template #footer>
      <n-button :disabled="submitting" @click="handleCloseClick">
        <template #icon><n-icon :component="X" /></template>
        {{ session && !isSessionTerminal ? "取消授权" : "关闭" }}
      </n-button>

      <n-button
        v-if="!session && isSelectedMethodAvailable"
        type="warning"
        :disabled="busy || !localCaps?.consentVersion"
        :loading="busy"
        @click="startSession"
      >
        <template #icon><n-icon :component="selectedMethod === 'sms' ? Smartphone : QrCode" /></template>
        {{ selectedMethod === "sms" ? "开始手机号登录" : "获取二维码" }}
      </n-button>

      <n-button
        v-else-if="session && isSessionTerminal"
        type="warning"
        :disabled="busy || !isSelectedMethodAvailable"
        :loading="busy"
        @click="prepareRestart"
      >
        <template #icon><n-icon :component="RefreshCw" /></template>
        {{ session.state === "COMPLETED" ? "继续参与" : "重新授权" }}
      </n-button>
    </template>
  </AppModal>
</template>

<script setup lang="ts">
import { computed, onBeforeUnmount, ref, watch } from "vue";
import QrcodeVue from "qrcode.vue";
import { NAlert, NButton, NIcon, NInput, NSpin } from "naive-ui";
import { Check, QrCode, RefreshCw, Send, Smartphone, Sparkles, X } from "lucide-vue-next";
import AppModal from "@/components/common/AppModal.vue";
import { useUserStore } from "@/store/user";
import { getUserErrorMessage } from "@/utils/userErrorMessage";
import type {
  ContributionCapabilities,
  ContributionMethod,
  ContributionLoginMode,
  ContributionSourceCapability,
  ContributionSession,
  ContributionSource,
} from "@/types/credentialContribution";
import {
  FIREFLY_SOURCES,
  formatDecisionLabel,
  formatSessionCountdown,
  formatSessionStateLabel,
  isTerminalSessionState,
  isValidQrDataUrl,
  validateConsentBeforeStart,
} from "./fireflyRules";

defineOptions({ name: "FireflyAuthModal" });

const props = defineProps<{
  show: boolean;
  capabilities?: ContributionCapabilities;
  initialSource?: ContributionSource;
  updateCredentialId?: string;
}>();

const emit = defineEmits<{
  (event: "update:show", value: boolean): void;
  (event: "update:capabilities", value: ContributionCapabilities): void;
  (event: "completed"): void;
}>();

const user = useUserStore();
const api = window.electronAPI;

const localCaps = ref<ContributionCapabilities | undefined>(props.capabilities);
const loadingCaps = ref(false);
const selectedSource = ref<ContributionSource>("kg");
const selectedMethod = ref<ContributionMethod>("qr");
const selectedMode = ref<ContributionLoginMode>("server_login");
const session = ref<ContributionSession | undefined>(undefined);
const phone = ref("");
const code = ref("");
const errorMessage = ref("");
const busy = ref(false);
const smsAction = ref<"send" | "verify" | "">("");
const nowMs = ref(Date.now());

let modalGen = 0;
let pollTimer: ReturnType<typeof setTimeout> | undefined;
let tickTimer: ReturnType<typeof setInterval> | undefined;

const modalTitle = computed(() =>
  props.updateCredentialId ? "更新投稿账号授权" : "参与萤火贡献",
);

const isSourceLocked = computed(() => Boolean(props.updateCredentialId));

const capabilityMap = computed(() => {
  const map = new Map<ContributionSource, ContributionSourceCapability>();
  for (const item of localCaps.value?.sources ?? []) {
    map.set(item.source, item);
  }
  return map;
});

function modes(cap?: ContributionSourceCapability): ContributionLoginMode[] {
  if(!cap)return [];
  const result:ContributionLoginMode[]=[];
  if((cap.source==="kg"||cap.source==="kg-lite")&&cap.loginModes?.includes("client_login")&&cap.clientMethods?.length)result.push("client_login");
  if((!cap.loginModes||cap.loginModes.includes("server_login"))&&(cap.remoteMethods?.length||cap.qr||cap.sms))result.push("server_login");
  return result;
}
function methods(cap:ContributionSourceCapability|undefined, mode:ContributionLoginMode):ContributionMethod[]{
  if(!cap||!modes(cap).includes(mode))return [];
  return mode==="client_login"?(cap.clientMethods??[]):(cap.remoteMethods??[...(cap.qr?["qr" as const]:[]),...(cap.sms?["sms" as const]:[])]);
}
const hasAnyAvailableSource = computed(() => (localCaps.value?.sources??[]).some(s=>modes(s).length>0));
const availableModes=computed(()=>modes(capabilityMap.value.get(selectedSource.value)));
const selectedCapability=computed(()=>{
  const cap=capabilityMap.value.get(selectedSource.value);
  if(!cap)return undefined;
  const available=methods(cap,selectedMode.value);
  return {...cap,qr:available.includes("qr"),sms:available.includes("sms")};
});

const isSelectedMethodAvailable = computed(() => {
  const cap = selectedCapability.value;
  if (!cap) return false;
  return selectedMethod.value === "sms" ? cap.sms : cap.qr;
});

const isSessionTerminal = computed(() =>
  session.value ? isTerminalSessionState(session.value.state) : false,
);

const isValidating = computed(
  () => session.value?.state === "VALIDATING" || session.value?.state === "AUTHORIZED",
);

const submitting = computed(() => busy.value || isValidating.value);

const countdown = computed(() =>
  session.value
    ? formatSessionCountdown(session.value.expiresAt, nowMs.value)
    : { remainingMs: 0, expired: false, text: "00:00" },
);

const showCountdown = computed(() => {
  const s = session.value;
  if (!s) return false;
  return s.state === "WAIT_SCAN" || s.state === "WAIT_CONFIRM" || s.state === "READY" || s.state === "SMS_SENT";
});

const isQrExpired = computed(() => {
  const s = session.value;
  if (!s || s.method !== "qr") return false;
  return s.state === "EXPIRED" || ((s.state === "WAIT_SCAN" || s.state === "WAIT_CONFIRM") && countdown.value.expired);
});

const displayQrImage = computed(() => {
  const s = session.value;
  if (!s || s.method !== "qr" || isQrExpired.value) return "";
  if (s.state !== "WAIT_SCAN" && s.state !== "WAIT_CONFIRM") return "";
  return isValidQrDataUrl(s.qrImage) ? s.qrImage! : "";
});

const displayLocalQr = computed(()=>{
  const s=session.value;
  return s?.loginMode==="client_login" && !isQrExpired.value && ["WAIT_SCAN","WAIT_CONFIRM"].includes(s.state) && /^https:\/\/h5\.kugou\.com\/apps\/loginQRCode\/html\/index\.html\?qrcode=/.test(s.qrUrl??"") ? s.qrUrl! : "";
});

const sessionStatusText = computed(() => {
  const s = session.value;
  if (!s) return "";
  if (isQrExpired.value) return "二维码已过期";
  return formatSessionStateLabel(s.state);
});

const canSendSms = computed(
  () => !busy.value && session.value?.state === "READY" && /^1\d{10}$/.test(phone.value.trim()),
);

const canVerifySms = computed(
  () => !busy.value && session.value?.state === "SMS_SENT" && /^\d{4,8}$/.test(code.value.trim()),
);

const decisionToneClass = computed(() => {
  const d = session.value?.result?.decision;
  if (d === "approved") return "is-success";
  if (d === "pending") return "is-warning";
  return "is-danger";
});

function isSourceEnabled(source: ContributionSource): boolean {
  const cap = capabilityMap.value.get(source);
  return modes(cap).length>0;
}

function pickInitialSelection(caps: ContributionCapabilities | undefined) {
  if (!caps) return;
  const preferred = props.initialSource;
  const preferredCap = preferred ? caps.sources.find((s) => s.source === preferred) : undefined;
  if(props.updateCredentialId && preferred){
    selectedSource.value=preferred;
    if(preferredCap)applyMode(preferredCap);
    return;
  }
  const target =
    preferredCap && modes(preferredCap).length
      ? preferredCap
      : caps.sources.find((s) => modes(s).length) ?? caps.sources[0];
  if (!target) return;
  selectedSource.value = target.source;
  applyMode(target);
}

function applyMode(cap:ContributionSourceCapability){
  const available=modes(cap);
  selectedMode.value=cap.defaultLoginMode&&available.includes(cap.defaultLoginMode)?cap.defaultLoginMode:available[0]??"server_login";
  selectedMethod.value=methods(cap,selectedMode.value).includes("qr")?"qr":"sms";
}
async function selectMode(mode:ContributionLoginMode){
  if(busy.value||selectedMode.value===mode||!availableModes.value.includes(mode))return;
  await cancelCurrentSessionIfAny();
  selectedMode.value=mode;
  selectedMethod.value=methods(capabilityMap.value.get(selectedSource.value),mode).includes("qr")?"qr":"sms";
}

function stopTimers() {
  if (pollTimer !== undefined) {
    clearTimeout(pollTimer);
    pollTimer = undefined;
  }
  if (tickTimer !== undefined) {
    clearInterval(tickTimer);
    tickTimer = undefined;
  }
}

function ensureTickTimer() {
  if (tickTimer !== undefined) return;
  nowMs.value = Date.now();
  tickTimer = setInterval(() => {
    nowMs.value = Date.now();
    const s = session.value;
    if (s && !isTerminalSessionState(s.state) && s.expiresAt > 0 && nowMs.value >= s.expiresAt) {
      if (pollTimer !== undefined) {
        clearTimeout(pollTimer);
        pollTimer = undefined;
      }
      if(!busy.value){
        session.value={...s,state:"EXPIRED",qrUrl:undefined,qrImage:undefined,candidates:undefined};
        void api.contributionCancel(s.sessionId).catch(()=>{});
      }
    }
  }, 1000);
}

function schedulePoll() {
  if (pollTimer !== undefined) {
    clearTimeout(pollTimer);
    pollTimer = undefined;
  }
  const s = session.value;
  if (!s || isTerminalSessionState(s.state) || ["SUBMIT_UNCERTAIN","SELECT_ACCOUNT"].includes(s.state)) return;
  if (s.expiresAt > 0 && Date.now() >= s.expiresAt) return;
  pollTimer = setTimeout(() => {
    void pollOnce();
  }, 2000);
}

function cancelActiveSessionFireAndForget(active: ContributionSession | undefined, ownerId: string) {
  if (!active || isTerminalSessionState(active.state)) return;
  if (!user.isLogin || user.userInfo.id !== ownerId) return;
  void api.contributionCancel(active.sessionId).catch(() => {});
}

async function cancelCurrentSessionIfAny() {
  const active = session.value;
  const gen = modalGen;
  stopTimers();
  if (!active || isTerminalSessionState(active.state)) {
    session.value = undefined;
    return;
  }
  try {
    await api.contributionCancel(active.sessionId);
  } catch {
    // 取消失败不阻断界面切换
  }
  if (gen === modalGen) {
    session.value = undefined;
    phone.value = "";
    code.value = "";
  }
}

async function selectSource(source: ContributionSource) {
  if (selectedSource.value === source || isSourceLocked.value || busy.value) return;
  const cap = capabilityMap.value.get(source);
  if (!cap || !modes(cap).length) return;
  await cancelCurrentSessionIfAny();
  selectedSource.value = source;
  applyMode(cap);
  phone.value = "";
  code.value = "";
  errorMessage.value = "";
}

async function selectMethod(method: ContributionMethod) {
  if (selectedMethod.value === method || busy.value) return;
  const cap = selectedCapability.value;
  if (!cap || (method === "sms" ? !cap.sms : !cap.qr)) return;
  await cancelCurrentSessionIfAny();
  selectedMethod.value = method;
  phone.value = "";
  code.value = "";
  errorMessage.value = "";
}

async function loadLatestCapabilities() {
  if (!user.isLogin) return;
  const gen = modalGen;
  const ownerId = user.userInfo.id;
  loadingCaps.value = true;
  errorMessage.value = "";
  try {
    const latest = await api.contributionCapabilities();
    if (gen !== modalGen || !user.isLogin || user.userInfo.id !== ownerId) return;
    localCaps.value = latest;
    emit("update:capabilities", latest);
    if (!session.value) {
      pickInitialSelection(latest);
    }
  } catch (err) {
    if (gen === modalGen) {
      errorMessage.value = getUserErrorMessage(err);
    }
  } finally {
    if (gen === modalGen) {
      loadingCaps.value = false;
    }
  }
}

async function applySession(next: ContributionSession, gen: number) {
  if (gen !== modalGen) return;
  session.value = next;
  nowMs.value = Date.now();
  if (isTerminalSessionState(next.state)) {
    stopTimers();
    phone.value = "";
    code.value = "";
    if (next.state === "COMPLETED") {
      emit("completed");
    }
  } else {
    ensureTickTimer();
    schedulePoll();
  }
}

async function pollOnce(retry=false) {
  const active = session.value;
  if (!active || isTerminalSessionState(active.state)) return;
  if (busy.value) {
    schedulePoll();
    return;
  }
  const gen = modalGen;
  const ownerId = user.userInfo.id;
  busy.value = true;
  try {
    const next = await api.contributionStatus(active.sessionId,retry);
    if (gen !== modalGen || !user.isLogin || user.userInfo.id !== ownerId) return;
    await applySession(next, gen);
  } catch (err) {
    if (gen === modalGen) {
      errorMessage.value = getUserErrorMessage(err);
      stopTimers();
      session.value = { ...active, state: "FAILED", qrImage: undefined };
    }
  } finally {
    if (gen === modalGen) {
      busy.value = false;
    }
  }
}

async function startSession() {
  if (!localCaps.value || !isSelectedMethodAvailable.value || busy.value) return;
  const gen = modalGen;
  const ownerId = user.userInfo.id;
  const expectedVersion = localCaps.value.consentVersion;
  busy.value = true;
  errorMessage.value = "";
  try {
    // 提交前复核最新 consentVersion（仅 rulesText 变动不撤销确认）
    const latest = await api.contributionCapabilities();
    if (gen !== modalGen || !user.isLogin || user.userInfo.id !== ownerId) return;
    localCaps.value = latest;
    emit("update:capabilities", latest);

    const check = validateConsentBeforeStart(expectedVersion, latest);
    if (!check.ok) {
      session.value = undefined;
      errorMessage.value =
        check.reason === "version_changed"
          ? "授权规则已更新，请查看萤火计划规则后重新确认"
          : "获取授权配置失败，请重试";
      return;
    }

    const created = await api.contributionStart({
      source: selectedSource.value,
      method: selectedMethod.value,
      loginMode:selectedMode.value,
      consentVersion: check.consentVersion,
      consentAccepted: true,
      ...(props.updateCredentialId ? { updateCredentialId: props.updateCredentialId } : {}),
    });

    if (gen !== modalGen || !user.isLogin || user.userInfo.id !== ownerId) {
      cancelActiveSessionFireAndForget(created, ownerId);
      return;
    }
    await applySession(created, gen);
  } catch (err) {
    if (gen === modalGen) {
      errorMessage.value = getUserErrorMessage(err);
    }
  } finally {
    if (gen === modalGen) {
      busy.value = false;
    }
  }
}

async function restartQrSession() {
  if (busy.value) return;
  await cancelCurrentSessionIfAny();
  await startSession();
}

function prepareRestart() {
  stopTimers();
  session.value = undefined;
  phone.value = "";
  code.value = "";
  errorMessage.value = "";
}

async function runSmsAction(action: "send" | "verify", selectedUserid?:string) {
  const active = session.value;
  if (!active || busy.value) return;
  const gen = modalGen;
  const ownerId = user.userInfo.id;
  busy.value = true;
  smsAction.value = action;
  errorMessage.value = "";
  if (pollTimer !== undefined) {
    clearTimeout(pollTimer);
    pollTimer = undefined;
  }
  try {
    const next =
      action === "send"
        ? await api.contributionSendSms(active.sessionId, phone.value.trim())
        : await api.contributionVerifySms(active.sessionId, code.value.trim(), selectedUserid);
    if (gen !== modalGen || !user.isLogin || user.userInfo.id !== ownerId) return;
    if (action === "verify") code.value = "";
    await applySession(next, gen);
  } catch (err) {
    if (gen === modalGen) {
      errorMessage.value = getUserErrorMessage(err);
      if (action === "verify") code.value = "";
      schedulePoll();
    }
  } finally {
    if (gen === modalGen) {
      busy.value = false;
      smsAction.value = "";
    }
  }
}

const handleSendSms = () => runSmsAction("send");
const handleVerifySms = () => runSmsAction("verify");

function resetAndCancel(ownerId: string) {
  const active = session.value;
  ++modalGen;
  stopTimers();
  cancelActiveSessionFireAndForget(active, ownerId);
  session.value = undefined;
  phone.value = "";
  code.value = "";
  errorMessage.value = "";
  busy.value = false;
  smsAction.value = "";
}

function handleModalShowUpdate(next: boolean) {
  if (!next && submitting.value) return;
  if (!next) {
    resetAndCancel(user.userInfo.id);
  }
  emit("update:show", next);
}

function handleCloseClick() {
  handleModalShowUpdate(false);
}

function handleAfterLeave() {
  resetAndCancel(user.userInfo.id);
}

watch(
  () => props.capabilities,
  (caps) => {
    if (caps) {
      localCaps.value = caps;
    }
  },
);

watch(
  () => props.show,
  (visible) => {
    if (visible) {
      ++modalGen;
      errorMessage.value = "";
      session.value = undefined;
      phone.value = "";
      code.value = "";
      pickInitialSelection(localCaps.value);
      void loadLatestCapabilities();
    } else {
      resetAndCancel(user.userInfo.id);
    }
  },
);

watch(
  [() => user.isLogin, () => user.userInfo.id] as const,
  (next, prev) => {
    if (prev && next[0] === prev[0] && next[1] === prev[1]) return;
    const prevOwner = prev?.[1] || "";
    resetAndCancel(prevOwner);
    if (props.show) {
      emit("update:show", false);
    }
  },
);

onBeforeUnmount(() => {
  resetAndCancel(user.userInfo.id);
});
</script>

<style scoped lang="scss">
.auth-modal-body {
  display: flex;
  flex-direction: column;
  gap: 16px;
  color: var(--text-primary);
}

.field-group {
  display: flex;
  flex-direction: column;
  gap: 8px;
}

.field-label {
  font-size: 12.5px;
  font-weight: 600;
  color: var(--text-secondary);
}

.segment-row {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(120px, 1fr));
  gap: 8px;
}

.segment-pill {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  gap: 6px;
  height: 38px;
  padding: 0 12px;
  border-radius: 10px;
  border: 1px solid var(--border-subtle);
  background: var(--surface-input);
  color: var(--text-primary);
  font-size: 13px;
  font-weight: 500;
  cursor: pointer;
  transition: border-color 0.16s ease, background-color 0.16s ease, color 0.16s ease;

  &:hover:not(:disabled) {
    background: var(--surface-row-hover);
  }

  &.is-active {
    border-color: rgba(245, 158, 11, 0.72);
    background: rgba(245, 158, 11, 0.14);
    color: #d97706;
    font-weight: 600;
  }

  &.is-disabled,
  &:disabled {
    opacity: 0.45;
    cursor: not-allowed;
  }
}

.source-dot {
  width: 8px;
  height: 8px;
  border-radius: 999px;
  flex-shrink: 0;
}

.unavailable-hint {
  margin: 0;
  padding: 12px 14px;
  border-radius: var(--radius-control);
  background: var(--surface-input);
  color: var(--text-secondary);
  font-size: 13px;
}

.session-panel {
  display: flex;
  flex-direction: column;
  gap: 12px;
  padding: 16px;
  border-radius: var(--radius-control);
  border: 1px solid var(--border-subtle);
  background: var(--surface-input);
}

.session-status-line {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;

  strong {
    font-size: 14px;
    color: var(--text-primary);
  }
}

.countdown-pill {
  padding: 2px 10px;
  border-radius: var(--radius-pill);
  background: rgba(245, 158, 11, 0.16);
  color: #d97706;
  font-size: 12px;
  font-weight: 600;
  font-variant-numeric: tabular-nums;
}

.qr-stage {
  display: flex;
  flex-direction: column;
  align-items: center;
  gap: 10px;
}

/* 二维码静区在深浅双主题下均固定纯白底，确保扫码识别率 */
.qr-quiet-zone {
  width: 204px;
  height: 204px;
  padding: 12px;
  border-radius: 12px;
  background: #ffffff;
  border: 1px solid rgba(15, 23, 42, 0.12);
  display: flex;
  align-items: center;
  justify-content: center;
  box-sizing: border-box;
}

.qr-image {
  width: 100%;
  height: 100%;
  object-fit: contain;
  display: block;
}

.qr-tip {
  margin: 0;
  font-size: 12px;
  color: var(--text-secondary);
  text-align: center;
}

.qr-expired-box {
  display: flex;
  flex-direction: column;
  align-items: center;
  gap: 10px;
  padding: 16px 8px;

  p {
    margin: 0;
    font-size: 13px;
    color: var(--text-secondary);
  }
}

.sms-panel {
  display: flex;
  flex-direction: column;
  gap: 10px;
}

.sms-row {
  display: flex;
  align-items: center;
  gap: 8px;
}

.validating-box {
  display: inline-flex;
  align-items: center;
  gap: 8px;
  font-size: 13px;
  color: var(--text-secondary);
}

.result-decision {
  margin: 0;
  font-size: 14px;
  font-weight: 600;

  &.is-success {
    color: #059669;
  }

  &.is-warning {
    color: #d97706;
  }

  &.is-danger {
    color: #dc2626;
  }
}

.result-reason {
  margin: 0;
  font-size: 12.5px;
  line-height: 1.6;
  color: var(--text-secondary);
}

.loading-box,
.empty-box {
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  gap: 10px;
  padding: 28px 12px;
  color: var(--text-secondary);
  font-size: 13px;

  p {
    margin: 0;
  }
}
</style>
