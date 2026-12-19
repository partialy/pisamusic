<template>
  <div class="tp-login-modal">
    <p v-if="loginSubtitle" class="login-subtitle">{{ loginSubtitle }}</p>

    <n-tabs
      v-model:value="activeTab"
      type="segment"
      animated
      @update:value="handleTabChange"
    >
      <n-tab-pane name="qr" tab="扫码登录">
        <div class="qr-pane">
          <div v-if="qrBusy && !session" class="qr-box">
            <n-spin size="medium" />
          </div>
          <div v-else-if="session && (session.state === 'WAIT_SCAN' || session.state === 'WAIT_CONFIRM')" class="qr-box">
            <img
              v-if="session.qrImage"
              :src="session.qrImage"
              alt="登录二维码"
              class="qr-img"
            />
            <QrcodeVue
              v-else-if="session.qrUrl"
              :value="session.qrUrl"
              :size="176"
              level="M"
              render-as="svg"
              background="#ffffff"
              foreground="#000000"
            />
          </div>
          <div v-else class="qr-box qr-empty">
            <span>{{ statusText }}</span>
          </div>

          <p class="status-hint">{{ statusText }}</p>

          <div class="action-row">
            <n-button size="small" secondary round :loading="qrBusy" @click="startQr">
              {{ session ? "刷新二维码" : "获取二维码" }}
            </n-button>
          </div>
        </div>
      </n-tab-pane>

      <n-tab-pane name="sms" tab="手机号登录">
        <div class="sms-pane">
          <n-input
            v-model:value="phone"
            placeholder="请输入 11 位中国大陆手机号"
            maxlength="11"
            :disabled="smsBusy || session?.state === 'SMS_SENT' || session?.state === 'SELECT_ACCOUNT'"
          />

          <div v-if="session?.state === 'SMS_SENT'" class="sms-code-row">
            <n-input
              v-model:value="code"
              placeholder="短信验证码"
              maxlength="8"
              :disabled="smsBusy"
              @keyup.enter="submitVerify()"
            />
            <n-button
              type="primary"
              :disabled="smsBusy || !/^\d{4,8}$/.test(code.trim())"
              :loading="smsBusy"
              @click="submitVerify()"
            >
              验证登录
            </n-button>
          </div>

          <div v-if="session?.state === 'SELECT_ACCOUNT' && session.candidates?.length" class="candidate-list">
            <p class="candidate-tip">检测到多个绑定账号，请选择本次登录账号：</p>
            <n-button
              v-for="cand in session.candidates"
              :key="cand.userid"
              size="small"
              secondary
              block
              :disabled="smsBusy"
              @click="submitVerify(cand.userid)"
            >
              {{ cand.nickname }} · {{ cand.userid }}
            </n-button>
          </div>

          <p v-if="session?.reason" class="error-hint">{{ session.reason }}</p>

          <div class="action-row">
            <n-button
              type="primary"
              secondary
              round
              size="small"
              :disabled="smsBusy || !/^1\d{10}$/.test(phone.trim()) || cooldownLeft > 0"
              :loading="smsBusy && session?.state !== 'SMS_SENT'"
              @click="sendSms"
            >
              {{ cooldownLeft > 0 ? `${cooldownLeft}s 后重发` : session ? "重新发送验证码" : "发送验证码" }}
            </n-button>
          </div>
        </div>
      </n-tab-pane>
    </n-tabs>

    <div v-if="source === 'wy' || source === 'qq' || source === 'kg-lite'" class="fallback-bar">
      <template v-if="source === 'wy'">
        <span class="fallback-label">短信受限或无法扫码？</span>
        <n-button size="tiny" quaternary type="primary" :disabled="webBusy" @click="openWyWeb('pc')">
          PC 网页登录
        </n-button>
        <n-button size="tiny" quaternary type="primary" :disabled="webBusy" @click="openWyWeb('mobile')">
          手机网页兜底
        </n-button>
      </template>
      <template v-else-if="source === 'qq'">
        <span class="fallback-label">无法扫码或需微信登录？</span>
        <n-button size="tiny" quaternary type="primary" :disabled="webBusy" @click="openQqWeb">
          网页登录兜底
        </n-button>
      </template>
      <template v-else-if="source === 'kg-lite'">
        <span class="fallback-label">已有 KLAUTO 托管账号？</span>
        <n-button size="tiny" quaternary type="primary" @click="emit('import-kl')">
          从 KLAUTO 导入覆盖
        </n-button>
      </template>
    </div>
  </div>
</template>

<script setup lang="ts">
import { computed, onMounted, onUnmounted, ref } from "vue";
import { NButton, NInput, NSpin, NTabPane, NTabs } from "naive-ui";
import QrcodeVue from "qrcode.vue";
import electronAPI from "@/utils/electron";
import { getUserErrorMessage } from "@/utils/userErrorMessage";

const props = defineProps<{
  source: "kg" | "kg-lite" | "wy" | "qq";
}>();

const emit = defineEmits<{
  (event: "success"): void;
  (event: "import-kl"): void;
}>();

type LoginView = Awaited<ReturnType<typeof electronAPI.thirdPartyLoginStart>>;

const activeTab = ref<"qr" | "sms">("qr");
const session = ref<LoginView | null>(null);
const qrBusy = ref(false);
const smsBusy = ref(false);
const webBusy = ref(false);
const phone = ref("");
const code = ref("");
const now = ref(Date.now());

let pollTimer: ReturnType<typeof setTimeout> | undefined;
let tickTimer: ReturnType<typeof setInterval> | undefined;
let disposed = false;

const cooldownLeft = computed(() => {
  const until = session.value?.cooldownUntil ?? 0;
  return Math.max(0, Math.ceil((until - now.value) / 1000));
});

const loginSubtitle = computed(() => {
  if (props.source === "kg" || props.source === "kg-lite") {
    return "登录是有限流的，建议24h内少于3次，优先使用手机号登录，更加稳定，支持多账号选择";
  }
  if (props.source === "wy") {
    return "登录是有限流的，建议24h内少于3次，若扫码登录、手机号登录无法使用，请使用网页登录，并在登录后点击右上角「导入COOKIE」";
  }
  if (props.source === "qq") {
    return "登录是有限流的，建议24h内少于3次，若扫码登录（需用QQ扫）、手机号登录无法使用或需要微信登录，请使用网页登录（支持QQ、微信），并在登录后点击右上角「导入COOKIE」";
  }
  return "";
});

const statusText = computed(() => {
  const s = session.value;
  if (!s) return "点击下方获取二维码";
  if (s.state === "WAIT_SCAN") return "请使用官方 App 扫码登录";
  if (s.state === "WAIT_CONFIRM") return "已扫码，请在手机端确认授权";
  if (s.state === "AUTHORIZED") return "登录成功，正在同步账号状态...";
  if (s.state === "EXPIRED") return s.reason || "二维码已过期，请刷新重试";
  if (s.state === "REJECTED") return s.reason || "已取消授权";
  if (s.state === "ACTION_REQUIRED") return s.reason || "触发官方验证，请换用其他登录方式";
  if (s.state === "FAILED") return s.reason || "登录失败，请重试";
  return "请扫码登录";
});

function stopTimers() {
  if (pollTimer) {
    clearTimeout(pollTimer);
    pollTimer = undefined;
  }
}

async function cancelCurrent() {
  stopTimers();
  const id = session.value?.sessionId;
  session.value = null;
  if (id) {
    await electronAPI.thirdPartyLoginCancel(id).catch(() => {});
  }
}

async function startQr() {
  if (qrBusy.value) return;
  qrBusy.value = true;
  await cancelCurrent();
  try {
    const next = await electronAPI.thirdPartyLoginStart({ source: props.source, method: "qr" });
    if (disposed) {
      await electronAPI.thirdPartyLoginCancel(next.sessionId).catch(() => {});
      return;
    }
    session.value = next;
    if (next.state === "AUTHORIZED") {
      emit("success");
      return;
    }
    schedulePoll();
  } catch (error) {
    window.$message?.error(getUserErrorMessage(error));
  } finally {
    qrBusy.value = false;
  }
}

function schedulePoll() {
  stopTimers();
  const s = session.value;
  if (!s || disposed || activeTab.value !== "qr") return;
  if (s.state !== "WAIT_SCAN" && s.state !== "WAIT_CONFIRM") return;
  pollTimer = setTimeout(async () => {
    if (disposed || !session.value) return;
    try {
      const next = await electronAPI.thirdPartyLoginPoll(session.value.sessionId);
      if (disposed) return;
      session.value = next;
      if (next.state === "AUTHORIZED") {
        emit("success");
        return;
      }
      if (next.state === "WAIT_SCAN" || next.state === "WAIT_CONFIRM") {
        schedulePoll();
      }
    } catch (error) {
      if (!disposed) {
        session.value = session.value ? { ...session.value, state: "FAILED", reason: getUserErrorMessage(error) } : null;
      }
    }
  }, 2000);
}

async function sendSms() {
  if (smsBusy.value) return;
  smsBusy.value = true;
  await cancelCurrent();
  try {
    const created = await electronAPI.thirdPartyLoginStart({ source: props.source, method: "sms" });
    if (disposed) {
      await electronAPI.thirdPartyLoginCancel(created.sessionId).catch(() => {});
      return;
    }
    const sent = await electronAPI.thirdPartyLoginSendSms({
      sessionId: created.sessionId,
      phone: phone.value.trim(),
    });
    if (disposed) {
      await electronAPI.thirdPartyLoginCancel(created.sessionId).catch(() => {});
      return;
    }
    session.value = sent;
  } catch (error) {
    window.$message?.error(getUserErrorMessage(error));
  } finally {
    smsBusy.value = false;
  }
}

async function submitVerify(selectedUserid?: string) {
  if (smsBusy.value || !session.value) return;
  smsBusy.value = true;
  try {
    const next = await electronAPI.thirdPartyLoginVerifySms({
      sessionId: session.value.sessionId,
      code: code.value.trim(),
      selectedUserid,
    });
    if (disposed) return;
    session.value = next;
    if (next.state === "AUTHORIZED") {
      code.value = "";
      emit("success");
    }
  } catch (error) {
    window.$message?.error(getUserErrorMessage(error));
  } finally {
    smsBusy.value = false;
  }
}

async function openWyWeb(mode: "pc" | "mobile") {
  if (webBusy.value) return;
  webBusy.value = true;
  try {
    const res = await electronAPI.wyOpenLoginWindow({ mode });
    if (res.saved) emit("success");
  } catch (error) {
    window.$message?.error(getUserErrorMessage(error));
  } finally {
    webBusy.value = false;
  }
}

async function openQqWeb() {
  if (webBusy.value) return;
  webBusy.value = true;
  try {
    const res = await electronAPI.qqOpenWebLogin();
    if (res.saved) emit("success");
  } catch (error) {
    window.$message?.error(getUserErrorMessage(error));
  } finally {
    webBusy.value = false;
  }
}

function handleTabChange(nextTab: "qr" | "sms") {
  code.value = "";
  void cancelCurrent().then(() => {
    if (nextTab === "qr" && !disposed) {
      void startQr();
    }
  });
}

onMounted(() => {
  tickTimer = setInterval(() => {
    now.value = Date.now();
  }, 1000);
  void startQr();
});

onUnmounted(() => {
  disposed = true;
  if (tickTimer) clearInterval(tickTimer);
  void cancelCurrent();
});
</script>

<style scoped>
.tp-login-modal {
  display: flex;
  flex-direction: column;
  gap: 12px;
}
.login-subtitle {
  margin: 0;
  font-size: 12px;
  line-height: 1.5;
  color: var(--text-secondary);
}
.qr-pane,
.sms-pane {
  display: flex;
  flex-direction: column;
  align-items: center;
  gap: 10px;
  padding: 12px 0 4px;
}
.sms-pane {
  align-items: stretch;
}
.qr-box {
  width: 196px;
  height: 196px;
  border-radius: 12px;
  background: #ffffff;
  border: 1px solid var(--border-default);
  display: flex;
  align-items: center;
  justify-content: center;
  padding: 10px;
}
.qr-img {
  width: 176px;
  height: 176px;
  object-fit: contain;
  display: block;
}
.qr-empty {
  background: var(--surface-subtle);
  color: var(--text-secondary);
  font-size: 12px;
  text-align: center;
}
.status-hint {
  margin: 0;
  font-size: 12.5px;
  color: var(--text-secondary);
}
.sms-code-row {
  display: flex;
  gap: 8px;
}
.candidate-list {
  display: flex;
  flex-direction: column;
  gap: 6px;
  padding: 8px;
  border-radius: 8px;
  background: var(--surface-subtle);
}
.candidate-tip {
  margin: 0;
  font-size: 12px;
  color: var(--text-secondary);
}
.error-hint {
  margin: 0;
  font-size: 12px;
  color: var(--text-danger, #d03050);
}
.action-row {
  display: flex;
  justify-content: center;
}
.fallback-bar {
  display: flex;
  align-items: center;
  justify-content: center;
  flex-wrap: wrap;
  gap: 6px;
  padding-top: 8px;
  border-top: 1px solid var(--border-default);
}
.fallback-label {
  font-size: 12px;
  color: var(--text-secondary);
}
</style>
