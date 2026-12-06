<template>
  <div class="account-con">
    <section class="refresh-toolbar">
      <div class="refresh-summary">
        <span class="refresh-title">KG/WY 凭证刷新策略</span>
        <span class="refresh-meta">{{ lastRefreshSummary }}</span>
      </div>
      <div class="refresh-controls">
        <label class="auto-refresh-toggle">
          <span>24 小时自动刷新</span>
          <n-switch
            :value="refreshState.autoRefresh"
            size="small"
            :disabled="refreshState.refreshing"
            @update:value="handleToggleAutoRefresh" />
        </label>
        <n-button
          secondary
          round
          size="small"
          :loading="refreshState.refreshing"
          @click="handleRefreshAll">
          <template #icon>
            <n-icon :component="Refresh" />
          </template>
          刷新 KG/WY
        </n-button>
      </div>
    </section>

    <section v-for="item in accounts" :key="item.source" class="account-card">
      <div class="account-main">
        <div class="account-avatar-wrap">
          <img class="account-avatar" :src="item.avatar || defaultAvatar" alt="" />
          <div class="source-mark" :style="{ color: item.color }">
            <n-icon :component="item.source === 'kg' ? KGIcon : NeteaseIcon" />
          </div>
        </div>
        <div class="account-info">
          <div class="account-title-row">
            <div class="account-title">{{ item.name }}</div>
            <n-tag
              size="tiny"
              round
              :bordered="false"
              :type="item.validity === 'expired' ? 'warning' : 'default'"
              :color="item.validity === 'expired'
                ? undefined
                : { color: item.loggedIn ? `${item.color}18` : 'rgba(120, 126, 138, 0.16)', textColor: item.loggedIn ? item.color : '#7d838c' }">
              {{ statusTagText(item) }}
            </n-tag>
          </div>
          <div class="account-name">{{ item.nickname || (item.hasCookie ? (item.validity === 'expired' ? '登录已过期' : '待校验登录状态') : '暂未登录') }}</div>
          <div class="account-meta">
            <span v-if="item.userId">用户 ID：{{ item.userId }}</span>
            <span v-else>{{ item.validity === "expired" ? "请点击刷新或重新登录" : "登录后可获取账号资料与歌单" }}</span>
          </div>
        </div>
      </div>

      <div class="btn-group">
        <n-button secondary round @click="openLogin(item.source)">
          <template #icon>
            <n-icon :component="LogInOutline" />
          </template>
          登录
        </n-button>
        <n-button type="primary" secondary round :loading="item.loading || refreshState.refreshing" @click="refreshAccount(item.source)">
          <template #icon>
            <n-icon :component="Refresh" />
          </template>
          刷新
        </n-button>
        <n-button v-if="item.hasCookie" secondary round :loading="contributionLoading[item.source]" @click="confirmContribution(item.source)">
          获取下载次数
        </n-button>
        <n-button type="error" secondary round :disabled="!item.loggedIn && !item.hasCookie" @click="logout(item.source)">
          <template #icon>
            <n-icon :component="LogOutOutline" />
          </template>
          退出
        </n-button>
      </div>
    </section>
    <section v-if="qqLoginEnabled || qqStatus.hasCookie" class="account-card">
      <div class="account-main">
        <div class="account-avatar-wrap"><img class="account-avatar" :src="defaultAvatar" alt="" /><div class="source-mark" style="color:#18a058;font-weight:600">QQ</div></div>
        <div class="account-info">
          <div class="account-title-row"><div class="account-title">QQ音乐</div><n-tag size="tiny" round :bordered="false">{{ qqStatus.hasCookie ? "待校验" : "未登录" }}</n-tag></div>
          <div class="account-name">{{ qqStatus.hasCookie ? "网页登录凭据已保存" : "暂未登录" }}</div>
          <div class="account-meta">{{ qqStatus.hasCookie ? "个人歌单登录态待校验" : "使用 QQ 音乐官方网页登录" }}</div>
        </div>
      </div>
      <div class="btn-group">
        <n-button secondary round :disabled="!qqLoginEnabled" :loading="qqBusy" @click="loginQq"><template #icon><n-icon :component="LogInOutline" /></template>网页登录</n-button>
        <n-button type="error" secondary round :disabled="!qqStatus.hasCookie || qqBusy" @click="logoutQq"><template #icon><n-icon :component="LogOutOutline" /></template>退出</n-button>
      </div>
    </section>
  </div>
</template>

<script setup lang="ts">
import { getUserErrorMessage } from "@/utils/userErrorMessage";
import { computed, h, onMounted, onUnmounted, reactive, ref } from "vue";
import { useRuntimeConfigStore } from "@/store";
import { useCookieContribution } from "@/composables/useCookieContribution";
import { onLibraryIdentityChanged } from "@/utils/libraryIdentity";
import { LogInOutline, Refresh, LogOutOutline } from "@vicons/ionicons5";
import { NButton, NIcon, NSwitch, NTag } from "naive-ui";
import KGLogin from "./KGLogin.vue";
import WYLogin from "./WYLogin.vue";
import { KGIcon, NeteaseIcon } from "@/icons";
import { renderIcon } from "@/utils/common";
import defaultAvatar from "@/assets/defaultAdminAvatar.jpg";
import { useCookieAccountStatus } from "@/composables/useCookieAccountStatus";
import {
  clearUserCookie,
  refreshCookieAccount,
  type CookieAccountProfile,
  type CookieLoginValidity,
  type CookieSource,
} from "@/utils/api/cookieMusicAPI";

const runtimeConfig = useRuntimeConfigStore();
const {
  contributionLoading,
  confirmContribution,
} = useCookieContribution();
const qqLoginEnabled = computed(() => runtimeConfig.can("qq", "accountLogin"));
const qqStatus = ref({ hasCookie: false, userId: "" });
const qqBusy = ref(false);
let qqRevision = 0;
async function loadQqStatus() {
  const revision = ++qqRevision;
  try { const status = await window.electronAPI.qqWebLoginStatus(); if (revision === qqRevision) qqStatus.value = status; } catch { /* Keep previous status on read failure. */ }
}
async function loginQq() {
  if (qqBusy.value || !qqLoginEnabled.value) return;
  qqBusy.value = true;
  const revision = qqRevision;
  try {
    const result = await window.electronAPI.qqOpenWebLogin();
    if (revision !== qqRevision) return;
    qqStatus.value = result;
    if (result.saved) window.$message.success("QQ 音乐凭据已安全保存，待校验");
  } catch (error) { window.$message.error(getUserErrorMessage(error)); }
  finally { qqBusy.value = false; }
}
async function logoutQq() {
  try { qqStatus.value = await window.electronAPI.qqClearWebLogin(); window.$message.success("QQ 音乐登录凭据已清除"); }
  catch (error) { window.$message.error(getUserErrorMessage(error)); }
}
const stopQqIdentity = onLibraryIdentityChanged(() => { qqStatus.value = { hasCookie: false, userId: "" }; void loadQqStatus(); });
onUnmounted(stopQqIdentity);

type AccountCard = {
  source: CookieSource;
  name: string;
  color: string;
  nickname: string;
  avatar: string;
  userId: string;
  isVip: boolean;
  loggedIn: boolean;
  hasCookie: boolean;
  validity: CookieLoginValidity;
  loading: boolean;
};

const {
  refreshState,
  refreshCookieAccountStatus,
  setCookieAccountStatus,
  setCookieAutoRefreshState,
  refreshAllCookies,
} = useCookieAccountStatus({ lazy: true });

const accounts = reactive<AccountCard[]>([
  {
    source: "kg",
    name: "KG状态",
    color: "#0062ff",
    nickname: "",
    avatar: "",
    userId: "",
    isVip: false,
    loggedIn: false,
    hasCookie: false,
    validity: "unchecked",
    loading: false,
  },
  {
    source: "wy",
    name: "WY状态",
    color: "#d71920",
    nickname: "",
    avatar: "",
    userId: "",
    isVip: false,
    loggedIn: false,
    hasCookie: false,
    validity: "unchecked",
    loading: false,
  },
]);

const lastRefreshSummary = computed(() => {
  if (!refreshState.lastAttemptAt) return "尚未执行自动/批量刷新";
  const timeText = new Date(refreshState.lastAttemptAt).toLocaleString("zh-CN", { hour12: false });
  if (refreshState.lastSucceeded === true) return `上次刷新：${timeText}（成功）`;
  if (refreshState.lastSucceeded === false) {
    const failed = refreshState.lastFailedSources.map((s) => s.toUpperCase()).join(" / ");
    return `上次刷新：${timeText}（部分失败${failed ? `：${failed}` : ""}）`;
  }
  return `上次尝试：${timeText}`;
});

function statusTagText(item: AccountCard) {
  if (item.validity === "expired") return "已过期";
  if (item.loggedIn) return item.isVip ? "VIP" : "已登录";
  if (item.hasCookie) return "待校验";
  return "未登录";
}

function openLogin(source: CookieSource) {
  const component = source === "kg" ? KGLogin : WYLogin;
  const icon = source === "kg" ? renderIcon(KGIcon) : renderIcon(NeteaseIcon, {}, { color: "#d71920" });
  const modal = window.$modal.create({
    title: source === "kg" ? "登录酷狗音乐" : "登录网易云音乐",
    icon,
    preset: "dialog",
    closable: true,
    content: () =>
      h(component, {
        onLoginSuccess: (profile: CookieAccountProfile) => {
          applyProfile(profile);
          void loadProfile(source, true);
          modal.destroy();
        },
      }),
    show: true,
    style: { borderRadius: "var(--radius-control)" },
    closeOnEsc: true,
  });
}

async function loadProfile(source: CookieSource, force = false) {
  const item = findAccount(source);
  item.loading = true;
  try {
    const profile = await refreshCookieAccountStatus(source, force);
    applyProfile(profile);
    if (!profile.hasCookie && !profile.loggedIn) {
      window.$message.info(`${item.name}暂未登录`);
    }
  } catch (error) {
    window.$message.error(getUserErrorMessage(error));
  } finally {
    item.loading = false;
  }
}

async function refreshAccount(source: CookieSource) {
  const item = findAccount(source);
  if (!item.hasCookie && !item.loggedIn) {
    openLogin(source);
    return;
  }

  item.loading = true;
  try {
    const result = await refreshCookieAccount(source);
    if (result.profile) {
      applyProfile(result.profile);
    } else {
      await loadProfile(source);
    }
    if (result.success) {
      window.$message.success(result.message || `${item.name} Cookie 刷新成功`);
    } else {
      window.$message.warning(getUserErrorMessage(result.message));
      if (item.validity === "expired" || !item.hasCookie) {
        openLogin(source);
      }
    }
  } catch (error) {
    window.$message.error(getUserErrorMessage(error));
  } finally {
    item.loading = false;
  }
}

async function handleToggleAutoRefresh(enabled: boolean) {
  try {
    await setCookieAutoRefreshState(enabled);
    window.$message.success(enabled ? "已开启每 24 小时自动刷新" : "已关闭自动刷新");
  } catch (error) {
    window.$message.error(getUserErrorMessage(error));
  }
}

async function handleRefreshAll() {
  try {
    const res = await refreshAllCookies();
    for (const entry of res.results) {
      if (entry.profile) applyProfile(entry.profile);
    }
    if (!res.results.length) {
      window.$message.info("当前没有已保存的 KG/WY 账号 Cookie");
      return;
    }
    if (res.succeeded) {
      window.$message.success("KG/WY 账号 Cookie 刷新成功");
    } else {
      const failed = res.failedSources.map((s) => s.toUpperCase()).join(" / ");
      window.$message.warning(`部分账号刷新失败（${failed}），请检查或重新登录`);
    }
  } catch (error) {
    window.$message.error(getUserErrorMessage(error));
  }
}

async function logout(source: CookieSource) {
  await clearUserCookie(source);
  applyProfile({
    source,
    loggedIn: false,
    hasCookie: false,
    validity: "unchecked",
    userId: "",
    nickname: "",
    avatar: "",
    isVip: false,
    expiresAt: "",
  });
  window.$message.success("登录 Cookie 已清除");
}

function applyProfile(profile: CookieAccountProfile) {
  const item = findAccount(profile.source);
  item.loggedIn = profile.loggedIn;
  item.hasCookie = profile.hasCookie ?? profile.loggedIn;
  item.validity = profile.validity ?? (profile.loggedIn ? "valid" : "unchecked");
  item.nickname = profile.nickname;
  item.avatar = profile.avatar;
  item.userId = profile.userId;
  item.isVip = profile.isVip;
  setCookieAccountStatus(profile);
}

function findAccount(source: CookieSource) {
  return accounts.find((item) => item.source === source) ?? accounts[0];
}

onMounted(() => {
  void loadQqStatus();
  void loadProfile("kg");
  void loadProfile("wy");
});
</script>

<style lang="scss" scoped>
.account-con {
  width: 100%;
  height: 100%;
  display: flex;
  flex-direction: column;
  gap: 14px;
}

.refresh-toolbar {
  display: flex;
  align-items: center;
  justify-content: space-between;
  flex-wrap: wrap;
  gap: 12px;
  padding: 12px 16px;
  border: 1px solid var(--color-border-default);
  border-radius: var(--radius-control);
  background: var(--color-card-bg);
}

.refresh-summary {
  display: flex;
  flex-direction: column;
  gap: 2px;
}

.refresh-title {
  color: var(--color-text-default);
  font-size: 13px;
  font-weight: 700;
}

.refresh-meta {
  color: var(--color-text-secondary);
  font-size: 12px;
}

.refresh-controls {
  display: flex;
  align-items: center;
  gap: 14px;
}

.auto-refresh-toggle {
  display: inline-flex;
  align-items: center;
  gap: 8px;
  color: var(--color-text-default);
  font-size: 13px;
}

.account-card {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 18px;
  padding: 18px;
  border: 1px solid var(--color-border-default);
  border-radius: var(--radius-control);
  background: var(--color-card-bg);
  transition:
    background-color 0.2s ease,
    border-color 0.2s ease;

  &:hover {
    background: var(--color-setting-hover);
    border-color: color-mix(in srgb, var(--color-primary) 28%, var(--color-border-default));
  }
}

.account-main {
  min-width: 0;
  display: flex;
  align-items: center;
  gap: 14px;
}

.account-avatar-wrap {
  position: relative;
  width: 62px;
  height: 62px;
  flex-shrink: 0;
}

.account-avatar {
  width: 62px;
  height: 62px;
  display: block;
  overflow: hidden;
  border-radius: 50%;
  background: var(--surface-card);
  object-fit: cover;
}

.source-mark {
  position: absolute;
  right: -3px;
  bottom: -3px;
  width: 26px;
  height: 26px;
  display: grid;
  place-items: center;
  border: 2px solid var(--color-bg-default);
  border-radius: 50%;
  background: var(--color-card-bg);
  box-shadow: 0 6px 16px rgba(15, 23, 42, 0.12);
  font-size: 16px;
}

.account-info {
  min-width: 0;
}

.account-title-row {
  display: flex;
  align-items: center;
  gap: 8px;
}

.account-title {
  color: var(--color-text-default);
  font-size: 16px;
  font-weight: 700;
}

.account-name {
  margin-top: 5px;
  color: var(--color-text-default);
  font-size: 14px;
}

.account-meta {
  margin-top: 4px;
  color: var(--color-text-secondary);
  font-size: 12px;
}

.btn-group {
  display: flex;
  align-items: center;
  gap: 10px;
  flex-shrink: 0;
}
</style>
