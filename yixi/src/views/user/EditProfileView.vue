<template>
  <div class="edit-profile-page">
    <section v-if="isLogin" class="edit-shell">
      <div class="page-head">
        <div>
          <h1>编辑用户资料</h1>
          <p>UUID、注册时间和账号邮箱由系统管理；邮箱请回到资料页单独修改。</p>
        </div>
        <n-button secondary round @click="goProfile">返回资料</n-button>
      </div>

      <n-form class="profile-form" label-placement="top" :model="form">
        <n-form-item label="用户 UUID">
          <n-input :value="userInfo.id" readonly />
        </n-form-item>
        <n-form-item label="注册时间">
          <n-input :value="createdAtText" readonly />
        </n-form-item>
        <n-form-item label="账号邮箱">
          <n-input :value="userInfo.email" readonly />
        </n-form-item>
        <n-form-item label="昵称">
          <n-input v-model:value="form.nickname" maxlength="32" show-count placeholder="请输入昵称" />
        </n-form-item>
        <n-form-item label="登录名">
          <n-input v-model:value="form.username" maxlength="32" show-count placeholder="请输入登录名" />
          <template #feedback>
            <span class="field-hint">
              2-32 位中文/字母/数字/下划线/短横线，不可含 @ 或纯 11 位数字；今日还可修改 {{ remainingUsernameChanges }}/5 次
            </span>
          </template>
        </n-form-item>
        <n-form-item label="性别">
          <n-select v-model:value="form.gender" :options="genderOptions" clearable placeholder="未填写" />
        </n-form-item>
        <n-form-item label="生日">
          <n-date-picker v-model:formatted-value="form.birthday" type="date" value-format="yyyy-MM-dd"
            :is-date-disabled="isBirthdayDisabled" :default-calendar-start-time="DEFAULT_BIRTHDAY_PANEL_TIME"
            clearable placeholder="未填写" class="birthday-picker" />
        </n-form-item>
        <n-form-item label="个性签名">
          <n-input v-model:value="form.bio" type="textarea" maxlength="160" show-count
            :autosize="{ minRows: 2, maxRows: 4 }" placeholder="未填写" />
        </n-form-item>
        <n-form-item class="avatar-form-item" label="头像">
          <div class="avatar-editor">
            <n-avatar :src="avatarSrc" round :size="72" class="avatar-preview" />
            <div class="avatar-meta">
              <strong>{{ avatarKindText }}</strong>
              <span>{{ userInfo.avatarKey === "default" ? "使用内置默认头像" : "使用自定义上传头像" }}</span>
            </div>
            <div class="avatar-actions">
              <n-button secondary round :loading="avatarSaving" @click="uploadAvatar">上传头像</n-button>
              <n-button tertiary round :disabled="avatarSaving || userInfo.avatarKey === 'default'" @click="restoreDefaultAvatar">恢复默认</n-button>
            </div>
          </div>
        </n-form-item>
      </n-form>

      <div class="actions">
        <n-button secondary round @click="resetForm">重置</n-button>
        <n-button type="primary" round :loading="saving" @click="saveProfile">保存资料</n-button>
      </div>
    </section>

    <section v-else class="empty-state">
      <h1>登录后编辑资料</h1>
      <p>请先登录账号，再修改昵称和头像。</p>
      <n-button type="primary" round @click="openLogin">登录 / 注册</n-button>
    </section>
  </div>
</template>

<script setup lang="ts">
import { getUserErrorMessage } from "@/utils/userErrorMessage";
import { computed, reactive, ref, watch } from "vue";
import { useRouter } from "vue-router";
import { NAvatar, NButton, NDatePicker, NForm, NFormItem, NInput, NSelect } from "naive-ui";
import { storeToRefs } from "pinia";
import { useAccountLoginDialog } from "@/composables/useAccountLoginDialog";
import { pickAndEditImages } from "@/components/imageEditor/useImageEditor";
import { useUserStore } from "@/store";
import { accountGenderOptions, getAccountDisplayName, validateLoginUsername, type AccountGender } from "@/types/account";
import avatarImg from "@/assets/pisamusic_icon_1024.png";
import electronAPI from "@/utils/electron";

defineOptions({ name: "EditUserProfileView" });

const router = useRouter();
const userStore = useUserStore();
const { isLogin, userInfo } = storeToRefs(userStore);
const { openAccountLogin: openLogin } = useAccountLoginDialog();
const saving = ref(false);
const avatarSaving = ref(false);
const DEFAULT_BIRTHDAY_PANEL_TIME = new Date(2000, 0, 1).getTime();
const MIN_BIRTHDAY_UTC_MIDNIGHT = Date.UTC(1900, 0, 1);

const form = reactive({
  nickname: "",
  username: "",
  gender: null as AccountGender | null,
  birthday: null as string | null,
  bio: "",
});
const genderOptions = [...accountGenderOptions];

const remainingUsernameChanges = computed(() =>
  Math.max(0, Math.min(5, userInfo.value.usernameChangesRemainingToday ?? 5)),
);
const createdAtText = computed(() => formatTime(userInfo.value.createdAt));
const avatarSrc = computed(() => userInfo.value.avatarUrl || userInfo.value.avatar || avatarImg);
const avatarKindText = computed(() => (userInfo.value.avatarKey === "default" ? "默认头像" : "自定义头像"));

watch(
  userInfo,
  (user, previous) => {
    if (!previous || user.id !== previous.id) {
      resetForm();
      return;
    }
    const previousDisplayName = getAccountDisplayName(previous);
    if (form.nickname === previousDisplayName) form.nickname = getAccountDisplayName(user);
    if (form.username === previous.username) form.username = user.username;
    if (form.gender === (previous.gender ?? null)) form.gender = user.gender ?? null;
    if (form.birthday === (previous.birthday ?? null)) form.birthday = user.birthday ?? null;
    if (form.bio === (previous.bio ?? "")) form.bio = user.bio ?? "";
  },
  { immediate: true },
);

function resetForm() {
  form.nickname = getAccountDisplayName(userInfo.value);
  form.username = userInfo.value.username || "";
  form.gender = userInfo.value.gender ?? null;
  form.birthday = userInfo.value.birthday ?? null;
  form.bio = userInfo.value.bio ?? "";
}

function isBirthdayDisabled(timestamp: number) {
  const date = new Date(timestamp);
  const dateAtUtcMidnight = Date.UTC(date.getFullYear(), date.getMonth(), date.getDate());
  const todayAtUtcMidnight = Date.parse(new Date().toISOString().slice(0, 10));
  return dateAtUtcMidnight < MIN_BIRTHDAY_UTC_MIDNIGHT || dateAtUtcMidnight > todayAtUtcMidnight;
}

async function saveProfile() {
  const nickname = form.nickname.trim();
  if (!nickname) {
    window.$message.warning("请输入昵称");
    return;
  }
  const username = form.username.trim();
  if (username !== userInfo.value.username) {
    const usernameError = validateLoginUsername(username);
    if (usernameError) {
      window.$message.warning(usernameError);
      return;
    }
  }

  const payload = buildPayload(nickname, username);
  if (!Object.keys(payload).length) {
    window.$message.info("资料未变化");
    return;
  }

  saving.value = true;
  try {
    await userStore.updateProfile(payload);
    window.$message.success("资料已更新");
    router.push("/user/profile");
  } catch (error) {
    window.$message.error(getUserErrorMessage(error));
  } finally {
    saving.value = false;
  }
}

async function uploadAvatar() {
  const edited = await pickAndEditImages({
    maxCount: 1,
    allowAdd: false,
    allowOriginalToggle: false,
    confirmText: "使用头像",
    accept: "image/jpeg,image/png,image/webp",
  });
  const file = edited?.items[0]?.file;
  if (!file) return;
  avatarSaving.value = true;
  try {
    const result = await electronAPI.uploadAccountAvatar(await file.arrayBuffer());
    if (result.canceled) return;
    userStore.setSession(result.session);
    window.$message.success("头像已更新");
  } catch (error) {
    window.$message.error(getUserErrorMessage(error));
  } finally {
    avatarSaving.value = false;
  }
}

async function restoreDefaultAvatar() {
  if (userInfo.value.avatarKey === "default") {
    window.$message.info("当前已是默认头像");
    return;
  }
  avatarSaving.value = true;
  try {
    await userStore.updateProfile({ avatarKey: "default" });
    window.$message.success("已恢复默认头像");
  } catch (error) {
    window.$message.error(getUserErrorMessage(error));
  } finally {
    avatarSaving.value = false;
  }
}

function buildPayload(nickname: string, username: string) {
  const payload: Parameters<typeof userStore.updateProfile>[0] = {};
  if (nickname !== getAccountDisplayName(userInfo.value)) payload.nickname = nickname;
  if (username !== userInfo.value.username) payload.username = username;
  if (form.gender !== (userInfo.value.gender ?? null)) payload.gender = form.gender;
  if (form.birthday !== (userInfo.value.birthday ?? null)) payload.birthday = form.birthday;
  const bio = form.bio.trim() || null;
  if (bio !== (userInfo.value.bio ?? null)) payload.bio = bio;
  return payload;
}

function goProfile() {
  router.push("/user/profile");
}

function formatTime(value: number) {
  if (!value) return "-";
  const date = new Date(value);
  return Number.isNaN(date.getTime()) ? "-" : date.toLocaleString();
}

</script>

<style lang="scss" scoped>
.birthday-picker {
  width: 100%;
}

.field-hint {
  color: var(--text-secondary);
  font-size: 12px;
}

.edit-profile-page {
  min-height: 100%;
  padding: 28px;
}

.edit-shell,
.empty-state {
  width: min(780px, 100%);
  margin: 0 auto;
  border-radius: var(--radius-control);
  background: var(--surface-card);
  border: 1px solid var(--border-subtle);
  box-shadow: var(--shadow-card);
}

.edit-shell {
  padding: 26px;
}

.page-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 18px;
  margin-bottom: 22px;

  h1 {
    margin: 0;
    color: var(--text-primary);
    font-size: 24px;
    font-weight: 800;
  }

  p {
    margin: 6px 0 0;
    color: var(--text-secondary);
    font-size: 13px;
  }
}

.profile-form {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  column-gap: 16px;
}

.avatar-form-item {
  grid-column: 1 / -1;
}

.avatar-editor {
  display: grid;
  grid-template-columns: auto minmax(0, 1fr) auto;
  align-items: center;
  gap: 16px;
  width: 100%;
  padding: 16px;
  border: 1px solid var(--border-subtle);
  border-radius: var(--radius-control);
  background: var(--surface-input);
}

.avatar-preview {
  box-shadow: 0 10px 24px rgba(40, 151, 255, 0.16);

  :deep(img) {
    object-fit: cover;
  }
}

.avatar-meta {
  min-width: 0;

  strong,
  span {
    display: block;
  }

  strong {
    color: var(--text-primary);
    font-size: 15px;
  }

  span {
    margin-top: 4px;
    color: var(--text-secondary);
    font-size: 12px;
  }
}

.avatar-actions,
.actions {
  display: flex;
  justify-content: flex-end;
  gap: 12px;
}

.actions {
  margin-top: 8px;
}

.empty-state {
  padding: 42px;
  text-align: center;
}

@media (max-width: 720px) {
  .profile-form {
    grid-template-columns: 1fr;
  }

  .avatar-editor,
  .page-head,
  .actions {
    align-items: stretch;
    grid-template-columns: 1fr;
    flex-direction: column;
  }

  .avatar-actions {
    justify-content: stretch;
    flex-direction: column;
  }
}
</style>
