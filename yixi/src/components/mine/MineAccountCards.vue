<template>
  <section class="account-section">
    <div class="refresh-toolbar">
      <div class="refresh-summary">
        <span class="refresh-title">自动刷新</span>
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
            <n-icon :component="RefreshCw" />
          </template>
          刷新全部
        </n-button>
      </div>
    </div>

    <div class="tw-grid tw-grid-cols-2 tw-gap-4 account-grid">
      <article
        v-for="item in accountItems"
        :key="item.source"
        class="account-card tw-rounded-2xl tw-border tw-bg-white/80 tw-p-5 tw-backdrop-blur-xl tw-transition-all tw-duration-300 tw-ease-out"
        :style="{ '--source-color': item.color }">
        <div class="tw-flex tw-items-start tw-justify-between tw-gap-4">
          <div class="tw-flex tw-min-w-0 tw-items-center tw-gap-4">
            <div class="avatar-wrap">
              <img class="account-avatar" :src="item.profile.avatar || defaultAvatar" alt="" />
              <span class="source-badge">
                <n-icon :component="item.icon" />
              </span>
            </div>
            <div class="tw-min-w-0">
              <div class="tw-flex tw-items-center tw-gap-2">
                <h2 class="account-title">{{ item.name }}</h2>
                <n-tag
                  :bordered="false"
                  round
                  size="small"
                  :type="item.profile.validity === 'expired' ? 'warning' : 'default'"
                  :color="item.profile.validity === 'expired' ? undefined : item.tagColor">
                  {{ statusTagText(item.profile) }}
                </n-tag>
              </div>
              <p class="account-name text-line-1">
                {{ item.profile.nickname || (item.profile.hasCookie ? (item.profile.validity === "expired" ? "登录已过期" : "待校验登录状态") : "等待登录") }}
              </p>
              <p class="account-meta text-line-1">
                {{ item.profile.userId ? `用户 ID：${item.profile.userId}` : (item.profile.validity === "expired" ? "请点击刷新或重新登录" : item.emptyText) }}
              </p>
            </div>
          </div>
        </div>
        <div class="tw-mt-5 tw-flex tw-flex-wrap tw-gap-2">
          <n-button secondary round @click="openLogin(item.source)">
            <template #icon>
              <n-icon :component="LogIn" />
            </template>
            登录
          </n-button>
          <n-button
            type="primary"
            secondary
            round
            :loading="actionLoading[item.source] || refreshState.refreshing"
            @click="refreshAccount(item.source)">
            <template #icon>
              <n-icon :component="RefreshCw" />
            </template>
            刷新
          </n-button>
          <n-button secondary round @click="confirmContribution(item.source)">获取下载次数</n-button>
          <n-button
            type="error"
            secondary
            round
            :disabled="!item.profile.loggedIn && !item.profile.hasCookie"
            @click="logout(item.source)">
            <template #icon>
              <n-icon :component="LogOut" />
            </template>
            退出
          </n-button>
        </div>
      </article>
      <WebMusicAccountCards :refreshing="refreshState.refreshing" :last-attempt-at="refreshState.lastAttemptAt" compact />
    </div>
  </section>
</template>

<script setup lang="ts">
import { getUserErrorMessage } from "@/utils/userErrorMessage";
import { computed, h, reactive } from "vue";
import { LogIn, LogOut, RefreshCw } from "lucide-vue-next";
import { NButton, NIcon, NSwitch, NTag } from "naive-ui";
import WebMusicAccountCards from "@/components/setting/account/WebMusicAccountCards.vue";
import KGLogin from "@/components/setting/account/KGLogin.vue";
import WYLogin from "@/components/setting/account/WYLogin.vue";
import { KGIcon, NeteaseIcon } from "@/icons";
import { renderIcon } from "@/utils/common";
import defaultAvatar from "@/assets/defaultAdminAvatar.jpg";
import { useCookieAccountStatus } from "@/composables/useCookieAccountStatus";
import { useCookieContribution } from "@/composables/useCookieContribution";
import { useMineLibraryStore } from "@/store";
import {
  clearUserCookie,
  refreshCookieAccount,
  type CookieAccountProfile,
  type CookieSource,
} from "@/utils/api/cookieMusicAPI";

const mineLibrary = useMineLibraryStore();
const {
  confirmContribution,
} = useCookieContribution();
const {
  accounts,
  refreshState,
  refreshCookieAccountStatus,
  setCookieAccountStatus,
  resetCookieAccountStatus,
  setCookieAutoRefreshState,
  refreshAllCookies,
} = useCookieAccountStatus();

function syncAfterThirdPartyLogin(source: CookieSource) {
  void mineLibrary.pullCandidatePlaylists([source]).catch(() => null);
  if (source === "wy") {
    void mineLibrary.refreshCloudSongs(true);
  }
}

const actionLoading = reactive<Record<CookieSource, boolean>>({
  kg: false,
  wy: false,
});

const accountMeta = {
  kg: {
    name: "酷狗音乐",
    color: "#0062ff",
    icon: KGIcon,
    emptyText: "登录后显示酷狗歌单、会员状态和云盘入口",
  },
  wy: {
    name: "网易云音乐",
    color: "#d71920",
    icon: NeteaseIcon,
    emptyText: "登录后显示网易云歌单、红心和每日推荐",
  },
};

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

function statusTagText(profile: { loggedIn: boolean; hasCookie: boolean; validity: string; isVip: boolean | null }) {
  if (profile.validity === "expired") return "已过期";
  if (profile.loggedIn) return profile.isVip === true ? "VIP" : profile.isVip === null ? "会员待确认" : "已登录";
  if (profile.hasCookie) return "待校验";
  return "未登录";
}

const accountItems = computed(() =>
  (["kg", "wy"] as CookieSource[]).map((source) => {
    const meta = accountMeta[source];
    const profile = accounts[source];
    return {
      source,
      ...meta,
      profile,
      tagColor: {
        color: profile.loggedIn ? `${meta.color}18` : "rgba(120, 126, 138, 0.16)",
        textColor: profile.loggedIn ? meta.color : "#7d838c",
      },
    };
  })
);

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
          setCookieAccountStatus(profile);
          void refreshCookieAccountStatus(source);
          syncAfterThirdPartyLogin(source);
          modal.destroy();
        },
      }),
    show: true,
    style: { borderRadius: "var(--radius-control)" },
    closeOnEsc: true,
  });
}

async function refreshAccount(source: CookieSource) {
  const current = accounts[source];
  if (!current.hasCookie && !current.loggedIn) {
    openLogin(source);
    return;
  }

  actionLoading[source] = true;
  try {
    const result = await refreshCookieAccount(source);
    if (result.profile) {
      setCookieAccountStatus(result.profile);
    } else {
      await refreshCookieAccountStatus(source);
    }

    if (!result.success) {
      window.$message.warning(getUserErrorMessage(result.message));
      if (accounts[source].validity === "expired" || !accounts[source].hasCookie) {
        openLogin(source);
      }
      return;
    }

    syncAfterThirdPartyLogin(source);
    window.$message.success(result.message || `${accountMeta[source].name} Cookie 刷新成功`);
  } catch (error) {
    window.$message.error(getUserErrorMessage(error));
  } finally {
    actionLoading[source] = false;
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
    if (!res.results.length) {
      window.$message.info("当前没有已保存的三方账号 Cookie");
      return;
    }
    if (res.succeeded) {
      for (const entry of res.results) {
        if (entry.source !== "qq") syncAfterThirdPartyLogin(entry.source);
      }
      window.$message.success("全部三方账号 Cookie 刷新成功");
    } else {
      const failed = res.failedSources.map((s) => s.toUpperCase()).join(" / ");
      window.$message.warning(`部分账号刷新失败（${failed}），请检查或重新登录`);
    }
  } catch (error) {
    window.$message.error(getUserErrorMessage(error));
  }
}

async function logout(source: CookieSource) {
  try {
    await clearUserCookie(source);
  } catch (error) {
    window.$message.error(getUserErrorMessage(error));
    return;
  }
  resetCookieAccountStatus(source);
  try {
    await mineLibrary.clearCandidateCache(source);
  } catch {
    window.$message.warning(`${accountMeta[source].name} 已退出登录，歌单缓存清理失败`);
    return;
  }
  window.$message.success(`${accountMeta[source].name} 登录 Cookie 已清除`);
}
</script>

<style scoped lang="scss">
.account-section {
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
  border-radius: var(--radius-control);
  border: 1px solid var(--border-subtle);
  background: var(--surface-card);
}

.refresh-summary {
  display: flex;
  flex-direction: column;
  gap: 2px;
}

.refresh-title {
  color: var(--text-primary);
  font-size: 13px;
  font-weight: 700;
}

.refresh-meta {
  color: var(--text-secondary);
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
  color: var(--text-primary);
  font-size: 13px;
}
.account-grid {
  min-width: 0;
}

.account-card {
  min-height: 188px;
  display: flex;
  flex-direction: column;
  justify-content: space-between;
  border-color: color-mix(in srgb, var(--source-color) 22%, var(--border-subtle));
  background:
    radial-gradient(circle at 0 0, color-mix(in srgb, var(--source-color) 16%, transparent) 0, transparent 34%),
    var(--surface-card);
  box-shadow: 0 20px 42px -20px rgba(15, 23, 42, 0.26);

  &:hover {
    transform: translateY(-2px);
    border-color: color-mix(in srgb, var(--source-color) 42%, var(--border-subtle));
    box-shadow: 0 26px 50px -24px rgba(15, 23, 42, 0.34);
  }
}

.avatar-wrap {
  position: relative;
  width: 72px;
  height: 72px;
  flex: 0 0 auto;
}

.account-avatar {
  width: 72px;
  height: 72px;
  display: block;
  overflow: hidden;
  border: 3px solid color-mix(in srgb, var(--source-color) 18%, transparent);
  border-radius: 24px;
  background: var(--surface-input);
  object-fit: cover;
}

.source-badge {
  position: absolute;
  right: -7px;
  bottom: -7px;
  width: 30px;
  height: 30px;
  display: grid;
  place-items: center;
  border: 1px solid color-mix(in srgb, var(--source-color) 24%, var(--border-subtle));
  border-radius: 12px;
  background: color-mix(in srgb, var(--source-color) 10%, var(--surface-card));
  color: var(--source-color);
  box-shadow: 0 10px 24px rgba(15, 23, 42, 0.12);
  font-size: 17px;
}

.account-title {
  margin: 0;
  color: var(--text-primary);
  font-size: 19px;
  font-weight: 800;
  letter-spacing: 0;
}

.account-name {
  max-width: 310px;
  margin: 9px 0 0;
  color: var(--text-primary);
  font-size: 15px;
  font-weight: 650;
}

.account-meta {
  max-width: 310px;
  margin: 5px 0 0;
  color: var(--text-secondary);
  font-size: 13px;
}

</style>
