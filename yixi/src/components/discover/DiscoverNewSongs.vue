<template>
  <section v-if="songs.length > 0">
    <HomeSectionTitle title="跨源新歌速递">
      <template #actions>
        <n-button size="small" secondary @click="handlePlayAll">
          <template #icon>
            <n-icon :component="PlayStatic" />
          </template>
          播放全部
        </n-button>
      </template>
    </HomeSectionTitle>

    <div class="filter-row">
      <button
        v-for="tab in availableTabs"
        :key="tab.key"
        type="button"
        class="filter-pill"
        :class="{ active: activeTab === tab.key }"
        :aria-pressed="activeTab === tab.key"
        @click="emit('selectSource', tab.key)">
        {{ tab.label }}
      </button>
    </div>

    <HomeSongGrid
      :songs="filteredSongs"
      :is-collected="collector.containsSong"
      play-on-click
      show-download
      @play="handlePlaySong"
      @collect="collector.collectSong" />
  </section>
</template>

<script setup lang="ts">
import { computed } from "vue";
import { NButton, NIcon } from "naive-ui";
import HomeSectionTitle from "@/components/home/HomeSectionTitle.vue";
import HomeSongGrid from "@/components/home/HomeSongGrid.vue";
import { PlayStatic } from "@/icons";
import { usePlaybackCommands } from "@/listenTogether/playbackCommands";
import { useCollectStore } from "@/store";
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
const collector = useCollectStore();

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

const filteredSongs = computed(() => {
  const list =
    activeTab.value === "all"
      ? props.songs
      : props.songs.filter((entry) => entry.sourceKey === activeTab.value);
  return list.slice(0, 12).map((entry) => entry.song);
});

function handlePlayAll() {
  void playbackCommands.playAll(filteredSongs.value, true);
}

function handlePlaySong(song: Song) {
  void playbackCommands.playSongFromList(filteredSongs.value, song);
}
</script>

<style scoped>
.filter-row {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
  margin: 0 0.8rem 10px;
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
</style>
