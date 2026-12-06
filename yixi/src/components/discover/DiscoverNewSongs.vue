<template>
  <div v-if="songs.length > 0" class="new-songs-section">
    <div class="section-header">
      <div class="header-left">
        <span class="section-bar" />
        <h3 class="section-title">跨源新歌速递</h3>
      </div>

      <n-button size="small" secondary @click="handlePlayAll">
        <template #icon>
          <n-icon :component="PlayStatic" />
        </template>
        播放全部
      </n-button>
    </div>

    <div class="filter-row">
      <button
        v-for="tab in availableTabs"
        :key="tab.key"
        type="button"
        class="filter-pill"
        :class="{ active: activeTab === tab.key }"
        @click="emit('selectSource', tab.key)">
        {{ tab.label }}
      </button>
    </div>

    <div class="songs-grid">
      <div
        v-for="entry in filteredEntries"
        :key="`${entry.sourceKey}:${entry.song.id}`"
        class="song-row"
        @click="handlePlaySong(entry.song)"
        @contextmenu.prevent="openMenu($event, entry.song)">
        <img
          class="song-cover"
          :src="entry.song.cover || defaultCover"
          :alt="entry.song.name" />

        <div class="song-meta">
          <div class="song-name">{{ entry.song.name }}</div>
          <div class="song-sub">
            <n-tag
              class="source-tag"
              size="tiny"
              :color="{
                textColor: getSourceTagColor(entry.sourceKey),
                borderColor: getSourceTagColor(entry.sourceKey),
                color: 'transparent',
              }">
              {{ entry.sourceLabel }}
            </n-tag>
            <span class="song-artist">{{ entry.song.singer || "未知歌手" }}</span>
          </div>
        </div>

        <div class="song-actions">
          <n-button text title="播放" @click.stop="handlePlaySong(entry.song)">
            <n-icon size="22" color="var(--color-primary)" :component="PlaylistPlayIcon" />
          </n-button>
          <n-button text title="更多" @click.stop="openMenu($event, entry.song)">
            <n-icon size="20" color="var(--text-secondary)" :component="MoreIcon" />
          </n-button>
        </div>
      </div>
    </div>

    <ContextMenu
      ref="contextMenuRef"
      @add-to-playlist="handleAddToPlaylist"
      @download-song="handleDownloadSong" />
    <AddToPlaylistDialog ref="addToPlaylistDialogRef" />
    <DownloadSongDialog ref="downloadSongDialogRef" />
  </div>
</template>

<script setup lang="ts">
import { computed, useTemplateRef } from "vue";
import { NButton, NIcon, NTag } from "naive-ui";
import defaultCover from "@/assets/logo-square.png";
import ContextMenu from "@/components/common/ContextMenu.vue";
import AddToPlaylistDialog from "@/components/player/AddToPlaylistDialog.vue";
import DownloadSongDialog from "@/components/player/DownloadSongDialog.vue";
import { MoreIcon, PlayStatic, PlaylistPlayIcon } from "@/icons";
import { usePlaybackCommands } from "@/listenTogether/playbackCommands";
import { getSourceTagColor } from "@/musicQuality/musicSourceRuntime";
import type { DiscoverNewSongEntry } from "@/store/discover";
import type { Song } from "@/types/song";

const props = defineProps<{
  songs: DiscoverNewSongEntry[];
  selectedSource: "all" | "kg" | "wy";
}>();

const emit = defineEmits<{
  selectSource: [source: "all" | "kg" | "wy"];
}>();

const playbackCommands = usePlaybackCommands();
const contextMenuRef = useTemplateRef<InstanceType<typeof ContextMenu>>("contextMenuRef");
const addToPlaylistDialogRef = useTemplateRef<InstanceType<typeof AddToPlaylistDialog>>("addToPlaylistDialogRef");
const downloadSongDialogRef = useTemplateRef<InstanceType<typeof DownloadSongDialog>>("downloadSongDialogRef");

const availableTabs = computed(() => {
  const tabs: Array<{ key: "all" | "kg" | "wy"; label: string }> = [{ key: "all", label: "全部" }];
  if (props.songs.some((s) => s.sourceKey === "wy")) {
    tabs.push({ key: "wy", label: "WY" });
  }
  if (props.songs.some((s) => s.sourceKey === "kg")) {
    tabs.push({ key: "kg", label: "KG" });
  }
  return tabs;
});

const activeTab = computed<"all" | "kg" | "wy">(() =>
  availableTabs.value.some((t) => t.key === props.selectedSource) ? props.selectedSource : "all",
);

const filteredEntries = computed(() => {
  const list =
    activeTab.value === "all"
      ? props.songs
      : props.songs.filter((entry) => entry.sourceKey === activeTab.value);
  return list.slice(0, 12);
});

const filteredSongs = computed(() => filteredEntries.value.map((item) => item.song));

function handlePlayAll() {
  void playbackCommands.playAll(filteredSongs.value, true);
}

function handlePlaySong(song: Song) {
  void playbackCommands.playSongFromList(filteredSongs.value, song);
}

function openMenu(event: MouseEvent, song: Song) {
  contextMenuRef.value?.openContextMenu(event, { type: "song", data: song });
}

function handleAddToPlaylist(song: Song) {
  addToPlaylistDialogRef.value?.open(song);
}

function handleDownloadSong(song: Song) {
  void downloadSongDialogRef.value?.open(song);
}
</script>

<style scoped>
.new-songs-section {
  display: flex;
  flex-direction: column;
  gap: 10px;
}

.section-header {
  display: flex;
  align-items: center;
  justify-content: space-between;
}

.header-left {
  display: flex;
  align-items: center;
  gap: 8px;
}

.section-bar {
  width: 3.5px;
  height: 15px;
  border-radius: var(--radius-pill);
  background: var(--text-accent);
}

.section-title {
  margin: 0;
  font-size: 16px;
  font-weight: 700;
  color: var(--text-primary);
}

.filter-row {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
}

.filter-pill {
  padding: 5px 14px;
  border-radius: var(--radius-pill);
  background: var(--surface-card);
  border: 1px solid var(--border-subtle);
  color: var(--text-secondary);
  font-size: 12px;
  cursor: pointer;
  transition: background-color 0.2s ease, border-color 0.2s ease, color 0.2s ease;
}

.filter-pill.active {
  background: var(--text-accent);
  border-color: transparent;
  color: var(--text-on-accent);
  font-weight: 600;
}

.songs-grid {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 10px;
}

@media (max-width: 760px) {
  .songs-grid {
    grid-template-columns: minmax(0, 1fr);
  }
}

.song-row {
  display: flex;
  align-items: center;
  gap: 11px;
  padding: 9px 11px;
  border-radius: var(--radius-control);
  background: var(--surface-card);
  border: 1px solid var(--border-subtle);
  cursor: pointer;
  transition: background-color 0.2s ease, border-color 0.2s ease;
}

.song-row:hover {
  background: var(--surface-row-hover);
  border-color: var(--border-strong);
}

.song-cover {
  width: 44px;
  height: 44px;
  flex-shrink: 0;
  border-radius: 8px;
  object-fit: cover;
}

.song-meta {
  flex: 1 1 auto;
  min-width: 0;
  display: flex;
  flex-direction: column;
  gap: 3px;
}

.song-name {
  font-size: 13.5px;
  font-weight: 600;
  color: var(--text-primary);
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}

.song-sub {
  display: flex;
  align-items: center;
  gap: 6px;
  min-width: 0;
}

.source-tag {
  flex-shrink: 0;
  border-radius: 4px;
  font-weight: 700;
}

.song-artist {
  font-size: 11.5px;
  color: var(--text-secondary);
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}

.song-actions {
  display: flex;
  align-items: center;
  gap: 6px;
  flex-shrink: 0;
}
</style>
