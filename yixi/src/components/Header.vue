<template>
  <div class="header">
    <div class="left">
      <!-- 后退,刷新按钮 -->
      <n-button-group>
        <n-button secondary class="back-btn left-btn" :disabled="!canGoBack" @click="goBack">
          <template #icon>
            <n-icon :component="BackIcon" />
          </template>
        </n-button>
        <n-button secondary class="refresh-btn left-btn" @click="refresh">
          <template #icon>
            <n-icon :component="RefreshIcon" />
          </template>
        </n-button>
      </n-button-group>
      <div ref="searchShell" class="search-shell" :class="{ focused: searchFocus }" @focusout="handleSearchFocusOut">
        <n-input round
          ref="searchInput"
          placeholder="搜索"
          class="search-input"
          @focus="searchFocus = true"
          @click="searchFocus = true"
          @input="showTips"
          v-model:value="searchText"
          @keyup.enter="handleSearch()"
          @keydown.esc="searchFocus = false"
        >
          <template #prefix>
            <n-icon
              :component="SearchIcon"
              ref="searchBtn"
              @click="handleSearch"
              style="cursor: pointer"
            />
          </template>
        </n-input>

        <SearchHistoryPopover
          :show="searchFocus"
          :tips="tips"
          :keywords="keywords"
          @search="handleSearchClick"
        >
          <template #controls>
            <div class="search-source-row">
              <span>源</span>
              <n-select
                class="search-source-select"
                aria-label="搜索音源"
                size="small"
                placeholder="—"
                :to="searchShell ?? undefined"
                :disabled="!searchOriginOptions.length"
                :value="searchOrigin ?? null"
                :options="searchOriginOptions"
                :render-label="renderSearchOriginLabel"
                @update:value="handleSearchOriginChange"
              />
            </div>
          </template>
        </SearchHistoryPopover>
      </div>
      <n-tooltip v-if="runtimeConfig.hasModule('song_recognition')" trigger="hover" placement="bottom">
        <template #trigger>
          <n-button
            secondary
            circle
            aria-label="听歌识曲"
            class="song-recognition-btn refreshed-glass-btn"
            @click="songRecognitionVisible = true"
          >
            <template #icon>
              <n-icon :component="MicIcon" />
            </template>
          </n-button>
        </template>
        <span>听歌识曲</span>
      </n-tooltip>
    </div>
    <!-- 右侧内容 -->
    <div class="right" @pointermove="handleHeaderGlassPointerMove">
      <n-dropdown
        v-if="isLogin"
        :options="dropDownOptions"
        trigger="click"
        @select="handleSelect"
        @update:show="handleUserMenuVisible"
        show-arrow
      >
        <div class="user refreshed-glass-pill">
          <n-avatar :src="avatar" round :size="34" class="avatar" />
          <span class="username" :title="displayName || '-'">
            {{ displayName || "-" }}
          </span>
          <span v-if="accountVipActive" class="vip-mark" title="VIP" aria-label="VIP">V</span>
        </div>
      </n-dropdown>
      <n-button v-else circle type="primary" class="login-btn" @click="login"
        >登录</n-button
      >
      <n-button
        v-if="development"
        circle
        type="warning"
        style="-webkit-app-region: no-drag; margin-right: 16px; cursor: pointer"
        @click="openDevTools"
      >
        <template #icon>
          <n-icon :component="DebugIcon" class="icon" />
        </template>
      </n-button>
      <!-- 顶栏快捷入口（位于快捷设置左侧） -->
      <HeaderGridMenuEntry />
      <!-- 反馈未读入口：有未读才显示，无未读完全不渲染 -->
      <FeedbackUnreadEntry v-if="feedbackHasUnread" />
      <!-- 快捷设置（合并定时关闭、消息通知与原设置下拉功能） -->
      <n-dropdown
        :options="quickSettingOptions"
        @select="handleSetting"
        trigger="click"
        show-arrow
      >
        <n-tooltip trigger="hover" placement="bottom">
          <template #trigger>
            <div class="quick-setting-badge-wrapper">
              <n-button
                secondary
                circle
                :aria-label="quickSettingTooltipText"
                class="quick-setting-btn refreshed-glass-btn"
                :class="{
                  'has-active-timer':
                    quickSettingUnreadCount === 0 && (sleepTimerStore.isActive || lanLinkStore.isActive),
                }"
              >
                <template #icon>
                  <n-icon :component="WrenchIcon" class="icon" />
                </template>
              </n-button>
              <span v-if="quickSettingUnreadCount > 0" class="count-badge">
                {{ quickSettingUnreadLabel }}
              </span>
            </div>
          </template>
          <span>{{ quickSettingTooltipText }}</span>
        </n-tooltip>
      </n-dropdown>
      <!-- 设置中心 Modal 入口 -->
      <n-tooltip trigger="hover" placement="bottom">
        <template #trigger>
          <n-button
            secondary
            circle
            aria-label="设置"
            class="setting-btn refreshed-glass-btn"
            @click="openSettingsDialog()"
          >
            <template #icon>
              <n-icon :component="SettingIcon" class="icon" />
            </template>
          </n-button>
        </template>
        <span>设置</span>
      </n-tooltip>
      <ElectronOperation></ElectronOperation>
    </div>
    <SleepTimerModal v-model:show="sleepTimerVisible" />
    <AppModal
      v-model:show="lanLinkVisible"
      title="内网组播"
      :icon="RadioIcon"
      :width="lanLinkStore.isHost ? 660 : 520"
    >
      <LanLinkPanel />
    </AppModal>
    <PlaylistLinkImportDialog v-model:show="playlistImportVisible" />
    <n-modal v-model:show="themeVisible" preset="card" title="主题外观" style="width: min(360px, 90vw)">
      <ThemeModeSegmented :model-value="themeStore.mode" @update:model-value="handleActionTheme" />
    </n-modal>
    <AppShareDialog v-model:show="appShareVisible" />
    <FeedbackRealtimeGuideModal
      :show="feedbackGuideVisible"
      @cancel="cancelFeedbackGuide"
      @confirm="confirmFeedbackGuideGoNow"
    />
    <AboutFeedbackDialog
      v-model:show="feedbackVisible"
      :app-version="appVersion"
      :initial-type="feedbackInitialType"
    />
    <SongRecognitionModal v-model:show="songRecognitionVisible" />
  </div>
</template>

<script setup lang="ts">
import { onUnmounted } from "vue";
import SearchHistoryPopover from "./search/SearchHistoryPopover.vue";
import { renderSearchOriginLabel, useSearchOrigins } from "./search/useSearchOrigins";
import ElectronOperation from "./ElectronOperation.vue";
import { SleepTimerModal } from "./sleepTimer";
import AppModal from "./common/AppModal.vue";
import LanLinkPanel from "./lanLink/LanLinkPanel.vue";
import HeaderGridMenuEntry from "./sidebar/HeaderGridMenuEntry.vue";
import FeedbackUnreadEntry from "./feedback/FeedbackUnreadEntry.vue";
import PlaylistLinkImportDialog from "./playList/PlaylistLinkImportDialog.vue";
import ThemeModeSegmented from "./setting/basic/ThemeModeSegmented.vue";
import { useActionDialogs } from "@/action/actionDialogs";
import { computeGlassLightAngleDeg } from "@/theme/refreshed/liquidGlassLens";
import { useSettingsDialog } from "@/composables/useSettingsDialog";
import type { ThemeMode } from "@/store/theme";
import AppShareDialog from "./common/AppShareDialog.vue";
import FeedbackRealtimeGuideModal from "./about/FeedbackRealtimeGuideModal.vue";
import AboutFeedbackDialog from "./about/AboutFeedbackDialog.vue";
import SongRecognitionModal from "./recognition/SongRecognitionModal.vue";
import { useAppShareDialog } from "@/composables/useAppShareDialog";
import { useFeedbackDialog } from "@/composables/useFeedbackDialog";
import { useFeedbackLoginGate } from "@/composables/useFeedbackLoginGate";
import { useAccountLoginDialog } from "@/composables/useAccountLoginDialog";
import { tryWebHostNavigateBack, useWebHostCanGoBack } from "@/composables/useWebHostNavigation";
import {
  NButtonGroup,
  NButton,
  NInput,
  NIcon,
  NAvatar,
  NDropdown,
  NModal,
  NSelect,
  NTooltip,
  type DropdownOption,
} from "naive-ui";
import { useRoute, useRouter } from "vue-router";
import { getAccountDisplayName } from "@/types/account";
import {
  AboutIcon,
  BackIcon,
  DebugIcon,
  LevelIcon,
  LinkImportIcon,
  ListeningDurationIcon,
  MoonIcon,
  RefreshIcon,
  SearchIcon,
  SettingIcon,
  ShareAppIcon,
  SleepTimerIcon,
  SunIcon,
} from "@/icons";
import {
  NotificationsOutline as AnnouncementIcon,
  Pencil as EditIcon,
  LogOutOutline as LogoutIcon,
  PersonCircleOutline as UserIcon,
} from "@vicons/ionicons5";
import {
  Bell as BellIcon,
  MessageCircle as MessageCircleIcon,
  Mic as MicIcon,
  Radio as RadioIcon,
  Sliders as EqualizerIcon,
  Wrench as WrenchIcon,
} from "lucide-vue-next";
import { computed, h, onMounted, ref, watch } from "vue";
import type { ListeningSummary } from "@/types/listening";
import avatarImg from "@/assets/pisamusic_icon_1024.png";
import { renderIcon } from "@/utils/common";
import electronAPI from "@/utils/electron";
import { searchSuggest } from "@/utils/api/musicAPI";
import {
  useEqualizerStore,
  useImStore,
  useLanLinkStore,
  useNotificationStore,
  useThemeStore,
  useUserStore,
  useSidebarMenuStore,
  useRuntimeConfigStore,
  useSettingStore,
  useSleepTimerStore,
} from "@/store";
import { sidebarBuiltinLabel } from "@/utils/sidebarBuiltin";
import { sidebarBuiltinIcon } from "@/components/sidebar/sidebarBuiltinIcon";
import { useFeedbackUnreadStore } from "@/store/feedbackUnread";
import { isSystemVipActive } from "@/types/account";
import { storeToRefs } from "pinia";

const userStore = useUserStore();
const themeStore = useThemeStore();
const equalizerStore = useEqualizerStore();
const imStore = useImStore();
const lanLinkStore = useLanLinkStore();
const notificationStore = useNotificationStore();
const sidebarMenuStore = useSidebarMenuStore();
const sleepTimerStore = useSleepTimerStore();
const { openSettingsDialog } = useSettingsDialog();
const { requireLogin } = useFeedbackLoginGate();
const { isLogin, userInfo } = storeToRefs(userStore);
const { hasUnread: feedbackHasUnread, sync: syncFeedbackUnread } = useFeedbackUnreadStore();

const avatar = computed(() => userInfo.value.avatarUrl || userInfo.value.avatar || avatarImg);
const displayName = computed(() => getAccountDisplayName(userInfo.value));
const accountVipActive = computed(() => isSystemVipActive(userStore));
const router = useRouter();
const route = useRoute();
const webHostCanGoBack = useWebHostCanGoBack();
const canGoBack = computed(() => {
  void route.fullPath;
  return Boolean(window.history.state?.back) || (route.path === "/web" && webHostCanGoBack.value);
});
const emit = defineEmits<{
  refresh: [];
}>();
const development = import.meta.env.DEV;

// 未登录不展示反馈红点；登录后读取当前账号未读总数
onMounted(() => {
  void lanLinkStore.init();
  if (isLogin.value) void syncFeedbackUnread(false);
});
watch(() => userInfo.value.id, (id) => {
  if (id) {
    void syncFeedbackUnread(false);
  }
});
const runtimeConfig = useRuntimeConfigStore();
const isLocalMode = computed(() => runtimeConfig.localMode);
const reconnecting = ref(false);

const openDevTools = () => {
  if(!development) return;
  electronAPI.openDevTools();
};
const { openAccountLogin: login } = useAccountLoginDialog();
const goBack = async () => {
  if (!canGoBack.value) return;
  if (route.path === "/web" && (await tryWebHostNavigateBack())) {
    return;
  }
  router.back();
};

const refresh = () => {
  emit("refresh");
};

const searchFocus = ref(false);
const {
  sleepTimerVisible,
  linkImportVisible: playlistImportVisible,
  themeVisible,
  lanLinkVisible,
} = useActionDialogs();
function handleActionTheme(value: ThemeMode) {
  void themeStore.setMode(value);
  themeVisible.value = false;
}

function handleHeaderGlassPointerMove(event: PointerEvent) {
  if (themeStore.refreshed.barButtonMaterial !== "liquid") {
    return;
  }
  const targetBtn = (event.target as HTMLElement | null)?.closest?.(
    ".refreshed-glass-btn, .refreshed-glass-pill"
  ) as HTMLElement | null;
  if (!targetBtn) return;
  const rect = targetBtn.getBoundingClientRect();
  const mx = ((event.clientX - rect.left) / Math.max(1, rect.width)) * 100;
  const my = ((event.clientY - rect.top) / Math.max(1, rect.height)) * 100;
  const angle = computeGlassLightAngleDeg(event.clientX, event.clientY, rect);
  targetBtn.style.setProperty("--mx", `${mx.toFixed(1)}%`);
  targetBtn.style.setProperty("--my", `${my.toFixed(1)}%`);
  targetBtn.style.setProperty("--glass-light-angle", `${angle}deg`);
}
const { appShareVisible, openAppShare } = useAppShareDialog();
const {
  feedbackVisible,
  feedbackGuideVisible,
  feedbackInitialType,
  confirmFeedbackGuideGoNow,
  cancelFeedbackGuide,
} = useFeedbackDialog();
const appVersion = ref("");
const searchText = ref("");
const keywords = ref("");
const searchInput = ref<HTMLInputElement>();
const searchShell = ref<HTMLElement | null>(null);
const settingStore = useSettingStore();
const { optionsFor, resolveOrigin, resolveType } = useSearchOrigins();
const searchType = computed(() => route.path === "/search" ? resolveType(route.query) : "song");
const searchOriginOptions = computed(() => optionsFor(searchType.value));
const searchOrigin = computed(() => {
  const queryOrigin = route.path === "/search" && typeof route.query.tab === "string" ? route.query.tab : undefined;
  return resolveOrigin(searchType.value, queryOrigin || settingStore.basic.defaultSearchOrigin);
});

function handleSearchOriginChange(value: string) {
  if (!searchOriginOptions.value.some((option) => option.value === value)) return;
  void settingStore.updateDefaultSearchOrigin(value);
  if (route.path === "/search" && route.query.key) {
    void router.replace({
      path: "/search",
      query: { ...route.query, tab: value, type: searchType.value, actionSearch: undefined },
    });
  }
}

function handleSearchFocusOut(event: FocusEvent) {
  if (event.relatedTarget instanceof Node && !searchShell.value?.contains(event.relatedTarget)) searchFocus.value = false;
}

function handleSearchOutsidePointer(event: PointerEvent) {
  if (searchFocus.value && event.target instanceof Node && !searchShell.value?.contains(event.target)) searchFocus.value = false;
}

onMounted(() => document.addEventListener("pointerdown", handleSearchOutsidePointer, true));
onUnmounted(() => document.removeEventListener("pointerdown", handleSearchOutsidePointer, true));

const tips = ref<string[]>([]);
let suggestRequestId = 0;
const showTips = async () => {
  const requestId = ++suggestRequestId;
  const query = searchText.value.trim();
  tips.value = [];
  if (!query) return;
  const suggestions = await searchSuggest(query).catch(() => []);
  if (requestId === suggestRequestId) tips.value = suggestions;
};
const songRecognitionVisible = ref(false);
const handleSearch = () => {
  const keyword = searchText.value.trim();
  if (!keyword) return;
  suggestRequestId++;
  tips.value = [];
  keywords.value = keyword;
  searchFocus.value = false;
  searchInput.value?.blur();
  router.push({
    path: "/search",
    query: { key: keyword, tab: searchOrigin.value, type: searchType.value },
  });
};

const handleSearchClick = (key: string) => {
  searchText.value = key;
  handleSearch();
};

const listeningSummary = ref<ListeningSummary>({
  totalMs: 0,
  totalMinutes: 0,
  level: { level: 1, minMinutes: 0, maxMinutes: null },
});
let listeningSummaryLoaded = false;
let latestSummaryRequestId = 0;

const loadListeningSummary = async (forceRefresh = false) => {
  if (!isLogin.value) return;
  const requestId = ++latestSummaryRequestId;
  try {
    const summary = await electronAPI.getListeningSummary?.(forceRefresh ? { forceRefresh: true } : undefined);
    if (requestId === latestSummaryRequestId && summary && typeof summary.totalMinutes === "number") {
      listeningSummary.value = summary;
      listeningSummaryLoaded = true;
    }
  } catch {
    // Keep cached summary on failure
  }
};

const handleUserMenuVisible = (visible: boolean) => {
  if (visible && isLogin.value && !listeningSummaryLoaded) {
    void loadListeningSummary();
  }
};

const disposeListeningSummaryListener = electronAPI.onListeningSummaryUpdated?.(({ accountId, summary }) => {
  if (!isLogin.value || userInfo.value.id !== accountId) return;
  if (summary && typeof summary.totalMinutes === "number") {
    listeningSummary.value = summary;
    listeningSummaryLoaded = true;
  }
});
onUnmounted(() => {
  suggestRequestId++;
  disposeListeningSummaryListener?.();
});

watch(
  () => userInfo.value.id,
  (newId) => {
    listeningSummaryLoaded = false;
    listeningSummary.value = {
      totalMs: 0,
      totalMinutes: 0,
      level: { level: 1, minMinutes: 0, maxMinutes: null },
    };
    if (newId) {
      void loadListeningSummary();
    }
  },
  { immediate: true }
);

const dropDownOptions = computed<DropdownOption[]>(() => [
  {
    label: `等级：Lv ${listeningSummary.value.level.level}`,
    key: "listening-level",
    disabled: true,
    icon: renderIcon(LevelIcon),
  },
  {
    label: `累计听歌：${listeningSummary.value.totalMinutes}分钟`,
    key: "listening-total",
    disabled: true,
    icon: renderIcon(ListeningDurationIcon),
  },
  {
    key: "listening-divider",
    type: "divider",
  },
  {
    label: "用户资料",
    key: "profile",
    icon: renderIcon(UserIcon),
  },
  {
    label: "编辑用户资料",
    key: "editProfile",
    icon: renderIcon(EditIcon),
  },
  {
    key: "header-divider",
    type: "divider",
  },
  {
    label: "退出登录",
    key: "logout",
    props: {
      style: { color: "red" },
    },
    icon: renderIcon(LogoutIcon, {
      style: { color: "red" },
    }),
  },
]);

const showImEntry = computed(() => isLogin.value && imStore.isEnabled && runtimeConfig.hasModule("contact_author"));
const showNotificationEntry = computed(() => isLogin.value && !isLocalMode.value);
const imUnreadCount = computed(() => (showImEntry.value ? Math.max(0, imStore.totalUnreadCount) : 0));
const notificationUnreadCount = computed(() =>
  showNotificationEntry.value ? Math.max(0, notificationStore.unreadCount) : 0,
);
const quickSettingUnreadCount = computed(() => imUnreadCount.value + notificationUnreadCount.value);
const formatUnreadCount = (count: number) => (count > 99 ? "99+" : String(count));
const quickSettingUnreadLabel = computed(() => formatUnreadCount(quickSettingUnreadCount.value));
const quickSettingTooltipText = computed(() =>
  quickSettingUnreadCount.value > 0
    ? `快捷设置（${quickSettingUnreadLabel.value} 条未读）`
    : "快捷设置",
);

const renderUnreadOptionLabel = (text: string, count: number) => {
  if (count <= 0) return text;
  return () =>
    h(
      "span",
      {
        style: {
          display: "inline-flex",
          alignItems: "center",
          justifyContent: "space-between",
          gap: "12px",
          width: "100%",
        },
      },
      [
        h("span", text),
        h(
          "span",
          {
            style: {
              minWidth: "16px",
              height: "16px",
              padding: "0 5px",
              borderRadius: "8px",
              background: "#ef4444",
              color: "#ffffff",
              fontSize: "10px",
              lineHeight: "16px",
              textAlign: "center",
              fontWeight: "600",
              boxSizing: "border-box",
            },
          },
          formatUnreadCount(count),
        ),
      ],
    );
};

const quickSettingOptions = computed(() => {
  const sleepBuiltin = sidebarMenuStore.builtinItem("sleep_timer");
  const showSleepEntry = sleepTimerStore.isActive || sidebarMenuStore.showBuiltinEntry("sleep_timer");
  const sleepBaseLabel = sidebarBuiltinLabel(sleepBuiltin, "定时关闭");
  const sleepLabel = sleepTimerStore.isActive
    ? `${sleepBaseLabel}（${sleepTimerStore.isWaitingForSongEnd ? "播完停止" : sleepTimerStore.formattedRemaining}）`
    : sleepBaseLabel;
  const link = sidebarMenuStore.builtinItem("link_import");
  const theme = sidebarMenuStore.builtinItem("theme");
  const dark = themeStore.resolvedColorScheme === "dark";
  const lanLinkLabel = lanLinkStore.isHost
    ? `内网组播（主设备 · ${lanLinkStore.snapshot.members.length}台）`
    : lanLinkStore.isClient
      ? "内网组播（同步中）"
      : "内网组播";
  const options: DropdownOption[] = [
    ...(showSleepEntry
      ? [
          {
            label: sleepLabel,
            key: "sleep-timer",
            icon:
              sleepBuiltin?.iconType === "none"
                ? undefined
                : renderIcon(sidebarBuiltinIcon(sleepBuiltin, SleepTimerIcon, 16)),
          },
        ]
      : []),
    {
      label: lanLinkLabel,
      key: "lan-link",
      icon: renderIcon(RadioIcon, lanLinkStore.isActive ? { color: "var(--color-primary)" } : undefined),
    },
    ...(sidebarMenuStore.showBuiltinEntry("link_import") ? [{
      label: sidebarBuiltinLabel(link, "链接导入歌单"),
      key: "playlist-import",
      icon: link?.iconType === "none" ? undefined : renderIcon(sidebarBuiltinIcon(link, LinkImportIcon)),
    }] : []),
    {
      label: "均衡器",
      key: "equalizer",
      icon: renderIcon(EqualizerIcon),
    },
    ...(sidebarMenuStore.showBuiltinEntry("theme") ? [{
      label: sidebarBuiltinLabel(theme, dark ? "切换浅色" : "切换深色"),
      key: "theme",
      icon: theme?.iconType === "none" ? undefined : renderIcon(sidebarBuiltinIcon(theme, dark ? SunIcon : MoonIcon)),
    }] : []),
    {
      key: "header-divider",
      type: "divider",
    },
    ...(showImEntry.value
      ? [
          {
            label: renderUnreadOptionLabel("联系作者", imUnreadCount.value),
            key: "im-contact",
            icon: renderIcon(MessageCircleIcon),
          },
        ]
      : []),
    ...(showNotificationEntry.value
      ? [
          {
            label: renderUnreadOptionLabel("站内通知", notificationUnreadCount.value),
            key: "notifications",
            icon: renderIcon(BellIcon),
          },
        ]
      : []),
    {
      label: "查看公告",
      key: "announcements",
      icon: renderIcon(AnnouncementIcon),
    },
    {
      label: "关于",
      key: "about",
      icon: renderIcon(AboutIcon),
    },
    { label: "分享 PisaMusic", key: "app-share", icon: renderIcon(ShareAppIcon) },
    {
      key: "header-divider-system",
      type: "divider",
    },
    {
      label: "热重载",
      props: {
        style: { color: "#D12604" },
      },
      key: "exit",
      icon: renderIcon(RefreshIcon, { color: "#D12604" }),
    },
  ];

  if (isLocalMode.value) {
    options.push({
      label: reconnecting.value ? "正在重连…" : "重新连接",
      disabled: reconnecting.value,
      props: {
        style: { color: "#18A058" },
      },
      key: "reconnect",
      icon: renderIcon(RefreshIcon, { color: "#18A058" }),
    });
  }

  return options;
});

const handleSelect = async (key: string) => {
  if (key === "listening-level" || key === "listening-total") return;
  if (key === "logout") {
    await userStore.logout();
    window.$message.success("已退出登录");
    return;
  }
  router.push({
    path: `/user/${key}`,
  });
};

const handleSetting = (key: string) => {
  if (key === "sleep-timer") {
    sleepTimerVisible.value = true;
  } else if (key === "lan-link") {
    lanLinkVisible.value = true;
  } else if (key === "playlist-import") {
    playlistImportVisible.value = true;
  } else if (key === "im-contact") {
    requireLogin(() => {
      void imStore.openImModal();
    });
  } else if (key === "notifications") {
    requireLogin(() => {
      void notificationStore.openDrawer();
    });
  } else if (key === "app-share") {
    openAppShare();
  } else if (key == "equalizer") {
    equalizerStore.openModal();
  } else if (key == "announcements") {
    openSettingsDialog({ group: "about", anchor: "announcements" });
  } else if (key == "theme") {
    void themeStore.toggleLightDark();
  } else if (key == "about") {
    openSettingsDialog({ group: "about" });
  } else if (key == "exit") {
    electronAPI.reloadWindow();
  } else if (key == "reconnect") {
    void reconnectOnline();
  }
};


async function reconnectOnline() {
  if (reconnecting.value || !isLocalMode.value) return;
  reconnecting.value = true;
  try {
    const res = await electronAPI.refreshDesktopStartup?.(true);
    if (!res?.refreshed) {
      window.$message.warning(res?.reason || "重连失败，已保持本地模式，可再次尝试");
      return;
    }
    await runtimeConfig.refresh(false);
    if (runtimeConfig.localMode) await runtimeConfig.refresh(false);
    await Promise.allSettled([
      electronAPI.getAccountSession().then(session => userStore.applySession(session)),
      sidebarMenuStore.load(false),
      syncFeedbackUnread(),
    ]);
    if (res.accountBanMessage) window.$message.error(res.accountBanMessage);
    window.$message.success("已重新连接服务");
  } catch {
    window.$message.warning("重连未完成，请再次尝试");
  } finally {
    reconnecting.value = false;
  }
}

onMounted(async () => {
  const version = await electronAPI.getAppVersion?.().catch(() => "");
  if (version) appVersion.value = version;
  // const token = localStorage.getItem("token");
  // if (token) {
  //   // 获取用户信息
  //   const user = JSON.parse(localStorage.getItem("user-info") || "{}");
  //   avatar.value = user.avatar || avatarImg;
  //   username.value = user.username || "未登录";
  // }
});
</script>

<style lang="scss" scoped>
.header {
  height: var(--header-height);
  display: flex;
  flex-direction: row;
  justify-content: space-between;
  -webkit-app-region: drag;

  .left {
    display: flex;
    align-items: center;
    padding-left: 16px;
    -webkit-app-region: drag;

    .search-shell {
      position: relative;
      width: 200px;
      margin-left: 1rem;
      flex-shrink: 0;
      -webkit-app-region: no-drag;
      transition: width 300ms ease;

      &.focused { width: 300px; }
    }

    .search-input { width: 100%; -webkit-app-region: no-drag; }

    .song-recognition-btn {
      width: 36px;
      height: 36px;
      margin-left: 8px;
      flex-shrink: 0;
      -webkit-app-region: no-drag;
    }

    .search-source-row {
      display: flex;
      align-items: center;
      justify-content: space-between;
      gap: 12px;
      margin-bottom: 12px;
      font-size: 13px;
      color: var(--text-secondary);
    }

    .search-source-select { width: 84px; }

  }

  .left-btn {
    width: 40px;
    height: 40px;
    border-radius: 50%;
    background: transparent;
    -webkit-app-region: no-drag;

    &:hover {
      color: var(--color-primary);
    }
  }

  .right {
    display: flex;
    align-items: center;
    margin-right: 1rem;
    -webkit-app-region: drag;

    .user {
      -webkit-app-region: no-drag;
      margin-right: 1rem;
      display: inline-flex;
      align-items: center;
      gap: 8px;
      width: fit-content;
      max-width: 180px;
      height: 34px;
      box-sizing: border-box;
      padding: 0 12px 0 0;
      border: 1px solid var(--color-border-default);
      border-radius: 999px;
      background-color: var(--color-bg-default);
      cursor: pointer;
      transition: all 0.2s ease-in-out;

      &:hover {
        border-color: var(--color-primary);
      }

      .avatar {
        flex-shrink: 0;
        z-index: 1;
        width: 34px;
        height: 34px;
        border: 1px solid var(--color-border-default);
        box-shadow: 1px 1px 4px rgba(0, 0, 0, 0.08);

        :deep(img) {
          object-fit: cover;
        }
      }

      .username {
        flex: 0 1 auto;
        min-width: 0;
        overflow: hidden;
        text-overflow: ellipsis;
        white-space: nowrap;
        color: var(--color-text-default);
        font-size: 14px;
        line-height: 1;
      }

      .vip-mark {
        flex-shrink: 0;
        width: 18px;
        height: 18px;
        border: 1px solid #d7a62e;
        border-radius: 4px;
        background: linear-gradient(145deg, #fff2ad, #d89d21);
        color: #714500;
        display: inline-flex;
        align-items: center;
        justify-content: center;
        font-family: Georgia, "Times New Roman", serif;
        font-size: 12px;
        font-style: italic;
        font-weight: 900;
        line-height: 1;
        box-shadow: 0 2px 6px rgba(172, 112, 0, 0.28);
      }
    }

    .login-btn {
      -webkit-app-region: no-drag;
      margin-right: 16px;
      cursor: pointer;
      background-color: var(--color-primary);
    }

    .quick-setting-badge-wrapper {
      position: relative;
      display: inline-flex;
      align-items: center;
      margin-right: 16px;
      -webkit-app-region: no-drag;

      .count-badge {
        position: absolute;
        top: -4px;
        right: -4px;
        min-width: 16px;
        height: 16px;
        padding: 0 4px;
        border-radius: 8px;
        background: #ef4444;
        color: #ffffff;
        font-size: 10px;
        line-height: 16px;
        text-align: center;
        font-weight: 600;
        pointer-events: none;
        box-shadow: 0 2px 6px rgba(0, 0, 0, 0.25);
      }
    }

    .quick-setting-btn {
      position: relative;
      -webkit-app-region: no-drag;
      cursor: pointer;

      .icon {
        transition: color 0.2s ease-in-out;
      }

      &:hover {
        .icon {
          color: var(--color-primary);
        }
      }

      &.has-active-timer::after {
        content: "";
        position: absolute;
        top: 4px;
        right: 4px;
        width: 7px;
        height: 7px;
        border-radius: 50%;
        background: var(--color-primary);
        box-shadow: 0 0 0 2px var(--surface-solid);
      }
    }

    .setting-btn {
      -webkit-app-region: no-drag;
      margin-right: 16px;

      .icon {
        transition: all 0.3s ease-in-out;
      }

      &:hover {
        .icon {
          color: var(--color-primary);
          transform: rotate(270deg);
        }
      }
    }
  }
}

@media (prefers-reduced-motion: reduce) {
  .header .left .search-shell { transition: none; }
}
</style>
