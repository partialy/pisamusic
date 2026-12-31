<template>
  <div class="ranking-page">
    <header class="ranking-header">
      <div class="ranking-header-left">
        <h1 class="ranking-title">排行榜</h1>
        <div class="source-switcher" role="tablist" aria-label="音源切换">
          <button
            v-for="tab in SOURCE_TABS"
            :key="tab.value"
            type="button"
            role="tab"
            class="source-tab-btn"
            :class="{ 'is-active': activeSource === tab.value }"
            :aria-selected="activeSource === tab.value"
            @click="switchSource(tab.value)"
          >
            {{ tab.label }}
          </button>
        </div>
      </div>

      <div class="ranking-header-right">
        <n-input
          v-model:value="filterKeyword"
          class="ranking-filter-input"
          clearable
          placeholder="筛选榜单或曲目"
        >
          <template #prefix>
            <n-icon :component="Search" />
          </template>
        </n-input>
        <n-button
          secondary
          round
          class="refresh-btn"
          :loading="hubLoading"
          @click="handleRefresh"
        >
          <template #icon>
            <n-icon :component="RefreshCw" />
          </template>
          刷新
        </n-button>
      </div>
    </header>

    <div v-if="anchorItems.length" class="anchor-pill-bar" role="navigation" aria-label="榜单分组">
      <button
        v-for="anchor in anchorItems"
        :key="anchor.id"
        :ref="(el) => setAnchorPillRef(anchor.id, el)"
        type="button"
        class="anchor-pill"
        :class="{ 'is-active': activeSectionId === anchor.id }"
        @click="scrollToSection(anchor.id)"
      >
        <span class="anchor-dot" :style="{ backgroundColor: anchor.color }" aria-hidden="true" />
        <span class="anchor-label">{{ anchor.title }}</span>
      </button>
    </div>

    <div
      ref="scrollContainerRef"
      class="ranking-scroll"
      @scroll.passive="handleScroll"
      @wheel.passive="unlockAnchorScroll"
      @touchstart.passive="unlockAnchorScroll"
    >
      <div v-if="hubLoading && !currentHub" class="ranking-skeleton-wrap">
        <div class="wide-grid">
          <div v-for="i in 4" :key="`wide-sk-${i}`" class="wide-skeleton-card">
            <n-skeleton text style="width: 42%; height: 22px" />
            <div class="wide-skeleton-body">
              <n-skeleton width="104px" height="104px" style="border-radius: 12px; flex: 0 0 104px" />
              <div class="wide-skeleton-lines">
                <n-skeleton text :repeat="3" />
              </div>
            </div>
          </div>
        </div>
        <div class="square-skeleton-grid">
          <div v-for="i in 8" :key="`sq-sk-${i}`" class="square-skeleton-item">
            <n-skeleton style="width: 100%; aspect-ratio: 1 / 1; border-radius: 12px" />
            <n-skeleton text style="width: 78%" />
          </div>
        </div>
      </div>

      <div v-else-if="hubError && !currentHub" class="ranking-state-box">
        <n-empty :description="hubError">
          <template #extra>
            <n-button secondary round @click="loadHub(activeSource, true)">
              <template #icon>
                <n-icon :component="RefreshCw" />
              </template>
              重新加载
            </n-button>
          </template>
        </n-empty>
      </div>

      <template v-else>
        <section
          v-for="section in visibleSections"
          :key="section.key"
          :ref="(el) => setSectionRef(section.key, el)"
          class="ranking-section"
        >
          <div class="section-head">
            <span class="section-dot" :style="{ backgroundColor: getSectionDotColor(section.key) }" aria-hidden="true" />
            <h2 class="section-title">{{ section.title }}</h2>
            <span class="section-count">{{ section.items.length }}</span>
          </div>

          <div v-if="section.displayMode === 'wide'" class="wide-grid">
            <RankingWideCard
              v-for="item in section.items"
              :key="`${item.source}:${item.id}:${item.secondaryId ?? ''}`"
              :item="item"
              @open="openRankingDetail"
              @play="playRankingQuick"
            />
          </div>
          <RankingSquareGrid
            v-else
            :items="section.items"
            @open="openRankingDetail"
            @play="playRankingQuick"
          />
        </section>

        <!-- WY 衍生榜单与新碟上架 -->
        <section
          v-if="showWyDerivedSection"
          :ref="(el) => setSectionRef(WY_DERIVED_SECTION_ID, el)"
          class="ranking-section"
        >
          <div class="section-head">
            <span class="section-dot" :style="{ backgroundColor: getSectionDotColor(WY_DERIVED_SECTION_ID) }" aria-hidden="true" />
            <h2 class="section-title">衍生榜单与新碟</h2>
          </div>

          <div class="wy-derived-grid">
            <div class="wy-entry-col">
              <button type="button" class="wy-entry-card" @click="openArtistModal">
                <div class="wy-entry-icon-wrap">
                  <n-icon :component="Mic2" :size="22" />
                </div>
                <div class="wy-entry-meta">
                  <span class="wy-entry-title">WY 歌手榜</span>
                  <span class="wy-entry-desc">{{ currentHub?.wyArtistUpdateText || "查看热门歌手排名与主页" }}</span>
                </div>
                <n-icon :component="ChevronRight" :size="18" class="wy-entry-arrow" />
              </button>

              <button type="button" class="wy-entry-card" @click="openWyNewSongsDetail">
                <div class="wy-entry-icon-wrap">
                  <n-icon :component="Sparkles" :size="22" />
                </div>
                <div class="wy-entry-meta">
                  <span class="wy-entry-title">新歌速递</span>
                  <span class="wy-entry-desc">浏览最新上架热门单曲</span>
                </div>
                <n-icon :component="ChevronRight" :size="18" class="wy-entry-arrow" />
              </button>
            </div>

            <div class="wy-albums-col">
              <div class="wy-albums-head">
                <div class="wy-albums-title-wrap">
                  <span class="wy-albums-title">新碟上架</span>
                  <span v-if="wyAlbumTotalCount > 0" class="wy-albums-count">共 {{ wyAlbumTotalCount }} 张</span>
                </div>
                <button
                  type="button"
                  class="wy-albums-more-btn"
                  @click="openWyNewAlbumsPage"
                >
                  <span>查看全部</span>
                  <n-icon :component="ChevronRight" :size="14" />
                </button>
              </div>
              <div v-if="filteredWyAlbums.length" class="wy-album-grid">
                <article
                  v-for="album in filteredWyAlbums"
                  :key="album.id"
                  class="wy-album-card"
                  role="button"
                  tabindex="0"
                  @click="openWyAlbum(album)"
                  @keydown.enter.prevent="openWyAlbum(album)"
                >
                  <div class="wy-album-cover-wrap">
                    <img
                      v-if="album.coverUrl"
                      :src="album.coverUrl"
                      :alt="album.name"
                      class="wy-album-cover"
                      loading="lazy"
                    />
                    <div v-else class="wy-album-cover-fallback" aria-hidden="true">
                      <n-icon :component="Disc3" :size="26" />
                    </div>
                  </div>
                  <div class="wy-album-name" :title="album.name">{{ album.name }}</div>
                  <div class="wy-album-artist" :title="album.artist">{{ album.artist || "未知歌手" }}</div>
                </article>
              </div>
              <n-empty v-else description="暂无新碟数据" />
            </div>
          </div>
        </section>

        <!-- KG 新歌速递（5 语种） -->
        <section
          v-if="showKgNewSongsSection"
          :ref="(el) => setSectionRef(KG_NEW_SONGS_SECTION_ID, el)"
          class="ranking-section"
        >
          <div class="section-head section-head-between">
            <div class="section-head-left">
              <span class="section-dot" :style="{ backgroundColor: getSectionDotColor(KG_NEW_SONGS_SECTION_ID) }" aria-hidden="true" />
              <h2 class="section-title">新歌速递</h2>
            </div>

            <div class="kg-lang-tabs" role="tablist" aria-label="新歌语种">
              <button
                v-for="lang in KG_NEW_SONG_TABS"
                :key="lang.value"
                type="button"
                role="tab"
                class="kg-lang-pill"
                :class="{ 'is-active': activeKgLang === lang.value }"
                :aria-selected="activeKgLang === lang.value"
                @click="switchKgNewSongTab(lang.value)"
              >
                {{ lang.label }}
              </button>
            </div>
          </div>

          <div v-if="kgNewSongsLoading" class="kg-songs-loading">
            <div v-for="i in 6" :key="`kg-sk-${i}`" class="kg-song-skeleton">
              <n-skeleton width="42px" height="42px" style="border-radius: 10px; flex: 0 0 42px" />
              <div class="kg-song-skeleton-lines">
                <n-skeleton text style="width: 62%" />
                <n-skeleton text style="width: 38%" />
              </div>
            </div>
          </div>
          <div v-else-if="filteredKgNewSongs.length" class="kg-songs-grid">
            <div
              v-for="(track, index) in filteredKgNewSongs"
              :key="`${track.song.source}:${track.song.id}:${index}`"
              class="kg-song-row"
              @click="playKgNewSong(track.song)"
            >
              <span class="kg-song-index" :class="{ 'is-top': index < 3 }">{{ index + 1 }}</span>
              <div class="kg-song-cover-wrap">
                <img
                  v-if="track.song.cover"
                  :src="track.song.cover"
                  :alt="track.song.name"
                  class="kg-song-cover"
                  loading="lazy"
                />
                <div v-else class="kg-song-cover-fallback" aria-hidden="true">
                  <n-icon :component="Music2" :size="18" />
                </div>
              </div>
              <div class="kg-song-meta">
                <div class="kg-song-name" :title="track.song.name">{{ track.song.name }}</div>
                <div class="kg-song-artist" :title="track.song.singer">{{ track.song.singer || "未知歌手" }}</div>
              </div>
              <div class="kg-song-actions" @click.stop>
                <button
                  type="button"
                  class="icon-action-btn"
                  :class="{ 'is-fav': isCollected(track.song) }"
                  :title="isCollected(track.song) ? '取消收藏' : '收藏'"
                  @click="toggleCollect(track.song)"
                >
                  <n-icon :component="Heart" :size="16" />
                </button>
                <button
                  type="button"
                  class="icon-action-btn"
                  title="播放"
                  @click="playKgNewSong(track.song)"
                >
                  <n-icon :component="Play" :size="16" />
                </button>
              </div>
            </div>
          </div>
          <n-empty v-else description="暂无新歌数据" class="kg-songs-empty" />
        </section>

        <div
          v-if="!hubLoading && !visibleSections.length && !showWyDerivedSection && !showKgNewSongsSection"
          class="ranking-state-box"
        >
          <n-empty :description="normalizedFilter ? '没有匹配的榜单或内容' : '当前音源暂无榜单数据'" />
        </div>
      </template>
    </div>

    <RankingArtistModal
      v-model:show="artistModalVisible"
      :loading="artistLoading"
      :artists="artistList"
      @select="handleSelectArtist"
    />
  </div>
</template>

<script setup lang="ts">
import { computed, nextTick, onBeforeUnmount, onMounted, ref, toRaw, watch, type ComponentPublicInstance } from "vue";
import { useRouter } from "vue-router";
import { NButton, NEmpty, NIcon, NInput, NSkeleton } from "naive-ui";
import { ChevronRight, Disc3, Heart, Mic2, Music2, Play, RefreshCw, Search, Sparkles } from "lucide-vue-next";
import RankingArtistModal from "@/components/ranking/RankingArtistModal.vue";
import RankingSquareGrid from "@/components/ranking/RankingSquareGrid.vue";
import RankingWideCard from "@/components/ranking/RankingWideCard.vue";
import { useKeepAliveScroll } from "@/composables/useKeepAliveScroll";
import { usePlaybackCommands } from "@/listenTogether/playbackCommands";
import { useCollectStore } from "@/store";
import type { Song } from "@/types/song";
import type {
  KgNewSongTab,
  RankingArtistItem,
  RankingHubData,
  RankingNewAlbumItem,
  RankingSection,
  RankingSource,
  RankingSummaryItem,
  RankingTrackItem,
  RankingWyNewAlbumsData,
} from "@/types/ranking";
import {
  getKgNewSongs,
  getRankingDetail,
  getRankingHub,
  getWyNewAlbumsCatalog,
  getWyRankingArtists,
} from "@/utils/api/rankingAPI";
import { getUserErrorMessage } from "@/utils/userErrorMessage";

defineOptions({ name: "RankingView" });

const SOURCE_TABS: Array<{ label: string; value: RankingSource }> = [
  { label: "KG", value: "kg" },
  { label: "WY", value: "wy" },
  { label: "QQ", value: "qq" },
];

const KG_NEW_SONG_TABS: Array<{ label: string; value: KgNewSongTab }> = [
  { label: "全部", value: "all" },
  { label: "华语", value: "chinese" },
  { label: "欧美", value: "eu" },
  { label: "韩国", value: "korea" },
  { label: "日本", value: "japan" },
];

const DOT_PALETTE = [
  "#ff5d6c",
  "#38bdf8",
  "#a78bfa",
  "#20b46b",
  "#f59e0b",
  "#ec4899",
  "#14b8a6",
  "#6366f1",
];

const WY_DERIVED_SECTION_ID = "wy-derived";
const KG_NEW_SONGS_SECTION_ID = "kg-new-songs";

const router = useRouter();
const collectStore = useCollectStore();
const playbackCommands = usePlaybackCommands();

const activeSource = ref<RankingSource>("kg");
const filterKeyword = ref("");
const hubCache = ref<Partial<Record<RankingSource, RankingHubData>>>({});
const hubLoading = ref(false);
const hubError = ref("");

const activeKgLang = ref<KgNewSongTab>("all");
const kgNewSongsMap = ref<Partial<Record<KgNewSongTab, RankingTrackItem[]>>>({});
const kgNewSongsLoading = ref(false);

const artistModalVisible = ref(false);
const artistLoading = ref(false);
const artistList = ref<RankingArtistItem[]>([]);
const wyAlbumsCatalog = ref<RankingWyNewAlbumsData>({ weekAlbums: [], monthAlbums: [] });
let wyAlbumsLoaded = false;

const scrollContainerRef = ref<HTMLElement | null>(null);
const activeSectionId = ref("");

useKeepAliveScroll(scrollContainerRef);

const sectionRefs = new Map<string, HTMLElement>();
const anchorPillRefs = new Map<string, HTMLElement>();

let anchorScrollLocked = false;
let anchorUnlockTimer: ReturnType<typeof setTimeout> | null = null;
let loadGeneration = 0;
let kgSongGeneration = 0;

function setSectionRef(id: string, el: Element | ComponentPublicInstance | null) {
  if (el instanceof HTMLElement) {
    sectionRefs.set(id, el);
  } else {
    sectionRefs.delete(id);
  }
}

function setAnchorPillRef(id: string, el: Element | ComponentPublicInstance | null) {
  if (el instanceof HTMLElement) {
    anchorPillRefs.set(id, el);
  } else {
    anchorPillRefs.delete(id);
  }
}

const currentHub = computed<RankingHubData | null>(() => hubCache.value[activeSource.value] ?? null);
const normalizedFilter = computed(() => filterKeyword.value.trim().toLowerCase());

const visibleSections = computed<RankingSection[]>(() => {
  const sections = currentHub.value?.sections ?? [];
  const keyword = normalizedFilter.value;
  return sections
    .map((section) => {
      if (!keyword) return section;
      const items = section.items.filter((item) => {
        const hay = [
          item.name,
          item.updateText,
          item.intro,
          ...(item.previewTracks ?? []).map((t) => `${t.title} ${t.artist ?? ""}`),
        ]
          .filter(Boolean)
          .join(" ")
          .toLowerCase();
        return hay.includes(keyword);
      });
      return { ...section, items };
    })
    .filter((section) => section.items.length > 0);
});

const wyAllAlbums = computed<RankingNewAlbumItem[]>(() => {
  const { weekAlbums, monthAlbums } = wyAlbumsCatalog.value;
  if (weekAlbums.length || monthAlbums.length) {
    return [...weekAlbums, ...monthAlbums];
  }
  return currentHub.value?.wyNewAlbums ?? [];
});

const wyAlbumTotalCount = computed(() => wyAllAlbums.value.length);

const filteredWyAlbums = computed<RankingNewAlbumItem[]>(() => {
  const albums = wyAllAlbums.value;
  const keyword = normalizedFilter.value;
  const matched = !keyword
    ? albums
    : albums.filter((album) =>
        `${album.name} ${album.artist ?? ""}`.toLowerCase().includes(keyword),
      );
  return matched.slice(0, 12);
});

const showWyDerivedSection = computed(() => {
  if (activeSource.value !== "wy" || !currentHub.value) return false;
  if (!normalizedFilter.value) return true;
  return (
    "WY 歌手榜".includes(normalizedFilter.value) ||
    "新歌速递".includes(normalizedFilter.value) ||
    filteredWyAlbums.value.length > 0
  );
});

const rawKgNewSongs = computed<RankingTrackItem[]>(() => {
  return kgNewSongsMap.value[activeKgLang.value] ?? [];
});

const filteredKgNewSongs = computed<RankingTrackItem[]>(() => {
  const list = rawKgNewSongs.value;
  const keyword = normalizedFilter.value;
  if (!keyword) return list;
  return list.filter((track) =>
    `${track.song.name} ${track.song.singer ?? ""} ${track.song.album ?? ""}`
      .toLowerCase()
      .includes(keyword),
  );
});

const showKgNewSongsSection = computed(() => {
  if (activeSource.value !== "kg" || !currentHub.value) return false;
  if (!normalizedFilter.value) return true;
  return kgNewSongsLoading.value || filteredKgNewSongs.value.length > 0;
});

const anchorItems = computed<Array<{ id: string; title: string; color: string }>>(() => {
  const list: Array<{ id: string; title: string; color: string }> = [];
  visibleSections.value.forEach((section, index) => {
    list.push({
      id: section.key,
      title: section.title,
      color: getSectionDotColor(section.key, index),
    });
  });
  if (showWyDerivedSection.value) {
    list.push({
      id: WY_DERIVED_SECTION_ID,
      title: "衍生榜单与新碟",
      color: getSectionDotColor(WY_DERIVED_SECTION_ID, list.length),
    });
  }
  if (showKgNewSongsSection.value) {
    list.push({
      id: KG_NEW_SONGS_SECTION_ID,
      title: "新歌速递",
      color: getSectionDotColor(KG_NEW_SONGS_SECTION_ID, list.length),
    });
  }
  return list;
});

function getSectionDotColor(sectionKey: string, fallbackIndex = 0): string {
  if (sectionKey === WY_DERIVED_SECTION_ID) return "#ec4899";
  if (sectionKey === KG_NEW_SONGS_SECTION_ID) return "#20b46b";
  const idx = visibleSections.value.findIndex((s) => s.key === sectionKey);
  const resolved = idx >= 0 ? idx : fallbackIndex;
  return DOT_PALETTE[resolved % DOT_PALETTE.length];
}

watch(
  anchorItems,
  (items) => {
    if (!items.length) {
      activeSectionId.value = "";
      return;
    }
    if (!items.some((item) => item.id === activeSectionId.value)) {
      activeSectionId.value = items[0].id;
    }
  },
  { immediate: true },
);

function unlockAnchorScroll() {
  if (anchorUnlockTimer) {
    clearTimeout(anchorUnlockTimer);
    anchorUnlockTimer = null;
  }
  anchorScrollLocked = false;
}

function centerActiveAnchorPill(id: string) {
  const pill = anchorPillRefs.get(id);
  if (!pill) return;
  pill.scrollIntoView({
    behavior: "smooth",
    inline: "center",
    block: "nearest",
  });
}

function scrollToSection(id: string) {
  const container = scrollContainerRef.value;
  const target = sectionRefs.get(id);
  if (!container || !target) return;

  activeSectionId.value = id;
  centerActiveAnchorPill(id);

  anchorScrollLocked = true;
  if (anchorUnlockTimer) clearTimeout(anchorUnlockTimer);
  anchorUnlockTimer = setTimeout(() => {
    anchorScrollLocked = false;
    anchorUnlockTimer = null;
  }, 650);

  const offset = Math.max(0, target.offsetTop - 12);
  container.scrollTo({
    top: offset,
    behavior: "smooth",
  });
}

function handleScroll() {
  if (anchorScrollLocked) return;
  const container = scrollContainerRef.value;
  const items = anchorItems.value;
  if (!container || !items.length) return;

  const { scrollTop, scrollHeight, clientHeight } = container;
  if (scrollTop + clientHeight >= scrollHeight - 12) {
    const lastId = items[items.length - 1].id;
    if (activeSectionId.value !== lastId) {
      activeSectionId.value = lastId;
      centerActiveAnchorPill(lastId);
    }
    return;
  }

  let matchedId = items[0].id;
  for (const item of items) {
    const el = sectionRefs.get(item.id);
    if (!el) continue;
    if (el.offsetTop - 24 <= scrollTop) {
      matchedId = item.id;
    }
  }

  if (activeSectionId.value !== matchedId) {
    activeSectionId.value = matchedId;
    centerActiveAnchorPill(matchedId);
  }
}

async function loadHub(source: RankingSource, forceRefresh = false) {
  if (!forceRefresh && hubCache.value[source]) {
    hubError.value = "";
    if (source === "kg" && !kgNewSongsMap.value[activeKgLang.value]) {
      void loadKgNewSongs(activeKgLang.value);
    }
    if (source === "wy" && !wyAlbumsLoaded) {
      void loadWyNewAlbumsAsync(false);
    }
    return;
  }

  const generation = ++loadGeneration;
  hubLoading.value = true;
  hubError.value = "";
  try {
    const data = await getRankingHub(source, forceRefresh);
    if (generation !== loadGeneration || activeSource.value !== source) return;
    hubCache.value = {
      ...hubCache.value,
      [source]: data,
    };
    if (source === "kg" && (forceRefresh || !kgNewSongsMap.value[activeKgLang.value])) {
      void loadKgNewSongs(activeKgLang.value, forceRefresh);
    }
    if (source === "wy" && (forceRefresh || !wyAlbumsLoaded)) {
      void loadWyNewAlbumsAsync(forceRefresh);
    }
    await nextTick();
    if (scrollContainerRef.value) {
      scrollContainerRef.value.scrollTop = 0;
    }
  } catch (error) {
    if (generation !== loadGeneration || activeSource.value !== source) return;
    hubError.value = getUserErrorMessage(error) || "排行榜加载失败，请稍后重试";
    window.$message?.error?.(hubError.value);
  } finally {
    if (generation === loadGeneration) {
      hubLoading.value = false;
    }
  }
}

async function loadWyNewAlbumsAsync(forceRefresh = false) {
  try {
    wyAlbumsCatalog.value = await getWyNewAlbumsCatalog(forceRefresh);
    wyAlbumsLoaded = true;
  } catch {
    // 异步次要区块失败不阻塞主榜展示
  }
}

async function loadKgNewSongs(tab: KgNewSongTab, forceRefresh = false) {
  const generation = ++kgSongGeneration;
  kgNewSongsLoading.value = true;
  try {
    const tracks = await getKgNewSongs({ tab, page: 1, pageSize: 12, forceRefresh });
    if (generation !== kgSongGeneration) return;
    kgNewSongsMap.value = {
      ...kgNewSongsMap.value,
      [tab]: tracks,
    };
  } catch (error) {
    if (generation !== kgSongGeneration) return;
    window.$message?.error?.(getUserErrorMessage(error) || "新歌速递加载失败");
  } finally {
    if (generation === kgSongGeneration) {
      kgNewSongsLoading.value = false;
    }
  }
}

function switchSource(source: RankingSource) {
  if (activeSource.value === source) return;
  unlockAnchorScroll();
  activeSource.value = source;
  sectionRefs.clear();
  anchorPillRefs.clear();
  void loadHub(source, false);
}

function switchKgNewSongTab(tab: KgNewSongTab) {
  if (activeKgLang.value === tab) return;
  activeKgLang.value = tab;
  if (!kgNewSongsMap.value[tab]) {
    void loadKgNewSongs(tab);
  }
}

function handleRefresh() {
  if (activeSource.value === "kg") {
    kgNewSongsMap.value = {};
  }
  void loadHub(activeSource.value, true);
}

function openRankingDetail(item: RankingSummaryItem) {
  const query: Record<string, string> = {
    source: item.source,
    id: String(item.id),
    name: item.name,
  };
  if (item.secondaryId !== undefined && item.secondaryId !== null) {
    query.secondaryId = String(item.secondaryId);
  }
  if (item.updateText) query.updateText = item.updateText;
  if (item.updateCycleSec && item.updateCycleSec > 0) {
    query.updateCycleSec = String(item.updateCycleSec);
  }
  if (item.playCountText) query.playCountText = item.playCountText;
  if (item.coverUrl) query.coverUrl = item.coverUrl;
  if (item.supportsVol) query.supportsVol = "1";
  if (item.intro) query.intro = item.intro;
  void router.push({ path: "/ranking/detail", query });
}

async function playRankingQuick(item: RankingSummaryItem) {
  try {
    const detail = await getRankingDetail({
      source: item.source,
      id: String(item.id),
      secondaryId: item.secondaryId,
      page: 1,
      pageSize: 50,
      updateText: item.updateText,
      updateCycleSec: item.updateCycleSec,
    });
    const songs = (detail.tracks ?? []).map((t) => toRaw(t.song)).filter(Boolean);
    if (!songs.length) {
      window.$message?.info?.("该榜单暂无可播放曲目");
      return;
    }
    await playbackCommands.playAll(songs);
  } catch (error) {
    window.$message?.error?.(getUserErrorMessage(error) || "播放榜单失败");
  }
}

function playKgNewSong(song: Song) {
  const list = filteredKgNewSongs.value.map((t) => toRaw(t.song));
  void playbackCommands.playSongFromList(list, toRaw(song));
}

function isCollected(song: Song): boolean {
  return collectStore.containsSong(toRaw(song));
}

function toggleCollect(song: Song) {
  void collectStore.collectSong(toRaw(song));
}

async function openArtistModal() {
  artistModalVisible.value = true;
  if (artistList.value.length) return;
  artistLoading.value = true;
  try {
    artistList.value = await getWyRankingArtists();
  } catch (error) {
    window.$message?.error?.(getUserErrorMessage(error) || "歌手榜加载失败");
  } finally {
    artistLoading.value = false;
  }
}

function handleSelectArtist(artist: RankingArtistItem) {
  void router.push(`/artist/wy/${encodeURIComponent(artist.id)}`);
}

function openWyNewSongsDetail() {
  void router.push({
    path: "/ranking/detail",
    query: {
      source: "wy",
      mode: "wy-new-songs",
      name: "新歌速递",
    },
  });
}

function openWyAlbum(album: RankingNewAlbumItem) {
  void router.push(`/album/wy/${encodeURIComponent(album.id)}`);
}

function openWyNewAlbumsPage() {
  void router.push("/ranking/albums");
}

onMounted(() => {
  void loadHub(activeSource.value, false);
});

onBeforeUnmount(() => {
  unlockAnchorScroll();
});
</script>

<style scoped lang="scss">
.ranking-page {
  display: flex;
  flex-direction: column;
  width: 100%;
  height: 100%;
  min-height: 0;
  min-width: 0;
  overflow: hidden;
}

.ranking-header {
  flex: 0 0 auto;
  display: flex;
  align-items: center;
  justify-content: space-between;
  flex-wrap: wrap;
  gap: 12px;
  padding: 2px 2px 12px;
}

.ranking-header-left {
  display: flex;
  align-items: center;
  gap: 16px;
  min-width: 0;
}

.ranking-title {
  margin: 0;
  font-size: 24px;
  font-weight: 700;
  line-height: 1.2;
  color: var(--text-primary);
  white-space: nowrap;
}

.source-switcher {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  padding: 4px;
  border-radius: var(--radius-pill);
  border: 1px solid var(--border-subtle);
  background: var(--surface-card);
}

.source-tab-btn {
  min-width: 52px;
  height: 30px;
  padding: 0 14px;
  border: none;
  border-radius: var(--radius-pill);
  background: transparent;
  color: var(--text-secondary);
  font-size: 13px;
  font-weight: 600;
  letter-spacing: 0.04em;
  cursor: pointer;
  transition:
    background-color 0.18s ease,
    color 0.18s ease,
    box-shadow 0.18s ease;

  &:hover:not(.is-active) {
    color: var(--text-primary);
    background: var(--surface-control-hover);
  }

  &.is-active {
    background: var(--color-primary);
    color: var(--text-on-accent);
    box-shadow: var(--shadow-elevated);
  }
}

.ranking-header-right {
  display: flex;
  align-items: center;
  gap: 10px;
}

.ranking-filter-input {
  width: 210px;
}

.refresh-btn {
  border-radius: var(--radius-pill);
}

.anchor-pill-bar {
  flex: 0 0 auto;
  display: flex;
  align-items: center;
  gap: 8px;
  padding: 0 2px 12px;
  overflow-x: auto;
  scrollbar-width: none;

  &::-webkit-scrollbar {
    display: none;
  }
}

.anchor-pill {
  flex: 0 0 auto;
  display: inline-flex;
  align-items: center;
  gap: 7px;
  height: 32px;
  padding: 0 14px;
  border-radius: var(--radius-pill);
  border: 1px solid var(--border-subtle);
  background: var(--surface-card);
  color: var(--text-secondary);
  font-size: 13px;
  font-weight: 500;
  cursor: pointer;
  white-space: nowrap;
  transition:
    background-color 0.18s ease,
    border-color 0.18s ease,
    color 0.18s ease;

  &:hover {
    background: var(--surface-control-hover);
    color: var(--text-primary);
  }

  &.is-active {
    background: var(--surface-row-playing);
    border-color: var(--border-row-playing);
    color: var(--text-accent);
    font-weight: 600;
  }
}

.anchor-dot {
  width: 7px;
  height: 7px;
  border-radius: 50%;
  flex: 0 0 7px;
}

.anchor-label {
  line-height: 1;
}

.ranking-scroll {
  flex: 1;
  min-height: 0;
  overflow-y: auto;
  overflow-x: hidden;
  padding: 4px 2px 12px;
  display: flex;
  flex-direction: column;
  gap: 28px;
}

.ranking-section {
  display: flex;
  flex-direction: column;
  gap: 14px;
  min-width: 0;
}

.section-head {
  display: flex;
  align-items: center;
  gap: 9px;
  min-width: 0;
}

.section-head-between {
  justify-content: space-between;
  flex-wrap: wrap;
}

.section-head-left {
  display: flex;
  align-items: center;
  gap: 9px;
}

.section-dot {
  width: 8px;
  height: 8px;
  border-radius: 50%;
  flex: 0 0 8px;
}

.section-title {
  margin: 0;
  font-size: 18px;
  font-weight: 700;
  line-height: 1.25;
  color: var(--text-primary);
}

.section-count {
  font-size: 12px;
  font-weight: 600;
  color: var(--text-tertiary);
  padding: 1px 8px;
  border-radius: var(--radius-pill);
  background: var(--surface-card);
  border: 1px solid var(--border-subtle);
}

.wide-grid {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 16px;
  min-width: 0;
}

@media (max-width: 960px) {
  .wide-grid {
    grid-template-columns: minmax(0, 1fr);
  }
}

.ranking-skeleton-wrap {
  display: flex;
  flex-direction: column;
  gap: 24px;
}

.wide-skeleton-card {
  display: flex;
  flex-direction: column;
  gap: 14px;
  padding: 16px 18px;
  border-radius: var(--radius-control);
  border: 1px solid var(--border-subtle);
  background: var(--surface-card);
}

.wide-skeleton-body {
  display: flex;
  align-items: center;
  gap: 18px;
}

.wide-skeleton-lines {
  flex: 1;
  display: flex;
  flex-direction: column;
  gap: 10px;
}

.square-skeleton-grid {
  display: grid;
  grid-template-columns: repeat(auto-fill, minmax(156px, 1fr));
  gap: 16px;
}

.square-skeleton-item {
  display: flex;
  flex-direction: column;
  gap: 8px;
}

.ranking-state-box {
  padding: 64px 0;
  display: flex;
  align-items: center;
  justify-content: center;
}

/* WY 衍生区 */
.wy-derived-grid {
  display: grid;
  grid-template-columns: 280px minmax(0, 1fr);
  gap: 16px;
  min-width: 0;
}

@media (max-width: 980px) {
  .wy-derived-grid {
    grid-template-columns: minmax(0, 1fr);
  }
}

.wy-entry-col {
  display: flex;
  flex-direction: column;
  gap: 12px;
}

.wy-entry-card {
  display: flex;
  align-items: center;
  gap: 14px;
  padding: 16px;
  border-radius: var(--radius-control);
  border: 1px solid var(--border-subtle);
  background: var(--surface-card);
  color: var(--text-primary);
  text-align: left;
  cursor: pointer;
  transition:
    background-color 0.18s ease,
    border-color 0.18s ease,
    transform 0.18s ease;

  &:hover {
    background: var(--surface-elevated);
    border-color: var(--border-strong);
    transform: translateY(-1px);

    .wy-entry-arrow {
      color: var(--text-accent);
      transform: translateX(2px);
    }
  }
}

.wy-entry-icon-wrap {
  flex: 0 0 46px;
  width: 46px;
  height: 46px;
  border-radius: var(--radius-control);
  display: flex;
  align-items: center;
  justify-content: center;
  background: var(--surface-row-playing);
  color: var(--text-accent);
}

.wy-entry-meta {
  flex: 1;
  min-width: 0;
  display: flex;
  flex-direction: column;
  gap: 4px;
}

.wy-entry-title {
  font-size: 15px;
  font-weight: 700;
  line-height: 1.25;
  color: var(--text-primary);
}

.wy-entry-desc {
  font-size: 12px;
  line-height: 1.3;
  color: var(--text-secondary);
}

.wy-entry-arrow {
  flex: 0 0 auto;
  color: var(--text-tertiary);
  transition: color 0.18s ease, transform 0.18s ease;
}

.wy-albums-col {
  min-width: 0;
  display: flex;
  flex-direction: column;
  gap: 10px;
}

.wy-albums-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
}

.wy-albums-title-wrap {
  display: inline-flex;
  align-items: baseline;
  gap: 8px;
  min-width: 0;
}

.wy-albums-title {
  font-size: 14px;
  font-weight: 700;
  color: var(--text-primary);
}

.wy-albums-count {
  font-size: 12px;
  color: var(--text-tertiary);
}

.wy-albums-more-btn {
  display: inline-flex;
  align-items: center;
  gap: 2px;
  height: 28px;
  padding: 0 10px 0 12px;
  border-radius: var(--radius-pill);
  border: 1px solid var(--border-subtle);
  background: var(--surface-card);
  color: var(--text-secondary);
  font-size: 12px;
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
}

.wy-album-grid {
  display: grid;
  grid-template-columns: repeat(auto-fill, minmax(136px, 1fr));
  gap: 14px;
}

.wy-album-card {
  display: flex;
  flex-direction: column;
  gap: 6px;
  min-width: 0;
  cursor: pointer;
  border-radius: var(--radius-control);
  transition: transform 0.2s ease;

  &:hover {
    transform: translateY(-2px);
  }
}

.wy-album-cover-wrap {
  width: 100%;
  aspect-ratio: 1 / 1;
  overflow: hidden;
  border-radius: var(--radius-control);
  border: 1px solid var(--border-subtle);
  background: var(--surface-card);
}

.wy-album-cover {
  width: 100%;
  height: 100%;
  display: block;
  object-fit: cover;
}

.wy-album-cover-fallback {
  width: 100%;
  height: 100%;
  display: flex;
  align-items: center;
  justify-content: center;
  color: var(--text-tertiary);
}

.wy-album-name {
  font-size: 13px;
  font-weight: 600;
  line-height: 1.3;
  color: var(--text-primary);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.wy-album-artist {
  font-size: 12px;
  line-height: 1.25;
  color: var(--text-tertiary);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

/* KG 新歌速递 */
.kg-lang-tabs {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  flex-wrap: wrap;
}

.kg-lang-pill {
  height: 28px;
  padding: 0 12px;
  border-radius: var(--radius-pill);
  border: 1px solid var(--border-subtle);
  background: var(--surface-card);
  color: var(--text-secondary);
  font-size: 12px;
  font-weight: 500;
  cursor: pointer;
  transition:
    background-color 0.18s ease,
    border-color 0.18s ease,
    color 0.18s ease;

  &:hover {
    background: var(--surface-control-hover);
    color: var(--text-primary);
  }

  &.is-active {
    background: var(--surface-row-playing);
    border-color: var(--border-row-playing);
    color: var(--text-accent);
    font-weight: 600;
  }
}

.kg-songs-loading,
.kg-songs-grid {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 10px 14px;
}

@media (max-width: 900px) {
  .kg-songs-loading,
  .kg-songs-grid {
    grid-template-columns: minmax(0, 1fr);
  }
}

.kg-song-skeleton {
  display: flex;
  align-items: center;
  gap: 12px;
  padding: 10px 12px;
  border-radius: var(--radius-control);
  border: 1px solid var(--border-subtle);
  background: var(--surface-card);
}

.kg-song-skeleton-lines {
  flex: 1;
  display: flex;
  flex-direction: column;
  gap: 6px;
}

.kg-song-row {
  display: flex;
  align-items: center;
  gap: 12px;
  min-width: 0;
  padding: 9px 12px;
  border-radius: var(--radius-control);
  border: 1px solid var(--border-subtle);
  background: var(--surface-card);
  cursor: pointer;
  transition:
    background-color 0.18s ease,
    border-color 0.18s ease;

  &:hover {
    background: var(--surface-row-hover);
    border-color: var(--border-strong);
  }
}

.kg-song-index {
  flex: 0 0 22px;
  font-size: 13px;
  font-weight: 700;
  font-variant-numeric: tabular-nums;
  text-align: center;
  color: var(--text-tertiary);

  &.is-top {
    color: var(--text-accent);
  }
}

.kg-song-cover-wrap {
  flex: 0 0 42px;
  width: 42px;
  height: 42px;
  overflow: hidden;
  border-radius: var(--radius-control);
  background: var(--surface-control-hover);
}

.kg-song-cover {
  width: 100%;
  height: 100%;
  display: block;
  object-fit: cover;
}

.kg-song-cover-fallback {
  width: 100%;
  height: 100%;
  display: flex;
  align-items: center;
  justify-content: center;
  color: var(--text-tertiary);
}

.kg-song-meta {
  flex: 1;
  min-width: 0;
  display: flex;
  flex-direction: column;
  gap: 2px;
}

.kg-song-name {
  font-size: 14px;
  font-weight: 600;
  line-height: 1.3;
  color: var(--text-primary);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.kg-song-artist {
  font-size: 12px;
  line-height: 1.25;
  color: var(--text-secondary);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.kg-song-actions {
  flex: 0 0 auto;
  display: inline-flex;
  align-items: center;
  gap: 4px;
}

.icon-action-btn {
  width: 30px;
  height: 30px;
  border: none;
  border-radius: 50%;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  background: transparent;
  color: var(--text-secondary);
  cursor: pointer;
  transition:
    background-color 0.18s ease,
    color 0.18s ease;

  &:hover {
    background: var(--surface-control-hover);
    color: var(--text-primary);
  }

  &.is-fav {
    color: #ff5d6c;
  }
}

.kg-songs-empty {
  padding: 28px 0;
}
</style>
