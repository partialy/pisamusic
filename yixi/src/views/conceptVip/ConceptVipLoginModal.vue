<template>
  <AppModal
    :show="show"
    :title="modalTitle"
    :width="420"
    @update:show="(v) => { if (!v) emit('close'); }"
  >
    <div class="login-modal-body">
      <p v-if="target" class="target-uid">目标 UID：{{ target }}</p>

      <AppSegmentedControl
        v-model="activeTab"
        label="登录方式"
        block
        :options="[
          { value: 'qr', label: '扫码登录' },
          { value: 'sms', label: '短信登录' },
        ]"
        @update:model-value="onTabChange"
      />

      <div v-if="activeTab === 'qr'" class="qr-panel">
        <n-spin v-if="qrLoading" />
        <template v-else-if="!session && !qrError">
          <p class="hint-text">点击下方按钮获取 KL 登录二维码</p>
          <n-button type="primary" block @click="startQr">获取二维码</n-button>
        </template>
        <div v-if="session?.qrUrl" class="qr-quiet">
          <QrcodeVue :value="session.qrUrl" :size="220" :margin="3" />
        </div>
        <p v-if="session">{{ statusText[session.state] }}</p>
        <n-alert v-if="qrError" type="warning" :bordered="false">{{ qrError }}</n-alert>
        <n-button
          v-if="qrError || session?.state === 'expired'"
          secondary
          @click="startQr"
        >
          刷新二维码
        </n-button>
      </div>

      <div v-else class="sms-panel">
        <n-input
          v-model:value="mobile"
          placeholder="请输入 11 位手机号"
          maxlength="11"
          :disabled="smsBusy"
          clearable
        />
        <div class="sms-code-row">
          <n-input
            v-model:value="code"
            placeholder="请输入短信验证码"
            maxlength="8"
            :disabled="smsBusy"
            clearable
          />
          <n-button
            secondary
            :disabled="smsBusy || cooldownSec > 0"
            @click="sendSmsCode"
          >
            {{ cooldownSec > 0 ? `${cooldownSec}s` : "获取验证码" }}
          </n-button>
        </div>

        <p v-if="smsInfo" class="hint-text">{{ smsInfo }}</p>
        <n-alert v-if="smsError" type="warning" :bordered="false">{{ smsError }}</n-alert>

        <div v-if="candidates.length" class="candidate-list">
          <p class="hint-text">该手机号绑定了多个账号，请选择登录：</p>
          <n-button
            v-for="item in candidates"
            :key="item.userid"
            secondary
            block
            :disabled="smsBusy"
            @click="verifySmsCode(item.userid)"
          >
            {{ item.nickname ? `${item.nickname}（UID ${item.userid}）` : `UID ${item.userid}` }}
          </n-button>
        </div>

        <n-button
          v-if="riskTriggered"
          secondary
          block
          @click="switchToQr"
        >
          切换扫码登录
        </n-button>

        <n-button
          type="primary"
          block
          :loading="smsBusy"
          @click="verifySmsCode()"
        >
          确认登录
        </n-button>
      </div>
    </div>
  </AppModal>
</template>

<script setup lang="ts">
import { computed, onBeforeUnmount, ref, watch } from "vue";
import { NAlert, NButton, NInput, NSpin } from "naive-ui";
import QrcodeVue from "qrcode.vue";
import AppModal from "@/components/common/AppModal.vue";
import AppSegmentedControl from "@/components/common/AppSegmentedControl.vue";
import electronAPI from "@/utils/electron";
import type {
  ConceptVipQrView,
  ConceptVipSmsAccountCandidate,
} from "@/types/conceptVip";

const props = defineProps<{
  show: boolean;
  target?: string;
  scope?: "auto" | "personal";
}>();

const emit = defineEmits<{
  close: [];
  completed: [payload: { hasDeviceBinding: boolean }];
}>();

const activeTab = ref<"qr" | "sms">("qr");
const session = ref<ConceptVipQrView>();
const qrError = ref("");
const qrLoading = ref(false);

const mobile = ref("");
const code = ref("");
const smsBusy = ref(false);
const smsInfo = ref("");
const smsError = ref("");
const riskTriggered = ref(false);
const candidates = ref<ConceptVipSmsAccountCandidate[]>([]);
const cooldownUntil = ref(0);
const nowTick = ref(Date.now());

let qrGeneration = 0;
let pollTimer: ReturnType<typeof setTimeout> | undefined;
let countdownTimer: ReturnType<typeof setInterval> | undefined;

const statusText: Record<ConceptVipQrView["state"], string> = {
  waiting: "请使用 KG 扫码登录",
  confirming: "已扫码，请在手机上确认",
  expired: "二维码已过期",
  unknown: "登录状态暂无法确认",
  completed: "登录成功",
  cancelled: "已取消",
};

const modalTitle = computed(() => (props.target ? "重新登录" : "添加账号"));

const cooldownSec = computed(() => {
  const diff = cooldownUntil.value - nowTick.value;
  return diff > 0 ? Math.ceil(diff / 1000) : 0;
});

function stopPoll() {
  if (pollTimer !== undefined) {
    clearTimeout(pollTimer);
    pollTimer = undefined;
  }
}

function stopCountdown() {
  if (countdownTimer !== undefined) {
    clearInterval(countdownTimer);
    countdownTimer = undefined;
  }
}

function startCountdown(until: number) {
  cooldownUntil.value = until;
  nowTick.value = Date.now();
  stopCountdown();
  countdownTimer = setInterval(() => {
    nowTick.value = Date.now();
    if (nowTick.value >= cooldownUntil.value) stopCountdown();
  }, 500);
}

async function cleanupAll() {
  qrGeneration++;
  stopPoll();
  stopCountdown();
  session.value = undefined;
  qrError.value = "";
  qrLoading.value = false;
  mobile.value = "";
  code.value = "";
  smsBusy.value = false;
  smsInfo.value = "";
  smsError.value = "";
  riskTriggered.value = false;
  candidates.value = [];
  cooldownUntil.value = 0;
  try {
    await electronAPI.conceptVipCancelQr(undefined,props.scope);
  } catch {}
  try {
    await electronAPI.conceptVipSmsCancel(props.scope);
  } catch {}
}

async function startQr() {
  qrGeneration++;
  const attempt = qrGeneration;
  stopPoll();
  session.value = undefined;
  qrError.value = "";
  qrLoading.value = true;
  try {
    const value = await electronAPI.conceptVipStartQr(props.target,props.scope);
    if (attempt !== qrGeneration || !props.show || activeTab.value !== "qr") {
      await electronAPI.conceptVipCancelQr(value.id,props.scope).catch(() => {});
      return;
    }
    session.value = value;
    armPoll(attempt);
  } catch {
    if (attempt === qrGeneration) {
      qrError.value = "获取二维码失败，请重试";
    }
  } finally {
    if (attempt === qrGeneration) {
      qrLoading.value = false;
    }
  }
}

function armPoll(attempt: number) {
  stopPoll();
  if (!session.value || !props.show || activeTab.value !== "qr" || attempt !== qrGeneration || session.value.state === "expired") {
    return;
  }
  pollTimer = setTimeout(() => void pollQr(attempt), Math.max(500, session.value.nextPollAt - Date.now()));
}

async function pollQr(attempt: number) {
  const id = session.value?.id;
  if (!id || attempt !== qrGeneration || activeTab.value !== "qr") return;
  try {
    const value = await electronAPI.conceptVipPollQr(id,props.scope);
    if (attempt !== qrGeneration) return;
    session.value = value;
    if (value.state === "completed") {
      const payload = { hasDeviceBinding: !!value.hasDeviceBinding };
      await cleanupAll();
      emit("completed", payload);
      return;
    }
    if (value.state !== "expired") armPoll(attempt);
  } catch {
    if (attempt === qrGeneration) {
      stopPoll();
      qrError.value = "扫码状态查询失败，请重新获取二维码";
    }
  }
}

function onTabChange(tab: string | number) {
  if (tab === "qr") {
    qrGeneration++;
    stopPoll();
    session.value = undefined;
    qrError.value = "";
    qrLoading.value = false;
  } else {
    qrGeneration++;
    stopPoll();
    session.value = undefined;
    qrError.value = "";
    qrLoading.value = false;
    void electronAPI.conceptVipCancelQr(undefined,props.scope).catch(() => {});
  }
}

function switchToQr() {
  activeTab.value = "qr";
  onTabChange("qr");
}

async function sendSmsCode() {
  if (smsBusy.value || cooldownSec.value > 0) return;
  const trimmed = mobile.value.trim();
  if (!/^1[3-9]\d{9}$/.test(trimmed)) {
    smsError.value = "请输入正确的 11 位手机号";
    return;
  }
  smsBusy.value = true;
  smsError.value = "";
  riskTriggered.value = false;
  candidates.value = [];
  try {
    const res = await electronAPI.conceptVipSmsSend(trimmed, props.target,props.scope);
    if (res.state === "risk_control") {
      smsError.value = res.message;
      riskTriggered.value = true;
      return;
    }
    smsInfo.value = `验证码已发送至 ${res.maskedMobile}，请注意查收`;
    startCountdown(res.cooldownUntil);
  } catch (e) {
    smsError.value = e instanceof Error ? e.message : "验证码发送失败，请稍后重试";
  } finally {
    smsBusy.value = false;
  }
}

async function verifySmsCode(selectedUserid?: string) {
  if (smsBusy.value) return;
  const trimmedCode = code.value.trim();
  if (!/^\d{4,8}$/.test(trimmedCode)) {
    smsError.value = "请输入有效的短信验证码";
    return;
  }
  smsBusy.value = true;
  smsError.value = "";
  riskTriggered.value = false;
  try {
    const res = await electronAPI.conceptVipSmsVerify(trimmedCode, selectedUserid,props.scope);
    if (res.state === "risk_control") {
      smsError.value = res.message;
      riskTriggered.value = true;
      return;
    }
    if (res.state === "select_account") {
      candidates.value = res.candidates;
      return;
    }
    const payload = { hasDeviceBinding: res.hasDeviceBinding };
    await cleanupAll();
    emit("completed", payload);
  } catch (e) {
    smsError.value = e instanceof Error ? e.message : "登录失败，请稍后重试";
  } finally {
    smsBusy.value = false;
  }
}

watch(
  () => props.show,
  (visible) => {
    if (visible) {
      activeTab.value = "qr";
      qrGeneration++;
      stopPoll();
      session.value = undefined;
      qrError.value = "";
      qrLoading.value = false;
    } else {
      void cleanupAll();
    }
  },
  { immediate: true },
);

onBeforeUnmount(() => {
  void cleanupAll();
});
</script>

<style scoped>
.login-modal-body {
  display: flex;
  flex-direction: column;
  gap: 10px;
}
.target-uid {
  margin: 0;
  font-size: 12px;
  color: var(--text-secondary);
}
.qr-panel {
  display: flex;
  flex-direction: column;
  gap: 12px;
  align-items: center;
  padding: 12px 8px 4px;
}
.qr-quiet {
  background: #fff;
  border-radius: 8px;
  padding: 12px;
  line-height: 0;
}
.sms-panel {
  display: flex;
  flex-direction: column;
  gap: 12px;
  padding: 12px 2px 4px;
}
.sms-code-row {
  display: flex;
  gap: 8px;
  align-items: center;
}
.candidate-list {
  display: flex;
  flex-direction: column;
  gap: 6px;
}
.hint-text {
  margin: 0;
  font-size: 12px;
  color: var(--text-secondary);
}
</style>
