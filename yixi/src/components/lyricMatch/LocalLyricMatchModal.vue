<template>
  <AppModal
    :show="show"
    title="匹配歌词"
    :width="960"
    :close-disabled="saving"
    @update:show="emit('update:show', $event)"
    @after-leave="clearClosed"
  >
    <template #header>
      <div class="match-header">
        <div class="app-modal-title match-title">
          <n-icon :size="20" :component="Music2" />
          <span>匹配歌词</span>
        </div>

        <div v-if="target" class="target-pill" :title="targetTooltip">
          <img
            class="target-cover"
            :src="targetCoverUrl"
            :alt="target.name"
            @error="onTargetCoverError"
          />
          <div class="target-meta">
            <SongTitle class="target-name" :name="target.name" :song="target" />
            <span class="target-sub">
              {{ target.singer || "未知歌手" }}
              <template v-if="targetDurationMs > 0"> · {{ durationText(targetDurationMs) }}</template>
            </span>
          </div>
          <n-button
            v-if="canRestoreOriginal && target.source !== 'local'"
            round
            size="tiny"
            quaternary
            type="warning"
            :disabled="saving"
            title="移除手动匹配并恢复原歌词"
            @click="restoreOriginal"
          >
            <template #icon><n-icon :size="14" :component="RotateCcw" /></template>
            恢复原歌词
          </n-button>
        </div>

        <div class="header-search">
          <n-input
            v-model:value="keyword"
            class="search-input"
            size="small"
            placeholder="输入歌名或歌手搜索歌词"
            clearable
            :disabled="saving"
            @keyup.enter="submitSearch"
          >
            <template #prefix>
              <n-icon :size="15" :component="Search" />
            </template>
          </n-input>
          <n-button
            round
            size="small"
            type="primary"
            secondary
            :disabled="saving || !keyword.trim()"
            @click="submitSearch"
          >
            搜索
          </n-button>
        </div>
      </div>
    </template>

    <div class="match-shell">
      <!-- 音源切换栏 -->
      <div v-if="sourceOptions.length" class="source-bar">
        <AppSegmentedControl
          :model-value="activeSourceModel"
          label="歌词音源切换"
          :options="sourceOptions"
          size="compact"
          @update:model-value="selectSource"
        />
        <div class="source-actions">
          <span v-if="activeGroup?.status === 'ready' && activeGroup.cards.length > 1" class="kbd-hint">
            <kbd>↑</kbd><kbd>↓</kbd> 切候选
          </span>
          <n-button
            round
            size="small"
            quaternary
            :disabled="saving || !activeGroup || !keyword.trim()"
            title="重新搜索当前音源"
            @click="retryActiveSource"
          >
            <template #icon>
              <n-icon
                :size="15"
                :component="RefreshCw"
                :class="{ 'is-spinning': activeGroup?.status === 'loading' }"
              />
            </template>
            重试
          </n-button>
        </div>
      </div>

      <!-- 无可用音源 -->
      <div v-if="!groups.length" class="state-stage">
        <div class="state-card">
          <n-empty :description="runtime.localMode ? '联网后可匹配歌词' : '暂无可用歌词音源'" />
        </div>
      </div>

      <!-- 当前音源搜索中 / 空结果 / 失败 -->
      <div v-else-if="!activeGroup || activeGroup.status !== 'ready'" class="state-stage">
        <div class="state-card">
          <template v-if="activeGroup?.status === 'loading'">
            <n-spin size="medium" />
            <div class="state-title">正在匹配歌词…</div>
            <div class="state-desc">
              正在检索音源 {{ activeSourceLabel }} 的候选曲目并解析时间轴
            </div>
          </template>
          <template v-else-if="activeGroup?.status === 'empty'">
            <n-empty description="当前音源未找到可用候选，可切换其他音源或修改关键词" />
            <div class="state-actions">
              <n-button
                v-if="nextAvailableSource"
                round
                size="small"
                type="primary"
                secondary
                :disabled="saving"
                @click="selectSource(nextAvailableSource)"
              >
                切换到 {{ sourceLabel(nextAvailableSource) }}
              </n-button>
            </div>
          </template>
          <template v-else-if="activeGroup?.status === 'error'">
            <n-empty description="当前音源搜索失败，请重试或切换其他音源" />
            <div class="state-actions">
              <n-button round size="small" type="primary" secondary :disabled="saving" @click="retryActiveSource">
                <template #icon><n-icon :size="15" :component="RefreshCw" /></template>
                重新搜索
              </n-button>
            </div>
          </template>
          <template v-else>
            <n-empty description="输入歌名并点击搜索以匹配歌词" />
          </template>
        </div>
      </div>

      <!-- PC 双栏匹配工作台 -->
      <div v-else class="workspace">
        <!-- 左栏：候选卡片 -->
        <aside class="candidates-pane">
          <div class="pane-caption">
            <span>候选歌词 ({{ activeGroup.cards.length }})</span>
            <span class="pane-source-pill">音源 {{ activeSourceLabel }}</span>
          </div>
          <div class="candidate-list" @wheel.stop>
            <button
              v-for="(card, index) in activeGroup.cards"
              :key="card.song.id"
              type="button"
              class="candidate-card"
              :class="{ 'is-selected': index === selectedIndex }"
              :disabled="saving"
              @click="selectCandidate(index)"
            >
              <div class="card-top">
                <img
                  class="card-cover"
                  :src="cardCover(card.song)"
                  :alt="card.song.name"
                  loading="lazy"
                  @error="onImgError"
                />
                <div class="card-info">
                  <div class="card-title-row">
                    <strong class="card-title" :title="card.song.name">{{ card.song.name }}</strong>
                    <n-tag v-if="index === 0" size="tiny" :bordered="false" type="info">首推</n-tag>
                  </div>
                  <div class="card-artist" :title="candidateSubline(card.song)">
                    {{ candidateSubline(card.song) }}
                  </div>
                </div>
              </div>

              <div class="card-badges">
                <n-tag v-if="card.preview" size="tiny" :bordered="false" type="primary">
                  {{ card.preview.format }} · {{ card.preview.format === "LRC" ? "逐行" : "逐字" }}
                </n-tag>
                <n-tag v-else-if="card.status === 'loading'" size="tiny" :bordered="false">
                  加载中…
                </n-tag>
                <n-tag v-else-if="card.status === 'empty'" size="tiny" :bordered="false">
                  无歌词
                </n-tag>
                <n-tag v-else size="tiny" :bordered="false" type="error">
                  获取失败
                </n-tag>

                <n-tag
                  size="tiny"
                  :bordered="false"
                  :type="cardDurationMismatch(card.song) ? 'warning' : 'default'"
                >
                  {{ durationText(cardDurationMs(card.song)) }}
                  <template v-if="cardDurationMismatch(card.song)">
                    ({{ durationDiffLabel(card.song) }})
                  </template>
                </n-tag>

                <n-tag v-if="card.preview?.translation" size="tiny" :bordered="false">译</n-tag>
                <n-tag v-if="card.preview?.romanization" size="tiny" :bordered="false">音</n-tag>
              </div>

              <div class="card-snippet">
                <template v-if="card.preview">
                  <span v-for="(line, li) in cardSnippetLines(card.preview)" :key="li">{{ line }}</span>
                </template>
                <span v-else class="snippet-muted">
                  {{
                    card.status === "loading"
                      ? "正在拉取歌词预览…"
                      : card.status === "empty"
                        ? "该候选暂无可用歌词"
                        : "歌词拉取失败，选中后可重试"
                  }}
                </span>
              </div>
            </button>
          </div>
        </aside>

        <!-- 右栏：时间轴歌词检视舞台 -->
        <section class="inspector-stage">
          <template v-if="selectedCard">
            <header class="inspector-head">
              <div class="inspector-song">
                <img
                  class="inspector-cover"
                  :src="cardCover(selectedCard.song)"
                  :alt="selectedCard.song.name"
                  @error="onImgError"
                />
                <div class="inspector-meta">
                  <SongTitle
                    class="inspector-title"
                    :name="selectedCard.song.name"
                    :song="candidateSongTagModel(selectedCard.song)"
                  />
                  <div class="inspector-sub">
                    <span class="ellipsis">{{ candidateSubline(selectedCard.song) }}</span>
                    <n-tag v-if="selectedCard.preview" size="tiny" :bordered="false" type="primary">
                      {{ selectedCard.preview.format }} ·
                      {{ selectedCard.preview.format === "LRC" ? "逐行" : "逐字" }}
                    </n-tag>
                  </div>
                </div>
              </div>

              <div v-if="selectedCard.status === 'ready'" class="inspector-controls">
                <AppSegmentedControl
                  v-model="secondaryView"
                  label="副歌词预览切换"
                  :options="secondaryViewOptions"
                  size="compact"
                />
                <n-button
                  round
                  size="tiny"
                  :type="showTimestamp ? 'primary' : 'default'"
                  :secondary="showTimestamp"
                  :quaternary="!showTimestamp"
                  title="显示或隐藏时间轴"
                  @click="showTimestamp = !showTimestamp"
                >
                  <template #icon><n-icon :size="13" :component="Clock" /></template>
                  时间
                </n-button>
              </div>
            </header>

            <div
              v-if="selectedCard.status === 'ready' && cardDurationMismatch(selectedCard.song)"
              class="mismatch-banner"
            >
              <n-icon :size="15" :component="CircleAlert" />
              <span>
                时长差异 {{ durationDiffLabel(selectedCard.song) }}（当前
                {{ durationText(targetDurationMs) }} / 候选
                {{ durationText(cardDurationMs(selectedCard.song)) }}），可能为不同版本，时间轴或有偏移。
              </span>
            </div>

            <div v-if="selectedCard.status === 'loading'" class="inspector-state">
              <n-spin size="medium" />
              <span>正在加载歌词内容…</span>
            </div>

            <div v-else-if="selectedCard.status === 'empty'" class="inspector-state">
              <n-empty size="small" description="该候选暂无可用歌词，可选择左侧其他候选或切换音源" />
            </div>

            <div v-else-if="selectedCard.status === 'error'" class="inspector-state">
              <n-empty size="small" description="歌词获取失败，可点击下方按钮重试" />
              <n-button
                round
                size="small"
                type="primary"
                secondary
                :disabled="saving"
                @click="loadCard(activeGroup, selectedCard)"
              >
                <template #icon><n-icon :size="15" :component="RefreshCw" /></template>
                重试加载歌词
              </n-button>
            </div>

            <div v-else ref="lyricScrollRef" class="lyric-scroll" @wheel.stop>
              <div
                v-for="(line, lineIdx) in selectedCard.preview?.lines ?? []"
                :key="`${line.startTime}-${lineIdx}`"
                class="lyric-row"
                :class="{ 'is-no-time': !showTimestamp }"
              >
                <span v-if="showTimestamp" class="lyric-time">{{ line.timeText }}</span>
                <div class="lyric-texts">
                  <span class="lyric-main">{{ line.text }}</span>
                  <span
                    v-if="secondaryView === 'translation' && line.translation"
                    class="lyric-secondary"
                  >
                    {{ line.translation }}
                  </span>
                  <span
                    v-else-if="secondaryView === 'romanization' && line.romanization"
                    class="lyric-secondary is-roman"
                  >
                    {{ line.romanization }}
                  </span>
                </div>
              </div>
            </div>

            <footer class="inspector-footer">
              <div class="match-diagnostics">
                <span
                  class="diag-dot"
                  :class="{
                    'is-warn': selectedCard.status === 'ready' && cardDurationMismatch(selectedCard.song),
                    'is-muted': selectedCard.status !== 'ready',
                  }"
                />
                <span class="ellipsis">{{ diagnosticsText }}</span>
              </div>
              <div class="footer-actions">
                <n-button
                  v-if="selectedCard.status === 'ready'"
                  round
                  size="small"
                  quaternary
                  :disabled="saving"
                  @click="copyPreviewText(selectedCard)"
                >
                  <template #icon><n-icon :size="14" :component="Copy" /></template>
                  复制文本
                </n-button>
                <n-button
                  v-if="selectedCard.status === 'ready'"
                  round
                  size="small"
                  type="primary"
                  :loading="saving"
                  :disabled="saving"
                  @click="confirmCard(activeGroup, selectedCard)"
                >
                  <template #icon><n-icon :size="15" :component="Check" /></template>
                  使用此歌词
                </n-button>
                <n-button
                  v-else-if="selectedCard.status === 'error'"
                  round
                  size="small"
                  :disabled="saving"
                  @click="loadCard(activeGroup, selectedCard)"
                >
                  <template #icon><n-icon :size="15" :component="RefreshCw" /></template>
                  点击重试
                </n-button>
              </div>
            </footer>
          </template>
        </section>
      </div>
    </div>
  </AppModal>
</template>

<script setup lang="ts">
import { computed, nextTick, onBeforeUnmount, reactive, ref, watch } from "vue";
import { NButton, NEmpty, NIcon, NInput, NSpin, NTag } from "naive-ui";
import { Check, CircleAlert, Clock, Copy, Music2, RefreshCw, RotateCcw, Search } from "lucide-vue-next";
import AppModal from "@/components/common/AppModal.vue";
import AppSegmentedControl from "@/components/common/AppSegmentedControl.vue";
import SongTitle from "@/components/common/SongTitle.vue";
import { useSongCoverUrl } from "@/composables/useSongCoverUrl";
import {
  hasDurationMismatch,
  lyricPreview,
  makeLimiter,
  resolveLyricMatchSources,
  type LyricPreviewResult,
} from "@/lyricMatch/lyricMatchPolicy";
import { getSourceTagLabel } from "@/musicQuality/musicSourceRuntime";
import { useRuntimeConfigStore } from "@/store/runtimeConfig";
import type { LocalLyricPayload, LocalLyricSource } from "@/types/localLyricMatch";
import type { Song } from "@/types/song";
import { searchMusic } from "@/utils/api/musicAPI";
import { defaultSongCover } from "@/utils/common";
import { convertor } from "@/utils/convertor";
import { captureLibraryRevision, isCurrentLibraryRevision } from "@/utils/libraryIdentity";
import { getSongCoverUrl } from "@/utils/songCoverUrl";

type Card = {
  song: Song;
  status: "loading" | "ready" | "empty" | "error";
  revision: number;
  lyrics?: LocalLyricPayload;
  preview?: LyricPreviewResult;
};

type Group = {
  source: LocalLyricSource;
  status: "idle" | "loading" | "ready" | "empty" | "error";
  revision: number;
  cards: Card[];
  selectedIndex: number;
  userSelected: boolean;
};

type SecondaryPreviewMode = "origin" | "translation" | "romanization";

const props = defineProps<{
  show: boolean;
  target: Song | null;
  canRestoreOriginal?: boolean;
}>();

const emit = defineEmits<{
  "update:show": [boolean];
  saved: [Song];
}>();

const runtime = useRuntimeConfigStore();
const keyword = ref("");
const groups = ref<Group[]>([]);
const activeSource = ref<LocalLyricSource | "">("");
const saving = ref(false);
const showTimestamp = ref(true);
const secondaryView = ref<SecondaryPreviewMode>("origin");
const lyricScrollRef = ref<HTMLElement | null>(null);

const searchLimit = makeLimiter(3);
const lyricLimit = makeLimiter(6);
let generation = 0;

const targetRef = computed(() => props.target);
const { coverUrl: targetCoverUrl, onCoverError: onTargetCoverError } = useSongCoverUrl(targetRef, 240);

const targetDurationMs = computed(() => Number(props.target?.durationMs || props.target?.duration || 0));

const targetTooltip = computed(() => {
  if (!props.target) return "";
  const singer = props.target.singer || "未知歌手";
  const dur = targetDurationMs.value > 0 ? ` · ${durationText(targetDurationMs.value)}` : "";
  return `${props.target.name} - ${singer}${dur}`;
});

const activeGroup = computed<Group | null>(
  () => groups.value.find((group) => group.source === activeSource.value) ?? groups.value[0] ?? null
);

const activeSourceModel = computed<LocalLyricSource>(
  () => (activeGroup.value?.source ?? "kg") as LocalLyricSource
);

const activeSourceLabel = computed(() =>
  activeGroup.value ? sourceLabel(activeGroup.value.source) : ""
);

const selectedIndex = computed(() => {
  const group = activeGroup.value;
  if (!group || !group.cards.length) return 0;
  return Math.min(Math.max(group.selectedIndex, 0), group.cards.length - 1);
});

const selectedCard = computed<Card | null>(() => {
  const group = activeGroup.value;
  if (!group || !group.cards.length) return null;
  return group.cards[selectedIndex.value] ?? group.cards[0] ?? null;
});

const sourceOptions = computed(() =>
  groups.value.map((group) => {
    const readyCount = group.cards.filter((card) => card.status === "ready").length;
    const badge =
      group.status === "loading"
        ? "…"
        : group.status === "ready"
          ? readyCount || group.cards.length
          : group.status === "empty"
            ? 0
            : group.status === "error"
              ? "!"
              : undefined;
    return {
      value: group.source,
      label: sourceLabel(group.source),
      badge,
      disabled: saving.value,
    };
  })
);

const nextAvailableSource = computed<LocalLyricSource | null>(() => {
  const list = groups.value;
  if (list.length <= 1 || !activeGroup.value) return null;
  const idx = list.findIndex((item) => item.source === activeGroup.value?.source);
  for (let offset = 1; offset < list.length; offset += 1) {
    const candidate = list[(idx + offset) % list.length];
    if (candidate.status !== "empty") return candidate.source;
  }
  return list[(idx + 1) % list.length]?.source ?? null;
});

const secondaryViewOptions = computed(() => {
  const preview = selectedCard.value?.preview;
  return [
    { value: "origin" as const, label: "原词" },
    { value: "translation" as const, label: "译", disabled: !preview?.translation },
    { value: "romanization" as const, label: "音", disabled: !preview?.romanization },
  ];
});

const diagnosticsText = computed(() => {
  const card = selectedCard.value;
  if (!card) return "";
  if (card.status === "loading") return "正在解析歌词时间轴…";
  if (card.status === "empty") return "该候选暂无可用歌词";
  if (card.status === "error") return "歌词拉取失败";
  const count = card.preview?.lines.length ?? 0;
  const targetMs = targetDurationMs.value;
  const remoteMs = cardDurationMs(card.song);
  if (targetMs > 0 && remoteMs > 0) {
    const status = cardDurationMismatch(card.song)
      ? `相差 ${durationDiffLabel(card.song)}，建议核对`
      : "时长吻合";
    return `共 ${count} 行 · ${durationText(targetMs)} → ${durationText(remoteMs)}（${status}）`;
  }
  return `共 ${count} 行 · 时长 ${durationText(remoteMs)}`;
});

function sourceLabel(source: LocalLyricSource): string {
  return getSourceTagLabel(source, source === "kw");
}

function durationText(ms: number): string {
  if (!(ms > 0)) return "--:--";
  const sec = Math.floor(ms / 1000);
  return `${String(Math.floor(sec / 60)).padStart(2, "0")}:${String(sec % 60).padStart(2, "0")}`;
}

function cardDurationMs(song: Song): number {
  return Number(song.durationMs || song.duration || 0);
}

function cardDurationMismatch(song: Song): boolean {
  return hasDurationMismatch(targetDurationMs.value, cardDurationMs(song));
}

function durationDiffLabel(song: Song): string {
  const diffSec = Math.round((cardDurationMs(song) - targetDurationMs.value) / 1000);
  return `${diffSec > 0 ? "+" : ""}${diffSec}s`;
}

function cardCover(song: Song): string {
  return getSongCoverUrl(song, 240, defaultSongCover) || defaultSongCover;
}

function onImgError(event: Event) {
  const img = event.target as HTMLImageElement | null;
  if (img && img.src !== defaultSongCover) img.src = defaultSongCover;
}

function candidateSubline(song: Song): string {
  const singer = song.singer || "未知歌手";
  return song.album ? `${singer} · ${song.album}` : singer;
}

function candidateSongTagModel(song: Song) {
  return {
    source: song.source,
    showKuwoMusicServiceLabel: song.source === "kw",
  };
}

function cardSnippetLines(preview: LyricPreviewResult): string[] {
  return preview.lines.slice(0, 2).map((line) => line.text.trim()).filter(Boolean);
}

function current(g: number, group: Group, revision: number): boolean {
  return props.show && g === generation && group.revision === revision;
}

function mapSongs(source: LocalLyricSource, response: any): Song[] {
  let songs: Song[] = [];
  if (response?.route === "music-service") {
    songs = (Array.isArray(response.items) ? response.items : []).map((item: any) => ({
      id: String(item.id || ""),
      urlParam: String(item.urlParam || item.id || ""),
      source,
      name: String(item.name || ""),
      singer: String(item.singer || ""),
      album: String(item.album || ""),
      cover: String(item.cover || ""),
      duration: Number(item.durationMs || item.duration || 0),
      musicServiceExtra: item.musicServiceExtra,
    }));
  } else if (source === "kg") {
    songs = (response?.data?.lists || response?.data?.songs || []).map(convertor.KG.convertKGSearchSong);
  } else if (source === "wy") {
    songs = (response?.result?.songs || []).map(convertor.WY.convertCloudSearchSong);
  }
  return [...new Map(songs.filter((song) => song.id && song.name).map((song) => [song.id, song])).values()].slice(0, 3);
}

function maybeAutoFocusReadyCard(group: Group) {
  if (group.userSelected) return;
  const currentCard = group.cards[group.selectedIndex];
  if (currentCard?.status === "ready") return;
  const firstReadyIndex = group.cards.findIndex((item) => item.status === "ready");
  if (firstReadyIndex >= 0) group.selectedIndex = firstReadyIndex;
}

async function searchGroup(group: Group) {
  const g = generation;
  const rev = ++group.revision;
  const key = keyword.value.trim();
  if (!key || saving.value) return;
  group.status = "loading";
  group.cards = [];
  group.selectedIndex = 0;
  group.userSelected = false;
  try {
    const res = await searchLimit(
      () =>
        searchMusic({
          source: group.source,
          keywords: key,
          page: 1,
          pageSize: 3,
          preview: true,
          ...(group.source === "kw" ? { searchRoute: "music-service" as const } : {}),
        }),
      () => current(g, group, rev)
    );
    if (!current(g, group, rev)) return;
    group.cards = mapSongs(group.source, res).map((song) =>
      reactive({ song, status: "loading" as const, revision: 0 })
    );
    group.status = group.cards.length ? "ready" : "empty";
    for (const card of group.cards) void loadCard(group, card);
  } catch {
    if (current(g, group, rev)) group.status = "error";
  }
}

async function loadCard(group: Group, card: Card) {
  const g = generation;
  const rev = group.revision;
  const attempt = ++card.revision;
  const valid = () => current(g, group, rev) && card.revision === attempt;
  card.status = "loading";
  card.preview = undefined;
  card.lyrics = undefined;
  try {
    const song = card.song;
    const lyrics = await lyricLimit(
      () =>
        window.electronAPI.fetchLyrics({
          source: song.source,
          id: song.id,
          hash: song.urlParam,
          musicServiceExtra: song.musicServiceExtra ? { ...song.musicServiceExtra } : undefined,
          preview: true,
        }),
      valid
    );
    if (!valid()) return;
    const preview = lyricPreview(lyrics);
    if (!preview) {
      card.status = "empty";
      maybeAutoFocusReadyCard(group);
      return;
    }
    card.lyrics = lyrics;
    card.preview = preview;
    card.status = "ready";
    maybeAutoFocusReadyCard(group);
  } catch {
    if (valid()) {
      card.status = "error";
      maybeAutoFocusReadyCard(group);
    }
  }
}

function initGroupsAndSearch(preferredSource?: LocalLyricSource | "") {
  if (!props.show || saving.value) return;
  generation += 1;
  const sources = resolveLyricMatchSources(runtime.bootstrapSnapshot, runtime.localMode);
  groups.value = sources.map((source) =>
    reactive<Group>({
      source,
      status: "idle",
      revision: 0,
      cards: [],
      selectedIndex: 0,
      userSelected: false,
    })
  );
  if (!groups.value.length) {
    activeSource.value = "";
    return;
  }
  const picked =
    (preferredSource && sources.includes(preferredSource) ? preferredSource : null) ??
    (sources.includes("kg") ? "kg" : sources[0]);
  activeSource.value = picked;
  if (keyword.value.trim()) {
    const targetGroup = groups.value.find((group) => group.source === picked);
    if (targetGroup) void searchGroup(targetGroup);
  }
}

function submitSearch() {
  if (!props.show || saving.value) return;
  if (!keyword.value.trim()) {
    window.$message?.warning("请输入歌名或歌手");
    return;
  }
  initGroupsAndSearch(activeSource.value);
}

function selectSource(source: LocalLyricSource) {
  if (saving.value) return;
  activeSource.value = source;
  const group = groups.value.find((item) => item.source === source);
  if (group && group.status === "idle" && keyword.value.trim()) {
    void searchGroup(group);
  }
}

function retryActiveSource() {
  const group = activeGroup.value;
  if (!group || saving.value || !keyword.value.trim()) return;
  void searchGroup(group);
}

function selectCandidate(index: number) {
  const group = activeGroup.value;
  if (!group || saving.value) return;
  group.selectedIndex = index;
  group.userSelected = true;
}

function copyPreviewText(card: Card) {
  const text = card.preview?.text;
  if (!text) return;
  void navigator.clipboard
    ?.writeText(text)
    .then(() => window.$message?.success("已复制歌词文本"))
    .catch(() => window.$message?.error("复制失败"));
}

async function confirmCard(group: Group, card: Card) {
  const target = props.target;
  const lyrics = card.lyrics;
  const g = generation;
  const rev = group.revision;
  const attempt = card.revision;
  if (!target || !lyrics || card.status !== "ready" || saving.value) return;
  const identity = await captureLibraryRevision();
  const valid = () =>
    current(g, group, rev) &&
    card.revision === attempt &&
    props.target?.id === target.id &&
    props.target.source === target.source &&
    isCurrentLibraryRevision(identity) &&
    !runtime.localMode;
  if (!valid()) return;
  const song = card.song;
  window.$dialog.warning({
    title: "使用该歌词？",
    content:
      `将「${song.name}」的歌词应用到歌曲「${target.name}」。\n` +
      `${song.singer || "未知歌手"} · ${sourceLabel(group.source)} · ${card.preview?.format}` +
      (hasDurationMismatch(target.durationMs || target.duration, song.durationMs || song.duration)
        ? "\n\n歌曲版本可能不同，歌词时间轴可能不一致。"
        : ""),
    positiveText: "确认使用",
    negativeText: "取消",
    onPositiveClick: async () => {
      if (!valid() || saving.value) return false;
      saving.value = true;
      try {
        const input = {
          id: target.id,
          sourceType: group.source,
          sourceSongId: song.id,
          sourceSongName: song.name,
          sourceArtist: song.singer,
          sourceDurationMs: song.durationMs || song.duration,
          lyrics: { ...lyrics },
        };
        if (target.source === "local") await window.electronAPI.saveLocalLyricMatch(input);
        else await window.electronAPI.saveOnlineLyricMatch({ ...input, source: target.source });
        if (valid()) {
          emit("saved", target);
          emit("update:show", false);
          window.$message.success("歌词匹配成功");
        }
      } catch {
        window.$message.error("歌词保存失败，请重试");
        return false;
      } finally {
        saving.value = false;
      }
    },
  });
}

function restoreOriginal() {
  const target = props.target;
  if (!target || target.source === "local" || !props.canRestoreOriginal || saving.value) return;
  const { id, source } = target;
  const revision = generation;
  const valid = () =>
    props.show && generation === revision && props.target?.id === id && props.target.source === source;
  window.$dialog.warning({
    title: "恢复原歌词？",
    content: "将移除这首歌曲的手动匹配并恢复原歌词来源。",
    positiveText: "恢复原歌词",
    negativeText: "取消",
    onPositiveClick: async () => {
      if (!valid() || saving.value) return;
      saving.value = true;
      try {
        await window.electronAPI.removeOnlineLyricMatch({ id, source });
        if (valid()) {
          emit("saved", target);
          emit("update:show", false);
          window.$message.success("已恢复原歌词");
        }
      } catch {
        window.$message.error("恢复原歌词失败，请重试");
        return false;
      } finally {
        saving.value = false;
      }
    },
  });
}

function handleKeydown(event: KeyboardEvent) {
  if (!props.show || saving.value) return;
  const group = activeGroup.value;
  if (!group || group.status !== "ready" || group.cards.length <= 1) return;
  const activeEl = document.activeElement;
  if (activeEl instanceof HTMLInputElement || activeEl instanceof HTMLTextAreaElement) return;
  if (event.key === "ArrowDown") {
    event.preventDefault();
    selectCandidate((selectedIndex.value + 1) % group.cards.length);
  } else if (event.key === "ArrowUp") {
    event.preventDefault();
    selectCandidate((selectedIndex.value - 1 + group.cards.length) % group.cards.length);
  }
}

watch(
  () => selectedCard.value?.preview,
  (preview) => {
    if (secondaryView.value === "translation" && !preview?.translation) {
      secondaryView.value = "origin";
    } else if (secondaryView.value === "romanization" && !preview?.romanization) {
      secondaryView.value = "origin";
    }
    void nextTick(() => {
      if (lyricScrollRef.value) lyricScrollRef.value.scrollTop = 0;
    });
  }
);

watch(
  () => props.show,
  (visible) => {
    if (visible) window.addEventListener("keydown", handleKeydown);
    else window.removeEventListener("keydown", handleKeydown);
  },
  { immediate: true }
);

watch(
  () => [props.show, props.target?.source, props.target?.id] as const,
  ([show]) => {
    generation += 1;
    if (!show || !props.target) return;
    keyword.value =
      props.target.name?.trim() ||
      (props.target.filePath || "").split(/[\\/]/).pop()?.replace(/\.[^.]+$/, "") ||
      "";
    secondaryView.value = "origin";
    initGroupsAndSearch("kg");
  },
  { immediate: true }
);

function clearClosed() {
  if (!props.show) {
    groups.value = [];
    activeSource.value = "";
  }
}

onBeforeUnmount(() => {
  generation += 1;
  window.removeEventListener("keydown", handleKeydown);
});
</script>

<style scoped lang="scss">
.match-header {
  display: flex;
  align-items: center;
  gap: 12px;
  min-width: 0;
  padding-right: 12px;
}

.match-title {
  flex-shrink: 0;
}

.target-pill {
  display: inline-flex;
  align-items: center;
  gap: 8px;
  padding: 4px 8px 4px 5px;
  border-radius: var(--radius-control);
  background: var(--surface-input);
  border: 1px solid var(--border-subtle);
  max-width: 330px;
  min-width: 0;
}

.target-cover {
  width: 28px;
  height: 28px;
  border-radius: 7px;
  object-fit: cover;
  flex-shrink: 0;
  border: 1px solid var(--border-subtle);
}

.target-meta {
  display: flex;
  flex-direction: column;
  gap: 1px;
  min-width: 0;
}

.target-name {
  font-size: 12.5px;
  font-weight: 600;
  color: var(--text-primary);
}

.target-sub {
  font-size: 11px;
  color: var(--text-secondary);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  font-variant-numeric: tabular-nums;
}

.header-search {
  margin-left: auto;
  display: flex;
  align-items: center;
  gap: 8px;
  width: min(320px, 40%);
  min-width: 200px;
}

.search-input {
  flex: 1;
  min-width: 0;
}

.match-shell {
  display: flex;
  flex-direction: column;
  gap: 14px;
  height: min(540px, calc(100vh - 170px));
  min-height: 360px;
  color: var(--text-primary);
}

.source-bar {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  flex-wrap: wrap;
  flex-shrink: 0;
}

.source-actions {
  display: inline-flex;
  align-items: center;
  gap: 10px;
  flex-shrink: 0;
}

.kbd-hint {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  font-size: 11.5px;
  color: var(--text-tertiary);

  kbd {
    padding: 1px 5px;
    border-radius: 5px;
    background: var(--surface-input);
    border: 1px solid var(--border-subtle);
    font: inherit;
    font-size: 10.5px;
    font-weight: 600;
    color: var(--text-secondary);
  }
}

.is-spinning {
  animation: match-spin 0.8s linear infinite;
}

@keyframes match-spin {
  to {
    transform: rotate(360deg);
  }
}

.state-stage {
  flex: 1;
  min-height: 0;
  display: flex;
  align-items: center;
  justify-content: center;
}

.state-card {
  width: min(440px, 100%);
  padding: 36px 28px;
  border-radius: calc(var(--radius-control) + 4px);
  background: linear-gradient(180deg, var(--surface-row-hover) 0%, var(--surface-card) 100%);
  border: 1px solid var(--border-subtle);
  box-shadow: var(--shadow-card);
  display: flex;
  flex-direction: column;
  align-items: center;
  text-align: center;
  gap: 12px;
}

.state-title {
  font-size: 14.5px;
  font-weight: 700;
  color: var(--text-primary);
}

.state-desc {
  font-size: 12.5px;
  color: var(--text-secondary);
}

.state-actions {
  margin-top: 4px;
}

/* PC 双栏匹配工作台 */
.workspace {
  flex: 1;
  min-height: 0;
  display: grid;
  grid-template-columns: 332px minmax(0, 1fr);
  gap: 16px;
}

.candidates-pane {
  min-width: 0;
  min-height: 0;
  display: flex;
  flex-direction: column;
  gap: 10px;
}

.pane-caption {
  display: flex;
  align-items: center;
  justify-content: space-between;
  padding: 0 2px;
  font-size: 12px;
  font-weight: 600;
  color: var(--text-secondary);
  flex-shrink: 0;
}

.pane-source-pill {
  font-size: 11.5px;
  font-weight: 600;
  color: var(--text-tertiary);
}

.candidate-list {
  flex: 1;
  min-height: 0;
  overflow-y: auto;
  overscroll-behavior: contain;
  display: flex;
  flex-direction: column;
  gap: 10px;
  padding: 2px 4px 6px 2px;
}

.candidate-card {
  position: relative;
  display: flex;
  flex-direction: column;
  gap: 9px;
  padding: 13px;
  border-radius: calc(var(--radius-control) + 2px);
  border: 1px solid var(--border-subtle);
  background: var(--surface-card);
  color: var(--text-primary);
  text-align: left;
  cursor: pointer;
  font: inherit;
  transition: transform 180ms cubic-bezier(0.22, 1, 0.36, 1),
    background-color 180ms ease,
    border-color 180ms ease,
    box-shadow 180ms ease;

  &:hover:not(:disabled) {
    background: var(--surface-row-hover);
    border-color: var(--border-strong);
    transform: translateY(-1px);
  }

  &.is-selected {
    background: linear-gradient(180deg, var(--surface-row-selected) 0%, var(--surface-card) 100%);
    border-color: var(--border-row-selected);
    box-shadow: var(--shadow-card);

    &::before {
      content: "";
      position: absolute;
      left: 0;
      top: 14px;
      bottom: 14px;
      width: 3px;
      border-radius: 0 3px 3px 0;
      background: var(--text-accent);
    }

    .card-title {
      color: var(--text-accent);
    }
  }

  &:disabled {
    opacity: 0.6;
    cursor: default;
  }
}

.card-top {
  display: flex;
  align-items: center;
  gap: 10px;
  min-width: 0;
}

.card-cover {
  width: 44px;
  height: 44px;
  border-radius: var(--radius-control);
  object-fit: cover;
  flex-shrink: 0;
  border: 1px solid var(--border-subtle);
}

.card-info {
  flex: 1;
  min-width: 0;
  display: flex;
  flex-direction: column;
  gap: 2px;
}

.card-title-row {
  display: flex;
  align-items: center;
  gap: 6px;
  min-width: 0;
}

.card-title {
  font-size: 13.5px;
  font-weight: 700;
  color: var(--text-primary);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.card-artist {
  font-size: 12px;
  color: var(--text-secondary);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.card-badges {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 5px;
  font-variant-numeric: tabular-nums;
}

.card-snippet {
  display: flex;
  flex-direction: column;
  gap: 2px;
  padding-top: 8px;
  border-top: 1px dashed var(--border-subtle);
  font-size: 12px;
  line-height: 1.5;
  color: var(--text-secondary);

  span {
    overflow: hidden;
    text-overflow: ellipsis;
    white-space: nowrap;
  }
}

.snippet-muted {
  color: var(--text-tertiary);
}

/* 右栏歌词检视舞台 */
.inspector-stage {
  min-width: 0;
  min-height: 0;
  border-radius: calc(var(--radius-control) + 4px);
  background: linear-gradient(180deg, var(--surface-row-hover) 0%, var(--surface-card) 34%, var(--surface-card) 100%);
  border: 1px solid var(--border-subtle);
  box-shadow: var(--shadow-card);
  display: flex;
  flex-direction: column;
  overflow: hidden;
}

.inspector-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  padding: 14px 16px 12px;
  border-bottom: 1px solid var(--border-subtle);
  flex-shrink: 0;
}

.inspector-song {
  display: flex;
  align-items: center;
  gap: 11px;
  min-width: 0;
}

.inspector-cover {
  width: 46px;
  height: 46px;
  border-radius: var(--radius-control);
  object-fit: cover;
  flex-shrink: 0;
  border: 1px solid var(--border-subtle);
}

.inspector-meta {
  display: flex;
  flex-direction: column;
  gap: 3px;
  min-width: 0;
}

.inspector-title {
  font-size: 14.5px;
  font-weight: 700;
  color: var(--text-primary);
}

.inspector-sub {
  display: flex;
  align-items: center;
  gap: 8px;
  min-width: 0;
  font-size: 12px;
  color: var(--text-secondary);
}

.inspector-controls {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  flex-shrink: 0;
}

.mismatch-banner {
  margin: 10px 16px 0;
  padding: 8px 11px;
  border-radius: var(--radius-control);
  background: rgba(245, 158, 11, 0.12);
  border: 1px solid rgba(245, 158, 11, 0.28);
  color: #d97706;
  font-size: 12px;
  line-height: 1.5;
  display: flex;
  align-items: center;
  gap: 7px;
  flex-shrink: 0;
}

.inspector-state {
  flex: 1;
  min-height: 0;
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  gap: 12px;
  padding: 20px;
  color: var(--text-secondary);
  font-size: 13px;
}

.lyric-scroll {
  flex: 1;
  min-height: 0;
  overflow-y: auto;
  overscroll-behavior: contain;
  padding: 14px 16px 18px;
  -webkit-mask-image: linear-gradient(to bottom, transparent 0%, #000 14px, #000 calc(100% - 18px), transparent 100%);
  mask-image: linear-gradient(to bottom, transparent 0%, #000 14px, #000 calc(100% - 18px), transparent 100%);
}

.lyric-row {
  display: grid;
  grid-template-columns: 48px minmax(0, 1fr);
  align-items: baseline;
  gap: 10px;
  padding: 5px 8px;
  border-radius: 8px;
  transition: background-color 140ms ease;

  &:hover {
    background: var(--surface-row-hover);
  }

  &.is-no-time {
    grid-template-columns: minmax(0, 1fr);
  }
}

.lyric-time {
  font-size: 11.5px;
  font-weight: 600;
  color: var(--text-tertiary);
  font-variant-numeric: tabular-nums;
  user-select: none;
}

.lyric-texts {
  display: flex;
  flex-direction: column;
  gap: 2px;
  min-width: 0;
}

.lyric-main {
  font-size: 13.5px;
  line-height: 1.55;
  color: var(--text-primary);
  overflow-wrap: anywhere;
}

.lyric-secondary {
  font-size: 12px;
  line-height: 1.45;
  color: var(--text-secondary);
  overflow-wrap: anywhere;

  &.is-roman {
    color: var(--text-tertiary);
  }
}

.inspector-footer {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  padding: 11px 16px;
  border-top: 1px solid var(--border-subtle);
  background: var(--surface-panel);
  flex-shrink: 0;
}

.match-diagnostics {
  display: flex;
  align-items: center;
  gap: 7px;
  min-width: 0;
  font-size: 12px;
  color: var(--text-secondary);
  font-variant-numeric: tabular-nums;
}

.diag-dot {
  width: 7px;
  height: 7px;
  border-radius: 50%;
  background: #10b981;
  flex-shrink: 0;

  &.is-warn {
    background: #f59e0b;
  }

  &.is-muted {
    background: var(--text-tertiary);
  }
}

.footer-actions {
  display: inline-flex;
  align-items: center;
  gap: 8px;
  flex-shrink: 0;
}

.ellipsis {
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

@media (max-width: 820px) {
  .match-header {
    flex-wrap: wrap;
  }

  .header-search {
    width: 100%;
    margin-left: 0;
  }

  .workspace {
    grid-template-columns: 1fr;
  }

  .candidates-pane {
    max-height: 210px;
  }
}
</style>
