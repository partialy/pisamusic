<template>
  <div class="account-security-dialog">
    <div class="dialog-head">
      <h2>{{ title }}</h2>
      <p>{{ subtitle }}</p>
    </div>

    <n-form label-placement="top" :model="form" class="security-form">
      <n-form-item v-if="mode === 'reset-password'" label="验证方式">
        <AppSegmentedControl
          v-model="resetChannel"
          label="重置密码验证方式"
          :options="resetOptions"
          block
        />
      </n-form-item>

      <n-form-item v-if="mode === 'reset-password' && channel === 'email'" label="账号邮箱">
        <n-input v-model:value="form.email" :disabled="sending || submitting" placeholder="请输入绑定邮箱" />
      </n-form-item>

      <n-form-item v-if="mode === 'change-email'" label="新邮箱">
        <n-input v-model:value="form.email" :disabled="sending || submitting" placeholder="请输入新邮箱" />
      </n-form-item>

      <n-form-item v-if="needsCode && channel === 'phone'" :label="mode === 'bind-phone' ? '新手机号' : '账号手机号'">
        <n-input v-model:value="form.phone" :maxlength="11" :disabled="sending || submitting" placeholder="请输入 11 位手机号" />
      </n-form-item>

      <n-form-item v-if="needsCode" label="验证码">
        <div class="code-row">
          <n-input v-model:value="form.code" :disabled="submitting" placeholder="6 位验证码" />
          <n-button round secondary :disabled="countdown > 0 || submitting" :loading="sending" @click="sendCode">
            {{ countdown > 0 ? `${countdown}s` : "发送" }}
          </n-button>
        </div>
      </n-form-item>

      <n-form-item v-if="mode === 'change-password'" label="当前密码">
        <n-input v-model:value="form.currentPassword" type="password" show-password-toggle placeholder="请输入当前密码" />
      </n-form-item>

      <n-form-item v-if="needsPassword" label="新密码">
        <n-input v-model:value="form.newPassword" type="password" show-password-toggle placeholder="至少 6 位" />
      </n-form-item>

      <n-form-item v-if="needsPassword" label="确认新密码">
        <n-input v-model:value="form.confirmPassword" type="password" show-password-toggle placeholder="请再次输入新密码" />
      </n-form-item>
    </n-form>

    <div class="dialog-actions">
      <n-button round secondary @click="emit('done')">取消</n-button>
      <n-button round type="primary" :disabled="sending" :loading="submitting" @click="submit">{{ submitText }}</n-button>
    </div>
  </div>
</template>

<script setup lang="ts">
import { getUserErrorMessage } from "@/utils/userErrorMessage";
import { computed, onBeforeUnmount, reactive, ref, watch } from "vue";
import { NButton, NForm, NFormItem, NInput } from "naive-ui";
import { useUserStore } from "@/store";
import AppSegmentedControl from "@/components/common/AppSegmentedControl.vue";
import electronAPI from "@/utils/electron";

defineOptions({ name: "AccountSecurityDialog" });

type DialogMode = "change-password" | "reset-password" | "change-email" | "bind-phone";
type ContactChannel = "email" | "phone";

const props = defineProps<{
  mode: DialogMode;
}>();

const emit = defineEmits<{
  (event: "done"): void;
}>();

const userStore = useUserStore();
const sending = ref(false);
const submitting = ref(false);
const nextSendAt = reactive({ email: 0, phone: 0 });
const now = ref(Date.now());
let countdownTimer: number | null = null;
let active = true;

const boundPhone = userStore.userInfo.phone || "";
const boundEmail = userStore.userInfo.email || "";
const resetChannel = ref<ContactChannel>(boundPhone && !boundEmail ? "phone" : "email");
const channel = computed<ContactChannel>(() => {
  if (props.mode === "bind-phone") return "phone";
  if (props.mode === "reset-password") return resetChannel.value;
  return "email";
});
const resetOptions = computed(() => [
  { label: "邮箱验证码", value: "email" as const, disabled: sending.value || submitting.value },
  { label: "手机验证码", value: "phone" as const, disabled: sending.value || submitting.value },
]);
const form = reactive({
  email: props.mode === "reset-password" ? boundEmail : "",
  phone: props.mode === "reset-password" ? boundPhone : "",
  code: "",
  currentPassword: "",
  newPassword: "",
  confirmPassword: "",
});

const needsCode = computed(() => props.mode !== "change-password");
const needsPassword = computed(() => props.mode === "change-password" || props.mode === "reset-password");
const contact = computed(() => channel.value === "phone" ? form.phone.trim() : form.email.trim().toLowerCase());
const countdown = computed(() => Math.max(0, Math.ceil((nextSendAt[channel.value] - now.value) / 1000)));
watch([channel, contact], () => { form.code = ""; });

const title = computed(() => {
  if (props.mode === "change-password") return "修改密码";
  if (props.mode === "reset-password") return "重置密码";
  if (props.mode === "bind-phone") return boundPhone ? "换绑手机号" : "绑定手机号";
  return "修改邮箱";
});
const subtitle = computed(() => {
  if (props.mode === "change-password") return "修改成功后会自动退出登录。";
  if (props.mode === "reset-password") return "使用账号已绑定的联系方式接收验证码。";
  if (props.mode === "bind-phone") return "验证码会发送到你填写的手机号。";
  return "新邮箱验证通过后会自动退出登录。";
});
const submitText = computed(() => {
  if (props.mode === "change-password") return "确认修改";
  if (props.mode === "reset-password") return "确认重置";
  if (props.mode === "bind-phone") return boundPhone ? "确认换绑" : "确认绑定";
  return "确认换绑";
});

onBeforeUnmount(() => {
  active = false;
  if (countdownTimer !== null) window.clearInterval(countdownTimer);
});

async function sendCode() {
  if (sending.value || submitting.value || countdown.value > 0) return;
  const error = validateContact();
  if (error) {
    window.$message.warning(error);
    return;
  }
  const targetChannel = channel.value;
  sending.value = true;
  try {
    const value = contact.value;
    const profile = props.mode !== "reset-password";
    let result;
    if (targetChannel === "phone") {
      result = await (profile
        ? electronAPI.sendProfilePhoneCode({ phone: value })
        : electronAPI.sendAccountPhoneResetCode({ phone: value }));
    } else {
      result = await (profile
        ? electronAPI.sendProfileEmailCode({ email: value })
        : electronAPI.sendAccountEmailCode({ email: value, purpose: "reset_password" }));
    }
    if (!active) return;
    startCountdown(targetChannel, result.nextSendAt);
    if (result.rateLimited) {
      window.$message.warning(getUserErrorMessage(result.message || "验证码发送过于频繁，请稍后再试"));
      return;
    }
    window.$message.success("验证码已发送");
  } catch (error) {
    if (active) window.$message.error(getUserErrorMessage(error));
  } finally {
    sending.value = false;
  }
}

async function submit() {
  if (submitting.value || sending.value) return;
  const error = validateSubmit();
  if (error) {
    window.$message.warning(error);
    return;
  }
  const accountId = userStore.userInfo.id;
  submitting.value = true;
  try {
    if (props.mode === "change-password") {
      await electronAPI.changeAccountPassword({
        currentPassword: form.currentPassword,
        newPassword: form.newPassword,
      });
      window.$message.success("密码已修改，请重新登录");
    } else if (props.mode === "reset-password") {
      await electronAPI.resetAccountPassword({
        ...(channel.value === "phone" ? { phone: contact.value } : { email: contact.value }),
        code: form.code.trim(),
        newPassword: form.newPassword,
      });
      window.$message.success("密码已重置，请重新登录");
    } else if (props.mode === "bind-phone") {
      await userStore.updateProfile({ phone: contact.value, code: form.code.trim() });
      window.$message.success(boundPhone ? "手机号已换绑" : "手机号已绑定");
    } else {
      await userStore.updateProfile({
        email: contact.value,
        code: form.code.trim(),
      });
      window.$message.success("邮箱已修改，请重新登录");
    }
    if (props.mode !== "bind-phone" && accountId && userStore.userInfo.id === accountId) {
      await userStore.logout();
    }
    emit("done");
  } catch (error) {
    window.$message.error(getUserErrorMessage(error));
  } finally {
    submitting.value = false;
  }
}

function validateSubmit() {
  if (props.mode === "change-password" && !form.currentPassword) return "请输入当前密码";
  if (needsCode.value) {
    const error = validateContact();
    if (error) return error;
    if (!/^\d{6}$/.test(form.code.trim())) return "请输入 6 位验证码";
  }
  if (needsPassword.value) {
    if (form.newPassword.length < 6) return "新密码至少 6 位";
    if (form.newPassword.length > 128) return "新密码过长";
    if (form.newPassword !== form.confirmPassword) return "两次输入的新密码不一致";
    if (props.mode === "change-password" && form.currentPassword === form.newPassword) return "新密码不能与当前密码相同";
  }
  return "";
}

function validateContact() {
  if (channel.value === "phone") {
    if (!/^1\d{10}$/.test(contact.value)) return "请输入有效手机号";
    if (props.mode === "bind-phone" && contact.value === boundPhone) return "新手机号不能与当前手机号相同";
  } else if (!/^[^\s@]+@[^\s@]+\.[^\s@]+$/.test(contact.value)) {
    return "请输入有效邮箱";
  }
  return "";
}

function startCountdown(targetChannel: ContactChannel, until: number) {
  nextSendAt[targetChannel] = until;
  now.value = Date.now();
  if (countdownTimer !== null) return;
  countdownTimer = window.setInterval(() => {
    now.value = Date.now();
    if (now.value >= Math.max(nextSendAt.email, nextSendAt.phone) && countdownTimer !== null) {
      window.clearInterval(countdownTimer);
      countdownTimer = null;
    }
  }, 1000);
}

</script>

<style lang="scss" scoped>
.account-security-dialog {
  width: min(380px, calc(100vw - 96px));
  box-sizing: border-box;
  padding: 2px 4px 0;
}

.dialog-head {
  margin-bottom: 18px;

  h2 {
    margin: 0;
    color: var(--text-primary);
    font-size: 22px;
    font-weight: 800;
  }

  p {
    margin: 6px 0 0;
    color: var(--text-muted);
    font-size: 13px;
  }
}

.security-form {
  :deep(.n-form-item) {
    margin-bottom: 14px;
  }

  :deep(.n-form-item-label) {
    padding-bottom: 8px;
    line-height: 1.2;
  }

  :deep(.n-input) {
    width: 100%;
  }
}

.code-row {
  display: grid;
  grid-template-columns: minmax(0, 1fr) 92px;
  align-items: center;
  gap: 10px;
  width: 100%;

  :deep(.n-button) {
    width: 92px;
  }
}

.dialog-actions {
  display: flex;
  justify-content: flex-end;
  gap: 10px;
  margin-top: 20px;

  :deep(.n-button) {
    min-width: 64px;
  }
}

:deep(.n-button--primary-type) {
  background: var(--color-primary);
}
</style>
