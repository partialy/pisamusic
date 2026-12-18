<template>
  <div class="album-detail-page">
    <div class="album-topbar">
      <n-button text class="back-btn" @click="router.back()">
        <template #icon><n-icon :component="ArrowLeft" :size="18" /></template>
        返回
      </n-button>
      <n-button
        size="small"
        circle
        quaternary
        title="刷新"
        :loading="detailLoading"
        @click="refreshAlbum"
      >
        <template #icon><n-icon :component="RefreshCw" :size="16" /></template>
      </n-button>
    </div>

    <div class="album-hero">
      <img
        class="album-hero-cover"
        :src="heroCoverUrl || defaultAlbumImg"
        :alt="displayTitle"
        @error="handleCoverError"
      />
      <div class="album-hero-main">
        <div class="album-title-row">
          <h1 class="album-hero-title">{{ displayTitle || "专辑详情" }}</h1>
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
        </div>

        <button
          v-if="albumArtists.length"
          type="button"
          class="album-artists-btn"
          @click="handleOpenArtists"
        >
          <span>{{ albumArtists.map((a) => a.name).join(" / ") }}</span>
          <ChevronRight :size="14" />
        </button>

        <div v-if="metaLine" class="album-meta">{{ metaLine }}</div>

        <div v-if="albumDescription" class="album-desc-wrap">
          <p class="album-desc" :class="{ clamped: !descExpanded }">
            {{ albumDescription }}
          </p>
          <button
            v-if="albumDescription.length > 100"
            type="button"
            class="desc-toggle-btn"
            @click="descExpanded = !descExpanded"
          >
            {{ descExpanded ? "收起" : "展开" }}
          </button>
        </div>

        <div class="album-toolbar batch-operation-toolbar">
          <div class="album-toolbar-left">
            <BatchSegmentedActions
              v-show="!isBatchMode"
              data-batch-trigger
              always-show-label
              aria-label="专辑操作"
              :actions="toolbarActions"
              @action="handleToolbarAction"
            />
            <div ref="batchToolbarTarget" v-show="isBatchMode" class="album-batch-target" />
          </div>
          <ExpandableSearchInput v-model:value="filterKeyword" placeholder="筛选已加载曲目" />
        </div>
      </div>
    </div>

    <div class="album-tracks-wrap">
      <SongList
        v-if="tracksSection.items.length || tracksSection.loading"
        ref="songListRef"
        batch-external
        :batch-toolbar-target="batchToolbarTarget"
        batch-enabled
        batch-context="songs"
        :songs="tracksSection.items"
        :loading="tracksSection.loading && !tracksSection.items.length"
        :search-key="filterKeyword"
        :has-more="tracksSection.hasMore"
        show-header
        show-footer
        @batch-mode-change="isBatchMode = $event"
        @scroll-to-bottom="loadMoreTracks"
      />
      <div v-else-if="tracksSection.error" class="state-box">
        <n-empty :description="tracksSection.error">
          <template #extra>
            <n-button size="small" round @click="loadTracks(true, true)">重试</n-button>
          </template>
        </n-empty>
      </div>
      <n-empty v-else class="state-box" description="暂无专辑曲目" />
    </div>
  </div>
</template>

<script setup lang="ts">
import { computed, reactive, ref, watch } from "vue";
import { useRoute, useRouter } from "vue-router";
import { NButton, NEmpty, NIcon } from "naive-ui";
import { ArrowLeft, ChevronRight, Play, RefreshCw, SquarePen } from "lucide-vue-next";
import defaultAlbumImg from "@/assets/images/default-cover.webp";
import ExpandableSearchInput from "@/components/common/ExpandableSearchInput.vue";
import SongList from "@/components/list/SongList.vue";
import BatchSegmentedActions, {
  type SegmentedActionItem,
} from "@/components/batch/BatchSegmentedActions.vue";
import { useBatchToolbarMorph } from "@/composables/useBatchToolbarMorph";
import {
  getStashedAlbumPreview,
  navigateToArtist,
  openArtistPicker,
  resolveArtistImageUrl,
} from "@/composables/useArtistNavigation";
import {
  isArtistSource,
  type ArtistAlbum,
  type ArtistAlbumDetail,
  type ArtistSource,
} from "@/types/artist";
import type { Song } from "@/types/song";
import { getAlbumDetail, getAlbumTracks } from "@/utils/api/artistAPI";
import {
  getSourceTagColor,
  getSourceTagLabel,
} from "@/musicQuality/musicSourceRuntime";
import { useRuntimeConfigStore } from "@/store";
import { usePlaybackCommands } from "@/listenTogether/playbackCommands";
import { getUserErrorMessage } from "@/utils/userErrorMessage";

defineOptions({ name: "AlbumDetailView" });

const route = useRoute();
const router = useRouter();
const runtimeConfig = useRuntimeConfigStore();
const playbackCommands = usePlaybackCommands();

const currentSource = ref<ArtistSource>("kg");
const currentAlbumId = ref("");
const previewAlbum = ref<ArtistAlbum | null>(null);
const albumDetail = ref<ArtistAlbumDetail | null>(null);
const detailLoading = ref(false);
const descExpanded = ref(false);
const filterKeyword = ref("");

const tracksSection = reactive<{
  items: Song[];
  total: number | null;
  nextKey: string | null;
  hasMore: boolean;
  loading: boolean;
  error: string | null;
}>({
  items: [],
  total: null,
  nextKey: null,
  hasMore: false,
  loading: false,
  error: null,
});

const songListRef = ref<InstanceType<typeof SongList> | null>(null);
const batchToolbarTarget = ref<HTMLElement | null>(null);
const isBatchMode = ref(false);
const batchMorph = useBatchToolbarMorph(isBatchMode, batchToolbarTarget);

let pageGeneration = 0;
let tracksReqSeq = 0;

const activeAlbum = computed(() => albumDetail.value?.album ?? previewAlbum.value);
const displayTitle = computed(() => activeAlbum.value?.title ?? "");
const heroCoverUrl = computed(() =>
  resolveArtistImageUrl(activeAlbum.value?.coverUrl, 480),
);
const albumArtists = computed(() => activeAlbum.value?.artists ?? []);
const albumDescription = computed(() => albumDetail.value?.description?.trim() ?? "");

const metaLine = computed(() => {
  const parts: string[] = [];
  if (activeAlbum.value?.releaseDate) {
    parts.push(activeAlbum.value.releaseDate);
  }
  const total = activeAlbum.value?.trackCount ?? tracksSection.total ?? tracksSection.items.length;
  if (total > 0) {
    parts.push(`${total} 首`);
  }
  return parts.join(" · ");
});

const canPlay = computed(() =>
  Boolean(runtimeConfig.can(currentSource.value, "play") && tracksSection.items.length),
);

const toolbarActions = computed<SegmentedActionItem[]>(() => [
  {
    key: "playAll",
    label: "播放全部",
    icon: Play,
    primary: true,
    disabled: !canPlay.value,
  },
  {
    key: "batch",
    label: "多选",
    icon: SquarePen,
    disabled: !tracksSection.items.length,
  },
]);

function resetAlbumState(source: ArtistSource, id: string) {
  pageGeneration++;
  tracksReqSeq++;
  currentSource.value = source;
  currentAlbumId.value = id;
  previewAlbum.value = getStashedAlbumPreview(source, id);
  albumDetail.value = null;
  detailLoading.value = false;
  descExpanded.value = false;
  filterKeyword.value = "";
  batchMorph.reset();
  isBatchMode.value = false;
  songListRef.value?.exitBatch();
  tracksSection.items = [];
  tracksSection.total = null;
  tracksSection.nextKey = null;
  tracksSection.hasMore = false;
  tracksSection.loading = false;
  tracksSection.error = null;
}

async function loadAlbumPage(source: ArtistSource, id: string) {
  resetAlbumState(source, id);
  const gen = pageGeneration;
  void loadDetail(false, gen);
  void loadTracks(true, false, gen);
}

async function loadDetail(forceRefresh = false, gen = pageGeneration) {
  detailLoading.value = true;
  try {
    const res = await getAlbumDetail({
      source: currentSource.value,
      albumId: currentAlbumId.value,
      fallback: previewAlbum.value,
      forceRefresh,
    });
    if (gen !== pageGeneration) return;
    albumDetail.value = res;
  } catch (error) {
    if (gen !== pageGeneration) return;
    if (!previewAlbum.value) {
      window.$message?.error?.(getUserErrorMessage(error));
    }
  } finally {
    if (gen === pageGeneration) {
      detailLoading.value = false;
    }
  }
}

async function loadTracks(reset: boolean, forceRefresh = false, gen = pageGeneration) {
  if (!reset && (tracksSection.loading || !tracksSection.hasMore || !tracksSection.nextKey)) {
    return;
  }
  const reqSeq = ++tracksReqSeq;
  const cursor = reset ? null : tracksSection.nextKey;
  tracksSection.loading = true;
  tracksSection.error = null;
  if (reset) {
    tracksSection.items = [];
    tracksSection.nextKey = null;
    tracksSection.hasMore = false;
  }

  try {
    const page = await getAlbumTracks({
      source: currentSource.value,
      albumId: currentAlbumId.value,
      nextKey: cursor,
      pageSize: 30,
      forceRefresh,
    });
    if (gen !== pageGeneration || reqSeq !== tracksReqSeq) return;

    const existing = reset ? [] : tracksSection.items;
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
    tracksSection.items = merged;
    tracksSection.total = page.total ?? tracksSection.total;
    tracksSection.hasMore = Boolean(page.hasMore && progressed);
    tracksSection.nextKey = tracksSection.hasMore ? page.nextKey : null;
  } catch (error) {
    if (gen !== pageGeneration || reqSeq !== tracksReqSeq) return;
    tracksSection.error = getUserErrorMessage(error);
    if (!reset) {
      window.$message?.error?.(tracksSection.error);
    }
  } finally {
    if (gen === pageGeneration && reqSeq === tracksReqSeq) {
      tracksSection.loading = false;
    }
  }
}

function loadMoreTracks() {
  if (filterKeyword.value.trim()) return;
  void loadTracks(false);
}

function refreshAlbum() {
  void loadDetail(true);
  void loadTracks(true, true);
}

function handleToolbarAction(key: string, event: MouseEvent) {
  if (key === "playAll") {
    if (!tracksSection.items.length) return;
    void playbackCommands.playAll(tracksSection.items);
  } else if (key === "batch") {
    batchMorph.captureOrigin(event);
    void songListRef.value?.enterBatch();
  }
}

function handleOpenArtists() {
  const list = albumArtists.value;
  if (!list.length) return;
  if (list.length === 1) {
    void navigateToArtist(router, list[0], { closePlayer: false });
    return;
  }
  openArtistPicker({
    title: "选择歌手",
    options: list.map((ref) => ({ ref })),
    onSelect: (picked) => {
      void navigateToArtist(router, picked, { closePlayer: false });
    },
  });
}

function handleCoverError(event: Event) {
  const target = event.target as HTMLImageElement | null;
  if (target && target.src !== defaultAlbumImg) {
    target.src = defaultAlbumImg;
  }
}

watch(
  () => [route.name, route.params.source, route.params.id] as const,
  ([name, rawSource, rawId]) => {
    if (name !== "AlbumDetail") return;
    const source = String(rawSource ?? "").toLowerCase();
    const id = String(rawId ?? "").trim();
    if (!isArtistSource(source) || !id) {
      window.$message?.warning?.("无效的专辑地址");
      void router.replace("/");
      return;
    }
    void loadAlbumPage(source, id);
  },
  { immediate: true },
);
</script>

<style scoped lang="scss">
.album-detail-page {
  width: 100%;
  height: 100%;
  display: flex;
  flex-direction: column;
  color: var(--text-primary);
  min-height: 0;
}

.album-topbar {
  display: flex;
  align-items: center;
  justify-content: space-between;
  padding: 4px 4px 12px;
  flex-shrink: 0;
}

.back-btn {
  color: var(--text-secondary);
  font-weight: 500;
}

.album-hero {
  display: flex;
  align-items: flex-start;
  gap: 22px;
  padding: 18px 20px;
  border-radius: var(--radius-control);
  background: var(--surface-card);
  border: 1px solid var(--border-subtle);
  flex-shrink: 0;
}

.album-hero-cover {
  width: 156px;
  height: 156px;
  border-radius: var(--radius-control);
  object-fit: cover;
  flex-shrink: 0;
  background: var(--surface-skeleton);
  box-shadow: var(--shadow-card);
}

.album-hero-main {
  flex: 1;
  min-width: 0;
  display: flex;
  flex-direction: column;
  gap: 8px;
}

.album-title-row {
  display: flex;
  align-items: center;
  gap: 10px;
  min-width: 0;
}

.album-hero-title {
  margin: 0;
  font-size: 24px;
  font-weight: 800;
  line-height: 1.25;
  color: var(--text-primary);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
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

.album-artists-btn {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  align-self: flex-start;
  border: 0;
  padding: 0;
  background: transparent;
  color: var(--text-accent);
  font-size: 14px;
  font-weight: 600;
  cursor: pointer;

  &:hover {
    text-decoration: underline;
  }
}

.album-meta {
  font-size: 13px;
  color: var(--text-secondary);
}

.album-desc-wrap {
  margin-top: 2px;
}

.album-desc {
  margin: 0;
  font-size: 13px;
  line-height: 1.6;
  color: var(--text-secondary);
  white-space: pre-line;

  &.clamped {
    display: -webkit-box;
    -webkit-line-clamp: 2;
    -webkit-box-orient: vertical;
    overflow: hidden;
  }
}

.desc-toggle-btn {
  margin-top: 4px;
  border: 0;
  background: transparent;
  padding: 0;
  color: var(--text-accent);
  font-size: 12px;
  font-weight: 600;
  cursor: pointer;
}

.album-toolbar {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  margin-top: 8px;
}

.album-toolbar-left,
.album-batch-target {
  display: flex;
  align-items: center;
  gap: 12px;
  flex-wrap: wrap;
}

.album-tracks-wrap {
  flex: 1;
  min-height: 0;
  padding-top: 12px;
}

.state-box {
  padding: 48px 0;
  display: flex;
  justify-content: center;
}
</style>
