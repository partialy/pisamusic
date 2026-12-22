<template>
  <div class="login-card">
    <fieldset v-if="hasLoginNotice" class="login-notice">
      <legend>{{ loginNoticeTitle }}</legend>
      <div v-if="loginNoticeSegments.length" class="login-notice-text" role="region" :aria-label="loginNoticeTitle" tabindex="0"><span
        v-for="(segment, index) in loginNoticeSegments"
        :key="index"
        :style="{ color: segment.color, fontWeight: segment.bold ? 700 : undefined }"
      >{{ segment.text }}</span></div>
    </fieldset>

    <n-tabs v-model:value="mode" animated type="segment" class="login-tabs">
      <n-tab-pane name="password" tab="密码登录">
        <n-form :model="passwordForm" @submit.prevent="loginByPassword">
          <n-form-item label="用户名 / 邮箱">
            <n-input v-model:value="passwordForm.identifier" placeholder="请输入用户名或邮箱" />
          </n-form-item>
          <n-form-item label="密码">
            <n-input
              v-model:value="passwordForm.password"
              type="password"
              show-password-toggle
              placeholder="请输入密码" />
          </n-form-item>
          <n-button block round type="primary" :loading="loading" @click="loginByPassword">
            登录
          </n-button>
          <div class="login-extra-actions">
            <n-button text size="small" @click="openResetPassword">忘记密码</n-button>
          </div>
        </n-form>
      </n-tab-pane>

      <n-tab-pane name="code" tab="验证码登录">
        <n-form :model="codeForm" @submit.prevent="loginByCode">
          <n-form-item label="邮箱">
            <n-input v-model:value="codeForm.email" placeholder="请输入邮箱" />
          </n-form-item>
          <n-form-item label="验证码">
            <div class="code-row">
              <n-input v-model:value="codeForm.code" placeholder="6 位验证码" />
              <n-button round secondary :disabled="codeCountdown > 0" :loading="codeSending === 'login'" @click="sendCode('login')">
                {{ codeCountdown > 0 ? `${codeCountdown}s` : "发送" }}
              </n-button>
            </div>
          </n-form-item>
          <n-button block round type="primary" :loading="loading" @click="loginByCode">
            登录
          </n-button>
        </n-form>
      </n-tab-pane>

      <n-tab-pane name="register" tab="注册">
        <n-form :model="registerForm" @submit.prevent="register">
          <n-form-item label="邮箱">
            <n-input v-model:value="registerForm.email" placeholder="请输入邮箱" />
          </n-form-item>
          <n-form-item label="登录名">
            <n-input
              v-model:value="registerForm.username"
              maxlength="32"
              placeholder="2-32 位，不可含 @ 或纯 11 位数字（注册后默认作初始昵称）" />
          </n-form-item>
          <n-form-item label="密码">
            <n-input
              v-model:value="registerForm.password"
              type="password"
              show-password-toggle
              placeholder="至少 6 位" />
          </n-form-item>
          <n-form-item label="确认密码">
            <n-input
              v-model:value="registerForm.confirmPassword"
              type="password"
              show-password-toggle
              placeholder="请再次输入密码" />
          </n-form-item>
          <n-form-item label="验证码">
            <div class="code-row">
              <n-input v-model:value="registerForm.code" placeholder="6 位验证码" />
              <n-button round secondary :disabled="registerCountdown > 0" :loading="codeSending === 'register'" @click="sendCode('register')">
                {{ registerCountdown > 0 ? `${registerCountdown}s` : "发送" }}
              </n-button>
            </div>
          </n-form-item>
          <n-button block round type="primary" :loading="loading" @click="register">
            注册并登录
          </n-button>
        </n-form>
      </n-tab-pane>
    </n-tabs>
  </div>
</template>
<script setup lang="ts">
import { getUserErrorMessage } from "@/utils/userErrorMessage";
import { computed, h, onBeforeUnmount, onMounted, reactive, ref } from "vue";
import { NButton, NForm, NFormItem,  NInput, NTabPane, NTabs } from "naive-ui";
import AccountSecurityDialog from "@/components/user/AccountSecurityDialog.vue";
import { useUserStore } from "@/store";
import { validateLoginUsername } from "@/types/account";
import electronAPI from "@/utils/electron";

type Purpose = "login" | "register";
type AccountSession = Awaited<ReturnType<typeof window.electronAPI.getAccountSession>>;

const userStore = useUserStore();
const mode = ref<"password" | "code" | "register">("password");
const loading = ref(false);
const codeSending = ref<Purpose | "">("");
const codeCountdown = ref(0);
const registerCountdown = ref(0);
const loginNotice = ref<Awaited<ReturnType<typeof window.electronAPI.getLoginPageNotice>>>(null);
const loginNoticeTitle = computed(() => loginNotice.value?.title || "登录通知");
const loginNoticeSegments = computed(() => loginNotice.value?.segments ?? []);
const hasLoginNotice = computed(() => Boolean(loginNotice.value?.title)
  || loginNoticeSegments.value.some((segment) => segment.text.trim()));
let active = true;

onMounted(async () => {
  try {
    const notice = await electronAPI.getLoginPageNotice();
    if (active) loginNotice.value = notice;
  } catch {
    // 公告不可用时仍可登录。
  }
});

onBeforeUnmount(() => { active = false; });

const passwordForm = reactive({
  identifier: "",
  password: "",
});

const codeForm = reactive({
  email: "",
  code: "",
});

const registerForm = reactive({
  email: "",
  username: "",
  password: "",
  confirmPassword: "",
  code: "",
});

async function sendCode(purpose: Purpose) {
  const email = purpose === "login" ? codeForm.email.trim() : registerForm.email.trim();
  if (!assertEmail(email)) return;
  codeSending.value = purpose;
  try {
    const result = await electronAPI.sendAccountEmailCode({ email, purpose });
    startCountdown(purpose, result.nextSendAt);
    if (result.rateLimited) {
      window.$message.warning(getUserErrorMessage(result.message || "验证码发送过于频繁，请稍后再试"));
      return;
    }
    window.$message.success("验证码已发送");
  } catch (error) {
    window.$message.error(getUserErrorMessage(error));
  } finally {
    codeSending.value = "";
  }
}

async function loginByPassword() {
  const identifier = passwordForm.identifier.trim();
  if (!identifier || !passwordForm.password) {
    window.$message.warning("请输入用户名/邮箱和密码");
    return;
  }
  await runAuth(() =>
    electronAPI.loginAccountByPassword({
      identifier,
      password: passwordForm.password,
    })
  );
}

async function loginByCode() {
  const email = codeForm.email.trim();
  if (!assertEmail(email)) return;
  if (!codeForm.code.trim()) {
    window.$message.warning("请输入验证码");
    return;
  }
  await runAuth(() =>
    electronAPI.loginAccountByCode({
      email,
      code: codeForm.code.trim(),
    })
  );
}

async function register() {
  const email = registerForm.email.trim();
  const username = registerForm.username.trim();
  if (!assertEmail(email)) return;
  const usernameError = validateLoginUsername(username);
  if (usernameError) {
    window.$message.warning(usernameError);
    return;
  }
  if (registerForm.password.length < 6) {
    window.$message.warning("密码至少 6 位");
    return;
  }
  if (registerForm.password !== registerForm.confirmPassword) {
    window.$message.warning("两次输入的密码不一致");
    return;
  }
  if (!registerForm.code.trim()) {
    window.$message.warning("请输入验证码");
    return;
  }
  await runAuth(() =>
    electronAPI.registerAccount({
      email,
      username,
      password: registerForm.password,
      code: registerForm.code.trim(),
    })
  );
}

async function runAuth(request: () => Promise<AccountSession>) {
  if (loading.value) return;
  loading.value = true;
  try {
    const session = await request();
    userStore.setSession(session);
    window.$message.success("登录成功");
    window.$modal.destroyAll();
    void electronAPI.syncNow();
  } catch (error) {
    window.$message.error(getUserErrorMessage(error));
  } finally {
    loading.value = false;
  }
}

function openResetPassword() {
  const modal = window.$modal.create({
    style: { borderRadius: "var(--radius-control)" },
    preset: "dialog",
    closable: true,
    showIcon: false,
    content: () =>
      h(AccountSecurityDialog, {
        mode: "reset-password",
        onDone: () => modal.destroy(),
      }),
  });
}

function assertEmail(email: string) {
  if (/^[^\s@]+@[^\s@]+\.[^\s@]+$/.test(email)) return true;
  window.$message.warning("请输入有效邮箱");
  return false;
}

function startCountdown(purpose: Purpose, nextSendAt: number) {
  const target = purpose === "login" ? codeCountdown : registerCountdown;
  target.value = Math.max(0, Math.ceil((nextSendAt - Date.now()) / 1000));
  const timer = window.setInterval(() => {
    target.value -= 1;
    if (target.value <= 0) window.clearInterval(timer);
  }, 1000);
}

</script>

<style lang="scss" scoped>
.login-card {
  width: 100%;
  box-sizing: border-box;
  padding: 8px 2px 0;
}

.login-notice {
  margin: 0 0 16px;
  min-inline-size: 0;
  padding: 2px 12px 8px;
  border: 1px solid var(--border-subtle);
  border-radius: var(--radius-control);
  background: var(--surface-card);
}

.login-notice legend {
  max-inline-size: 100%;
  overflow: hidden;
  padding: 0 4px;
  text-overflow: ellipsis;
  white-space: nowrap;
  color: var(--text-muted);
  font-size: 12px;
}

.login-notice-text {
  max-block-size: 60px;
  overflow-y: auto;
  overflow-wrap: anywhere;
  white-space: pre-wrap;
  color: var(--text-primary);
  font-size: 13px;
  line-height: 20px;
}

.login-tabs {
  :deep(.n-tabs-nav) {
    margin-bottom: 18px;
  }

  :deep(.n-tabs-tab) {
    min-height: 34px;
    border-radius: 999px;
  }
}

.code-row {
  display: grid;
  grid-template-columns: minmax(0, 1fr) 92px;
  gap: 10px;
  width: 100%;
}

.login-extra-actions {
  display: flex;
  justify-content: flex-end;
  margin-top: 10px;
}

:deep(.n-button--primary-type) {
  background: var(--color-primary);
}

html.dark .login-card,
:global(.dark) .login-card {
  background: transparent;
}
</style>
