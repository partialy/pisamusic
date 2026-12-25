<template>
  <SettingSection class="sync-setting-card">
    <div class="sync-hero">
      <div class="sync-user">
        <n-avatar :src="avatarSrc" round :size="48" class="sync-avatar" />
        <div class="sync-text">
          <div class="sync-name-row">
            <span class="sync-name">{{ isLogin ? getAccountDisplayName(userInfo) : "未登录 PisaMusic 账号" }}</span>
            <span v-if="accountVipActive" class="vip-badge" title="VIP" aria-label="VIP">V</span>
            <n-tag
              v-if="fireflyBadgeLabel"
              size="small"
              round
              :bordered="false"
              :color="fireflyBadgeColor"
            >
              {{ fireflyBadgeLabel }}
            </n-tag>
          </div>
          <div class="sync-desc">{{ accountDesc }}</div>
        </div>
      </div>

      <div class="sync-actions">
        <n-button v-if="!isLogin" type="primary" size="small" round @click="openLogin">
          <template #icon>
            <n-icon :component="LogIn" :size="14" />
          </template>
          登录 / 注册
        </n-button>
        <template v-else>
          <n-button secondary size="small" round :loading="loading" @click="handleSyncNow">
            <template #icon>
              <n-icon :component="RefreshCw" :size="14" />
            </template>
            立即同步
          </n-button>
          <n-button secondary size="small" round @click="openProfile">
            <template #icon>
              <n-icon :component="ExternalLink" :size="14" />
            </template>
            资料
          </n-button>
          <n-button
            secondary
            circle
            size="small"
            type="error"
            :loading="logoutLoading"
            title="退出登录"
            aria-label="退出登录"
            @click="logoutConfirmVisible = true"
          >
            <template #icon>
              <n-icon :component="LogOut" :size="14" />
            </template>
          </n-button>
        </template>
      </div>
    </div>

    <div class="sync-status-strip" :class="{ 'has-error': Boolean(isLogin && state.lastError) }">
      <div class="sync-dot-group">
        <span class="status-dot" :class="statusDotClass" />
        <span class="sync-status-label">{{ statusText }}</span>
      </div>
      <div class="sync-meta-items">
        <span v-if="isLogin">最近同步：{{ lastSyncText }}</span>
        <span v-else>登录后自动同步收藏与自建歌单</span>
      </div>
    </div>

    <ImportUnassociatedLibrary :logged-in="isLogin" embedded />
  </SettingSection>
  <AppConfirmDialog
    v-model:show="logoutConfirmVisible"
    title="退出登录"
    content="退出当前 PisaMusic 账号？本地曲库与三方账号不受影响。"
    confirm-text="退出登录"
    cancel-text="取消"
    confirm-type="error"
    @confirm="handleLogout"
  />
</template>

<script setup lang="ts">
import { computed, onMounted, onUnmounted, ref } from "vue";
import { useRouter } from "vue-router";
import { NAvatar, NButton, NIcon, NTag } from "naive-ui";
import { ExternalLink, LogIn, LogOut, RefreshCw } from "lucide-vue-next";
import { storeToRefs } from "pinia";
import SettingSection from "../SettingSection.vue";
import ImportUnassociatedLibrary from "./ImportUnassociatedLibrary.vue";
import AppConfirmDialog from "@/components/common/AppConfirmDialog.vue";
import { useAccountLoginDialog } from "@/composables/useAccountLoginDialog";
import { useSettingsDialog } from "@/composables/useSettingsDialog";
import { useUserStore } from "@/store";
import { formatFireflyBadgeLabel, getAccountDisplayName, isSystemVipActive } from "@/types/account";
import { getUserErrorMessage } from "@/utils/userErrorMessage";
import avatarImg from "@/assets/pisamusic_icon_1024.png";
import electronAPI from "@/utils/electron";

type SyncState = Awaited<ReturnType<typeof window.electronAPI.getSyncState>>;

const emptyState: SyncState = {
  identityRevision: 0,
  userId: "",
  seededAccountId: "",
  lastVersion: 0,
  lastSyncAt: "",
  lastError: "",
};

const router = useRouter();
const userStore = useUserStore();
const { isLogin, userInfo } = storeToRefs(userStore);
const { openAccountLogin: openLogin } = useAccountLoginDialog();
const { closeSettingsDialog } = useSettingsDialog();
const state = ref<SyncState>({ ...emptyState });
const loading = ref(false);
const logoutLoading = ref(false);
const logoutConfirmVisible = ref(false);
let stopIdentityListener: (() => void) | null = null;
let stopSyncListener: (() => void) | null = null;

const avatarSrc = computed(() => userInfo.value.avatarUrl || userInfo.value.avatar || avatarImg);
const accountVipActive = computed(() => isSystemVipActive(userStore));
const fireflyBadgeLabel = computed(() => (isLogin.value ? formatFireflyBadgeLabel(userInfo.value) : ""));
const fireflyBadgeColor = {
  color: "rgba(245, 158, 11, 0.16)",
  textColor: "#d97706",
};

const accountDesc = computed(() => {
  if (!isLogin.value) return "登录后可跨端同步收藏、歌单和自建歌单";
  return userInfo.value.email || userInfo.value.id;
});

const statusDotClass = computed(() => {
  if (!isLogin.value || !state.value.userId) return "is-idle";
  if (state.value.lastError) return "is-error";
  return "is-ok";
});

const statusText = computed(() => {
  if (!isLogin.value || !state.value.userId) return "未开启云同步";
  if (state.value.lastError) return `同步异常 · ${getUserErrorMessage(state.value.lastError)}`;
  if (!state.value.lastSyncAt) return "已登录，尚未完成首次同步";
  return "云同步正常";
});

const lastSyncText = computed(() => {
  if (!state.value.lastSyncAt) return "暂无记录";
  return formatTime(state.value.lastSyncAt);
});

onMounted(async () => {
  stopIdentityListener = electronAPI.onAccountIdentityChanged((revision) => {
    state.value = { ...emptyState, identityRevision: revision };
    void refreshState();
  });
  await refreshState();
  stopSyncListener =
    electronAPI.onSyncChanged?.((next) => {
      applyState(next);
    }) ?? null;
});

onUnmounted(() => {
  stopSyncListener?.();
  stopIdentityListener?.();
});

function openProfile() {
  closeSettingsDialog();
  void router.push("/user/profile");
}

async function handleSyncNow() {
  await runSyncAction(async () => {
    applyState(await electronAPI.syncNow());
    window.$message.success(state.value.lastError ? "账号同步完成，但存在错误" : "账号同步完成");
  });
}

async function handleLogout() {
  if (logoutLoading.value) return;
  logoutLoading.value = true;
  try {
    await userStore.logout();
    applyState(await electronAPI.getSyncState());
    window.$message.success("已退出登录");
  } catch (error) {
    window.$message.error(getUserErrorMessage(error));
  } finally {
    logoutLoading.value = false;
  }
}

function applyState(next: SyncState) {
  if (next.identityRevision >= state.value.identityRevision) state.value = next;
}

async function refreshState() {
  applyState(await electronAPI.getSyncState());
}

async function runSyncAction(action: () => Promise<void>) {
  if (loading.value) return;
  if (!isLogin.value) {
    openLogin();
    return;
  }
  loading.value = true;
  try {
    await action();
  } catch (error) {
    window.$message.error(getUserErrorMessage(error));
  } finally {
    loading.value = false;
  }
}

function formatTime(value: string) {
  const date = new Date(value);
  if (Number.isNaN(date.getTime())) return value;
  return date.toLocaleString("zh-CN", { hour12: false });
}
</script>

<style lang="scss" scoped>
@use "../settingLayout.scss";

.sync-hero {
  display: flex;
  align-items: center;
  justify-content: space-between;
  flex-wrap: wrap;
  gap: 14px;
}

.sync-user {
  display: flex;
  align-items: center;
  gap: 14px;
  min-width: 0;
  flex: 1 1 220px;
}

.sync-avatar {
  flex-shrink: 0;
  border: 1px solid var(--border-subtle);

  :deep(img) {
    object-fit: cover;
  }
}

.sync-text {
  min-width: 0;
}

.sync-name-row {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 7px;
}

.sync-name {
  color: var(--text-primary);
  font-size: 15px;
  font-weight: 700;
}

.vip-badge {
  display: inline-grid;
  place-items: center;
  width: 17px;
  height: 17px;
  border-radius: 4px;
  background: linear-gradient(135deg, #f59e0b, #d97706);
  color: #ffffff;
  font-size: 10px;
  font-weight: 800;
  font-style: italic;
  line-height: 1;
}

.sync-desc {
  margin-top: 3px;
  color: var(--text-secondary);
  font-size: 12px;
  overflow-wrap: anywhere;
}

.sync-actions {
  display: flex;
  align-items: center;
  gap: 8px;
  flex-wrap: wrap;
  flex-shrink: 0;
}

.sync-status-strip {
  margin-top: 14px;
  padding: 9px 13px;
  border-radius: var(--radius-control);
  background: var(--surface-input);
  border: 1px solid var(--border-subtle);
  display: flex;
  align-items: center;
  justify-content: space-between;
  flex-wrap: wrap;
  gap: 8px 16px;
  font-size: 12px;
  color: var(--text-secondary);

  &.has-error {
    border-color: rgba(225, 29, 72, 0.30);
    background: rgba(225, 29, 72, 0.08);
  }
}

.sync-dot-group {
  display: flex;
  align-items: center;
  gap: 8px;
  min-width: 0;
  color: var(--text-primary);
  font-weight: 600;
}

.sync-status-strip.has-error .sync-dot-group {
  color: #e11d48;
}

.sync-status-label {
  overflow-wrap: anywhere;
}

.status-dot {
  width: 8px;
  height: 8px;
  border-radius: 50%;
  flex-shrink: 0;

  &.is-ok {
    background: #10b981;
  }

  &.is-idle {
    background: var(--text-tertiary);
  }

  &.is-error {
    background: #e11d48;
  }
}

.sync-meta-items {
  display: flex;
  align-items: center;
  gap: 12px;
  flex-wrap: wrap;
}
</style>
