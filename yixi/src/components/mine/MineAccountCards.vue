<template>
  <section class="account-section">
    <div class="refresh-toolbar">
      <span class="refresh-title">自动刷新</span>
      <div class="refresh-controls">
        <label class="auto-refresh-toggle">
          <span>自动刷新凭据</span>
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
      <p class="refresh-description">KG 20~25天 · WY 30~170天 · QQ 48~68h · KL 不自动刷新</p>
      <p class="refresh-description">{{ lastRefreshSummary }}</p>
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
          <n-button secondary round @click="handleFirefly(item.source)">获取下载次数</n-button>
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
      <WebMusicAccountCards :refreshing="refreshState.refreshing" :last-attempt-at="refreshState.lastAttemptAt" compact hide-qq />
    </div>
    <KlImportModal :show="klImportOpen" scope="personal" @close="klImportOpen = false" @imported="void loadKlProfile()" />
  </section>
</template>

<script setup lang="ts">
import { computed, h, onMounted, reactive, ref } from "vue";
import { LogIn, LogOut, Music, RefreshCw } from "lucide-vue-next";
import { NButton, NIcon, NSwitch, NTag } from "naive-ui";
import { useRouter } from "vue-router";
import WebMusicAccountCards from "@/components/setting/account/WebMusicAccountCards.vue";
import ThirdPartyLoginModal from "@/components/setting/account/ThirdPartyLoginModal.vue";
import KlImportModal from "@/views/conceptVip/KlImportModal.vue";
import { KGIcon, NeteaseIcon } from "@/icons";
import { MUSIC_SOURCE_TAG_META, getSourceDisplayName } from "@/musicQuality/musicSourceRuntime";
import electronAPI from "@/utils/electron";
import { renderIcon } from "@/utils/common";
import defaultAvatar from "@/assets/pisamusic_icon_1024.png";
import { useCookieAccountStatus } from "@/composables/useCookieAccountStatus";
import { useCookieContribution } from "@/composables/useCookieContribution";
import { useMineLibraryStore } from "@/store";
import {
  clearUserCookie,
  refreshCookieAccount,
  type CookieSource,
} from "@/utils/api/cookieMusicAPI";

const router = useRouter();
const mineLibrary = useMineLibraryStore();
const {
  confirmContribution,
} = useCookieContribution();

function handleFirefly(source: PlatformSource) {
  if (source === "kg" || source === "wy") {
    confirmContribution(source);
  } else {
    void router.push("/credential-contribution");
  }
}
const {
  accounts,
  refreshState,
  refreshCookieAccountStatus,
  resetCookieAccountStatus,
  setCookieAutoRefreshState,
  refreshAllCookies,
} = useCookieAccountStatus();

type PlatformSource = "kg" | "wy" | "kg-lite" | "qq";

const klImportOpen = ref(false);
const klProfile = reactive({
  loggedIn: false,
  hasCookie: false,
  validity: "unchecked" as "valid" | "expired" | "unchecked",
  userId: "",
  nickname: "",
  avatar: "",
  isVip: null as boolean | null,
});
const qqProfile = reactive({
  loggedIn: false,
  hasCookie: false,
  validity: "unchecked" as "valid" | "expired" | "unchecked",
  userId: "",
  nickname: "",
  avatar: "",
  isVip: null as boolean | null,
});

async function loadKlProfile() {
  try {
    const p = await electronAPI.klPersonalProfile();
    klProfile.hasCookie = p.hasCookie;
    klProfile.validity = p.validity;
    klProfile.loggedIn = p.hasCookie && p.validity === "valid";
    klProfile.userId = p.userId;
    klProfile.nickname = p.nickname;
    klProfile.avatar = p.avatar;
    klProfile.isVip = p.isVip;
  } catch { /* ignore */ }
}

async function loadQqProfile(force = false) {
  try {
    const s = force ? (await electronAPI.qqRefreshWebLogin()).status : await electronAPI.qqWebLoginStatus();
    qqProfile.hasCookie = s.hasCookie;
    qqProfile.validity = s.validity;
    qqProfile.loggedIn = s.hasCookie && s.validity === "valid";
    qqProfile.userId = s.userId;
    qqProfile.nickname = s.nickname;
    qqProfile.avatar = s.avatar;
    qqProfile.isVip = s.isVip;
  } catch { /* ignore */ }
}

onMounted(() => {
  void loadKlProfile();
  void loadQqProfile();
});

function syncAfterThirdPartyLogin(source: CookieSource) {
  void mineLibrary.pullCandidatePlaylists([source]).catch(() => null);
  if (source === "wy") {
    void mineLibrary.refreshCloudSongs(true);
  }
}

const actionLoading = reactive<Record<PlatformSource, boolean>>({
  kg: false,
  wy: false,
  "kg-lite": false,
  qq: false,
});

const accountMeta: Record<PlatformSource, { name: string; color: string; icon: any; emptyText: string }> = {
  kg: {
    name: getSourceDisplayName("kg"),
    color: MUSIC_SOURCE_TAG_META.kg.color,
    icon: KGIcon,
    emptyText: "登录后显示 KG 歌单、会员状态和云盘入口",
  },
  wy: {
    name: getSourceDisplayName("wy"),
    color: MUSIC_SOURCE_TAG_META.wy.color,
    icon: NeteaseIcon,
    emptyText: "登录后显示 WY 歌单、红心和每日推荐",
  },
  "kg-lite": {
    name: getSourceDisplayName("kg-lite"),
    color: MUSIC_SOURCE_TAG_META["kg-lite"].color,
    icon: KGIcon,
    emptyText: "单槽位 KL 账号，支持从 KLAUTO 导入",
  },
  qq: {
    name: getSourceDisplayName("qq"),
    color: MUSIC_SOURCE_TAG_META.qq.color,
    icon: Music,
    emptyText: "支持 QQ 扫码、短信或网页登录兜底",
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

import { getUserErrorMessage } from "@/utils/userErrorMessage";

const accountItems = computed(() =>
  (["kg", "wy", "kg-lite", "qq"] as PlatformSource[]).map((source) => {
    const meta = accountMeta[source];
    const profile = source === "kg-lite" ? klProfile : source === "qq" ? qqProfile : accounts[source];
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

function openLogin(source: PlatformSource) {
  const meta = accountMeta[source];
  const modal = window.$modal.create({
    title: `登录${meta.name}`,
    icon: renderIcon(meta.icon, {}, { color: meta.color }),
    preset: "dialog",
    closable: true,
    content: () =>
      h(ThirdPartyLoginModal, {
        source,
        onSuccess: () => {
          modal.destroy();
          if (source === "kg" || source === "wy") {
            void refreshCookieAccountStatus(source, true);
            syncAfterThirdPartyLogin(source);
          } else if (source === "kg-lite") {
            void loadKlProfile();
          } else {
            void loadQqProfile(true);
          }
        },
        onImportKl: () => {
          modal.destroy();
          klImportOpen.value = true;
        },
      }),
    show: true,
    style: { borderRadius: "var(--radius-control)" },
    closeOnEsc: true,
  });
}

async function refreshAccount(source: PlatformSource) {
  const current = source === "kg-lite" ? klProfile : source === "qq" ? qqProfile : accounts[source];
  if (!current.hasCookie && !current.loggedIn) {
    openLogin(source);
    return;
  }

  actionLoading[source] = true;
  try {
    if (source === "kg-lite") {
      await loadKlProfile();
      window.$message.success(klProfile.validity === "valid" ? "KL 状态校验成功" : "KL 凭据已过期，请重新登录或从 KLAUTO 导入");
      return;
    }
    if (source === "qq") {
      const res = await electronAPI.qqRefreshWebLogin();
      await loadQqProfile(false);
      if (res.success) window.$message.success(res.message || "QQ 凭据刷新成功");
      else window.$message.warning(getUserErrorMessage(res.message));
      return;
    }
    const result = await refreshCookieAccount(source);
    await refreshCookieAccountStatus(source, true);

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
    window.$message.success(enabled ? "已开启按平台周期自动刷新" : "已关闭自动刷新");
  } catch (error) {
    window.$message.error(getUserErrorMessage(error));
  }
}

async function handleRefreshAll() {
  try {
    const res = await refreshAllCookies();
    await Promise.all([loadKlProfile(), loadQqProfile(false)]);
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

async function logout(source: PlatformSource) {
  if (source === "kg-lite") {
    await electronAPI.klPersonalClear();
    await loadKlProfile();
    window.$message.success("KL 登录凭据已清除");
    return;
  }
  if (source === "qq") {
    await electronAPI.qqClearWebLogin();
    await loadQqProfile(false);
    window.$message.success("QQ 登录凭据已清除");
    return;
  }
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
  gap: 6px 12px;
  padding: 12px 16px;
  border-radius: var(--radius-control);
  border: 1px solid var(--border-subtle);
  background: var(--surface-card);
}

.refresh-title {
  color: var(--text-primary);
  font-size: 13px;
  font-weight: 700;
}

.refresh-description {
  flex-basis: 100%;
  margin: 0;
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
