<template>
  <section
    ref="scrollContainerRef"
    class="discover-native-page"
    aria-label="发现"
    @scroll="handlePageScroll">
    <div class="discover-inner">
      <header class="discover-header">
        <div class="header-left">
          <h2 class="header-title">发现</h2>
          <div class="discover-segmented" role="tablist" aria-label="发现页分区">
            <span
              class="seg-thumb"
              aria-hidden="true"
              :style="{ transform: `translateX(${activeTabIndex * 100}%)` }" />
            <button
              type="button"
              role="tab"
              class="seg-tab"
              :class="{ active: qaStore.activeTab === 'feed' }"
              :aria-selected="qaStore.activeTab === 'feed'"
              @click="selectTab('feed')">
              发现
            </button>
            <button
              type="button"
              role="tab"
              class="seg-tab"
              :class="{ active: qaStore.activeTab === 'checkin' }"
              :aria-selected="qaStore.activeTab === 'checkin'"
              @click="selectTab('checkin')">
              <span>签到</span>
              <span v-if="qaStore.checkinBadgeVisible" class="seg-dot" aria-hidden="true" />
            </button>
            <button
              type="button"
              role="tab"
              class="seg-tab"
              :class="{ active: qaStore.activeTab === 'faq' }"
              :aria-selected="qaStore.activeTab === 'faq'"
              @click="selectTab('faq')">
              FAQ
            </button>
          </div>
        </div>

        <div class="header-actions">
          <n-button size="small" secondary @click="handleOpenRedemption()">兑换码</n-button>
          <n-button
            size="small"
            secondary
            :loading="activeRefreshing"
            @click="handleRefresh">
            <template #icon>
              <RefreshCw :size="14" />
            </template>
            刷新
          </n-button>
        </div>
      </header>

      <!-- Tab 0: 发现 -->
      <div v-if="qaStore.activeTab === 'feed'" class="discover-pane">
        <div v-if="discoverStore.loading && !discoverStore.initialized" class="discover-loading">
          <n-spin size="medium" />
          <span>正在加载发现页内容…</span>
        </div>

        <div v-else class="discover-blocks">
          <template v-for="mod in enabledModules" :key="mod.id">
            <DiscoverNoticeStrip
              v-if="mod.id === 'notice_strip' && discoverStore.layout.notices.length > 0"
              :notices="discoverStore.layout.notices" />

            <DiscoverBannerCarousel
              v-else-if="mod.id === 'admin_banner' && discoverStore.layout.banner.items.length > 0"
              :banner="discoverStore.layout.banner" />

            <DiscoverFireflyTop3 v-else-if="mod.id === 'firefly_top3'" :refresh-key="refreshKey" />

            <DiscoverListeningDigest
              v-else-if="mod.id === 'listening_digest'"
              :is-logged-in="userStore.isLogin"
              :summary="discoverStore.listeningSummary"
              :tracks="discoverStore.listeningTracks"
              :insights="discoverStore.listeningInsights"
              :track-count="discoverStore.listeningTrackCount" />

            <DiscoverListenTogetherCard v-else-if="mod.id === 'listen_together'" />

            <DiscoverServiceGrid
              v-else-if="mod.id === 'service_grid' && discoverStore.layout.serviceEntries.length > 0"
              :entries="discoverStore.layout.serviceEntries" />

            <DiscoverHotKeywords
              v-else-if="mod.id === 'hot_keywords' && discoverStore.hotKeywords.length > 0"
              :keywords="discoverStore.hotKeywords" />

            <DiscoverNewSongs
              v-else-if="mod.id === 'new_songs' && discoverStore.newSongs.length > 0"
              :songs="discoverStore.newSongs"
              :selected-source="discoverStore.selectedNewSongSource"
              @select-source="discoverStore.setNewSongSource($event)" />

            <DiscoverFaqQuick
              v-else-if="mod.id === 'faq_quick' && discoverStore.layout.faqs.length > 0"
              :faqs="discoverStore.layout.faqs"
              :expanded-id="discoverStore.expandedFaqId"
              :more-action="discoverStore.layout.faqMoreAction"
              @toggle="discoverStore.toggleFaq($event)"
              @view-all="selectTab('faq')"
              @open-faq="handleOpenFaqFromFeed($event)" />
          </template>
        </div>
      </div>

      <!-- Tab 1: 签到 -->
      <div v-else-if="qaStore.activeTab === 'checkin'" class="discover-pane">
        <DiscoverCheckinPanel
          ref="checkinPanelRef"
          @status-change="handleCheckinStatusChange" />
      </div>

      <!-- Tab 2: FAQ -->
      <div v-else class="discover-pane">
        <DiscoverFaqPanel
          @open-detail="handleOpenQaDetail"
          @open-mine="handleOpenMine"
          @open-ask="handleOpenAsk" />
      </div>
    </div>

    <QaDetailDrawer
      @close="handleCloseQaDetail"
      @before-route-leave="handleBeforeRouteLeaveFromQa" />
    <QaMyQuestionsDrawer @open-public-faq="handleOpenQaDetail" />
    <QaAskDrawer />
  </section>
</template>

<script setup lang="ts">
import { computed, nextTick, onBeforeUnmount, onMounted, ref, watch } from "vue";
import { useRoute, useRouter } from "vue-router";
import { useRedemptionDialog } from "@/composables/useRedemptionDialog";
import { NButton, NSpin } from "naive-ui";
import { RefreshCw } from "lucide-vue-next";
import DiscoverBannerCarousel from "@/components/discover/DiscoverBannerCarousel.vue";
import DiscoverCheckinPanel from "@/components/discover/DiscoverCheckinPanel.vue";
import DiscoverFaqPanel from "@/components/discover/DiscoverFaqPanel.vue";
import DiscoverFaqQuick from "@/components/discover/DiscoverFaqQuick.vue";
import DiscoverFireflyTop3 from "@/components/discover/DiscoverFireflyTop3.vue";
import DiscoverHotKeywords from "@/components/discover/DiscoverHotKeywords.vue";
import DiscoverListeningDigest from "@/components/discover/DiscoverListeningDigest.vue";
import DiscoverListenTogetherCard from "@/components/discover/DiscoverListenTogetherCard.vue";
import DiscoverNewSongs from "@/components/discover/DiscoverNewSongs.vue";
import DiscoverNoticeStrip from "@/components/discover/DiscoverNoticeStrip.vue";
import DiscoverServiceGrid from "@/components/discover/DiscoverServiceGrid.vue";
import QaAskDrawer from "@/components/discover/QaAskDrawer.vue";
import QaDetailDrawer from "@/components/discover/QaDetailDrawer.vue";
import QaMyQuestionsDrawer from "@/components/discover/QaMyQuestionsDrawer.vue";
import { useAccountLoginDialog } from "@/composables/useAccountLoginDialog";
import { useDiscoverStore, useQaStore, useRuntimeConfigStore, useUserStore } from "@/store";
import type { CheckinStatus } from "@/types/discoverNative";
import type { QaDiscoverTab } from "@/types/qa";
import electronAPI from "@/utils/electron";

defineOptions({ name: "Discover" });

const TAB_ORDER: readonly QaDiscoverTab[] = ["feed", "checkin", "faq"];

const route = useRoute();
const router = useRouter();
const { openRedemptionDialog } = useRedemptionDialog();
const discoverStore = useDiscoverStore();
const qaStore = useQaStore();
const runtimeConfig = useRuntimeConfigStore();
const userStore = useUserStore();
const { openAccountLogin } = useAccountLoginDialog();

const scrollContainerRef = ref<HTMLElement | null>(null);
const checkinPanelRef = ref<InstanceType<typeof DiscoverCheckinPanel> | null>(null);
const refreshKey = ref(0);
let checkinBadgeTicket = 0;

const activeTabIndex = computed(() => Math.max(0, TAB_ORDER.indexOf(qaStore.activeTab)));

const enabledModules = computed(() =>
  [...discoverStore.layout.modules]
    .filter((mod) => {
      if (!mod.enabled) return false;
      if (mod.id === "firefly_top3" && !runtimeConfig.hasModule("firefly")) return false;
      if (mod.id === "listen_together" && !runtimeConfig.hasModule("listen_together")) return false;
      return true;
    })
    .sort((a, b) => a.sortOrder - b.sortOrder),
);

const activeRefreshing = computed(() => {
  if (qaStore.activeTab === "faq") return qaStore.listLoading;
  if (qaStore.activeTab === "feed") return discoverStore.refreshing || discoverStore.loading;
  return false;
});

function parseTabQuery(raw: unknown): QaDiscoverTab | null {
  const val = Array.isArray(raw) ? raw[0] : raw;
  if (val === "feed" || val === "checkin" || val === "faq") return val;
  return null;
}

function parseQaIdQuery(raw: unknown): string | null {
  const val = Array.isArray(raw) ? raw[0] : raw;
  if (typeof val === "string" && val.trim()) return val.trim();
  return null;
}

function handlePageScroll() {
  if (scrollContainerRef.value) {
    qaStore.saveTabScroll(qaStore.activeTab, scrollContainerRef.value.scrollTop);
  }
}

function restoreScrollForTab(tab: QaDiscoverTab) {
  const target = qaStore.tabScrolls[tab] ?? 0;
  void nextTick(() => {
    requestAnimationFrame(() => {
      if (scrollContainerRef.value) {
        scrollContainerRef.value.scrollTop = target;
      }
    });
  });
}

function syncRouteQuery(tab: QaDiscoverTab, qaId: string | null) {
  const currentTab = parseTabQuery(route.query.tab);
  const currentQaId = parseQaIdQuery(route.query.qaId);
  const targetTabParam = tab === "feed" && !qaId ? undefined : tab;
  const targetQaIdParam = tab === "faq" && qaId ? qaId : undefined;
  if (
    (currentTab ?? undefined) === targetTabParam &&
    (currentQaId ?? undefined) === targetQaIdParam
  ) {
    return;
  }
  const nextQuery: Record<string, string> = {};
  if (targetTabParam) nextQuery.tab = targetTabParam;
  if (targetQaIdParam) nextQuery.qaId = targetQaIdParam;
  void router.replace({ path: "/discover", query: nextQuery });
}

function ensureFaqDataLoaded() {
  if (!qaStore.listInitialized && !qaStore.listLoading) {
    void qaStore.loadPublicList({ reset: true });
  }
  if (userStore.isLogin && !qaStore.myQuestionsLoaded && !qaStore.myQuestionsLoading) {
    void qaStore.loadMyQuestions({ reset: true, silent: true });
  }
}

function handleOpenRedemption() {
  if (!runtimeConfig.guardModule("redemption")) return;
  openRedemptionDialog();
}

function selectTab(tab: QaDiscoverTab, options?: { syncUrl?: boolean }) {
  if (tab === "checkin" && !runtimeConfig.guardModule("checkin")) return;
  if (scrollContainerRef.value) {
    qaStore.saveTabScroll(qaStore.activeTab, scrollContainerRef.value.scrollTop);
  }
  qaStore.setActiveTab(tab);
  if (tab !== "faq" && qaStore.detailOpen) {
    qaStore.closeDetail();
  }
  if (tab === "faq") {
    ensureFaqDataLoaded();
  } else if (tab === "feed" && !discoverStore.initialized && !discoverStore.loading) {
    void discoverStore.loadAll({ silent: false });
  }
  if (options?.syncUrl !== false) {
    syncRouteQuery(tab, tab === "faq" && qaStore.detailOpen ? qaStore.activeQaId : null);
  }
  restoreScrollForTab(tab);
}

function handleOpenFaqFromFeed(sourceFaqId: string) {
  selectTab("faq", { syncUrl: false });
  handleOpenQaDetail(sourceFaqId);
}

function handleOpenQaDetail(qaId: string, options?: { restoreScroll?: boolean }) {
  const id = qaId.trim();
  if (!id) return;
  if (qaStore.activeTab !== "faq") {
    if (scrollContainerRef.value) {
      qaStore.saveTabScroll(qaStore.activeTab, scrollContainerRef.value.scrollTop);
    }
    qaStore.setActiveTab("faq");
    ensureFaqDataLoaded();
    restoreScrollForTab("faq");
  }
  syncRouteQuery("faq", id);
  void qaStore.openDetail(id, options);
}

function handleCloseQaDetail() {
  qaStore.closeDetail();
  syncRouteQuery(qaStore.activeTab, null);
}

function handleBeforeRouteLeaveFromQa() {
  if (scrollContainerRef.value) {
    qaStore.saveTabScroll(qaStore.activeTab, scrollContainerRef.value.scrollTop);
  }
}

function handleOpenMine() {
  if (!userStore.isLogin) {
    openAccountLogin();
    return;
  }
  qaStore.openMyQuestionsDrawer();
}

function handleOpenAsk() {
  if (!runtimeConfig.guardModule("qa_interaction")) return;
  if (!userStore.isLogin) {
    openAccountLogin();
    return;
  }
  qaStore.openAskDrawer();
}

function handleCheckinStatusChange(status: CheckinStatus | null) {
  if (!status) {
    qaStore.setCheckinBadgeVisible(false);
    return;
  }
  const enabled = status.enabled !== false;
  const signedToday = userStore.isLogin && status.checkedInToday === true;
  qaStore.setCheckinBadgeVisible(enabled && !signedToday);
}

async function refreshCheckinBadgeSilently() {
  const ticket = ++checkinBadgeTicket;
  try {
    const status = await electronAPI.getCheckinStatus();
    if (ticket !== checkinBadgeTicket) return;
    handleCheckinStatusChange(status);
  } catch {
    // 忽略静默徽标拉取异常
  }
}

function handleRefresh() {
  if (qaStore.activeTab === "faq") {
    void qaStore.loadPublicList({ reset: true });
    if (userStore.isLogin) {
      void qaStore.loadMyQuestions({ reset: true, silent: true });
    }
    return;
  }
  if (qaStore.activeTab === "checkin") {
    void checkinPanelRef.value?.refresh();
    return;
  }
  refreshKey.value++;
  void discoverStore.loadAll({ silent: discoverStore.initialized });
}

function handleWindowFocus() {
  discoverStore.refreshBadgeClock();
}

watch(
  () => [userStore.isLogin, userStore.userInfo?.id ?? ""] as const,
  ([loggedIn]) => {
    void discoverStore.refreshAccountScoped();
    qaStore.handleAccountChanged(loggedIn);
    if (qaStore.activeTab !== "checkin") {
      void refreshCheckinBadgeSilently();
    }
  },
  { flush: "sync" },
);

watch(
  () => [route.query.tab, route.query.qaId] as const,
  ([rawTab, rawQaId]) => {
    if (route.path !== "/discover") return;
    const queryTab = parseTabQuery(rawTab);
    const queryQaId = parseQaIdQuery(rawQaId);
    if (queryQaId) {
      if (qaStore.activeTab !== "faq") {
        selectTab("faq", { syncUrl: false });
      }
      if (!qaStore.detailOpen || qaStore.activeQaId !== queryQaId) {
        void qaStore.openDetail(queryQaId);
      }
      return;
    }
    if (queryTab && queryTab !== qaStore.activeTab) {
      selectTab(queryTab, { syncUrl: false });
    }
  },
);

onMounted(() => {
  discoverStore.enterPage();
  window.addEventListener("focus", handleWindowFocus);

  const queryTab = parseTabQuery(route.query.tab);
  const queryQaId = parseQaIdQuery(route.query.qaId);
  const pendingRestore = qaStore.consumePendingRestore();

  const initialTab: QaDiscoverTab =
    queryQaId || pendingRestore
      ? "faq"
      : queryTab ?? qaStore.activeTab;

  qaStore.setActiveTab(initialTab);
  void discoverStore.loadAll({ silent: discoverStore.initialized });

  if (initialTab === "faq") {
    ensureFaqDataLoaded();
  }
  if (initialTab !== "checkin") {
    void refreshCheckinBadgeSilently();
  }

  restoreScrollForTab(initialTab);

  const targetQaId = queryQaId ?? pendingRestore?.qaId ?? null;
  if (targetQaId) {
    const restoreScroll = Boolean(pendingRestore && pendingRestore.qaId === targetQaId);
    if (restoreScroll && pendingRestore) {
      qaStore.setDrawerScrollTop(pendingRestore.scrollTop);
    }
    syncRouteQuery("faq", targetQaId);
    void qaStore.openDetail(targetQaId, { restoreScroll });
  } else {
    syncRouteQuery(initialTab, null);
  }
});

onBeforeUnmount(() => {
  if (scrollContainerRef.value) {
    qaStore.saveTabScroll(qaStore.activeTab, scrollContainerRef.value.scrollTop);
  }
  checkinBadgeTicket++;
  discoverStore.leavePage();
  window.removeEventListener("focus", handleWindowFocus);
});
</script>

<style scoped>
.discover-native-page {
  flex: 1 1 auto;
  min-width: 0;
  min-height: 0;
  width: 100%;
  overflow-y: auto;
  padding: 20px 24px 36px;
  box-sizing: border-box;
}

.discover-inner {
  max-width: 1180px;
  margin: 0 auto;
  display: flex;
  flex-direction: column;
  gap: 16px;
}

.discover-header {
  display: flex;
  align-items: center;
  justify-content: space-between;
  flex-wrap: wrap;
  gap: 12px;
}

.header-left {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 16px;
}

.header-title {
  margin: 0;
  font-size: 22px;
  font-weight: 700;
  color: var(--text-primary);
}

.discover-segmented {
  position: relative;
  display: inline-grid;
  grid-template-columns: repeat(3, 1fr);
  padding: 3px;
  border-radius: 999px;
  background: var(--surface-muted, var(--surface-input));
  border: 1px solid var(--border-subtle);
  min-width: 228px;
}

.seg-thumb {
  position: absolute;
  top: 3px;
  left: 3px;
  bottom: 3px;
  width: calc((100% - 6px) / 3);
  border-radius: 999px;
  background: var(--surface-elevated, var(--surface-card-hover));
  box-shadow: 0 2px 8px rgba(15, 23, 42, 0.08);
  transition: transform 0.24s cubic-bezier(0.22, 1, 0.36, 1);
  pointer-events: none;
}

:global(html[data-theme="dark"]) .seg-thumb {
  background: color-mix(in srgb, var(--color-primary) 18%, transparent);
  box-shadow: 0 2px 10px rgba(0, 0, 0, 0.26);
}

.seg-tab {
  position: relative;
  z-index: 1;
  height: 30px;
  padding: 0 16px;
  border: none;
  border-radius: 999px;
  background: transparent;
  color: var(--text-secondary);
  font: inherit;
  font-size: 13px;
  font-weight: 600;
  cursor: pointer;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  gap: 5px;
  white-space: nowrap;
  transition: color 0.18s ease;
}

.seg-tab:hover {
  color: var(--text-primary);
}

.seg-tab.active {
  color: var(--color-primary);
  font-weight: 700;
}

.seg-dot {
  width: 6px;
  height: 6px;
  border-radius: 999px;
  background: #f43f5e;
  flex-shrink: 0;
}

.header-actions {
  display: flex;
  align-items: center;
  gap: 8px;
}

.discover-pane {
  display: flex;
  flex-direction: column;
  gap: 16px;
}

.discover-loading {
  display: flex;
  align-items: center;
  justify-content: center;
  gap: 10px;
  padding: 80px 0;
  color: var(--text-secondary);
  font-size: 13px;
}

.discover-blocks {
  display: flex;
  flex-direction: column;
  gap: 16px;
}
</style>
