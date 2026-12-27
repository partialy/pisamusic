<template>
  <div class="ranking-albums-page">
    <header class="albums-header">
      <div class="albums-header-left">
        <button type="button" class="back-btn" @click="goBack">
          <n-icon :component="ArrowLeft" :size="16" />
          <span>返回</span>
        </button>

        <h1 class="albums-title">新碟上架</h1>

        <div class="period-switcher" role="tablist" aria-label="发行周期">
          <button
            type="button"
            role="tab"
            class="period-tab-btn"
            :class="{ 'is-active': activePeriod === 'week' }"
            :aria-selected="activePeriod === 'week'"
            @click="switchPeriod('week')"
          >
            本周新碟 ({{ catalog.weekAlbums.length }})
          </button>
          <button
            type="button"
            role="tab"
            class="period-tab-btn"
            :class="{ 'is-active': activePeriod === 'month' }"
            :aria-selected="activePeriod === 'month'"
            @click="switchPeriod('month')"
          >
            本月新碟 ({{ catalog.monthAlbums.length }})
          </button>
        </div>
      </div>

      <div class="albums-header-right">
        <n-input
          v-model:value="searchKeyword"
          class="albums-search-input"
          clearable
          placeholder="搜索专辑或歌手"
        >
          <template #prefix>
            <n-icon :component="Search" />
          </template>
        </n-input>
        <n-button
          secondary
          round
          class="refresh-btn"
          :loading="loading"
          @click="loadCatalog(true)"
        >
          <template #icon>
            <n-icon :component="RefreshCw" />
          </template>
          刷新
        </n-button>
      </div>
    </header>

    <div class="area-pill-bar" role="tablist" aria-label="语种筛选">
      <button
        v-for="area in areaOptions"
        :key="area.value"
        type="button"
        role="tab"
        class="area-pill"
        :class="{ 'is-active': activeArea === area.value }"
        :aria-selected="activeArea === area.value"
        @click="switchArea(area.value)"
      >
        <span>{{ area.label }}</span>
        <span class="area-pill-count">{{ area.count }}</span>
      </button>
    </div>

    <div
      ref="scrollRef"
      class="albums-scroll"
      @scroll.passive="handleScroll"
    >
      <div v-if="loading && !hasLoadedOnce" class="albums-grid">
        <div v-for="i in 18" :key="`alb-sk-${i}`" class="album-skeleton-card">
          <n-skeleton style="width: 100%; aspect-ratio: 1 / 1; border-radius: 12px" />
          <n-skeleton text style="width: 78%" />
          <n-skeleton text style="width: 52%" />
        </div>
      </div>

      <div v-else-if="loadError && !hasLoadedOnce" class="albums-state-box">
        <n-empty :description="loadError">
          <template #extra>
            <n-button secondary round @click="loadCatalog(true)">
              <template #icon>
                <n-icon :component="RefreshCw" />
              </template>
              重新加载
            </n-button>
          </template>
        </n-empty>
      </div>

      <template v-else-if="visibleAlbums.length">
        <div class="albums-grid">
          <article
            v-for="album in visibleAlbums"
            :key="album.id"
            class="album-card"
            role="button"
            tabindex="0"
            @click="openAlbum(album)"
            @keydown.enter.prevent="openAlbum(album)"
          >
            <div class="album-cover-wrap">
              <img
                v-if="album.coverUrl"
                :src="album.coverUrl"
                :alt="album.name"
                class="album-cover"
                loading="lazy"
              />
              <div v-else class="album-cover-fallback" aria-hidden="true">
                <n-icon :component="Disc3" :size="30" />
              </div>
            </div>
            <div class="album-name" :title="album.name">{{ album.name }}</div>
            <div class="album-artist" :title="album.artist">{{ album.artist || "未知歌手" }}</div>
            <div v-if="formatPublishDate(album.publishTime)" class="album-date">
              {{ formatPublishDate(album.publishTime) }}
            </div>
          </article>
        </div>

        <div v-if="hasMoreToRender" class="load-more-bar">
          <n-button secondary round @click="renderMore">
            加载更多（剩余 {{ filteredAlbums.length - visibleAlbums.length }} 张）
          </n-button>
        </div>
      </template>

      <div v-else class="albums-state-box">
        <n-empty :description="searchKeyword.trim() ? '没有匹配的新碟' : '暂无新碟数据'" />
      </div>
    </div>
  </div>
</template>

<script setup lang="ts">
import { computed, onMounted, ref, watch } from "vue";
import { useRouter } from "vue-router";
import { NButton, NEmpty, NIcon, NInput, NSkeleton } from "naive-ui";
import { ArrowLeft, Disc3, RefreshCw, Search } from "lucide-vue-next";
import type {
  RankingNewAlbumItem,
  RankingWyNewAlbumsData,
} from "@/types/ranking";
import { getWyNewAlbumsCatalog } from "@/utils/api/rankingAPI";
import { getUserErrorMessage } from "@/utils/userErrorMessage";

defineOptions({ name: "RankingNewAlbumsView" });

type AlbumPeriod = "week" | "month";

const BATCH_SIZE = 60;

const AREA_META: Array<{ label: string; value: number }> = [
  { label: "全部", value: 0 },
  { label: "华语", value: 7 },
  { label: "欧美", value: 96 },
  { label: "日本", value: 8 },
  { label: "韩国", value: 16 },
];

const router = useRouter();
const scrollRef = ref<HTMLElement | null>(null);

const catalog = ref<RankingWyNewAlbumsData>({
  weekAlbums: [],
  monthAlbums: [],
});
const loading = ref(false);
const hasLoadedOnce = ref(false);
const loadError = ref("");

const activePeriod = ref<AlbumPeriod>("week");
const activeArea = ref<number>(0);
const searchKeyword = ref("");
const renderLimit = ref(BATCH_SIZE);

const currentPeriodAlbums = computed<RankingNewAlbumItem[]>(() =>
  activePeriod.value === "week"
    ? catalog.value.weekAlbums
    : catalog.value.monthAlbums,
);

const areaOptions = computed(() => {
  const list = currentPeriodAlbums.value;
  const counts = new Map<number, number>();
  for (const item of list) {
    const id = item.areaId ?? 0;
    counts.set(id, (counts.get(id) ?? 0) + 1);
  }
  return AREA_META.map((meta) => ({
    ...meta,
    count: meta.value === 0 ? list.length : (counts.get(meta.value) ?? 0),
  }));
});

const filteredAlbums = computed<RankingNewAlbumItem[]>(() => {
  const area = activeArea.value;
  const keyword = searchKeyword.value.trim().toLowerCase();
  return currentPeriodAlbums.value.filter((album) => {
    if (area !== 0 && (album.areaId ?? 0) !== area) return false;
    if (!keyword) return true;
    return `${album.name} ${album.artist ?? ""}`.toLowerCase().includes(keyword);
  });
});

const visibleAlbums = computed<RankingNewAlbumItem[]>(() =>
  filteredAlbums.value.slice(0, renderLimit.value),
);

const hasMoreToRender = computed(
  () => visibleAlbums.value.length < filteredAlbums.value.length,
);

function resetPagination() {
  renderLimit.value = BATCH_SIZE;
  if (scrollRef.value) {
    scrollRef.value.scrollTop = 0;
  }
}

watch([activePeriod, activeArea, searchKeyword], () => {
  resetPagination();
});

function switchPeriod(period: AlbumPeriod) {
  if (activePeriod.value === period) return;
  activePeriod.value = period;
}

function switchArea(areaId: number) {
  if (activeArea.value === areaId) return;
  activeArea.value = areaId;
}

function renderMore() {
  if (!hasMoreToRender.value) return;
  renderLimit.value += BATCH_SIZE;
}

function handleScroll() {
  if (!hasMoreToRender.value) return;
  const el = scrollRef.value;
  if (!el) return;
  if (el.scrollTop + el.clientHeight >= el.scrollHeight - 240) {
    renderMore();
  }
}

function formatPublishDate(timestamp?: number): string {
  if (!timestamp || !Number.isFinite(timestamp) || timestamp <= 0) return "";
  const d = new Date(timestamp);
  if (Number.isNaN(d.getTime())) return "";
  const y = d.getFullYear();
  const m = String(d.getMonth() + 1).padStart(2, "0");
  const day = String(d.getDate()).padStart(2, "0");
  return `${y}-${m}-${day}`;
}

function openAlbum(album: RankingNewAlbumItem) {
  void router.push(`/album/wy/${encodeURIComponent(album.id)}`);
}

function goBack() {
  if (window.history.length > 1) {
    router.back();
  } else {
    void router.push("/ranking");
  }
}

async function loadCatalog(forceRefresh = false) {
  loading.value = true;
  loadError.value = "";
  try {
    const data = await getWyNewAlbumsCatalog(forceRefresh);
    catalog.value = data;
    hasLoadedOnce.value = true;
    // 若本周新碟为空而本月有数据，自动切到本月新碟避免空屏
    if (!data.weekAlbums.length && data.monthAlbums.length) {
      activePeriod.value = "month";
    }
  } catch (error) {
    const msg = getUserErrorMessage(error) || "新碟列表加载失败，请稍后重试";
    if (!hasLoadedOnce.value) {
      loadError.value = msg;
    }
    window.$message?.error?.(msg);
  } finally {
    loading.value = false;
  }
}

onMounted(() => {
  void loadCatalog(false);
});
</script>

<style scoped lang="scss">
.ranking-albums-page {
  display: flex;
  flex-direction: column;
  width: 100%;
  height: 100%;
  min-height: 0;
  min-width: 0;
  overflow: hidden;
  gap: 12px;
}

.albums-header {
  flex: 0 0 auto;
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 14px;
  flex-wrap: wrap;
}

.albums-header-left {
  display: flex;
  align-items: center;
  gap: 12px;
  flex-wrap: wrap;
  min-width: 0;
}

.albums-header-right {
  display: flex;
  align-items: center;
  gap: 10px;
}

.back-btn {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  height: 32px;
  padding: 0 14px;
  border-radius: var(--radius-pill);
  border: 1px solid var(--border-subtle);
  background: var(--surface-card);
  color: var(--text-primary);
  font-size: 13px;
  font-weight: 500;
  cursor: pointer;
  transition:
    background-color 0.18s ease,
    border-color 0.18s ease;

  &:hover {
    background: var(--surface-control-hover);
    border-color: var(--border-strong);
  }
}

.albums-title {
  margin: 0;
  font-size: 20px;
  font-weight: 700;
  line-height: 1.2;
  color: var(--text-primary);
}

.period-switcher {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  padding: 3px;
  border-radius: var(--radius-pill);
  border: 1px solid var(--border-subtle);
  background: var(--surface-card);
}

.period-tab-btn {
  height: 28px;
  padding: 0 14px;
  border: none;
  border-radius: var(--radius-pill);
  background: transparent;
  color: var(--text-secondary);
  font-size: 13px;
  font-weight: 500;
  cursor: pointer;
  transition:
    background-color 0.18s ease,
    color 0.18s ease;

  &:hover {
    color: var(--text-primary);
    background: var(--surface-hover);
  }

  &.is-active {
    background: var(--surface-row-playing);
    color: var(--text-accent);
    font-weight: 600;
  }
}

.albums-search-input {
  width: 220px;
}

.refresh-btn {
  border-radius: var(--radius-pill);
}

.area-pill-bar {
  flex: 0 0 auto;
  display: flex;
  align-items: center;
  gap: 8px;
  flex-wrap: wrap;
}

.area-pill {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  height: 30px;
  padding: 0 14px;
  border-radius: var(--radius-pill);
  border: 1px solid var(--border-subtle);
  background: var(--surface-card);
  color: var(--text-secondary);
  font-size: 13px;
  font-weight: 500;
  cursor: pointer;
  transition:
    background-color 0.18s ease,
    border-color 0.18s ease,
    color 0.18s ease;

  &:hover {
    background: var(--surface-control-hover);
    border-color: var(--border-strong);
    color: var(--text-primary);
  }

  &.is-active {
    background: var(--surface-row-playing);
    border-color: var(--border-row-playing);
    color: var(--text-accent);
    font-weight: 600;
  }
}

.area-pill-count {
  font-size: 12px;
  font-variant-numeric: tabular-nums;
  opacity: 0.8;
}

.albums-scroll {
  flex: 1;
  min-height: 0;
  overflow-y: auto;
  padding-right: 4px;
  padding-bottom: 12px;
}

.albums-grid {
  display: grid;
  grid-template-columns: repeat(auto-fill, minmax(148px, 1fr));
  gap: 16px;
}

.album-skeleton-card {
  display: flex;
  flex-direction: column;
  gap: 8px;
}

.album-card {
  display: flex;
  flex-direction: column;
  gap: 6px;
  min-width: 0;
  cursor: pointer;
  border-radius: var(--radius-control);
  transition: transform 0.2s ease;

  &:hover {
    transform: translateY(-2px);

    .album-cover-wrap {
      border-color: var(--border-strong);
      box-shadow: var(--shadow-card);
    }
  }
}

.album-cover-wrap {
  width: 100%;
  aspect-ratio: 1 / 1;
  overflow: hidden;
  border-radius: var(--radius-control);
  border: 1px solid var(--border-subtle);
  background: var(--surface-card);
  transition:
    border-color 0.2s ease,
    box-shadow 0.2s ease;
}

.album-cover {
  width: 100%;
  height: 100%;
  display: block;
  object-fit: cover;
}

.album-cover-fallback {
  width: 100%;
  height: 100%;
  display: flex;
  align-items: center;
  justify-content: center;
  color: var(--text-tertiary);
}

.album-name {
  font-size: 13px;
  font-weight: 600;
  line-height: 1.3;
  color: var(--text-primary);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.album-artist {
  font-size: 12px;
  line-height: 1.25;
  color: var(--text-secondary);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.album-date {
  font-size: 11px;
  line-height: 1.2;
  color: var(--text-tertiary);
  font-variant-numeric: tabular-nums;
}

.load-more-bar {
  display: flex;
  justify-content: center;
  padding: 18px 0 8px;
}

.albums-state-box {
  display: flex;
  align-items: center;
  justify-content: center;
  min-height: 280px;
}
</style>
