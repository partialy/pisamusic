<template>
  <SettingSection title="三方账号" :description="lastRefreshSummary">
    <template #actions>
      <div class="refresh-controls">
        <label class="auto-refresh-toggle">
          <span>24h 自动刷新</span>
          <n-switch
            :value="refreshState.autoRefresh"
            size="small"
            :disabled="refreshState.refreshing"
            @update:value="handleToggleAutoRefresh"
          />
        </label>
        <n-button
          secondary
          round
          size="small"
          :loading="refreshState.refreshing"
          @click="handleRefreshAll"
        >
          <template #icon>
            <n-icon :component="RefreshCw" :size="14" />
          </template>
          刷新全部
        </n-button>
        <n-button
          v-if="showFireflyEntry"
          class="firefly-entry-btn"
          secondary
          round
          size="small"
          title="前往萤火计划获取额外下载次数"
          @click="openFirefly"
        >
          <template #icon>
            <n-icon :component="Sparkles" :size="14" />
          </template>
          萤火计划
        </n-button>
      </div>
    </template>

    <div class="tp-grid">
      <ThirdPartyAccountCard
        v-for="item in accounts"
        :key="item.source"
        :short-code="item.shortCode"
        :source-color="item.color"
        :avatar="item.avatar"
        :nickname="item.nickname"
        :user-id="item.userId"
        :has-cookie="item.hasCookie || item.loggedIn"
        :validity="item.validity"
        :is-vip="item.isVip"
        :loading="item.loading || refreshState.refreshing"
        :refresh-disabled="!item.hasCookie && !item.loggedIn"
        :logout-disabled="!item.hasCookie && !item.loggedIn"
        login-tooltip="原生扫码或短信登录"
        login-mode-hint="原生登录"
        :empty-hint="item.emptyHint"
        :logout-confirm-text="`将清除本机保存的 ${item.shortCode} 登录凭据。`"
        @login="openLogin(item.source)"
        @refresh="refreshAccount(item.source)"
        @logout="logout(item.source)"
      />

      <WebMusicAccountCards
        :refreshing="refreshState.refreshing"
        :last-attempt-at="refreshState.lastAttemptAt"
        :show-extra="showExtraSources"
        @extra-count="extraSourceCount = $event"
        @expired-change="webExpiredCount = $event"
      />

      <KlPersonalAccounts @expired-change="klExpiredCount = $event" />
    </div>

    <div v-if="extraSourceCount > 0" class="ext-toggle-row">
      <span>扩展音源网页登录（M / 5 / 千，按服务端能力开放）</span>
      <button type="button" class="ext-link" @click="showExtraSources = !showExtraSources">
        {{ showExtraSources ? "收起未登录扩展源" : `展开全部 ${extraSourceCount} 个扩展源` }}
      </button>
    </div>
  </SettingSection>
</template>

<script setup lang="ts">
import { computed, h, onMounted, reactive, ref, watch } from "vue";
import { useRouter } from "vue-router";
import { RefreshCw, Sparkles } from "lucide-vue-next";
import { NButton, NIcon, NSwitch } from "naive-ui";
import SettingSection from "../SettingSection.vue";
import ThirdPartyAccountCard from "./ThirdPartyAccountCard.vue";
import WebMusicAccountCards from "./WebMusicAccountCards.vue";
import KlPersonalAccounts from "./KlPersonalAccounts.vue";
import KGLogin from "./KGLogin.vue";
import WYLogin from "./WYLogin.vue";
import { KGIcon, NeteaseIcon } from "@/icons";
import { MUSIC_SOURCE_TAG_META } from "@/musicQuality/musicSourceRuntime";
import { renderIcon } from "@/utils/common";
import { getUserErrorMessage } from "@/utils/userErrorMessage";
import { useCookieAccountStatus } from "@/composables/useCookieAccountStatus";
import { useSettingsDialog } from "@/composables/useSettingsDialog";
import { useSidebarMenuStore } from "@/store";
import {
  clearUserCookie,
  refreshCookieAccount,
  type CookieAccountProfile,
  type CookieLoginValidity,
  type CookieSource,
} from "@/utils/api/cookieMusicAPI";

defineOptions({ name: "AllAccount" });

const emit = defineEmits<{
  (event: "expired-change", count: number): void;
}>();

type AccountCard = {
  source: CookieSource;
  shortCode: string;
  color: string;
  emptyHint: string;
  nickname: string;
  avatar: string;
  userId: string;
  isVip: boolean | null;
  loggedIn: boolean;
  hasCookie: boolean;
  validity: CookieLoginValidity;
  loading: boolean;
};

const router = useRouter();
const sidebarMenuStore = useSidebarMenuStore();
const { closeSettingsDialog } = useSettingsDialog();
const showFireflyEntry = computed(() => sidebarMenuStore.showFireflyEntry);
const showExtraSources = ref(false);
const extraSourceCount = ref(0);
const webExpiredCount = ref(0);
const klExpiredCount = ref(0);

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
    shortCode: "KG",
    color: MUSIC_SOURCE_TAG_META.kg.color,
    emptyHint: "歌单 · 个人云盘 · 评论",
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
    shortCode: "WY",
    color: MUSIC_SOURCE_TAG_META.wy.color,
    emptyHint: "歌单 · 个人云盘 · 每日推荐",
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

const totalExpiredCount = computed(() => {
  const cookieExpired = accounts.filter((a) => (a.hasCookie || a.loggedIn) && a.validity === "expired").length;
  return cookieExpired + webExpiredCount.value + klExpiredCount.value;
});

watch(
  totalExpiredCount,
  (count) => emit("expired-change", count),
  { immediate: true },
);

const lastRefreshSummary = computed(() => {
  if (!refreshState.lastAttemptAt) return "尚未执行自动或批量刷新";
  const timeText = new Date(refreshState.lastAttemptAt).toLocaleString("zh-CN", { hour12: false });
  if (refreshState.lastSucceeded === true) return `上次刷新：${timeText} · 全部成功`;
  if (refreshState.lastSucceeded === false) {
    const failed = refreshState.lastFailedSources.map((s) => s.toUpperCase()).join(" / ");
    return `上次刷新：${timeText} · 部分失败${failed ? `（${failed}）` : ""}`;
  }
  return `上次尝试：${timeText}`;
});

function openFirefly() {
  closeSettingsDialog();
  void router.push("/credential-contribution");
}

function openLogin(source: CookieSource) {
  const component = source === "kg" ? KGLogin : WYLogin;
  const icon = source === "kg" ? renderIcon(KGIcon) : renderIcon(NeteaseIcon, {}, { color: "#d71920" });
  const modal = window.$modal.create({
    title: source === "kg" ? "登录 KG 账号" : "登录 WY 账号",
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
  } catch (error) {
    window.$message.error(getUserErrorMessage(error));
  } finally {
    item.loading = false;
  }
}

async function refreshAccount(source: CookieSource) {
  const item = findAccount(source);
  if (!item.hasCookie && !item.loggedIn) return;

  item.loading = true;
  try {
    const result = await refreshCookieAccount(source);
    if (result.profile) {
      applyProfile(result.profile);
    } else {
      await loadProfile(source);
    }
    if (result.success) {
      window.$message.success(result.message || `${item.shortCode} 凭据刷新成功`);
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
      window.$message.info("当前没有可刷新的三方账号");
      return;
    }
    if (res.succeeded) {
      window.$message.success("三方账号凭据刷新成功");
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
  window.$message.success("登录凭据已清除");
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
  void loadProfile("kg");
  void loadProfile("wy");
});
</script>

<style scoped lang="scss">
.refresh-controls {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 10px;
}

.auto-refresh-toggle {
  display: inline-flex;
  align-items: center;
  gap: 7px;
  color: var(--text-secondary);
  font-size: 12.5px;
  user-select: none;
}

.firefly-entry-btn {
  --n-color: rgba(245, 158, 11, 0.14);
  --n-color-hover: rgba(245, 158, 11, 0.22);
  --n-color-pressed: rgba(245, 158, 11, 0.26);
  --n-text-color: #d97706;
  --n-text-color-hover: #b45309;
  --n-text-color-pressed: #b45309;
}

.tp-grid {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 12px;
  min-width: 0;
  container-type: inline-size;
}

@container (max-width: 560px) {
  .tp-grid {
    grid-template-columns: 1fr;
  }
}

.ext-toggle-row {
  margin-top: 12px;
  display: flex;
  align-items: center;
  justify-content: space-between;
  flex-wrap: wrap;
  gap: 8px;
  font-size: 12px;
  color: var(--text-secondary);
}

.ext-link {
  border: 0;
  padding: 2px 4px;
  background: transparent;
  color: var(--text-accent);
  font-family: inherit;
  font-size: 12px;
  font-weight: 600;
  cursor: pointer;

  &:hover {
    text-decoration: underline;
  }
}
</style>
