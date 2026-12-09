<template>
  <div class="artist-profile-page">
    <!-- Hero 头部区：无背景卡片直接平铺（对齐歌单详情），向下滚动时头像缩小与名字同行 -->
    <div class="artist-hero" :class="{ collapsed: isHeaderCollapsed }">
      <img
        class="hero-avatar"
        :src="heroAvatarUrl || defaultArtistImg"
        :alt="displayName"
        @error="handleAvatarError"
      />
      <div class="hero-main">
        <div class="hero-title-row">
          <h1 class="hero-name">{{ displayName || "加载中..." }}</h1>
          <span
            v-if="currentSource"
            class="source-badge"
            :style="{
              color: getSourceTagColor(currentSource),
              borderColor: getSourceTagColor(currentSource),
            }"
          >
            {{ getSourceTagLabel(currentSource) }}
          </span>
          <div class="hero-inline-actions">
            <n-button
              type="primary"
              size="small"
              round
              :disabled="!canPlayHot"
              :loading="playingHot"
              @click="handlePlayHot"
            >
              <template #icon><n-icon :component="Play" :size="14" /></template>
              播放热门
            </n-button>
            <n-button
              size="small"
              round
              secondary
              :disabled="!currentRef"
              @click="handleToggleFavorite"
            >
              <template #icon>
                <n-icon
                  :component="Heart"
                  :size="14"
                  :style="{
                    color: isFavorited ? '#ff5d6c' : 'var(--text-secondary)',
                    fill: isFavorited ? '#ff5d6c' : 'none',
                  }"
                />
              </template>
              {{ isFavorited ? "已收藏" : "收藏" }}
            </n-button>
          </div>
        </div>
        <div v-show="!isHeaderCollapsed && statsLine" class="hero-stats">{{ statsLine }}</div>
      </div>
      <div class="hero-tools">
        <BatchSegmentedActions
          aria-label="歌手页操作"
          :actions="heroToolbarActions"
          @action="handleHeroToolbarAction"
          @dropdown-select="handleHeroDropdownSelect"
        />
      </div>
    </div>

    <!-- 3 栏固定导航 + 页内筛选 -->
    <div class="artist-tabs-bar" :class="{ collapsed: isHeaderCollapsed }">
      <div class="tabs-left">
        <button
          type="button"
          class="artist-tab-btn"
          :class="{ active: activeTab === 'songs' }"
          @click="selectTab('songs')"
        >
          歌曲
          <span v-if="tabSongCountText" class="tab-count">{{ tabSongCountText }}</span>
        </button>
        <button
          type="button"
          class="artist-tab-btn"
          :class="{ active: activeTab === 'albums' }"
          @click="selectTab('albums')"
        >
          专辑
          <span v-if="tabAlbumCountText" class="tab-count">{{ tabAlbumCountText }}</span>
        </button>
        <button
          type="button"
          class="artist-tab-btn"
          :class="{ active: activeTab === 'biography' }"
          @click="selectTab('biography')"
        >
          百科
        </button>
      </div>
      <div v-if="activeTab !== 'biography'" class="tabs-right">
        <ExpandableSearchInput
          v-model:value="filterKeyword"
          :placeholder="activeTab === 'albums' ? '筛选已加载专辑' : '筛选已加载歌曲'"
        />
      </div>
    </div>

    <!-- 内容区 -->
    <div class="artist-body" @wheel.passive="handleScrollableContentWheel">
      <Transition :name="tabTransitionName" mode="out-in">
        <!-- 歌曲 Tab -->
        <div v-if="activeTab === 'songs'" key="songs" class="songs-panel">
        <div class="songs-toolbar batch-operation-toolbar">
          <div class="songs-toolbar-left">
            <BatchSegmentedActions
              v-show="!isBatchMode"
              data-batch-trigger
              always-show-label
              aria-label="歌手歌曲操作"
              :actions="songDefaultActions"
              @action="handleSongToolbarAction"
            />
            <div ref="batchToolbarTarget" v-show="isBatchMode" class="artist-batch-target" />
            <div v-show="!isBatchMode" class="sort-pills">
              <button
                type="button"
                class="pill-chip"
                :class="{ active: currentSort === 'hot' }"
                @click="selectSort('hot')"
              >
                热门
              </button>
              <button
                type="button"
                class="pill-chip"
                :class="{ active: currentSort === 'latest' }"
                @click="selectSort('latest')"
              >
                最新
              </button>
            </div>
            <div
              v-if="!isBatchMode && currentSource === 'qq' && availableRoles.length > 1"
              class="role-pills"
            >
              <button
                v-for="role in availableRoles"
                :key="role"
                type="button"
                class="pill-chip"
                :class="{ active: currentRole === role }"
                @click="selectRole(role)"
              >
                {{ ARTIST_ROLE_META[role].label }}
              </button>
            </div>
          </div>
        </div>

        <div class="songs-list-wrap">
          <SongList
            v-if="songsSection.items.length || songsSection.loading"
            ref="songListRef"
            batch-external
            :batch-toolbar-target="batchToolbarTarget"
            batch-enabled
            batch-context="songs"
            :songs="songsSection.items"
            :loading="songsSection.loading && !songsSection.items.length"
            :search-key="filterKeyword"
            :has-more="songsSection.hasMore"
            show-header
            show-footer
            @batch-mode-change="isBatchMode = $event"
            @scroll="handleScrollableContentScroll"
            @scroll-to-top="handleScrollableContentTop"
            @scroll-to-bottom="loadMoreSongs"
          />
          <div v-else-if="songsSection.error" class="state-box">
            <n-empty :description="songsSection.error">
              <template #extra>
                <n-button size="small" round @click="loadSongs(true)">重试</n-button>
              </template>
            </n-empty>
          </div>
          <n-empty v-else class="state-box" description="暂无歌曲" />
        </div>
      </div>

      <!-- 专辑 Tab -->
        <div
          v-else-if="activeTab === 'albums'"
          key="albums"
          ref="albumsScrollRef"
          class="albums-panel"
          @scroll.passive="handleAlbumsPanelScroll"
        >
        <div v-if="albumsSection.loading && !albumsSection.items.length" class="album-grid">
          <div v-for="i in 8" :key="i" class="album-skeleton-card">
            <n-skeleton height="168px" style="border-radius: var(--radius-control)" />
            <n-skeleton text style="margin-top: 8px" />
            <n-skeleton text width="60%" />
          </div>
        </div>
        <template v-else-if="filteredAlbums.length">
          <div class="album-grid">
            <button
              v-for="album in filteredAlbums"
              :key="`${album.source}:${album.id}`"
              type="button"
              class="album-card"
              @click="openAlbum(album)"
            >
              <div class="album-cover-wrap">
                <img
                  class="album-cover"
                  :src="resolveArtistImageUrl(album.coverUrl, 480) || defaultAlbumImg"
                  :alt="album.title"
                  loading="lazy"
                  @error="handleAlbumCoverError"
                />
                <span v-if="album.trackCount && album.trackCount > 0" class="album-count-badge">
                  {{ album.trackCount }} 首
                </span>
              </div>
              <div class="album-title" :title="album.title">{{ album.title }}</div>
              <div v-if="album.releaseDate" class="album-date">{{ album.releaseDate }}</div>
            </button>
          </div>
          <div v-if="albumsSection.hasMore && !filterKeyword" class="load-more-row">
            <n-button
              size="small"
              round
              secondary
              :loading="albumsSection.loading"
              @click="loadMoreAlbums"
            >
              加载更多专辑
            </n-button>
          </div>
          <ListEndState v-else-if="!albumsSection.hasMore" compact />
        </template>
        <div v-else-if="albumsSection.error" class="state-box">
          <n-empty :description="albumsSection.error">
            <template #extra>
              <n-button size="small" round @click="loadAlbums(true)">重试</n-button>
            </template>
          </n-empty>
        </div>
        <n-empty
          v-else
          class="state-box"
          :description="filterKeyword ? '没有匹配的已加载专辑' : '暂无专辑'"
        />
      </div>

      <!-- 百科 Tab -->
      <div v-show="activeTab === 'biography'" class="bio-panel" @scroll.passive="handleScrollableContentScroll">
        <div v-if="bioLoading && !biography" class="bio-skeleton">
          <n-skeleton text :repeat="5" />
        </div>
        <div v-else-if="bioError && !biography" class="state-box">
          <n-empty :description="bioError">
            <template #extra>
              <n-button size="small" round @click="loadBiography(true)">重试</n-button>
            </template>
          </n-empty>
        </div>
        <div v-else-if="biography && hasBiographyContent" class="bio-content">
          <div v-if="biography.attributes.length" class="bio-section">
            <h3 class="bio-heading">基本档案</h3>
            <div class="bio-attrs">
              <div
                v-for="attr in biography.attributes"
                :key="attr.label"
                class="bio-attr-item"
              >
                <span class="bio-attr-label">{{ attr.label }}</span>
                <span class="bio-attr-value">{{ attr.value }}</span>
              </div>
            </div>
          </div>

          <div v-if="biography.summary" class="bio-section">
            <h3 class="bio-heading">歌手简介</h3>
            <p class="bio-summary" :class="{ clamped: !introExpanded }">
              {{ biography.summary }}
            </p>
            <button
              v-if="biography.summary.length > 140"
              type="button"
              class="bio-toggle-btn"
              @click="introExpanded = !introExpanded"
            >
              {{ introExpanded ? "收起" : "展开" }}
            </button>
          </div>

          <div
            v-for="(sec, idx) in biography.sections"
            :key="`${sec.title || 'sec'}-${idx}`"
            class="bio-section"
          >
            <h3 v-if="sec.title" class="bio-heading">{{ sec.title }}</h3>
            <p class="bio-text">{{ sec.text }}</p>
          </div>

          <div v-if="showHonours && biography.honours.length" class="bio-section">
            <h3 class="bio-heading">荣誉记录</h3>
            <div class="honour-list">
              <div
                v-for="honour in biography.honours"
                :key="honour"
                class="honour-item"
              >
                <Award :size="15" class="honour-icon" />
                <span class="honour-title">{{ honour }}</span>
              </div>
            </div>
          </div>

          <div v-if="showSimilar && biography.similarArtists.length" class="bio-section">
            <h3 class="bio-heading">相似歌手</h3>
            <div class="similar-grid">
              <button
                v-for="sim in biography.similarArtists"
                :key="`${sim.ref.source}:${sim.ref.id}`"
                type="button"
                class="similar-card"
                @click="openSimilarArtist(sim.ref)"
              >
                <img
                  class="similar-avatar"
                  :src="resolveArtistImageUrl(sim.ref.avatarUrl, 240) || defaultArtistImg"
                  :alt="sim.ref.name"
                  loading="lazy"
                  @error="handleAvatarError"
                />
                <span class="similar-name">{{ sim.ref.name }}</span>
              </button>
            </div>
          </div>
        </div>
        <n-empty v-else class="state-box" description="暂无百科信息" />
        </div>
      </Transition>
    </div>
  </div>
</template>

<script setup lang="ts">
import { computed, defineComponent, h, reactive, ref, watch } from "vue";
import { useRoute, useRouter } from "vue-router";
import { NButton, NEmpty, NIcon, NSkeleton, NTag, type DropdownOption } from "naive-ui";
import { Award, Heart, Play, RefreshCw, SquarePen, Users } from "lucide-vue-next";
import defaultArtistImg from "@/assets/images/artist.jpg";
import defaultAlbumImg from "@/assets/images/album.jpg";
import ExpandableSearchInput from "@/components/common/ExpandableSearchInput.vue";
import ListEndState from "@/components/common/ListEndState.vue";
import SongList from "@/components/list/SongList.vue";
import BatchSegmentedActions, {
  type SegmentedActionItem,
} from "@/components/batch/BatchSegmentedActions.vue";
import { useBatchToolbarMorph } from "@/composables/useBatchToolbarMorph";
import { useCollapsiblePageHeader } from "@/composables/useCollapsiblePageHeader";
import {
  formatArtistCount,
  formatArtistStats,
  getStashedArtistCandidates,
  getStashedArtistPreview,
  navigateToAlbum,
  navigateToArtist,
  openArtistPicker,
  resolveArtistImageUrl,
} from "@/composables/useArtistNavigation";
import {
  ARTIST_ROLE_META,
  ARTIST_SOURCES,
  artistKey,
  isArtistSource,
  type ArtistAlbum,
  type ArtistBiography,
  type ArtistDetail,
  type ArtistRef,
  type ArtistRole,
  type ArtistSongSort,
  type ArtistSource,
  type ArtistSummary,
} from "@/types/artist";
import type { Song } from "@/types/song";
import {
  getArtistAlbums,
  getArtistAvailableRoles,
  getArtistBiography,
  getArtistDetail,
  getArtistSongs,
  switchArtistSource,
} from "@/utils/api/artistAPI";
import {
  getSourceTagColor,
  getSourceTagLabel,
} from "@/musicQuality/musicSourceRuntime";
import { useFavoriteArtistsStore, useRuntimeConfigStore } from "@/store";
import { useThemeStore } from "@/store/theme";
import { getPageTransitionMeta } from "@/theme/pageTransitionOptions";
import { usePlaybackCommands } from "@/listenTogether/playbackCommands";
import { getUserErrorMessage } from "@/utils/userErrorMessage";

defineOptions({ name: "ArtistProfileView" });

type ArtistTab = "songs" | "albums" | "biography";

type PagedState<T> = {
  items: T[];
  total: number | null;
  nextKey: string | null;
  hasMore: boolean;
  initialized: boolean;
  loading: boolean;
  error: string | null;
};

function createEmptySection<T>(): PagedState<T> {
  return {
    items: [],
    total: null,
    nextKey: null,
    hasMore: false,
    initialized: false,
    loading: false,
    error: null,
  };
}

const route = useRoute();
const router = useRouter();
const runtimeConfig = useRuntimeConfigStore();
const favoriteArtistsStore = useFavoriteArtistsStore();
const themeStore = useThemeStore();
const tabTransitionName = computed(
  () => getPageTransitionMeta(themeStore.pageTransition).transitionName || undefined,
);
const playbackCommands = usePlaybackCommands();

const currentSource = ref<ArtistSource>("kg");
const currentArtistId = ref("");
const currentRef = ref<ArtistRef | null>(null);
const detail = ref<ArtistDetail | null>(null);
const detailLoading = ref(false);
const switchingSource = ref(false);
const playingHot = ref(false);
const homonymCandidates = ref<ArtistSummary[]>([]);

const activeTab = ref<ArtistTab>("songs");
const filterKeyword = ref("");
const currentRole = ref<ArtistRole>("sing");
const currentSort = ref<ArtistSongSort>("hot");
const availableRoles = ref<ArtistRole[]>(["sing"]);

const songsSection = reactive<PagedState<Song>>(createEmptySection<Song>());
const albumsSection = reactive<PagedState<ArtistAlbum>>(createEmptySection<ArtistAlbum>());
const biography = ref<ArtistBiography | null>(null);
const bioLoading = ref(false);
const bioError = ref<string | null>(null);
const introExpanded = ref(false);

const songListRef = ref<InstanceType<typeof SongList> | null>(null);
const albumsScrollRef = ref<HTMLElement | null>(null);
const batchToolbarTarget = ref<HTMLElement | null>(null);
const isBatchMode = ref(false);
const batchMorph = useBatchToolbarMorph(isBatchMode, batchToolbarTarget);

const {
  isHeaderCollapsed,
  expandHeader,
  handleScrollableContentScroll,
  handleScrollableContentTop,
  handleScrollableContentWheel,
} = useCollapsiblePageHeader();

let pageGeneration = 0;
let songsRequestSeq = 0;
let albumsRequestSeq = 0;
let bioRequestSeq = 0;
let switchRequestSeq = 0;

const CurrentSourceBadgeIcon = defineComponent({
  name: "CurrentSourceBadgeIcon",
  setup() {
    return () => {
      const source = currentSource.value;
      const color = getSourceTagColor(source);
      return h(
        "span",
        {
          style: `display:inline-flex;align-items:center;justify-content:center;width:auto;min-width:20px;height:18px;padding:0 4px;box-sizing:border-box;border-radius:4px;font-size:11px;font-weight:700;color:${color};border:1px solid ${color};line-height:1;`,
        },
        getSourceTagLabel(source),
      );
    };
  },
});

const sourceDropdownOptions = computed<DropdownOption[]>(() =>
  ARTIST_SOURCES.map((source) => {
    const color = getSourceTagColor(source);
    const trialLabel = runtimeConfig.trialLabel(source);
    return {
      key: source,
      disabled: !runtimeConfig.can(source, "search"),
      label: () =>
        h(
          "div",
          {
            style:
              "display:flex;align-items:center;justify-content:space-between;gap:10px;height:var(--n-option-height, 34px);min-width:52px;line-height:1;",
          },
          [
            h(
              "span",
              {
                style: `display:inline-flex;align-items:center;justify-content:center;min-width:24px;height:18px;padding:0 5px;box-sizing:border-box;border-radius:4px;font-size:11px;font-weight:700;color:${color};border:1px solid ${color};line-height:1;`,
              },
              getSourceTagLabel(source),
            ),
            trialLabel
              ? h(
                  NTag,
                  { size: "tiny", bordered: false, type: "warning", style: "flex-shrink:0;" },
                  { default: () => trialLabel },
                )
              : source === currentSource.value
                ? h(
                    "span",
                    {
                      style:
                        "display:inline-flex;align-items:center;font-size:12px;color:var(--text-accent);font-weight:700;line-height:1;",
                    },
                    "✓",
                  )
                : null,
          ],
        ),
    };
  }),
);

const heroToolbarActions = computed<SegmentedActionItem[]>(() => {
  const items: SegmentedActionItem[] = [
    {
      key: "source",
      label: "音源",
      icon: CurrentSourceBadgeIcon,
      loading: switchingSource.value,
      disabled: switchingSource.value,
      dropdownOptions: sourceDropdownOptions.value,
    },
  ];
  if (homonymCandidates.value.length > 1) {
    items.push({
      key: "homonym",
      label: "同名",
      icon: Users,
      disabled: switchingSource.value,
    });
  }
  items.push({
    key: "refresh",
    label: "刷新",
    icon: RefreshCw,
    loading: detailLoading.value,
    disabled: detailLoading.value,
  });
  return items;
});

function handleHeroToolbarAction(key: string) {
  if (key === "homonym") openHomonymSelector();
  else if (key === "refresh") refreshCurrentTab();
}

function handleHeroDropdownSelect(actionKey: string, optionKey: string) {
  if (actionKey === "source" && isArtistSource(optionKey)) {
    void handleSwitchSource(optionKey);
  }
}

const displayName = computed(
  () => detail.value?.summary.ref.name || currentRef.value?.name || "",
);

const heroAvatarUrl = computed(() =>
  resolveArtistImageUrl(
    detail.value?.summary.ref.avatarUrl || currentRef.value?.avatarUrl || detail.value?.coverUrl,
    480,
  ),
);

const statsLine = computed(() => {
  const baseStats = detail.value?.summary.stats;
  return formatArtistStats({
    fanCount: baseStats?.fanCount ?? null,
    songCount: baseStats?.songCount ?? (currentRole.value === "sing" ? songsSection.total : null),
    albumCount: baseStats?.albumCount ?? albumsSection.total,
  });
});

const tabSongCountText = computed(() => {
  const count = detail.value?.summary.stats.songCount ?? songsSection.total;
  return count && count > 0 ? formatArtistCount(count) : "";
});

const tabAlbumCountText = computed(() => {
  const count = detail.value?.summary.stats.albumCount ?? albumsSection.total;
  return count && count > 0 ? formatArtistCount(count) : "";
});

const isFavorited = computed(() =>
  currentRef.value
    ? favoriteArtistsStore.isFavorited(currentRef.value.source, currentRef.value.id)
    : false,
);

const canPlayHot = computed(() =>
  Boolean(currentRef.value && runtimeConfig.can(currentRef.value.source, "play")),
);

const showHonours = computed(() =>
  currentSource.value === "kg" || currentSource.value === "qq",
);

const showSimilar = computed(() =>
  currentSource.value === "wy" || currentSource.value === "qq",
);

const hasBiographyContent = computed(() => {
  const bio = biography.value;
  if (!bio) return false;
  return Boolean(
    bio.attributes.length ||
      bio.summary ||
      bio.sections.length ||
      (showHonours.value && bio.honours.length) ||
      (showSimilar.value && bio.similarArtists.length),
  );
});

const filteredAlbums = computed(() => {
  const q = filterKeyword.value.trim().toLowerCase();
  if (!q) return albumsSection.items;
  return albumsSection.items.filter((album) =>
    album.title.toLowerCase().includes(q),
  );
});

const songDefaultActions = computed<SegmentedActionItem[]>(() => [
  {
    key: "playAll",
    label: "播放全部",
    icon: Play,
    primary: true,
    disabled: !canPlayHot.value || !songsSection.items.length,
  },
  {
    key: "batch",
    label: "多选",
    icon: SquarePen,
    disabled: !songsSection.items.length,
  },
]);

function resetSection<T>(section: PagedState<T>) {
  section.items = [];
  section.total = null;
  section.nextKey = null;
  section.hasMore = false;
  section.initialized = false;
  section.loading = false;
  section.error = null;
}

function resetArtistState(source: ArtistSource, id: string) {
  pageGeneration++;
  songsRequestSeq++;
  albumsRequestSeq++;
  bioRequestSeq++;
  switchRequestSeq++;

  currentSource.value = source;
  currentArtistId.value = id;
  currentRef.value = getStashedArtistPreview(source, id) ?? { source, id, name: "" };
  homonymCandidates.value = getStashedArtistCandidates(source, id);
  detail.value = null;
  detailLoading.value = false;
  switchingSource.value = false;
  activeTab.value = "songs";
  filterKeyword.value = "";
  currentRole.value = "sing";
  currentSort.value = "hot";
  availableRoles.value = ["sing"];
  biography.value = null;
  bioLoading.value = false;
  bioError.value = null;
  introExpanded.value = false;
  batchMorph.reset();
  isBatchMode.value = false;
  songListRef.value?.exitBatch();
  expandHeader();
  resetSection(songsSection);
  resetSection(albumsSection);
}

async function loadArtistPage(source: ArtistSource, id: string) {
  resetArtistState(source, id);
  const gen = pageGeneration;
  void loadDetail(false, gen);
  void loadSongs(true, false, gen);
}

async function loadDetail(forceRefresh = false, gen = pageGeneration) {
  const source = currentSource.value;
  const artistId = currentArtistId.value;
  if (!artistId) return;
  detailLoading.value = true;
  try {
    const res = await getArtistDetail({ source, artistId, forceRefresh });
    if (gen !== pageGeneration) return;
    detail.value = res;
    currentRef.value = res.summary.ref;
    if (source === "qq") {
      void loadQqRoles(gen);
    }
  } catch (error) {
    if (gen !== pageGeneration) return;
    window.$message?.error?.(getUserErrorMessage(error));
  } finally {
    if (gen === pageGeneration) {
      detailLoading.value = false;
    }
  }
}

async function loadQqRoles(gen: number) {
  try {
    const roles = await getArtistAvailableRoles({
      source: "qq",
      artistId: currentArtistId.value,
    });
    if (gen !== pageGeneration) return;
    availableRoles.value = roles.length ? roles : ["sing"];
  } catch {
    // 探测角色失败保持默认演唱
  }
}

async function loadSongs(reset: boolean, forceRefresh = false, gen = pageGeneration) {
  if (!reset && (songsSection.loading || !songsSection.hasMore || !songsSection.nextKey)) {
    return;
  }
  const reqSeq = ++songsRequestSeq;
  const source = currentSource.value;
  const artistId = currentArtistId.value;
  const role = currentRole.value;
  const sort = currentSort.value;
  const cursor = reset ? null : songsSection.nextKey;

  songsSection.loading = true;
  songsSection.error = null;
  if (reset) {
    songsSection.items = [];
    songsSection.nextKey = null;
    songsSection.hasMore = false;
  }

  try {
    const page = await getArtistSongs({
      source,
      artistId,
      role,
      sort,
      nextKey: cursor,
      pageSize: 30,
      forceRefresh,
    });
    if (gen !== pageGeneration || reqSeq !== songsRequestSeq) return;

    const existing = reset ? [] : songsSection.items;
    const seen = new Set(existing.map((item) => `${item.source}:${item.id}`));
    const merged = [...existing];
    for (const item of page.items) {
      const k = `${item.source}:${item.id}`;
      if (!seen.has(k)) {
        seen.add(k);
        merged.push(item);
      }
    }
    const progressed = reset || (merged.length > existing.length && page.nextKey !== cursor);
    songsSection.items = merged;
    songsSection.total = page.total ?? songsSection.total;
    songsSection.hasMore = Boolean(page.hasMore && progressed);
    songsSection.nextKey = songsSection.hasMore ? page.nextKey : null;
    songsSection.initialized = true;
  } catch (error) {
    if (gen !== pageGeneration || reqSeq !== songsRequestSeq) return;
    songsSection.error = getUserErrorMessage(error);
    if (!reset) {
      window.$message?.error?.(songsSection.error);
    }
  } finally {
    if (gen === pageGeneration && reqSeq === songsRequestSeq) {
      songsSection.loading = false;
    }
  }
}

function loadMoreSongs() {
  if (filterKeyword.value.trim()) return;
  void loadSongs(false);
}

async function loadAlbums(reset: boolean, forceRefresh = false, gen = pageGeneration) {
  if (!reset && (albumsSection.loading || !albumsSection.hasMore || !albumsSection.nextKey)) {
    return;
  }
  const reqSeq = ++albumsRequestSeq;
  const source = currentSource.value;
  const artistId = currentArtistId.value;
  const cursor = reset ? null : albumsSection.nextKey;

  albumsSection.loading = true;
  albumsSection.error = null;
  if (reset) {
    albumsSection.items = [];
    albumsSection.nextKey = null;
    albumsSection.hasMore = false;
  }

  try {
    const page = await getArtistAlbums({
      source,
      artistId,
      nextKey: cursor,
      pageSize: 30,
      forceRefresh,
    });
    if (gen !== pageGeneration || reqSeq !== albumsRequestSeq) return;

    const existing = reset ? [] : albumsSection.items;
    const seen = new Set(existing.map((item) => `${item.source}:${item.id}`));
    const merged = [...existing];
    for (const item of page.items) {
      const k = `${item.source}:${item.id}`;
      if (!seen.has(k)) {
        seen.add(k);
        merged.push(item);
      }
    }
    const progressed = reset || (merged.length > existing.length && page.nextKey !== cursor);
    albumsSection.items = merged;
    albumsSection.total = page.total ?? albumsSection.total;
    albumsSection.hasMore = Boolean(page.hasMore && progressed);
    albumsSection.nextKey = albumsSection.hasMore ? page.nextKey : null;
    albumsSection.initialized = true;
  } catch (error) {
    if (gen !== pageGeneration || reqSeq !== albumsRequestSeq) return;
    albumsSection.error = getUserErrorMessage(error);
    if (!reset) {
      window.$message?.error?.(albumsSection.error);
    }
  } finally {
    if (gen === pageGeneration && reqSeq === albumsRequestSeq) {
      albumsSection.loading = false;
    }
  }
}

function loadMoreAlbums() {
  if (filterKeyword.value.trim()) return;
  void loadAlbums(false);
}

function handleAlbumsPanelScroll(event: Event) {
  handleScrollableContentScroll(event);
  handleAlbumsScroll();
}

function handleAlbumsScroll() {
  const el = albumsScrollRef.value;
  if (!el || filterKeyword.value.trim()) return;
  if (el.scrollTop + el.clientHeight >= el.scrollHeight - 120) {
    loadMoreAlbums();
  }
}

async function loadBiography(forceRefresh = false, gen = pageGeneration) {
  const reqSeq = ++bioRequestSeq;
  bioLoading.value = true;
  bioError.value = null;
  try {
    const bio = await getArtistBiography({
      source: currentSource.value,
      artistId: currentArtistId.value,
      forceRefresh,
    });
    if (gen !== pageGeneration || reqSeq !== bioRequestSeq) return;
    biography.value = bio;
  } catch (error) {
    if (gen !== pageGeneration || reqSeq !== bioRequestSeq) return;
    bioError.value = getUserErrorMessage(error);
  } finally {
    if (gen === pageGeneration && reqSeq === bioRequestSeq) {
      bioLoading.value = false;
    }
  }
}

function selectTab(tab: ArtistTab) {
  if (activeTab.value === tab) return;
  activeTab.value = tab;
  filterKeyword.value = "";
  expandHeader();
  if (tab !== "songs" && isBatchMode.value) {
    batchMorph.reset();
    songListRef.value?.exitBatch();
    isBatchMode.value = false;
  }
  if (tab === "songs" && !songsSection.initialized && !songsSection.loading) {
    void loadSongs(true);
  } else if (tab === "albums" && !albumsSection.initialized && !albumsSection.loading) {
    void loadAlbums(true);
  } else if (tab === "biography" && !biography.value && !bioLoading.value) {
    void loadBiography(false);
  }
}

function selectSort(sort: ArtistSongSort) {
  if (currentSort.value === sort) return;
  if (isBatchMode.value) {
    batchMorph.reset();
    songListRef.value?.exitBatch();
    isBatchMode.value = false;
  }
  currentSort.value = sort;
  void loadSongs(true);
}

function selectRole(role: ArtistRole) {
  if (currentRole.value === role) return;
  if (isBatchMode.value) {
    batchMorph.reset();
    songListRef.value?.exitBatch();
    isBatchMode.value = false;
  }
  currentRole.value = role;
  void loadSongs(true);
}

function refreshCurrentTab() {
  void loadDetail(true);
  if (activeTab.value === "songs") void loadSongs(true, true);
  else if (activeTab.value === "albums") void loadAlbums(true, true);
  else void loadBiography(true);
}

function handleSongToolbarAction(key: string, event: MouseEvent) {
  if (key === "playAll") {
    if (!songsSection.items.length) return;
    void playbackCommands.playAll(songsSection.items);
  } else if (key === "batch") {
    batchMorph.captureOrigin(event);
    void songListRef.value?.enterBatch();
  }
}

async function handlePlayHot() {
  if (!currentRef.value || !canPlayHot.value || playingHot.value) return;
  if (currentRole.value === "sing" && currentSort.value === "hot" && songsSection.items.length) {
    await playbackCommands.playAll(songsSection.items);
    return;
  }
  playingHot.value = true;
  try {
    const page = await getArtistSongs({
      source: currentRef.value.source,
      artistId: currentRef.value.id,
      role: "sing",
      sort: "hot",
      pageSize: 30,
    });
    if (!page.items.length) {
      window.$message?.warning?.("暂无可播放的热门歌曲");
      return;
    }
    await playbackCommands.playAll(page.items);
  } catch (error) {
    window.$message?.error?.(getUserErrorMessage(error));
  } finally {
    playingHot.value = false;
  }
}

async function handleToggleFavorite() {
  const refItem = detail.value?.summary.ref ?? currentRef.value;
  if (!refItem || !refItem.name) return;
  await favoriteArtistsStore.toggleFavorite(refItem);
}

async function handleSwitchSource(target: ArtistSource) {
  if (target === currentSource.value || switchingSource.value) return;
  if (!runtimeConfig.can(target, "search")) {
    window.$message?.warning?.("目标音源已停用");
    return;
  }
  const name = displayName.value.trim();
  if (!name) return;

  const gen = pageGeneration;
  const reqSeq = ++switchRequestSeq;
  switchingSource.value = true;
  try {
    const result = await switchArtistSource({
      targetSource: target,
      artistName: name,
    });
    if (gen !== pageGeneration || reqSeq !== switchRequestSeq) return;
    if (!result.matched || !result.detail) {
      window.$message?.warning?.(
        result.reason === "source_disabled"
          ? "目标音源已停用"
          : `${getSourceTagLabel(target)} 未找到同名歌手「${name}」`,
      );
      return;
    }
    await navigateToArtist(router, result.detail.summary.ref, {
      candidates: result.candidates,
      closePlayer: false,
    });
  } catch (error) {
    if (gen !== pageGeneration || reqSeq !== switchRequestSeq) return;
    window.$message?.error?.(getUserErrorMessage(error));
  } finally {
    if (reqSeq === switchRequestSeq) {
      switchingSource.value = false;
    }
  }
}

function openHomonymSelector() {
  if (homonymCandidates.value.length <= 1 || !currentRef.value) return;
  openArtistPicker({
    title: "切换同名歌手",
    currentKey: artistKey(currentRef.value.source, currentRef.value.id),
    options: homonymCandidates.value.map((candidate) => ({
      ref: candidate.ref,
      subtitle: formatArtistStats(candidate.stats) || undefined,
    })),
    onSelect: (picked) => {
      if (currentRef.value && artistKey(picked.source, picked.id) === artistKey(currentRef.value.source, currentRef.value.id)) {
        return;
      }
      void navigateToArtist(router, picked, {
        candidates: homonymCandidates.value,
        closePlayer: false,
      });
    },
  });
}

function openAlbum(album: ArtistAlbum) {
  void navigateToAlbum(router, album);
}

function openSimilarArtist(refItem: ArtistRef) {
  void navigateToArtist(router, refItem, { closePlayer: false });
}

function handleAvatarError(event: Event) {
  const target = event.target as HTMLImageElement | null;
  if (target && target.src !== defaultArtistImg) {
    target.src = defaultArtistImg;
  }
}

function handleAlbumCoverError(event: Event) {
  const target = event.target as HTMLImageElement | null;
  if (target && target.src !== defaultAlbumImg) {
    target.src = defaultAlbumImg;
  }
}

watch(
  () => [route.name, route.params.source, route.params.id] as const,
  ([name, rawSource, rawId]) => {
    if (name !== "ArtistProfile") return;
    const source = String(rawSource ?? "").toLowerCase();
    const id = String(rawId ?? "").trim();
    if (!isArtistSource(source) || !id) {
      window.$message?.warning?.("无效的歌手地址");
      void router.replace("/");
      return;
    }
    void loadArtistPage(source, id);
  },
  { immediate: true },
);

watch(filterKeyword, () => {
  expandHeader();
});
</script>

<style scoped lang="scss">
.artist-profile-page {
  width: 100%;
  height: 100%;
  display: flex;
  flex-direction: column;
  color: var(--text-primary);
  min-height: 0;
}

.artist-hero {
  display: flex;
  align-items: center;
  gap: 20px;
  padding: 8px 0 14px;
  background: transparent;
  flex-shrink: 0;
  transition:
    padding 0.28s ease,
    gap 0.28s ease;

  &.collapsed {
    padding: 2px 0 10px;
    gap: 12px;

    .hero-avatar {
      width: 34px;
      height: 34px;
    }

    .hero-name {
      font-size: 20px;
    }
  }
}

.hero-tools {
  display: flex;
  align-items: center;
  gap: 8px;
  flex-shrink: 0;
}

.hero-avatar {
  width: 96px;
  height: 96px;
  border-radius: 50%;
  object-fit: cover;
  flex-shrink: 0;
  background: var(--surface-skeleton);
  box-shadow: var(--shadow-card);
  transition:
    width 0.28s ease,
    height 0.28s ease;
}

.hero-main {
  flex: 1;
  min-width: 0;
  display: flex;
  flex-direction: column;
  gap: 8px;
}

.hero-title-row {
  display: flex;
  align-items: center;
  gap: 10px;
  min-width: 0;
}

.hero-name {
  margin: 0;
  font-size: 26px;
  font-weight: 800;
  line-height: 1.25;
  color: var(--text-primary);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  flex-shrink: 1;
  transition: font-size 0.28s ease;
}

.source-badge {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  min-width: 24px;
  height: 20px;
  padding: 0 6px;
  border-radius: 4px;
  border: 1px solid currentColor;
  font-size: 11px;
  font-weight: 700;
  line-height: 1;
  flex-shrink: 0;
}

.hero-inline-actions {
  display: inline-flex;
  align-items: center;
  gap: 8px;
  flex-shrink: 0;
}

.hero-stats {
  font-size: 13px;
  color: var(--text-secondary);
}

.artist-tabs-bar {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 16px;
  margin-top: 6px;
  padding-bottom: 10px;
  border-bottom: 1px solid var(--border-subtle);
  flex-shrink: 0;
  transition: margin-top 0.28s ease;

  &.collapsed {
    margin-top: 0;
  }
}

.tabs-left {
  display: flex;
  align-items: center;
  gap: 32px;
}

.artist-tab-btn {
  position: relative;
  border: 0;
  background: transparent;
  padding: 4px 0 6px;
  font-size: 16px;
  font-weight: 500;
  color: var(--text-secondary);
  cursor: pointer;
  transition: color 0.18s ease;

  &:hover {
    color: var(--text-primary);
  }

  &.active {
    color: var(--text-accent);
    font-weight: 700;

    &::after {
      content: "";
      position: absolute;
      left: 0;
      right: 0;
      bottom: -2px;
      height: 3px;
      border-radius: 3px;
      background: var(--text-accent);
    }
  }
}

.tab-count {
  margin-left: 4px;
  font-size: 12px;
  font-weight: 500;
  color: var(--text-tertiary);
}

.tabs-right {
  display: flex;
  align-items: center;
}

.artist-body {
  flex: 1;
  min-height: 0;
  display: flex;
  flex-direction: column;
  padding-top: 12px;
}

.songs-panel {
  flex: 1;
  min-height: 0;
  display: flex;
  flex-direction: column;
}

.songs-toolbar {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  margin-bottom: 10px;
  flex-shrink: 0;
}

.songs-toolbar-left {
  display: flex;
  align-items: center;
  gap: 12px;
  flex-wrap: wrap;
}

.artist-batch-target {
  display: flex;
  align-items: center;
  gap: 12px;
}

.sort-pills,
.role-pills {
  display: flex;
  align-items: center;
  gap: 6px;
  flex-wrap: wrap;
}

.pill-chip {
  border: 1px solid var(--border-subtle);
  background: var(--surface-card);
  color: var(--text-secondary);
  border-radius: var(--radius-pill);
  padding: 5px 12px;
  font-size: 12px;
  font-weight: 500;
  cursor: pointer;
  transition:
    background-color 0.18s ease,
    color 0.18s ease,
    border-color 0.18s ease;

  &:hover {
    background: var(--surface-card-hover);
    color: var(--text-primary);
  }

  &.active {
    background: var(--surface-row-selected);
    border-color: var(--border-row-selected);
    color: var(--text-accent);
    font-weight: 600;
  }
}

.songs-list-wrap {
  flex: 1;
  min-height: 0;
}

.albums-panel,
.bio-panel {
  flex: 1;
  min-height: 0;
  overflow-y: auto;
  padding-right: 4px;
}

.album-grid {
  display: grid;
  grid-template-columns: repeat(auto-fill, minmax(168px, 1fr));
  gap: 18px;
  padding-bottom: 16px;
}

.album-card {
  display: flex;
  flex-direction: column;
  text-align: left;
  border: 1px solid var(--border-subtle);
  border-radius: var(--radius-control);
  background: var(--surface-card);
  padding: 10px;
  cursor: pointer;
  transition:
    background-color 0.18s ease,
    border-color 0.18s ease,
    transform 0.18s ease;

  &:hover {
    background: var(--surface-card-hover);
    border-color: var(--border-default);
    transform: translateY(-2px);
  }
}

.album-cover-wrap {
  position: relative;
  width: 100%;
  aspect-ratio: 1 / 1;
  border-radius: var(--radius-control);
  overflow: hidden;
  background: var(--surface-skeleton);
}

.album-cover {
  width: 100%;
  height: 100%;
  object-fit: cover;
  display: block;
}

.album-count-badge {
  position: absolute;
  right: 8px;
  bottom: 8px;
  padding: 2px 7px;
  border-radius: var(--radius-pill);
  background: var(--surface-solid);
  color: var(--text-primary);
  font-size: 11px;
  font-weight: 600;
  border: 1px solid var(--border-subtle);
}

.album-title {
  margin-top: 10px;
  font-size: 14px;
  font-weight: 600;
  line-height: 1.35;
  color: var(--text-primary);
  display: -webkit-box;
  -webkit-line-clamp: 2;
  -webkit-box-orient: vertical;
  overflow: hidden;
}

.album-date {
  margin-top: 4px;
  font-size: 12px;
  color: var(--text-tertiary);
}

.load-more-row {
  display: flex;
  justify-content: center;
  padding: 12px 0 20px;
}

.bio-content {
  display: flex;
  flex-direction: column;
  gap: 20px;
  padding-bottom: 24px;
}

.bio-section {
  padding: 16px 18px;
  border-radius: var(--radius-control);
  background: var(--surface-card);
  border: 1px solid var(--border-subtle);
}

.bio-heading {
  margin: 0 0 12px;
  font-size: 15px;
  font-weight: 700;
  color: var(--text-primary);
}

.bio-attrs {
  display: flex;
  flex-wrap: wrap;
  gap: 12px 28px;
}

.bio-attr-item {
  display: flex;
  align-items: baseline;
  gap: 8px;
  font-size: 13px;
}

.bio-attr-label {
  color: var(--text-tertiary);
}

.bio-attr-value {
  color: var(--text-primary);
  font-weight: 500;
}

.bio-summary,
.bio-text {
  margin: 0;
  font-size: 14px;
  line-height: 1.75;
  color: var(--text-secondary);
  white-space: pre-line;
}

.bio-summary.clamped {
  display: -webkit-box;
  -webkit-line-clamp: 4;
  -webkit-box-orient: vertical;
  overflow: hidden;
}

.bio-toggle-btn {
  margin-top: 8px;
  border: 0;
  background: transparent;
  padding: 0;
  color: var(--text-accent);
  font-size: 13px;
  font-weight: 600;
  cursor: pointer;
}

.honour-list {
  display: flex;
  flex-direction: column;
  gap: 8px;
}

.honour-item {
  display: flex;
  align-items: center;
  gap: 8px;
  font-size: 13px;
  color: var(--text-primary);
}

.honour-icon {
  color: var(--text-accent);
  flex-shrink: 0;
}

.honour-title {
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.similar-grid {
  display: grid;
  grid-template-columns: repeat(auto-fill, minmax(108px, 1fr));
  gap: 14px;
}

.similar-card {
  display: flex;
  flex-direction: column;
  align-items: center;
  gap: 8px;
  padding: 10px 8px;
  border: 1px solid transparent;
  border-radius: var(--radius-control);
  background: transparent;
  cursor: pointer;
  transition:
    background-color 0.18s ease,
    border-color 0.18s ease;

  &:hover {
    background: var(--surface-card-hover);
    border-color: var(--border-subtle);
  }
}

.similar-avatar {
  width: 64px;
  height: 64px;
  border-radius: 50%;
  object-fit: cover;
  background: var(--surface-skeleton);
}

.similar-name {
  font-size: 13px;
  font-weight: 500;
  color: var(--text-primary);
  text-align: center;
  max-width: 100%;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.bio-skeleton {
  padding: 16px;
}

.state-box {
  padding: 48px 0;
  display: flex;
  justify-content: center;
}
</style>
