<template>
  <div class="ranking-detail-page">
    <div class="detail-top-bar">
      <button type="button" class="back-btn" @click="goBack">
        <n-icon :component="ArrowLeft" :size="16" />
        <span>返回</span>
      </button>
    </div>

    <section class="detail-hero">
      <div class="hero-cover-wrap">
        <img
          v-if="displayCover && !coverBroken"
          :src="displayCover"
          :alt="displayTitle"
          class="hero-cover"
          @error="coverBroken = true"
        />
        <div v-else class="hero-cover-fallback" aria-hidden="true">
          <n-icon :component="Music2" :size="44" />
        </div>
      </div>

      <div class="hero-info">
        <div class="hero-badge-row">
          <span class="source-pill">{{ sourceLabel }}</span>
          <span v-if="displayUpdateText" class="meta-pill">{{ displayUpdateText }}</span>
          <span v-if="displayPlayCountText" class="meta-pill">{{ displayPlayCountText }}</span>
          <span v-if="selectedVolLabel || detailMeta.issueText" class="meta-pill is-accent">
            {{ selectedVolLabel || detailMeta.issueText }}
          </span>
        </div>

        <h1 class="hero-title" :title="displayTitle">{{ displayTitle }}</h1>

        <p v-if="displayIntro" class="hero-intro">{{ displayIntro }}</p>

        <div class="hero-actions">
          <n-button
            type="primary"
            round
            class="action-pill-btn"
            :disabled="!filteredTracks.length"
            @click="playAllTracks"
          >
            <template #icon>
              <n-icon :component="Play" />
            </template>
            播放全部 ({{ tracks.length }})
          </n-button>

          <n-button
            v-if="supportsVol"
            secondary
            round
            class="action-pill-btn"
            @click="openVolModal"
          >
            <template #icon>
              <n-icon :component="History" />
            </template>
            {{ selectedVolLabel || "切换期数" }}
          </n-button>

          <n-button
            v-if="hasIntroAction"
            secondary
            round
            class="action-pill-btn"
            @click="introModalVisible = true"
          >
            <template #icon>
              <n-icon :component="Info" />
            </template>
            榜单说明
          </n-button>

          <n-input
            v-model:value="filterText"
            clearable
            class="detail-filter-input"
            placeholder="页内筛选歌曲 / 歌手"
          >
            <template #prefix>
              <n-icon :component="Search" />
            </template>
          </n-input>
        </div>
      </div>
    </section>

    <div v-if="isWyNewSongsMode" class="wy-area-bar" role="tablist" aria-label="语种筛选">
      <button
        v-for="area in WY_NEW_SONG_AREAS"
        :key="area.value"
        type="button"
        role="tab"
        class="area-pill"
        :class="{ 'is-active': activeWyArea === area.value }"
        :aria-selected="activeWyArea === area.value"
        @click="switchWyArea(area.value)"
      >
        {{ area.label }}
      </button>
    </div>

    <div class="track-table-wrap">
      <div class="track-table-head">
        <span class="col-index">#</span>
        <span class="col-song">歌曲</span>
        <span class="col-album">专辑</span>
        <span class="col-actions">操作</span>
        <span class="col-duration">时长</span>
      </div>

      <div class="track-table-scroll">
        <div v-if="loading && !tracks.length" class="track-skeleton-list">
          <div v-for="i in 10" :key="`tr-sk-${i}`" class="track-skeleton-row">
            <n-skeleton text style="width: 24px" />
            <n-skeleton width="40px" height="40px" style="border-radius: 10px" />
            <n-skeleton text style="width: 36%" />
            <n-skeleton text style="width: 22%; margin-left: auto" />
          </div>
        </div>

        <div v-else-if="loadError && !tracks.length" class="detail-state-box">
          <n-empty :description="loadError">
            <template #extra>
              <n-button secondary round @click="reload">
                <template #icon>
                  <n-icon :component="RefreshCw" />
                </template>
                重试
              </n-button>
            </template>
          </n-empty>
        </div>

        <template v-else-if="filteredTracks.length">
          <div
            v-for="(track, index) in filteredTracks"
            :key="`${track.song.source}:${track.song.id}:${index}`"
            class="track-row"
            :class="{ 'is-playing': isCurrentPlaying(track.song) }"
            @dblclick="playTrack(track.song)"
          >
            <div class="col-index">
              <span class="rank-num" :class="{ 'is-top': getDisplayRank(track, index) <= 3 }">
                {{ getDisplayRank(track, index) }}
              </span>
            </div>

            <div class="col-song">
              <div class="track-cover-wrap" @click="playTrack(track.song)">
                <img
                  v-if="track.song.cover"
                  :src="track.song.cover"
                  :alt="track.song.name"
                  class="track-cover"
                  loading="lazy"
                />
                <div v-else class="track-cover-fallback" aria-hidden="true">
                  <n-icon :component="Music2" :size="16" />
                </div>
              </div>
              <div class="track-text">
                <div class="track-name" :title="track.song.name">{{ track.song.name }}</div>
                <div class="track-artist" :title="track.song.singer">
                  {{ track.song.singer || "未知歌手" }}
                </div>
              </div>
            </div>

            <div class="col-album" :title="track.song.album || ''">
              {{ track.song.album || "-" }}
            </div>

            <div class="col-actions">
              <button
                type="button"
                class="row-icon-btn"
                :class="{ 'is-fav': isCollected(track.song) }"
                :title="isCollected(track.song) ? '取消收藏' : '收藏'"
                @click.stop="toggleCollect(track.song)"
              >
                <n-icon :component="Heart" :size="16" />
              </button>
              <button
                type="button"
                class="row-icon-btn"
                title="下载"
                @click.stop="downloadTrack(track.song)"
              >
                <n-icon :component="Download" :size="16" />
              </button>
              <button
                type="button"
                class="row-icon-btn"
                title="下一首播放"
                @click.stop="playNextTrack(track.song)"
              >
                <n-icon :component="ListPlus" :size="16" />
              </button>
            </div>

            <div class="col-duration">
              {{ formatDuration(track.song.duration) }}
            </div>
          </div>

          <div v-if="canLoadMore" class="load-more-bar">
            <n-button
              secondary
              round
              :loading="loadingMore"
              @click="loadMore"
            >
              <template #icon>
                <n-icon :component="ChevronDown" />
              </template>
              加载更多
            </n-button>
          </div>
        </template>

        <div v-else class="detail-state-box">
          <n-empty :description="filterText.trim() ? '没有匹配的歌曲' : '暂无曲目数据'" />
        </div>
      </div>
    </div>

    <DownloadSongDialog ref="downloadDialogRef" />

    <RankingVolModal
      v-model:show="volModalVisible"
      :loading="volLoading"
      :options="volOptions"
      :selected-vol-id="selectedVolId"
      :title="displayTitle"
      @select="handleSelectVol"
    />

    <RankingIntroModal
      v-model:show="introModalVisible"
      :title="displayTitle"
      :intro="displayIntro"
      :update-text="displayUpdateText"
      :play-count-text="displayPlayCountText"
    />
  </div>
</template>

<script setup lang="ts">
import { getSourceDisplayName } from "@/musicQuality/musicSourceRuntime";
import { computed, onMounted, ref, toRaw, watch } from "vue";
import { useRoute, useRouter } from "vue-router";
import { NButton, NEmpty, NIcon, NInput, NSkeleton } from "naive-ui";
import {
  ArrowLeft,
  ChevronDown,
  Download,
  Heart,
  History,
  Info,
  ListPlus,
  Music2,
  Play,
  RefreshCw,
  Search,
} from "lucide-vue-next";
import DownloadSongDialog from "@/components/player/DownloadSongDialog.vue";
import RankingIntroModal from "@/components/ranking/RankingIntroModal.vue";
import RankingVolModal from "@/components/ranking/RankingVolModal.vue";
import { useSongDownload } from "@/composables/useSongDownload";
import { usePlaybackCommands } from "@/listenTogether/playbackCommands";
import { useAudioStore, useCollectStore } from "@/store";
import type { Song } from "@/types/song";
import type {
  RankingSource,
  RankingTrackItem,
  RankingVolOption,
  WyNewSongArea,
} from "@/types/ranking";
import {
  getKgRankingVols,
  getRankingDetail,
  getWyNewSongs,
} from "@/utils/api/rankingAPI";
import { formatDuration } from "@/utils/common";
import { getUserErrorMessage } from "@/utils/userErrorMessage";

defineOptions({ name: "RankingDetailView" });

const WY_NEW_SONG_AREAS: Array<{ label: string; value: WyNewSongArea }> = [
  { label: "全部", value: 0 },
  { label: "华语", value: 7 },
  { label: "欧美", value: 96 },
  { label: "日本", value: 8 },
  { label: "韩国", value: 16 },
];

const PAGE_SIZE = 50;

const route = useRoute();
const router = useRouter();
const audioStore = useAudioStore();
const collectStore = useCollectStore();
const playbackCommands = usePlaybackCommands();
const { downloadDialogRef, openDownloadDialog } = useSongDownload();

const source = computed<RankingSource>(() => {
  const raw = String(route.query.source ?? "kg").toLowerCase();
  if (raw === "wy" || raw === "qq") return raw;
  return "kg";
});
const sourceLabel = computed(() => getSourceDisplayName(source.value));
const rankingId = computed(() => String(route.query.id ?? ""));
const secondaryId = computed<number | undefined>(() => {
  const raw = route.query.secondaryId;
  if (raw === undefined || raw === null || raw === "") return undefined;
  const num = Number(raw);
  return Number.isFinite(num) ? num : undefined;
});
const updateCycleSec = computed<number | undefined>(() => {
  const raw = route.query.updateCycleSec;
  if (raw === undefined || raw === null || raw === "") return undefined;
  const num = Number(raw);
  return Number.isFinite(num) && num > 0 ? num : undefined;
});
const mode = computed(() => String(route.query.mode ?? ""));
const isWyNewSongsMode = computed(() => source.value === "wy" && mode.value === "wy-new-songs");
const supportsVol = computed(() => source.value === "kg" && route.query.supportsVol === "1");

const displayTitle = computed(() => detailMeta.value.titleDetail || String(route.query.name ?? "排行榜详情"));
const displayUpdateText = computed(() => detailMeta.value.updateText || String(route.query.updateText ?? ""));
const displayPlayCountText = computed(() => detailMeta.value.playCountText || String(route.query.playCountText ?? ""));
const displayCover = computed(() => detailMeta.value.coverUrl || String(route.query.coverUrl ?? ""));
const displayIntro = computed(() => detailMeta.value.intro || String(route.query.intro ?? ""));
const hasIntroAction = computed(() => source.value === "qq" || Boolean(displayIntro.value));

const detailMeta = ref({
  titleDetail: "",
  updateText: "",
  playCountText: "",
  coverUrl: "",
  issueText: "",
  intro: "",
});
const coverBroken = ref(false);

const tracks = ref<RankingTrackItem[]>([]);
const page = ref(1);
const hasMore = ref(false);
const loading = ref(false);
const loadingMore = ref(false);
const loadError = ref("");
const filterText = ref("");

const activeWyArea = ref<WyNewSongArea>(0);

const volModalVisible = ref(false);
const volLoading = ref(false);
const volOptions = ref<RankingVolOption[]>([]);
const selectedVolId = ref<number | undefined>(undefined);
const selectedVolLabel = ref("");

const introModalVisible = ref(false);

let detailGeneration = 0;

const filteredTracks = computed<RankingTrackItem[]>(() => {
  const keyword = filterText.value.trim().toLowerCase();
  if (!keyword) return tracks.value;
  return tracks.value.filter((track) =>
    `${track.song.name} ${track.song.singer ?? ""} ${track.song.album ?? ""}`
      .toLowerCase()
      .includes(keyword),
  );
});

const canLoadMore = computed(() => {
  if (isWyNewSongsMode.value) return false;
  if (source.value === "wy") return false;
  return hasMore.value && !filterText.value.trim();
});

function getDisplayRank(track: RankingTrackItem, index: number): number {
  if (typeof track.rank === "number" && track.rank > 0) return track.rank;
  return index + 1;
}

function isCurrentPlaying(song: Song): boolean {
  const cur = audioStore.currentSong;
  if (!cur) return false;
  return cur.source === song.source && String(cur.id) === String(song.id);
}

function isCollected(song: Song): boolean {
  return collectStore.containsSong(toRaw(song));
}

function toggleCollect(song: Song) {
  void collectStore.collectSong(toRaw(song));
}

function downloadTrack(song: Song) {
  openDownloadDialog(toRaw(song));
}

function playNextTrack(song: Song) {
  void playbackCommands.playNext(toRaw(song));
}

function playTrack(song: Song) {
  const list = filteredTracks.value.map((t) => toRaw(t.song));
  void playbackCommands.playSongFromList(list, toRaw(song));
}

function playAllTracks() {
  const list = filteredTracks.value.map((t) => toRaw(t.song));
  if (!list.length) return;
  void playbackCommands.playAll(list);
}

function goBack() {
  if (window.history.length > 1) {
    router.back();
  } else {
    void router.push("/ranking");
  }
}

async function fetchDetail(targetPage: number, append: boolean, forceRefresh = false) {
  const generation = ++detailGeneration;
  if (append) {
    loadingMore.value = true;
  } else {
    loading.value = true;
    loadError.value = "";
  }

  try {
    if (isWyNewSongsMode.value) {
      const list = await getWyNewSongs({ type: activeWyArea.value, forceRefresh });
      if (generation !== detailGeneration) return;
      tracks.value = list;
      hasMore.value = false;
      detailMeta.value = {
        titleDetail: String(route.query.name ?? "新歌速递"),
        updateText: "",
        playCountText: "",
        coverUrl: list[0]?.song.cover ?? "",
        issueText: "",
        intro: "",
      };
      return;
    }

    const isHistoricalVol =
      selectedVolId.value !== undefined && selectedVolId.value !== secondaryId.value;
    const res = await getRankingDetail({
      source: source.value,
      id: rankingId.value,
      secondaryId: selectedVolId.value ?? secondaryId.value,
      page: targetPage,
      pageSize: PAGE_SIZE,
      updateText: displayUpdateText.value || undefined,
      updateCycleSec: updateCycleSec.value,
      isHistoricalVol,
      forceRefresh,
    });
    if (generation !== detailGeneration) return;

    detailMeta.value = {
      titleDetail: res.titleDetail || detailMeta.value.titleDetail,
      updateText: res.updateText || detailMeta.value.updateText,
      playCountText: res.playCountText || detailMeta.value.playCountText,
      coverUrl: res.coverUrl || detailMeta.value.coverUrl,
      issueText: res.issueText || detailMeta.value.issueText,
      intro: res.intro || detailMeta.value.intro,
    };

    if (append) {
      tracks.value = [...tracks.value, ...(res.tracks ?? [])];
    } else {
      tracks.value = res.tracks ?? [];
    }
    page.value = targetPage;
    hasMore.value = source.value !== "wy" && Boolean(res.hasMore);
  } catch (error) {
    if (generation !== detailGeneration) return;
    const msg = getUserErrorMessage(error) || "榜单详情加载失败";
    if (!append) loadError.value = msg;
    window.$message?.error?.(msg);
  } finally {
    if (generation === detailGeneration) {
      loading.value = false;
      loadingMore.value = false;
    }
  }
}

function reload() {
  void fetchDetail(1, false, true);
}

function loadMore() {
  if (loadingMore.value || !canLoadMore.value) return;
  void fetchDetail(page.value + 1, true);
}

function switchWyArea(area: WyNewSongArea) {
  if (activeWyArea.value === area) return;
  activeWyArea.value = area;
  void fetchDetail(1, false);
}

async function openVolModal() {
  volModalVisible.value = true;
  if (volOptions.value.length) return;
  volLoading.value = true;
  try {
    volOptions.value = await getKgRankingVols({
      rankId: rankingId.value,
      rankCid: secondaryId.value,
    });
  } catch (error) {
    window.$message?.error?.(getUserErrorMessage(error) || "获取期数列表失败");
  } finally {
    volLoading.value = false;
  }
}

function handleSelectVol(option: RankingVolOption) {
  selectedVolId.value = option.volId;
  selectedVolLabel.value = option.label;
  tracks.value = [];
  void fetchDetail(1, false);
}

watch(
  () => [route.query.source, route.query.id, route.query.secondaryId, route.query.mode],
  () => {
    coverBroken.value = false;
    filterText.value = "";
    selectedVolId.value = secondaryId.value;
    selectedVolLabel.value = "";
    volOptions.value = [];
    tracks.value = [];
    detailMeta.value = { titleDetail: "", updateText: "", playCountText: "", coverUrl: "", issueText: "", intro: "" };
    void fetchDetail(1, false);
  },
);

onMounted(() => {
  selectedVolId.value = secondaryId.value;
  void fetchDetail(1, false);
});
</script>

<style scoped lang="scss">
.ranking-detail-page {
  display: flex;
  flex-direction: column;
  width: 100%;
  height: 100%;
  min-height: 0;
  min-width: 0;
  overflow: hidden;
  gap: 14px;
}

.detail-top-bar {
  flex: 0 0 auto;
  display: flex;
  align-items: center;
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

.detail-hero {
  flex: 0 0 auto;
  display: flex;
  align-items: center;
  gap: 20px;
  padding: 18px 20px;
  border-radius: var(--radius-control);
  border: 1px solid var(--border-subtle);
  background: var(--surface-card);
}

.hero-cover-wrap {
  flex: 0 0 140px;
  width: 140px;
  height: 140px;
  overflow: hidden;
  border-radius: var(--radius-control);
  background: var(--surface-control-hover);
}

.hero-cover {
  width: 100%;
  height: 100%;
  display: block;
  object-fit: cover;
}

.hero-cover-fallback {
  width: 100%;
  height: 100%;
  display: flex;
  align-items: center;
  justify-content: center;
  color: var(--text-tertiary);
}

.hero-info {
  flex: 1;
  min-width: 0;
  display: flex;
  flex-direction: column;
  gap: 10px;
}

.hero-badge-row {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 8px;
}

.source-pill {
  display: inline-flex;
  align-items: center;
  padding: 2px 10px;
  border-radius: var(--radius-pill);
  background: var(--color-primary);
  color: var(--text-on-accent);
  font-size: 11px;
  font-weight: 700;
  letter-spacing: 0.05em;
}

.meta-pill {
  display: inline-flex;
  align-items: center;
  padding: 2px 10px;
  border-radius: var(--radius-pill);
  border: 1px solid var(--border-subtle);
  background: var(--surface-elevated);
  color: var(--text-secondary);
  font-size: 12px;

  &.is-accent {
    border-color: var(--border-row-playing);
    background: var(--surface-row-playing);
    color: var(--text-accent);
  }
}

.hero-title {
  margin: 0;
  font-size: 24px;
  font-weight: 700;
  line-height: 1.25;
  color: var(--text-primary);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.hero-intro {
  margin: 0;
  font-size: 13px;
  line-height: 1.5;
  color: var(--text-secondary);
  display: -webkit-box;
  -webkit-line-clamp: 2;
  -webkit-box-orient: vertical;
  overflow: hidden;
}

.hero-actions {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 10px;
  margin-top: 2px;
}

.action-pill-btn {
  border-radius: var(--radius-pill);
}

.detail-filter-input {
  width: 210px;
}

.wy-area-bar {
  flex: 0 0 auto;
  display: flex;
  align-items: center;
  gap: 8px;
  flex-wrap: wrap;
}

.area-pill {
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
    color: var(--text-primary);
  }

  &.is-active {
    background: var(--surface-row-playing);
    border-color: var(--border-row-playing);
    color: var(--text-accent);
    font-weight: 600;
  }
}

.track-table-wrap {
  flex: 1;
  min-height: 0;
  display: flex;
  flex-direction: column;
  overflow: hidden;
  border-radius: var(--radius-control);
  border: 1px solid var(--border-subtle);
  background: var(--surface-card);
}

.track-table-head,
.track-row {
  display: grid;
  grid-template-columns: 52px minmax(0, 1.8fr) minmax(0, 1fr) 124px 72px;
  align-items: center;
  gap: 12px;
  padding: 0 16px;
}

.track-table-head {
  flex: 0 0 40px;
  font-size: 12px;
  font-weight: 600;
  color: var(--text-tertiary);
  border-bottom: 1px solid var(--border-subtle);
}

.track-table-scroll {
  flex: 1;
  min-height: 0;
  overflow-y: auto;
  padding: 6px 8px 12px;
}

.track-row {
  min-height: 56px;
  padding: 8px 10px;
  border-radius: var(--radius-control);
  border: 1px solid transparent;
  transition:
    background-color 0.16s ease,
    border-color 0.16s ease;

  &:hover {
    background: var(--surface-row-hover);
  }

  &.is-playing {
    background: var(--surface-row-playing);
    border-color: var(--border-row-playing);

    .track-name {
      color: var(--text-accent);
    }
  }
}

.col-index {
  display: flex;
  align-items: center;
  justify-content: center;
}

.rank-num {
  font-size: 14px;
  font-weight: 700;
  font-variant-numeric: tabular-nums;
  color: var(--text-tertiary);

  &.is-top {
    color: var(--text-accent);
  }
}

.col-song {
  display: flex;
  align-items: center;
  gap: 12px;
  min-width: 0;
}

.track-cover-wrap {
  flex: 0 0 40px;
  width: 40px;
  height: 40px;
  border-radius: var(--radius-control);
  overflow: hidden;
  background: var(--surface-control-hover);
  cursor: pointer;
}

.track-cover {
  width: 100%;
  height: 100%;
  object-fit: cover;
  display: block;
}

.track-cover-fallback {
  width: 100%;
  height: 100%;
  display: flex;
  align-items: center;
  justify-content: center;
  color: var(--text-tertiary);
}

.track-text {
  flex: 1;
  min-width: 0;
  display: flex;
  flex-direction: column;
  gap: 2px;
}

.track-name {
  font-size: 14px;
  font-weight: 600;
  line-height: 1.3;
  color: var(--text-primary);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.track-artist {
  font-size: 12px;
  line-height: 1.25;
  color: var(--text-secondary);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.col-album {
  min-width: 0;
  font-size: 13px;
  color: var(--text-secondary);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.col-actions {
  display: flex;
  align-items: center;
  justify-content: center;
  gap: 4px;
}

.row-icon-btn {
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
    background-color 0.16s ease,
    color 0.16s ease;

  &:hover {
    background: var(--surface-control-hover);
    color: var(--text-primary);
  }

  &.is-fav {
    color: #ff5d6c;
  }
}

.col-duration {
  text-align: right;
  font-size: 13px;
  font-variant-numeric: tabular-nums;
  color: var(--text-tertiary);
}

.load-more-bar {
  display: flex;
  justify-content: center;
  padding: 14px 0 4px;
}

.track-skeleton-list {
  display: flex;
  flex-direction: column;
  gap: 10px;
  padding: 10px 8px;
}

.track-skeleton-row {
  display: flex;
  align-items: center;
  gap: 12px;
}

.detail-state-box {
  padding: 56px 0;
  display: flex;
  align-items: center;
  justify-content: center;
}

@media (max-width: 820px) {
  .detail-hero {
    flex-direction: column;
    align-items: flex-start;
  }

  .track-table-head,
  .track-row {
    grid-template-columns: 44px minmax(0, 1fr) 112px 60px;
  }

  .col-album {
    display: none;
  }
}
</style>
