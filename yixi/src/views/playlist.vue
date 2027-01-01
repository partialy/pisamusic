<template>
  <div class="playlist-container mw1600">
    <header class="page-header" :class="{ collapsed: isHeaderCollapsed }">
      <div class="title-group">
        <h1>{{ currentTagName }}</h1>
        <span class="subtitle">{{ headerSubtitle }}</span>
      </div>
      <div class="header-actions">
        <n-button type="primary" class="shuffle-btn" :disabled="!filteredPlaylists.length || initialLoading"
          :loading="playingRandom" @click="handleRandomPlay">
          <template #icon>
            <n-icon :component="Play" />
          </template>
          随机播放
        </n-button>
        <n-select v-model:value="activeSource" class="source-select" size="small" :options="sourceOptions"
          :consistent-menu-width="false" :disabled="initialLoading || tagsLoading" @update:value="handleSourceChange" />
      </div>
    </header>

    <div ref="tagsRef" class="tag-toolbar">
      <div class="tags">
        <div v-if="tagsLoading" class="tag-skeleton-group" aria-hidden="true">
          <div v-for="i in 6" :key="i" class="tag-skeleton-segment">
            <n-skeleton circle class="tag-skeleton-icon" />
            <n-skeleton text round class="tag-skeleton-label" />
          </div>
        </div>
        <BatchSegmentedActions v-else always-show-label aria-label="歌单分类" :actions="tagActions"
          @action="handleTagAction">
          <template #popover="{ action }">
            <div v-if="tagByKey.get(action.key)?.children.length" class="tag-popover">
              <n-button v-for="item in tagByKey.get(action.key)?.children" :key="item.id" quaternary size="small" round
                :class="{ active: selectedTag.id === item.id && selectedTag.source === item.source }"
                @click="handleClickTag(item)">
                {{ item.name }}
              </n-button>
            </div>
          </template>
        </BatchSegmentedActions>
      </div>

      <n-input v-model:value="searchKey" round class="playlist-search" :class="{ focused: searchFocused || searchKey }"
        clearable placeholder="搜索" @focus="searchFocused = true" @blur="searchFocused = false">
        <template #prefix>
          <n-icon :component="Search" />
        </template>
      </n-input>
    </div>

    <div ref="contentRef" class="playlist-content" @scroll.passive="handleScrollableContentScroll"
      @wheel.passive="handleScrollableContentWheel">
      <PlaylistCollect public-only :playlist="filteredPlaylists" :loading="initialLoading" :skeleton-count="24" />

      <n-empty v-if="!initialLoading && !filteredPlaylists.length" class="empty-state" description="暂无歌单" />

      <div ref="endLineRef" class="end-line">
        <ListEndState v-if="!initialLoading && filteredPlaylists.length && !normalizedSearch" :loading="hasNext"
          :show-spin="moreLoading" loading-text="正在加载更多..." />
      </div>
    </div>

    <AppBackTop :listen-to="getBackTopTarget" />
  </div>
</template>

<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, ref, watch } from "vue";
import type { Component } from "vue";

defineOptions({ name: "PlaylistSquare" });
import {
  NButton,
  NEmpty,
  NIcon,
  NInput,
  NSelect,
  NSkeleton,
  type SelectOption,
} from "naive-ui";
import { Play, Search } from "lucide-vue-next";
import AppBackTop from "@/components/common/AppBackTop.vue";
import BatchSegmentedActions, { type SegmentedActionItem } from "@/components/batch/BatchSegmentedActions.vue";
import ListEndState from "@/components/common/ListEndState.vue";
import PlaylistCollect from "@/components/list/PlaylistCollect.vue";
import {
  ListUnorderedIcon,
  SceneIcon,
  EmotionIcon,
  StyleIcon,
  YearIcon,
  ThemeIcon,
  LanguageIcon,
  QuestionIcon,
} from "@/icons";
import { usePlaybackCommands } from "@/listenTogether/playbackCommands";
import type { CommonPlaylist } from "@/types/song";
import { useCollapsiblePageHeader } from "@/composables/useCollapsiblePageHeader";
import { useKeepAliveScroll } from "@/composables/useKeepAliveScroll";
import { getPlaylistTags, getTopPlaylists } from "@/utils/api/musicAPI";
import { debounce } from "@/utils/common";
import { convertor } from "@/utils/convertor";
import { reportError } from "@/utils/errorReporter";
import { fetchAllPlaylistTracks } from "@/utils/playlistTracks";

import { MUSIC_SERVICE_SOURCES, isMusicServiceSource, getSourceDisplayName, type MusicServiceSource } from "@/musicQuality/musicSourceRuntime";
import { useRuntimeConfigStore } from "@/store";
type PlaylistSource = "kg" | "wy" | MusicServiceSource;

interface PlaylistTag {
  source: PlaylistSource;
  id: string | number;
  name: string;
  resourceCount: number;
  children: PlaylistTag[];
}

const PAGE_SIZE = 30;

const runtimeConfig = useRuntimeConfigStore();
const sourceOptions = computed<SelectOption[]>(() => [
  ...(["kg", "wy"] as const)
    .filter(source => runtimeConfig.can(source, "playlistCategories"))
    .map(source => ({ label: getSourceDisplayName(source), value: source })),
  ...MUSIC_SERVICE_SOURCES.filter(source => runtimeConfig.can(source, "playlistTracks") && (runtimeConfig.can(source, "playlistRecommended") || (source === "qq" && runtimeConfig.can(source, "playlistCategories") && runtimeConfig.can(source, "playlistCategory")))).map(source => ({ label: getSourceDisplayName(source), value: source })),
]);

const playbackCommands = usePlaybackCommands();
const activeSource = ref<PlaylistSource>("kg");
const tags = ref<PlaylistTag[]>([]);
const selectedTag = ref<PlaylistTag>(createAllTag("kg"));
const playlists = ref<CommonPlaylist[]>([]);
const tagsLoading = ref(false);
const initialLoading = ref(false);
const moreLoading = ref(false);
const playingRandom = ref(false);
const hasNext = ref(true);
const searchKey = ref("");
const searchFocused = ref(false);
const pagination = ref({
  page: 1,
  pageSize: PAGE_SIZE,
});
const contentRef = ref<HTMLElement | null>(null);
useKeepAliveScroll(contentRef);
const endLineRef = ref<HTMLElement | null>(null);
const tagsRef = ref<HTMLElement | null>(null);
let observerEndLine: IntersectionObserver | null = null;
let observerTags: IntersectionObserver | null = null;
let requestVersion = 0;

const {
  isHeaderCollapsed,
  expandHeader,
  handleScrollableContentScroll,
  handleScrollableContentWheel,
} = useCollapsiblePageHeader();

const normalizedSearch = computed(() => searchKey.value.trim().toLowerCase());
const filteredPlaylists = computed(() => {
  const keyword = normalizedSearch.value;
  if (!keyword) return playlists.value;
  return playlists.value.filter((playlist) =>
    [playlist.name, playlist.desc, playlist.source, ...(playlist.tags || []).map((tag) => tag.name)]
      .filter(Boolean)
      .some((text) => String(text).toLowerCase().includes(keyword))
  );
});
const currentTagName = computed(() => selectedTag.value?.name || "全部");
const headerSubtitle = computed(() => {
  const count = selectedTag.value?.resourceCount || playlists.value.length;
  return `当前分类共有${count}张歌单`;
});

function chooseIcon(tagName: string): Component {
  switch (tagName) {
    case "全部":
      return ListUnorderedIcon;
    case "风格":
      return StyleIcon;
    case "场景":
      return SceneIcon;
    case "主题":
      return ThemeIcon;
    case "心情":
    case "情感":
      return EmotionIcon;
    case "语种":
      return LanguageIcon;
    case "年代":
      return YearIcon;
    default:
      return QuestionIcon;
  }
}

const tagByKey = computed(() => new Map(tags.value.map((tag) => [String(tag.id), tag])));

const tagActions = computed<SegmentedActionItem[]>(() =>
  tags.value.map((tag) => {
    const active = tag.children.length
      ? isGroupActive(tag)
      : selectedTag.value.id === tag.id && selectedTag.value.source === tag.source;
    return {
      key: String(tag.id),
      label: tag.name,
      icon: chooseIcon(tag.name),
      active,
      primary: active,
      hasPopover: tag.children.length > 0,
    };
  })
);

function handleTagAction(key: string) {
  const tag = tagByKey.value.get(key);
  if (!tag || tag.children.length) return;
  void handleClickTag(tag);
}

async function handleSourceChange(value: string | number | null) {
  const source: PlaylistSource = value === "wy" || (typeof value === "string" && isMusicServiceSource(value) && sourceOptions.value.some(option => option.value === value)) ? value : "kg";
  if (activeSource.value !== source) activeSource.value = source;
  searchKey.value = "";
  expandHeader();
  await reloadSource(source);
}

async function handleClickTag(tag: PlaylistTag) {
  if (selectedTag.value.id === tag.id && selectedTag.value.source === tag.source) return;
  selectedTag.value = tag;
  searchKey.value = "";
  expandHeader();
  moreLoading.value = false;
  await loadPlaylists(true, ++requestVersion);
}

async function reloadSource(source: PlaylistSource) {
  const version = ++requestVersion;
  tagsLoading.value = true;
  initialLoading.value = true;
  moreLoading.value = false;
  hasNext.value = true;
  playlists.value = [];
  pagination.value.page = 1;
  selectedTag.value = createAllTag(source);

  try {
    const response = await getPlaylistTags({ source });
    if (version !== requestVersion) return;
    tags.value = normalizeTags(source, response);
    selectedTag.value = tags.value[0] || createAllTag(source);
    if (isMusicServiceSource(source) && !tags.value.length) { hasNext.value = false; return; }
    await loadPlaylists(true, version);
  } catch (error) {
    if (version !== requestVersion) return;
    tags.value = [createAllTag(source)];
    playlists.value = [];
    hasNext.value = false;
    window.$message?.warning("歌单分类加载失败");
    void reportError(error, {
      scope: "playlist",
      action: "reloadSource",
      source,
    });
  } finally {
    if (version === requestVersion) {
      tagsLoading.value = false;
      initialLoading.value = false;
    }
  }
}

async function loadPlaylists(reset = false, version = requestVersion) {
  if (reset) {
    initialLoading.value = true;
    hasNext.value = true;
    pagination.value.page = 1;
  } else {
    if (moreLoading.value || !hasNext.value || normalizedSearch.value) return;
    moreLoading.value = true;
  }

  const page = reset ? 1 : pagination.value.page + 1;
  const source = activeSource.value;
  const tag = selectedTag.value;

  try {
    const response = await fetchPlaylistPage(source, tag, page);
    if (version !== requestVersion) return;
    const nextPlaylists = convertPlaylistResponse(source, response);
    const old = reset ? [] : playlists.value;
    const merged = [...new Map([...old, ...nextPlaylists].map(item => [item.id, item])).values()];
    playlists.value = merged;
    hasNext.value = merged.length > old.length && getResponseHasNext(source, response, nextPlaylists.length);
    pagination.value.page = page;
  } catch (error) {
    if (version !== requestVersion) return;
    if (reset) playlists.value = [];
    hasNext.value = false;
    window.$message?.warning("歌单列表加载失败");
    void reportError(error, {
      scope: "playlist",
      action: "loadPlaylists",
      source,
      tag: tag.name,
      page,
    });
  } finally {
    if (version === requestVersion) {
      initialLoading.value = false;
      setTimeout(() => {
        if (version === requestVersion) moreLoading.value = false;
      }, 300);
    }
  }
}

async function fetchPlaylistPage(source: PlaylistSource, tag: PlaylistTag, page: number) {
  if (isMusicServiceSource(source)) return getTopPlaylists({ source, categoryId: tag.id, page, pageSize: pagination.value.pageSize });
  if (source === "wy") {
    return getTopPlaylists({
      source,
      cat: tag.name || "全部",
      order: "hot",
      page,
      pageSize: pagination.value.pageSize,
    });
  }

  return getTopPlaylists({
    source,
    categoryId: tag.id || 0,
    page,
    pageSize: pagination.value.pageSize,
  });
}

function convertPlaylistResponse(source: PlaylistSource, response: any): CommonPlaylist[] {
  if (isMusicServiceSource(source)) return Array.isArray(response?.items) ? response.items : [];
  if (source === "wy") {
    return (response?.playlists || []).map((item: any) => convertor.WY.convertWYTopPlaylist(item));
  }

  return (response?.data?.special_list || []).map((item: any) =>
    convertor.KG.convertKGPlaylist(item, "item")
  );
}

function getResponseHasNext(source: PlaylistSource, response: any, loadedCount: number) {
  if (isMusicServiceSource(source)) return Boolean(response?.hasMore);
  if (source === "wy") return Boolean(response?.more);
  if (typeof response?.data?.has_next === "number") return response.data.has_next === 1;
  return loadedCount >= pagination.value.pageSize;
}

async function handleRandomPlay() {
  const visiblePlaylists = filteredPlaylists.value;
  const playlist = visiblePlaylists[Math.floor(Math.random() * visiblePlaylists.length)];
  if (!playlist) return;
  playingRandom.value = true;
  try {
    const songs = await fetchAllPlaylistTracks(playlist, true);
    if (!songs.length) {
      window.$message?.warning("歌单暂无可播放歌曲");
      return;
    }
    playbackCommands.playAll(songs);
  } catch (error) {
    window.$message?.warning("随机播放失败");
    void reportError(error, {
      scope: "playlist",
      action: "randomPlayPlaylist",
      playlistId: playlist.id,
      source: playlist.source,
    });
  } finally {
    playingRandom.value = false;
  }
}

function normalizeTags(source: PlaylistSource, response: any): PlaylistTag[] {
  if (isMusicServiceSource(source)) {
    const result: PlaylistTag[] = response?.recommended ? [{ source, id: "__recommended", name: "推荐", resourceCount: 0, children: [] }] : [];
    const seen = new Set<string>();
    for (const row of Array.isArray(response?.items) ? response.items : []) {
      if (typeof row.id !== "string" || !row.id || seen.has(row.id)) continue;
      seen.add(row.id); result.push({ source, id: row.id, name: String(row.name || row.id), resourceCount: toResourceCount(row.count), children: [] });
    }
    return result;
  }
  if (source === "wy") return normalizeWyTags(response);
  return normalizeKgTags(response);
}

function normalizeKgTags(response: any): PlaylistTag[] {
  const groups = Array.isArray(response?.data) ? response.data : [];
  return [
    createAllTag("kg"),
    ...groups.map((group: any) => ({
      source: "kg" as const,
      id: group?.tag_id ?? group?.tag_name,
      name: String(group?.tag_name || "未分类"),
      resourceCount: 0,
      children: (Array.isArray(group?.son) ? group.son : []).map((item: any) => ({
        source: "kg" as const,
        id: item?.tag_id ?? 0,
        name: String(item?.tag_name || "全部"),
        resourceCount: toResourceCount(item?.resourceCount),
        children: [],
      })),
    })),
  ];
}

function normalizeWyTags(response: any): PlaylistTag[] {
  const groups = new Map<string, PlaylistTag>();
  Object.entries(response?.categories || {})
    .sort(([a], [b]) => Number(a) - Number(b))
    .forEach(([id, name]) => {
      groups.set(id, {
        source: "wy",
        id: `wy-category-${id}`,
        name: String(name),
        resourceCount: 0,
        children: [],
      });
    });

  (Array.isArray(response?.sub) ? response.sub : []).forEach((item: any) => {
    const categoryId = String(item?.category ?? "");
    const group = groups.get(categoryId);
    if (!group) return;
    group.children.push({
      source: "wy",
      id: item?.name || categoryId,
      name: String(item?.name || "全部"),
      resourceCount: toResourceCount(item?.resourceCount),
      children: [],
    });
  });

  return [
    createAllTag("wy", response?.all?.resourceCount),
    ...Array.from(groups.values()).filter((group) => group.children.length),
  ];
}

function createAllTag(source: PlaylistSource, resourceCount: unknown = 0): PlaylistTag {
  return {
    source,
    id: 0,
    name: "全部",
    resourceCount: toResourceCount(resourceCount),
    children: [],
  };
}

function toResourceCount(value: unknown) {
  const count = Number(value);
  return Number.isFinite(count) && count > 0 ? count : 0;
}

function isGroupActive(tag: PlaylistTag) {
  return tag.children.some(
    (item) => item.id === selectedTag.value.id && item.source === selectedTag.value.source
  );
}

const loadMore = debounce(() => {
  void loadPlaylists(false);
}, 500);

function observeEndLine() {
  observerEndLine = new IntersectionObserver(
    (entries) => {
      entries.forEach((entry) => {
        if (entry.isIntersecting) loadMore();
      });
    },
    {
      root: contentRef.value,
      threshold: 0.3,
    }
  );
  if (endLineRef.value) observerEndLine.observe(endLineRef.value);
}

function observeTags() {
  observerTags = new IntersectionObserver(
    () => {
      // 保留标签区域监听，后续滚动吸顶或返回顶部策略可以复用该锚点。
    },
    {
      root: null,
      threshold: 0.1,
    }
  );
  if (tagsRef.value) observerTags.observe(tagsRef.value);
}

function getBackTopTarget() {
  return contentRef.value || document;
}

watch(searchKey, expandHeader);

onMounted(async () => {
  observeEndLine();
  observeTags();
  await reloadSource(activeSource.value);
});

onBeforeUnmount(() => {
  observerEndLine?.disconnect();
  observerTags?.disconnect();
});
</script>

<style lang="scss" scoped>
.playlist-container {
  width: 100%;
  height: 100%;
  min-height: 0;
  display: flex;
  flex-direction: column;
  overflow: hidden;
  will-change: transform;
}

.page-header {
  display: flex;
  align-items: flex-end;
  justify-content: space-between;
  gap: 24px;
  max-height: 96px;
  margin-bottom: 20px;
  padding: 8px 0 0;
  overflow: hidden;
  opacity: 1;
  transform: translateY(0);
  transition:
    max-height 0.28s ease,
    margin-bottom 0.28s ease,
    opacity 0.2s ease,
    transform 0.28s ease;

  &.collapsed {
    max-height: 0;
    margin-bottom: 0;
    opacity: 0;
    transform: translateY(-10px);
    pointer-events: none;
  }
}

.title-group {
  min-width: 0;

  h1 {
    margin: 0;
    color: var(--color-text-default);
    font-size: 30px;
    line-height: 1.25;
    font-weight: 700;
    letter-spacing: 0;
  }
}

.subtitle {
  display: inline-block;
  margin-top: 8px;
  color: var(--color-text-secondary);
  font-size: 14px;
}

.header-actions {
  display: flex;
  align-items: center;
  gap: 14px;
  flex-shrink: 0;
}

.shuffle-btn {
  height: 34px;
  border-radius: var(--radius-pill);
  padding: 0 18px;
}

.source-select {
  width: 96px;
}

.tag-toolbar {
  flex: 0 0 auto;
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 16px;
  padding: 10px 0 24px;
}

.tags {
  display: flex;
  flex: 1;
  align-items: center;
  flex-wrap: wrap;
  gap: 10px;
  min-width: 0;
  overflow-x: auto;
  scrollbar-width: none;

  &::-webkit-scrollbar {
    display: none;
  }
}

.playlist-search {
  flex: 0 0 auto;
  width: 92px;
  transition: width 0.25s ease;

  &.focused {
    width: 220px;
  }
}

.tag-popover {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
  max-width: 640px;
  padding: 8px;
  background: transparent;

  :deep(.active) {
    color: var(--color-primary);
  }
}

.playlist-content {
  flex: 1;
  min-height: 0;
  overflow-y: overlay;
  scroll-behavior: smooth;
}

.tag-skeleton-group {
  box-sizing: border-box;
  height: var(--batch-control-height, 36px);
  display: inline-flex;
  align-items: stretch;
  flex-shrink: 0;
  overflow: hidden;
  border: 1px solid var(--border-subtle);
  border-radius: var(--radius-pill);
  background: var(--surface-card);
}

.tag-skeleton-segment {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  height: 100%;
  padding: 0 14px;

  &+& {
    border-left: 1px solid var(--border-subtle);
  }
}

.tag-skeleton-icon {
  width: 17px;
  height: 17px;
  flex: 0 0 auto;
}

.tag-skeleton-label {
  width: 28px;
  height: 13px;
}

.empty-state {
  margin-top: 80px;
}

.end-line {
  width: 100%;
  margin-top: 0.5rem;
}

@media (max-width: 820px) {
  .page-header {
    align-items: flex-start;
    flex-direction: column;
  }

  .header-actions {
    width: 100%;
    justify-content: space-between;
  }

  .tag-toolbar {
    flex-direction: column;
  }

  .playlist-search,
  .playlist-search.focused {
    width: 100%;
  }
}
</style>
