<template>
  <div class="main-layout-root">
    <n-space vertical class="layout-space">
      <n-layout has-sider class="app-shell">
        <n-layout-sider class="app-sider" bordered collapse-mode="width" :collapsed-width="88" :width="232"
          :collapsed="collapsed" show-trigger @collapse="collapsed = true" @expand="collapsed = false">
          <div class="brand-container" :class="{ collapsed }">
            <div ref="brandAnchorRef" class="brand-anchor" :class="{ 'is-startup-hidden': hideRealBrand }">
              <n-image :src="logo" preview-disabled class="brand-logo" />
              <AuroraBrandTitle v-if="!collapsed" :animated="themeStore.logoAnimation" />
            </div>
          </div>
          <n-menu v-model:value="activeTab" :collapsed="collapsed" :collapsed-width="80" :collapsed-icon-size="20"
            :options="menuOptions" @update:value="handleChangeMenu" />
          <SidebarDynamicSections :collapsed="collapsed" />
        </n-layout-sider>
        <n-layout class="app-main-layout">
          <div class="right-content">
            <Header class="header" @refresh="refreshContent" />
            <div ref="contentContainerRef" class="content">
              <router-view v-slot="{ Component }">
                <Transition :name="pageTransitionName" mode="out-in" @enter="handlePageEnter">
                  <KeepAlive :max="8" :exclude="NON_CACHED_VIEWS">
                    <component :is="Component" :key="getPageComponentKey()" @vue:mounted="handleInitialRouteViewMounted" />
                  </KeepAlive>
                </Transition>
              </router-view>
            </div>
          </div>
        </n-layout>
      </n-layout>
    </n-space>
    <AppAnnouncementAutoPopup />
    <MediaDetailDialog />
    <RedemptionCodeModal />
    <SettingsModal />
    <LyricSettingModal
      v-model:show="actionDialogs.lyricSettingVisible.value"
      :initial-section="actionDialogs.lyricSettingSection.value"
    />
    <CheckinHistoryModal
      v-model:show="actionDialogs.checkinHistoryVisible.value"
      :revision="actionDialogs.checkinHistoryRevision.value"
    />
    <ExtraQuotaHistoryModal
      v-model:show="actionDialogs.extraQuotaHistoryVisible.value"
      :balance="null"
      :revision="actionDialogs.extraQuotaHistoryRevision.value"
    />
    <MediaCacheSongsModal v-model:show="actionDialogs.mediaCacheSongsVisible.value" />
  </div>
</template>

<script setup lang="ts">
import { computed, h, nextTick, onBeforeUnmount, onMounted, reactive, ref, watch, type Component } from "vue";
import { useRoute, useRouter } from "vue-router";
import { NIcon, NImage, NLayout, NLayoutSider, NMenu, NSpace, type MenuOption } from "naive-ui";
import {
  BarChart3,
  Cloud,
  Compass,
  Heart,
  Home,
  ListMusic,
  Radio,
  UserRound,
  Wrench,
} from "lucide-vue-next";
import Header from "../components/Header.vue";
import AppAnnouncementAutoPopup from "@/components/home/AppAnnouncementAutoPopup.vue";
import RedemptionCodeModal from "@/views/redeem/RedemptionCodeModal.vue";
import SettingsModal from "@/components/setting/SettingsModal.vue";
import MediaDetailDialog from "@/components/common/MediaDetailDialog.vue";
import LyricSettingModal from "@/components/player/LyricSettingModal.vue";
import CheckinHistoryModal from "@/components/discover/CheckinHistoryModal.vue";
import ExtraQuotaHistoryModal from "@/components/discover/ExtraQuotaHistoryModal.vue";
import MediaCacheSongsModal from "@/components/setting/basic/MediaCacheSongsModal.vue";
import { useActionDialogs } from "@/action/actionDialogs";
import AuroraBrandTitle from "@/components/common/AuroraBrandTitle.vue";
import FireflyMenuIcon from "@/components/sidebar/FireflyMenuIcon.vue";
import SidebarDynamicSections from "@/components/sidebar/SidebarDynamicSections.vue";
import { sidebarBuiltinIcon } from "@/components/sidebar/sidebarBuiltinIcon";
import { KGIcon, NeteaseIcon } from "@/icons";
import logo from "@/assets/pisamusic_icon_1024.png";
import "@/css/pageTransitions.css";
import { useCookieAccountStatus } from "@/composables/useCookieAccountStatus";
import { useStartupBrandTransition } from "@/composables/useStartupBrandTransition";
import { useStartupPopupGate } from "@/composables/useStartupPopupGate";
import { useRuntimeConfigStore, useSidebarMenuStore } from "@/store";
import { useThemeStore } from "@/store/theme";
import { getPageTransitionMeta } from "@/theme/pageTransitionOptions";
import electronAPI from "@/utils/electron";
import { sidebarBuiltinLabel } from "@/utils/sidebarBuiltin";

const router = useRouter();
const route = useRoute();
const actionDialogs = useActionDialogs();
const themeStore = useThemeStore();
const runtimeConfig = useRuntimeConfigStore();
const sidebarMenuStore = useSidebarMenuStore();
const { triggerStartupPopupHotRefresh } = useStartupPopupGate();
const pageTransitionName = computed(
  () => getPageTransitionMeta(themeStore.pageTransition).transitionName || undefined,
);
const collapsed = ref(false);
const brandAnchorRef = ref<HTMLElement | null>(null);
const contentContainerRef = ref<HTMLElement | null>(null);
const { hideRealBrand, registerBrandAnchor, markInitialRouteMounted } = useStartupBrandTransition();
let initialRouteMountedReported = false;

function handleInitialRouteViewMounted() {
  if (initialRouteMountedReported) return;
  initialRouteMountedReported = true;
  requestAnimationFrame(() => {
    requestAnimationFrame(() => {
      markInitialRouteMounted();
    });
  });
}
const refreshVersionMap = reactive<Record<string, number>>({});
const contentScrollMap = new Map<string, number>();
const NON_CACHED_VIEWS = [
  "CloudSubmitPlaceholderView",
  "ConceptVipView",
  "Discover",
  "CheckinView",
  "ListeningFootprintView",
  "WebPage",
  "ProfileView",
  "EditProfileView",
  "debugger",
  "404",
  "ArtistProfileView",
  "AlbumDetailView",
  "AudioAnalysisLabView",
  "RankingDetailView",
];

function getPageScopeKey(targetRoute = route) {
  if (targetRoute.path === "/playlist/detail") {
    const origin = String(targetRoute.query.origin ?? "");
    const id = String(targetRoute.query.id ?? "");
    return `${targetRoute.path}:${origin}:${id}`;
  }
  return targetRoute.path;
}

function getPageComponentKey() {
  const scopeKey = getPageScopeKey(route);
  return `${scopeKey}:${refreshVersionMap[scopeKey] ?? 0}`;
}

function restoreContentScroll(targetScopeKey = getPageScopeKey(route)) {
  const saved = contentScrollMap.get(targetScopeKey) ?? 0;
  void nextTick(() => {
    requestAnimationFrame(() => {
      if (contentContainerRef.value) {
        contentContainerRef.value.scrollTop = saved;
      }
    });
  });
}

function handlePageEnter() {
  restoreContentScroll(getPageScopeKey(route));
}
const isDev = import.meta.env.DEV;
const { accounts } = useCookieAccountStatus({ lazy: !isDev });

const routeToMenuKey = (path: string): string | null => {
  if (path.startsWith("/recommend")) return "home";
  if (path.startsWith("/ranking")) return "ranking";
  if (path.startsWith("/fm")) return "fm";
  if (path.startsWith("/playlist")) return "playlist";
  if (path.startsWith("/favorite")) return "favorite";
  if (path.startsWith("/cloud")) return "cloud";
  if (path.startsWith("/mine")) return "mine";
  if (path.startsWith("/kg")) return "kg";
  if (path.startsWith("/wy")) return "wy";
  if (path === "/discover") return "discover";
  if (path.startsWith("/concept-vip")) return "conceptVip";
  if (path.startsWith("/credential-contribution")) return "firefly";
  if (path === "/web" || path === "/audio-analysis-lab" || path.startsWith("/artist/") || path.startsWith("/album/")) return null;
  if (path.startsWith("/debugger")) return "debugger";
  return "home";
};

const activeTab = ref<string | null>(routeToMenuKey(route.path));

watch(
  [() => themeStore.runtimeProfile, () => themeStore.accentColor],
  ([profile, accentColor]) => {
    void electronAPI.syncWebHostTheme?.({
      isDark: profile.surfaceScheme === "dark",
      surfaceScheme: profile.surfaceScheme,
      colorScheme: profile.colorScheme,
      backgroundMode: profile.backgroundMode === "color" ? "color" : "image",
      imageTone: profile.imageTone,
      accentColor,
    });
  },
  { immediate: true, deep: true },
);

let stopOpenInApp: (() => void) | null = null;

onMounted(() => {
  registerBrandAnchor(brandAnchorRef.value);
  stopOpenInApp = electronAPI.onWebHostOpenInApp?.((payload) => {
    const url = payload?.url?.trim();
    if (!url) return;
    void router.push({
      path: "/web",
      query: {
        url,
        title: payload.title?.trim() || "PisaMusic",
      },
    });
  }) ?? null;
});

onBeforeUnmount(() => {
  registerBrandAnchor(null);
  stopOpenInApp?.();
});

const menuOptions = computed<MenuOption[]>(() => {
  const items: MenuOption[] = [
    { label: "推荐", key: "home", icon: renderMenuIcon(Home) },
    { label: "排行", key: "ranking", icon: renderMenuIcon(BarChart3) },
    { label: "FM电台", key: "fm", icon: renderMenuIcon(Radio) },
    { label: "歌单", key: "playlist", icon: renderMenuIcon(ListMusic) },
    { label: "收藏", key: "favorite", icon: renderMenuIcon(Heart) },
    ...(runtimeConfig.hasModule("cloud_music") ? [{ label: "云盘", key: "cloud", icon: renderMenuIcon(Cloud) }] : []),
    { label: "我的", key: "mine", icon: renderMenuIcon(UserRound) },
    ...cookieAccountMenuOptions.value,
  ];

  if (isDev) {
    items.push({ label: "dev page", key: "debugger", icon: renderMenuIcon(Wrench) });
  }

  items.push({ label: "发现", key: "discover", icon: renderMenuIcon(Compass) });
  if (runtimeConfig.hasModule("kl_auto") && sidebarMenuStore.showBuiltinEntry("kl_auto")) {
    const builtin = sidebarMenuStore.builtinItem("kl_auto");
    items.push({
      label: sidebarBuiltinLabel(builtin, "KLAUTO"),
      key: "conceptVip",
      icon: builtin?.iconType === "none" ? undefined : renderMenuIcon(sidebarBuiltinIcon(builtin, KGIcon)),
    });
  }

  if (runtimeConfig.hasModule("firefly") && sidebarMenuStore.showFireflyEntry) {
    const builtin = sidebarMenuStore.fireflyBuiltinItem;
    const label = builtin?.name?.trim() || "萤火计划";
    items.push({
      label,
      key: "firefly",
      icon: renderFireflyMenuIcon(builtin),
    });
  }

  return items;
});

const cookieAccountMenuOptions = computed<MenuOption[]>(() => {
  const items: MenuOption[] = [];
  if (!isDev) return items;

  if (accounts.kg.loggedIn) {
    items.push({ label: "KG", key: "kg", icon: renderMenuIcon(KGIcon) });
  }

  if (accounts.wy.loggedIn) {
    items.push({ label: "WY", key: "wy", icon: renderMenuIcon(NeteaseIcon) });
  }

  return items;
});

watch(
  () => [route.path, getPageScopeKey(route)] as const,
  ([path, scopeKey], prev) => {
    activeTab.value = routeToMenuKey(path);
    const prevScopeKey = prev?.[1];
    if (prevScopeKey && prevScopeKey !== scopeKey && contentContainerRef.value) {
      contentScrollMap.set(prevScopeKey, contentContainerRef.value.scrollTop);
    }
    if (!pageTransitionName.value) {
      restoreContentScroll(scopeKey);
    }
  },
  { immediate: true, flush: "sync" }
);

function handleChangeMenu(key: string) {
  const pathMap: Record<string, string> = {
    home: "/",
    ranking: "/ranking",
    fm: "/fm",
    playlist: "/playlist",
    favorite: "/favorite",
    cloud: "/cloud",
    mine: "/mine",
    kg: "/kg",
    wy: "/wy",
    discover: "/discover",
    firefly: "/credential-contribution",
    conceptVip: "/concept-vip",
    debugger: "/debugger",
  };
  router.push(pathMap[key] || "/");
}

let homeStartupRefreshInFlight: Promise<void> | null = null;
const HOT_REFRESH_ROUTE_PATHS = new Set(["/", "/playlist", "/cloud"]);

function hotRefreshStartupFromHome() {
  if (homeStartupRefreshInFlight) return homeStartupRefreshInFlight;
  homeStartupRefreshInFlight = (async () => {
    try {
      const res = await electronAPI.refreshDesktopStartup?.();
      if (!res?.refreshed) return;
      if (res.accountBanMessage) window.$message.error(res.accountBanMessage);
      await Promise.allSettled([
        sidebarMenuStore.load(false),
      ]);
      triggerStartupPopupHotRefresh();
    } catch {
      // 热刷新失败保留现配置
    } finally {
      homeStartupRefreshInFlight = null;
    }
  })();
  return homeStartupRefreshInFlight;
}

async function refreshContent() {
  const scopeKey = getPageScopeKey(route);
  contentScrollMap.delete(scopeKey);
  if (HOT_REFRESH_ROUTE_PATHS.has(route.path)) {
    await hotRefreshStartupFromHome();
  }
  refreshVersionMap[scopeKey] = (refreshVersionMap[scopeKey] ?? 0) + 1;
  if (contentContainerRef.value) {
    contentContainerRef.value.scrollTop = 0;
  }
}

function renderMenuIcon(icon: Component, color?: string) {
  return () =>
    h(
      NIcon,
      color ? { style: { color } } : null,
      { default: () => h(icon) },
    );
}

function renderFireflyMenuIcon(builtin: typeof sidebarMenuStore.fireflyBuiltinItem) {
  return builtin?.iconType === "none" ? undefined : () => h(FireflyMenuIcon);
}

</script>

<style lang="scss" scoped>
.main-layout-root {
  position: relative;
  width: 100vw;
  height: 100vh;
  overflow: hidden;
  background: transparent;
}

.layout-space {
  position: relative;
  z-index: 2;
  height: 100%;
  width: 100%;

  :deep(.n-space) {
    height: 100%;
  }
}

.app-shell {
  height: 100vh;
  padding-bottom: 80px;
  background: var(--surface-shell);
  transition: background-color 0.3s ease;

  :deep(.n-layout),
  :deep(.n-layout-scroll-container),
  :deep(.n-layout-sider),
  :deep(.n-layout-sider-scroll-container) {
    background: transparent;
  }
}

.app-sider {
  padding: 1rem;
  background: transparent;

  :deep(.n-layout-sider-scroll-container) {
    overflow-x: hidden;
  }
}

.app-main-layout {
  background: transparent;
}

.right-content {
  display: flex;
  flex-direction: column;
  height: calc(100vh - 80px);
  background: transparent;

  .header {
    display: flex;
    flex: 0 0 auto;
    width: 100%;
    background: transparent;
  }

  .content {
    display: flex;
    flex: 1;
    min-height: 0;
    overflow-y: overlay;
    padding: 1rem 1rem 0 1rem;
    background: transparent;
  }
}

.brand-container {
  display: flex;
  justify-content: flex-start;
  align-items: center;
  gap: 8px;
  height: 72px;
  padding: 0 12px;
  overflow: hidden;
  -webkit-app-region: drag;

  &.collapsed {
    justify-content: center;
    padding: 0;
  }

  .brand-anchor {
    display: inline-flex;
    align-items: center;
    gap: 8px;

    &.is-startup-hidden {
      visibility: hidden;
    }
  }

  .brand-logo {
    width: 38px;
    height: 38px;
    flex: 0 0 auto;
    border-radius: var(--radius-control);
    transition: all 0.3s ease-in-out;
  }
}

:deep(.n-menu-item-content) {
  padding-left: 18px !important;
}
</style>
