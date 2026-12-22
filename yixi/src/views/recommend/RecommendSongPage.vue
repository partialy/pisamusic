<template>
  <div class="recommend-song-page mw1600">
    <header class="page-header">
      <div class="header-copy">
        <span class="header-kicker">CURATED FOR YOU</span>
        <h1>{{ pageTitle }}</h1>
      </div>
      <n-button
        type="primary"
        secondary
        class="play-all-btn"
        :disabled="!songs.length"
        @click="handlePlayAll">
        <template #icon>
          <n-icon :component="Play" />
        </template>
        播放全部
      </n-button>
    </header>

    <div v-if="loading" class="song-grid">
      <div v-for="index in 18" :key="index" class="song-skeleton">
        <n-skeleton class="skeleton-cover" />
        <div class="skeleton-info">
          <n-skeleton text :width="`${72 + (index % 3) * 6}%`" />
          <n-skeleton text :width="`${42 + (index % 4) * 8}%`" />
          <div class="skeleton-actions">
            <n-skeleton circle height="18px" width="18px" />
            <n-skeleton circle height="18px" width="18px" />
            <n-skeleton circle height="18px" width="18px" />
          </div>
        </div>
      </div>
    </div>

    <div v-else-if="songs.length" class="song-grid">
      <template
        v-for="song in songs"
        :key="`${song.source}:${song.id}`">
        <article
          class="song-item"
          @dblclick="handlePlay(song)"
          @contextmenu.stop="openSongMenu($event, song)">
          <div class="cover-wrap">
            <img :src="getSongCover(song, 240)" :alt="song.name" />
            <button
              type="button"
              class="cover-play"
              :aria-label="`播放 ${song.name}`"
              @click.stop="handlePlay(song)">
              <n-icon :component="Play" />
            </button>
          </div>
          <div class="song-info">
            <div class="song-name" :title="song.name"><SongTitle :name="song.name" :song="song" /></div>
            <div class="song-meta" :title="song.album ? `${song.singer} · ${song.album}` : song.singer">
              <span>{{ song.singer }}</span>
              <template v-if="song.album">
                <span class="song-meta-divider" aria-hidden="true">·</span>
                <span class="song-album">{{ song.album }}</span>
              </template>
            </div>
            <div class="song-actions">
              <button type="button" :aria-label="`播放 ${song.name}`" title="播放" @click.stop="handlePlay(song)">
                <n-icon :component="PlaylistPlayIcon" />
              </button>
              <button
                type="button"
                :aria-label="isSongCollected(song) ? `取消收藏 ${song.name}` : `收藏 ${song.name}`"
                :title="isSongCollected(song) ? '取消收藏' : '收藏'"
                :class="{ collected: isSongCollected(song) }"
                :aria-pressed="isSongCollected(song)"
                @click.stop="handleCollectSong(song)">
                <n-icon :component="CollectIcon" :color="isSongCollected(song) ? '#ff5d6c' : 'var(--text-secondary)'" />
              </button>
              <button
                type="button"
                :aria-label="`打开 ${song.name} 的更多操作`"
                title="更多"
                @click.stop="openSongMenu($event, song)">
                <n-icon :component="MoreIcon" />
              </button>
            </div>
          </div>
        </article>
      </template>
    </div>

    <n-empty v-else class="empty-state" description="暂无推荐歌曲" />
    <ListEndState v-if="!loading && songs.length" />
    <ContextMenu
      ref="contextMenuRef"
      :show-download="false"
      @add-to-playlist="handleAddToPlaylist" />
    <AddToPlaylistDialog ref="addToPlaylistDialogRef" />
  </div>
</template>

<script setup lang="ts">
import SongTitle from "@/components/common/SongTitle.vue";
import { computed, onMounted, onUnmounted, onActivated, onDeactivated, ref, useTemplateRef, watch } from "vue";

defineOptions({ name: "RecommendSongPage" });
import { useRoute } from "vue-router";
import { NButton, NEmpty, NIcon, NSkeleton } from "naive-ui";
import { Play } from "lucide-vue-next";
import AddToPlaylistDialog from "@/components/player/AddToPlaylistDialog.vue";
import ContextMenu from "@/components/common/ContextMenu.vue";
import ListEndState from "@/components/common/ListEndState.vue";
import { CollectIcon, MoreIcon, PlaylistPlayIcon } from "@/icons";
import type { Song } from "@/types/song";
import { useCollectStore } from "@/store";
import { usePlaybackCommands } from "@/listenTogether/playbackCommands";
import { getSongCover } from "@/utils/common";
import { convertor } from "@/utils/convertor";
import {
  getHomeRecommendations,
  getTopSongs,
  getWyPersonalizedNewSongs,
} from "@/utils/api/musicAPI";
import {
  SONG_SOURCE_META,
  normalizeSongType,
  queryString,
  type RecommendSongType,
} from "./recommendSources";
import electronAPI from "@/utils/electron";

const route = useRoute();
const playbackCommands = usePlaybackCommands();
const collector = useCollectStore();
const songs = ref<Song[]>([]);
const loading = ref(false);
const shanghaiDay = () => Math.floor((Date.now() + 28800000) / 86400000);
let day = shanghaiDay();
let dayTimer: ReturnType<typeof setTimeout> | undefined;
let revision = 0;
function checkDay() {
  const current = shanghaiDay();
  if (current !== day) {
    day = current;
    if (sourceType.value === "kg-daily") {
      songs.value = [];
      void loadSongs();
    }
  }
  if (dayTimer) clearTimeout(dayTimer);
  dayTimer = setTimeout(checkDay, Math.min(60000, Math.max(100, (current + 1) * 86400000 - 28800000 - Date.now())));
}
function stopDayWatcher() {
  if (dayTimer) clearTimeout(dayTimer);
  dayTimer = undefined;
  window.removeEventListener("focus", checkDay);
}
function startDayWatcher() {
  stopDayWatcher();
  window.addEventListener("focus", checkDay);
  checkDay();
}
const addToPlaylistDialogRef = useTemplateRef("addToPlaylistDialogRef");
const contextMenuRef = useTemplateRef("contextMenuRef");

const sourceType = computed(() => normalizeSongType(route.query.type));
const sourceMeta = computed(() => SONG_SOURCE_META[sourceType.value]);
const pageTitle = computed(() => queryString(route.query.title) || sourceMeta.value.title);

async function loadSongs() {
  const request = ++revision;
  const requestedDay = shanghaiDay();
  const type = sourceType.value;
  loading.value = true;
  try {
    const result = await fetchSongSource(type);
    if (request === revision && (type !== "kg-daily" || requestedDay === shanghaiDay())) songs.value = result;
  } catch (error) {
    if (request !== revision) return;
    songs.value = [];
    window.$message?.warning(`${pageTitle.value}加载失败`);
    void electronAPI.reportError(error, {
      scope: "recommend",
      action: "loadSongs",
      type: sourceType.value,
    });
  } finally {
    if (request === revision) loading.value = false;
  }
}

async function fetchSongSource(type: RecommendSongType) {
  if (type === "kg-top") {
    const res: any = await getTopSongs();
    return (res?.data || []).map((item: any) => convertor.KG.convertKGTopSong(item));
  }

  if (type === "wy-new") {
    const res: any = await getWyPersonalizedNewSongs({ limit: 36 });
    return (res?.result || []).map((item: any) => convertor.WY.convertWYPersonalizedNewSong(item));
  }

  const res: any = await getHomeRecommendations();
  return (res?.songs?.data?.song_list || []).map((item: any) =>
    convertor.KG.convertKGRecommendSong(item)
  );
}

function handlePlay(song: Song) {
  playbackCommands.playSongFromList(songs.value, song);
}

function handlePlayAll() {
  playbackCommands.playAll(songs.value);
}

function handleCollectSong(song: Song) {
  void collector.collectSong(song);
}

function isSongCollected(song: Song) {
  return collector.containsSong(song);
}

function handleAddToPlaylist(song: Song) {
  addToPlaylistDialogRef.value?.open(song);
}

function openSongMenu(event: MouseEvent, song: Song) {
  contextMenuRef.value?.openContextMenu(event, { type: "song", data: song });
}

watch(
  () => route.query.type,
  () => {
    void loadSongs();
  }
);

onMounted(() => {
  startDayWatcher();
  void loadSongs();
});
onActivated(startDayWatcher);
onDeactivated(stopDayWatcher);
onUnmounted(stopDayWatcher);
</script>

<style lang="scss" scoped>
.recommend-song-page {
  width: 100%;
  min-height: 100%;
}

.page-header {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 24px;
  margin-bottom: 18px;
  padding: 4px 4px 10px;

  h1 {
    margin: 4px 0 0;
    color: var(--color-text-default);
    font-size: clamp(26px, 2vw, 32px);
    line-height: 1.2;
    font-weight: 650;
    letter-spacing: -0.025em;
  }
}

.header-copy {
  min-width: 0;
}

.header-kicker {
  color: var(--color-primary);
  font-size: 10px;
  line-height: 1;
  font-weight: 800;
  letter-spacing: 0.16em;
}

.play-all-btn {
  height: 36px;
  border-radius: var(--radius-pill);
  padding: 0 16px;
  flex-shrink: 0;
  font-weight: 650;
}

.song-grid {
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 1fr));
  column-gap: 22px;
  row-gap: 8px;
}

.song-item,
.song-skeleton {
  min-width: 0;
  height: 80px;
  display: grid;
  grid-template-columns: 76px minmax(0, 1fr);
  align-items: center;
  gap: 10px;
  padding: 2px 8px 2px 2px;
  border-radius: var(--radius-control);
}

.song-item {
  cursor: pointer;
  outline: none;
  background: transparent;
  transition: background-color 0.18s ease;

  &:hover,
  &:focus-within {
    background: var(--surface-row-hover);

    .cover-play {
      opacity: 1;
      transform: scale(1);
    }

    .cover-wrap img {
      filter: brightness(0.74);
    }
  }
}

.cover-wrap {
  position: relative;
  width: 76px;
  height: 76px;
  border-radius: var(--radius-control);
  overflow: hidden;
  background: var(--surface-card);

  img {
    width: 100%;
    height: 100%;
    display: block;
    object-fit: cover;
    transition: filter 0.18s ease;
  }
}

.cover-play {
  position: absolute;
  inset: 0;
  width: 38px;
  height: 38px;
  margin: auto;
  display: grid;
  place-items: center;
  border: 1px solid rgba(255, 255, 255, 0.62);
  border-radius: 50%;
  color: var(--color-primary);
  background: rgba(255, 255, 255, 0.92);
  cursor: pointer;
  opacity: 0;
  transform: scale(0.9);
  box-shadow: 0 6px 18px rgba(15, 23, 42, 0.18);
  transition:
    opacity 0.2s ease,
    transform 0.2s ease,
    background-color 0.2s ease;

  &:hover,
  &:focus-visible {
    background: #fff;
    transform: scale(1.06);
  }
}

.song-info {
  min-width: 0;
  height: 100%;
  display: flex;
  flex-direction: column;
  justify-content: center;
}

.song-name,
.song-meta,
.song-album {
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.song-name {
  color: var(--color-text-default);
  font-size: 14px;
  line-height: 1.3;
  font-weight: 600;
}

.song-meta {
  display: flex;
  align-items: center;
  min-width: 0;
  margin-top: 3px;
  color: var(--color-text-secondary);
  font-size: 12px;
}

.song-meta-divider {
  margin: 0 6px;
  color: var(--color-text-third);
}

.song-album {
  min-width: 0;
  color: var(--color-text-third);
}

.song-actions {
  display: flex;
  align-items: center;
  gap: 5px;
  margin-top: 5px;

  button {
    width: 20px;
    height: 20px;
    display: grid;
    place-items: center;
    padding: 0;
    border: 0;
    border-radius: var(--radius-pill);
    color: var(--color-text-third);
    background: transparent;
    cursor: pointer;
    transition:
      color 0.18s ease,
      background-color 0.18s ease,
      opacity 0.18s ease;

    &:hover,
    &:focus-visible {
      color: var(--text-accent);
      background: var(--surface-control-hover);
      outline: none;
    }

    &.collected {
      color: #ff5d6c;
    }
  }
}

.skeleton-cover {
  width: 76px;
  height: 76px;
  border-radius: var(--radius-control);
}

.skeleton-info {
  min-width: 0;
  display: flex;
  flex-direction: column;
  gap: 6px;
}

.skeleton-actions {
  display: flex;
  align-items: center;
  gap: 7px;
}

.empty-state {
  min-height: 240px;
  margin-top: 8px;
}

@media (max-width: 1080px) {
  .song-grid {
    grid-template-columns: repeat(2, minmax(280px, 1fr));
  }

}

@media (max-width: 820px) {
  .page-header {
    align-items: flex-start;
    flex-direction: column;
  }

  .song-grid {
    grid-template-columns: 1fr;
  }

  .play-all-btn {
    width: 100%;
  }
}
</style>
