<template>
  <SettingSection title="三方账号">
    <template #actions>
      <div class="refresh-controls">
        <n-button
          secondary
          round
          size="small"
          :disabled="refreshState.refreshing || !accounts.some(item => item.source !== 'kg-lite' && item.hasCookie)"
          @click="openPlaylistImport"
        >
          导入歌单
        </n-button>
        <label class="auto-refresh-toggle">
          <span>自动刷新凭据</span>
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

    <p class="auto-refresh-description">按各平台周期自动续期：KG 20~25 天、WY 30~170 天、QQ 48~68 小时；KL 请从 KLAUTO 导入</p>
    <p class="last-refresh-summary">{{ lastRefreshSummary }}</p>
    <div class="tp-grid">
      <ThirdPartyAccountCard
        v-for="item in accounts"
        :key="item.source"
        :short-code="item.shortCode"
        :source-color="item.color"
        :avatar="item.avatar"
        :nickname="item.nickname"
        :user-id="item.userId"
        :has-cookie="item.hasCookie"
        :validity="item.validity"
        :is-vip="item.isVip"
        :loading="item.loading || refreshState.refreshing"
        :refresh-disabled="!item.hasCookie"
        :logout-disabled="!item.hasCookie"
        :login-tooltip="item.loginTooltip"
        :login-mode-hint="item.loginModeHint"
        :empty-hint="item.emptyHint"
        :logout-confirm-text="`将清除本机保存的 ${item.shortCode} 登录凭据。`"
        @login="openLogin(item.source)"
        @refresh="refreshAccount(item.source)"
        @logout="logout(item.source)"
      >
        <template v-if="item.source === 'kg-lite'" #extra-actions>
          <n-button
            secondary
            size="tiny"
            round
            :disabled="item.loading || refreshState.refreshing"
            @click="klImportOpen = true"
          >
            从 KLAUTO 导入
          </n-button>
        </template>
      </ThirdPartyAccountCard>

      <WebMusicAccountCards
        :refreshing="refreshState.refreshing"
        :last-attempt-at="refreshState.lastAttemptAt"
        :show-extra="showExtraSources"
        hide-qq
        @extra-count="extraSourceCount = $event"
        @expired-change="webExpiredCount = $event"
      />
    </div>

    <div v-if="extraSourceCount > 0" class="ext-toggle-row">
      <span>扩展音源网页登录（M / 5 / 千，按服务端能力开放）</span>
      <button type="button" class="ext-link" @click="showExtraSources = !showExtraSources">
        {{ showExtraSources ? "收起未登录扩展源" : `展开全部 ${extraSourceCount} 个扩展源` }}
      </button>
    </div>

    <KlImportModal
      :show="klImportOpen"
      scope="personal"
      @close="klImportOpen = false"
      @imported="loadProfile('kg-lite', true)"
    />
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
import ThirdPartyLoginModal from "./ThirdPartyLoginModal.vue";
import KlImportModal from "@/views/conceptVip/KlImportModal.vue";
import { MUSIC_SOURCE_TAG_META, getSourceDisplayName } from "@/musicQuality/musicSourceRuntime";
import electronAPI from "@/utils/electron";
import { getUserErrorMessage } from "@/utils/userErrorMessage";
import { useCookieAccountStatus } from "@/composables/useCookieAccountStatus";
import { useSettingsDialog } from "@/composables/useSettingsDialog";
import { useSidebarMenuStore } from "@/store";
import {
  clearUserCookie,
  refreshCookieAccount,
  type CookieAccountProfile,
  type CookieLoginValidity,
} from "@/utils/api/cookieMusicAPI";

defineOptions({ name: "AllAccount" });

const emit = defineEmits<{
  (event: "expired-change", count: number): void;
}>();

type PlatformSource = "kg" | "wy" | "kg-lite" | "qq";

type AccountCard = {
  source: PlatformSource;
  shortCode: string;
  color: string;
  emptyHint: string;
  loginTooltip: string;
  loginModeHint: string;
  nickname: string;
  avatar: string;
  userId: string;
  isVip: boolean | null;
  hasCookie: boolean;
  validity: CookieLoginValidity;
  loading: boolean;
};

const router = useRouter();
const sidebarMenuStore = useSidebarMenuStore();
const { closeSettingsDialog } = useSettingsDialog();

function openPlaylistImport() {
  closeSettingsDialog();
  void router.push({ path: "/mine", query: { tab: "playlist", action: "import" } });
}
const showFireflyEntry = computed(() => sidebarMenuStore.showFireflyEntry);
const showExtraSources = ref(false);
const extraSourceCount = ref(0);
const webExpiredCount = ref(0);
const klImportOpen = ref(false);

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
    shortCode: getSourceDisplayName("kg"),
    color: MUSIC_SOURCE_TAG_META.kg.color,
    emptyHint: "歌单 · 个人云盘 · 评论",
    loginTooltip: "扫码或手机号登录",
    loginModeHint: "原生直连",
    nickname: "",
    avatar: "",
    userId: "",
    isVip: null,
    hasCookie: false,
    validity: "unchecked",
    loading: false,
  },
  {
    source: "wy",
    shortCode: getSourceDisplayName("wy"),
    color: MUSIC_SOURCE_TAG_META.wy.color,
    emptyHint: "歌单 · 个人云盘 · 每日推荐",
    loginTooltip: "扫码、手机号或网页兜底登录",
    loginModeHint: "扫码/短信",
    nickname: "",
    avatar: "",
    userId: "",
    isVip: null,
    hasCookie: false,
    validity: "unchecked",
    loading: false,
  },
  {
    source: "kg-lite",
    shortCode: getSourceDisplayName("kg-lite"),
    color: MUSIC_SOURCE_TAG_META["kg-lite"].color,
    emptyHint: "听歌 · 评论（支持从 KLAUTO 导入）",
    loginTooltip: "扫码、手机号或从 KLAUTO 导入",
    loginModeHint: "单槽位",
    nickname: "",
    avatar: "",
    userId: "",
    isVip: null,
    hasCookie: false,
    validity: "unchecked",
    loading: false,
  },
  {
    source: "qq",
    shortCode: getSourceDisplayName("qq"),
    color: MUSIC_SOURCE_TAG_META.qq.color,
    emptyHint: "个人歌单 · 评论",
    loginTooltip: "QQ 扫码、手机号或网页兜底登录",
    loginModeHint: "扫码/短信",
    nickname: "",
    avatar: "",
    userId: "",
    isVip: null,
    hasCookie: false,
    validity: "unchecked",
    loading: false,
  },
]);

const totalExpiredCount = computed(() => {
  const coreExpired = accounts.filter((a) => a.hasCookie && a.validity === "expired").length;
  return coreExpired + webExpiredCount.value;
});

watch(
  totalExpiredCount,
  (count) => emit("expired-change", count),
  { immediate: true },
);

const lastRefreshSummary = computed(() => {
  if (!refreshState.lastAttemptAt) return "暂无刷新记录";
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

function findAccount(source: PlatformSource) {
  return accounts.find((item) => item.source === source) ?? accounts[0];
}

function openLogin(source: PlatformSource) {
  const item = findAccount(source);
  const modal = window.$modal.create({
    title: `登录 ${item.shortCode} 三方账号`,
    preset: "dialog",
    closable: true,
    content: () =>
      h(ThirdPartyLoginModal, {
        source,
        onSuccess: () => {
          modal.destroy();
          void loadProfile(source, true);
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

async function loadProfile(source: PlatformSource, force = false) {
  const item = findAccount(source);
  item.loading = true;
  try {
    if (source === "kg" || source === "wy") {
      const profile = await refreshCookieAccountStatus(source, force);
      applyCookieProfile(profile);
    } else if (source === "kg-lite") {
      const profile = await electronAPI.klPersonalProfile();
      item.hasCookie = profile.hasCookie;
      item.validity = profile.validity;
      item.userId = profile.userId;
      item.nickname = profile.nickname;
      item.avatar = profile.avatar;
      item.isVip = profile.isVip;
    } else {
      const status = force ? (await electronAPI.qqRefreshWebLogin()).status : await electronAPI.qqWebLoginStatus();
      item.hasCookie = status.hasCookie;
      item.validity = status.validity;
      item.userId = status.userId;
      item.nickname = status.nickname;
      item.avatar = status.avatar;
      item.isVip = status.isVip;
    }
  } catch (error) {
    window.$message.error(getUserErrorMessage(error));
  } finally {
    item.loading = false;
  }
}

async function refreshAccount(source: PlatformSource) {
  const item = findAccount(source);
  if (!item.hasCookie) return;
  item.loading = true;
  try {
    if (source === "kg" || source === "wy") {
      const result = await refreshCookieAccount(source);
      if (result.profile) applyCookieProfile(result.profile);
      else await loadProfile(source, true);
      if (result.success) window.$message.success(result.message || `${item.shortCode} 凭据刷新成功`);
      else window.$message.warning(getUserErrorMessage(result.message));
    } else if (source === "kg-lite") {
      await loadProfile("kg-lite", true);
      window.$message.success(item.validity === "valid" ? "KL 状态校验成功" : "KL 凭据已过期，请重新登录或从 KLAUTO 导入");
    } else {
      const result = await electronAPI.qqRefreshWebLogin();
      await loadProfile("qq", false);
      if (result.success) window.$message.success(result.message || "QQ 凭据刷新成功");
      else window.$message.warning(getUserErrorMessage(result.message));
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
    window.$message.success(enabled ? "已开启按平台周期自动刷新" : "已关闭自动刷新");
  } catch (error) {
    window.$message.error(getUserErrorMessage(error));
  }
}

async function handleRefreshAll() {
  try {
    const res = await refreshAllCookies();
    for (const entry of res.results) {
      if (entry.profile) applyCookieProfile(entry.profile);
    }
    await Promise.all([loadProfile("kg-lite", false), loadProfile("qq", false)]);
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

async function logout(source: PlatformSource) {
  if (source === "kg" || source === "wy") {
    await clearUserCookie(source);
    applyCookieProfile({
      source,
      loggedIn: false,
      hasCookie: false,
      validity: "unchecked",
      userId: "",
      nickname: "",
      avatar: "",
      isVip: null,
      expiresAt: "",
    });
  } else if (source === "kg-lite") {
    await electronAPI.klPersonalClear();
    await loadProfile("kg-lite", false);
  } else {
    await electronAPI.qqClearWebLogin();
    await loadProfile("qq", false);
  }
  window.$message.success("登录凭据已清除");
}

function applyCookieProfile(profile: CookieAccountProfile) {
  const item = findAccount(profile.source);
  item.hasCookie = profile.hasCookie ?? profile.loggedIn;
  item.validity = profile.validity ?? (profile.loggedIn ? "valid" : "unchecked");
  item.nickname = profile.nickname;
  item.avatar = profile.avatar;
  item.userId = profile.userId;
  item.isVip = profile.isVip;
  setCookieAccountStatus(profile);
}

onMounted(() => {
  void Promise.all([
    loadProfile("kg"),
    loadProfile("wy"),
    loadProfile("kg-lite"),
    loadProfile("qq"),
  ]);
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
.auto-refresh-description {
  margin: 0;
  color: var(--text-secondary);
  font-size: 12px;
  line-height: 1.5;
}

.last-refresh-summary {
  margin: 4px 0 12px;
  color: var(--text-secondary);
  font-size: 12px;
  line-height: 1.5;
}
</style>
