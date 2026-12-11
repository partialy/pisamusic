<template>
  <section class="discover-native-page" aria-label="发现">
    <div class="discover-inner">
      <header class="discover-header">
        <div class="header-title-wrap">
          <h2 class="header-title">发现</h2>
          <span class="header-sub">精选活动 · 每日签到 · 跨源趋势</span>
        </div>
        <n-button size="small" secondary @click="$router.push('/discover/checkin')">签到</n-button>
        <n-button size="small" secondary @click="openRedemptionDialog()">兑换码</n-button>
        <n-button
          size="small"
          secondary
          :loading="discoverStore.refreshing || discoverStore.loading"
          @click="handleRefresh">
          <template #icon>
            <RefreshCw :size="14" />
          </template>
          刷新
        </n-button>
      </header>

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

          <DiscoverListenTogetherCard
            v-else-if="mod.id === 'listen_together'" />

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
            @toggle="discoverStore.toggleFaq($event)" />
        </template>
      </div>
    </div>
  </section>
</template>

<script setup lang="ts">
import { useRedemptionDialog } from "@/composables/useRedemptionDialog";
import { computed, onBeforeUnmount, onMounted, ref, watch } from "vue";
import { NButton, NSpin } from "naive-ui";
import { RefreshCw } from "lucide-vue-next";
import DiscoverBannerCarousel from "@/components/discover/DiscoverBannerCarousel.vue";
import DiscoverFireflyTop3 from "@/components/discover/DiscoverFireflyTop3.vue";
import DiscoverFaqQuick from "@/components/discover/DiscoverFaqQuick.vue";
import DiscoverHotKeywords from "@/components/discover/DiscoverHotKeywords.vue";
import DiscoverListeningDigest from "@/components/discover/DiscoverListeningDigest.vue";
import DiscoverListenTogetherCard from "@/components/discover/DiscoverListenTogetherCard.vue";
import DiscoverNewSongs from "@/components/discover/DiscoverNewSongs.vue";
import DiscoverNoticeStrip from "@/components/discover/DiscoverNoticeStrip.vue";
import DiscoverServiceGrid from "@/components/discover/DiscoverServiceGrid.vue";
import { useDiscoverStore, useUserStore } from "@/store";

defineOptions({ name: "Discover" });

const { openRedemptionDialog } = useRedemptionDialog();
const discoverStore = useDiscoverStore();
const userStore = useUserStore();

const enabledModules = computed(() =>
  [...discoverStore.layout.modules]
    .filter((mod) => mod.enabled)
    .sort((a, b) => a.sortOrder - b.sortOrder),
);

const refreshKey = ref(0);
function handleRefresh() {
  refreshKey.value++;
  void discoverStore.loadAll({ silent: discoverStore.initialized });
}

function handleWindowFocus() {
  discoverStore.refreshBadgeClock();
}

watch(
  () => [userStore.isLogin, userStore.userInfo?.id ?? ""],
  () => {
    void discoverStore.refreshAccountScoped();
  },
  { flush: "sync" },
);

onMounted(() => {
  discoverStore.enterPage();
  window.addEventListener("focus", handleWindowFocus);
  void discoverStore.loadAll({ silent: discoverStore.initialized });
});

onBeforeUnmount(() => {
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

.header-title-wrap {
  display: flex;
  align-items: baseline;
  flex: 1 1 200px;
  flex-wrap: wrap;
  gap: 10px;
}

.header-title {
  margin: 0;
  font-size: 22px;
  font-weight: 700;
  color: var(--text-primary);
}

.header-sub {
  font-size: 12.5px;
  color: var(--text-secondary);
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
