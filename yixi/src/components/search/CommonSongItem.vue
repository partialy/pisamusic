<template>
  <div
    class="container"
    :class="{ active: active, disabled: isDisabled, selected: selected, selectable: selectable }"
    @mouseenter="isHover = true"
    @mouseleave="isHover = false"
    @click="handleClick"
    @dblclick="handleDblClick">
    <div class="index">
      <n-checkbox
        v-if="selectable"
        :checked="selected"
        @update:checked="handleCheckboxChange"
        @click.stop
      />
      <template v-else>
        <span v-if="!active || !playing">{{ index + 1 }}</span>
        <span v-else>
          <Playing />
        </span>
      </template>
    </div>
    <div class="img-con">
      <n-image
        preview-disabled
        :src="coverUrl"
        :fallback-src="defaultSongCover"
        lazy
        alt="image"
        class="img" />
    </div>
    <div class="info-con">
      <div class="info-title text-line-1" :title="song.name + '-' + sourceDisplayLabel">
        <SongTitle :name="song.name" :song="song" />
        <n-tag
          v-if="isDisabled"
          style="border-radius: 4px; margin-left: 4px;"
          type="error"
          size="tiny">
          不可播
        </n-tag>
      </div>
      <div class="info-singer" :title="song.singer">
        <svg
          v-if="availableLocally"
          class="ic_downloaded"
          role="img"
          aria-label="已下载到本地"
          viewBox="0 0 24 24"
          fill="none"
          stroke="currentColor"
          stroke-width="1.8"
          stroke-linecap="round"
          stroke-linejoin="round"
        >
          <title>已下载到本地</title>
          <path d="M7.25 18.25H17.25A3.5 3.5 0 0 0 17.8 11.3A5.25 5.25 0 0 0 7.6 9.8A4.25 4.25 0 0 0 7.25 18.25Z" />
          <path d="m9.5 13.8 1.7 1.7 3.55-3.5" />
        </svg>
        <span class="text-line-1">{{ song.singer }}</span>
      </div>
    </div>
    <div class="collect">
      <n-button
        text
        :title="canFavorite ? '收藏' : '当前音源不支持收藏'"
        :disabled="!canFavorite"
        @click.stop="collect.collectSong(song)">
        <n-icon
          :component="CollectIcon"
          :color="collect.containsSong(song) ? '#ff5d6c' : 'var(--text-secondary)'"
          class="icon"></n-icon>
      </n-button>
    </div>
    <div class="album text-line-1" :title="song.album">
      {{ song.album }}
    </div>
    <div class="time" :title="formatDuration(song.duration)" v-if="sortable || !isHover">
      {{ formatDuration(song.duration) }}
    </div>
    <div v-if="!sortable" class="op-con" :style="{ width: isHover ? '114px' : '50px' }">
      <n-button class="op-btn" text v-if="isHover" :disabled="isDisabled" @click.stop="play">
        <n-icon :component="PlayStatic" class="icon"></n-icon>
      </n-button>
      <n-button class="op-btn" text v-if="isHover" :disabled="isDisabled" @click.stop="nextPlay">
        <n-icon :component="NextPlayIcon" class="icon"></n-icon>
      </n-button>
      <n-button class="op-btn" text :disabled="isDisabled || privateCloud" @click.stop="add">
        <n-icon :component="AddToPlaylist" class="icon"></n-icon>
      </n-button>
    </div>
    <button v-else type="button" class="sort-handle" title="按住拖动排序" aria-label="拖动排序"
      @click.stop @dblclick.stop>
      <n-icon :component="Menu" :size="20" />
    </button>
  </div>
</template>

<script lang="ts" setup>
import { Menu } from "lucide-vue-next";
import { localMediaRevision } from "@/lyricMatch/localMediaRevision";
import SongTitle from "@/components/common/SongTitle.vue";
import { computed, ref, watch } from "vue";
import type { Song } from "@/types/song";
import { isPersonalCloudSongId } from "@/types/personalCloud";
import { defaultSongCover, formatDuration, getSongCover } from "@/utils/common";
import { NImage, NButton, NIcon, NTag, NCheckbox } from "naive-ui";
import { Playing } from "../playList";
import { AddToPlaylist, CollectIcon, NextPlayIcon, PlayStatic } from "@/icons";
import { getSourceTagLabel } from "@/musicQuality/musicSourceRuntime";
import { useCollectStore, useRuntimeConfigStore, useListenTogetherStore } from "@/store";
import electronAPI from "@/utils/electron";
import { hasLocalPlayback } from "@/utils/localPlaybackAvailability";

const props = defineProps<{
  active: boolean;
  song: Song;
  index: number;
  playing: boolean;
  selectable?: boolean;
  selected?: boolean;
  sortable?: boolean;
}>();
const isHover = ref(false);
const metadataCover = ref("");
const collect = useCollectStore();
const runtimeConfig = useRuntimeConfigStore();
const listenTogether = useListenTogetherStore();
const privateCloud = computed(()=>isPersonalCloudSongId(props.song.id));
const availableLocally = computed(() => hasLocalPlayback(props.song));

const isDisabled = computed(() =>
  props.song.playable === false
  || (privateCloud.value && listenTogether.enabled)
  || (props.song.source !== "local" && !runtimeConfig.can(props.song.source, "play")
    && !(runtimeConfig.localMode && availableLocally.value && !listenTogether.enabled)),
);
const canFavorite = computed(() =>
  !privateCloud.value && (props.song.source === "local" || runtimeConfig.can(props.song.source, "favorite")),
);
const sourceDisplayLabel = computed(() =>
  getSourceTagLabel(props.song.source, props.song.showKuwoMusicServiceLabel),
);

const coverUrl = computed(() => {
  if (props.song.source === "local") return metadataCover.value || defaultSongCover;
  return getSongCover(props.song);
});

const emit = defineEmits<{
  play: [song: Song];
  nextPlay: [song: Song];
  add: [song: Song];
  toggleSelect: [song: Song, event?: MouseEvent];
}>();

const handleClick = (event: MouseEvent) => {
  if (props.selectable) {
    emit("toggleSelect", props.song, event);
  }
};

const handleCheckboxChange = () => {
  emit("toggleSelect", props.song);
};

const handleDblClick = () => {
  if (props.selectable) return;
  play();
};

const play = () => {
  if (isDisabled.value) {
    window.$message?.info?.("该歌曲暂不可播放");
    return;
  }
  emit("play", props.song);
};

const nextPlay = () => {
  if (isDisabled.value) {
    window.$message?.info?.("该歌曲暂不可播放");
    return;
  }
  emit("nextPlay", props.song);
};

const add = () => {
  if (isDisabled.value) {
    window.$message?.info?.("该歌曲暂不可添加");
    return;
  }
  emit("add", props.song);
};

watch(
  [
    () => props.song.source,
    () => props.song.filePath || props.song.urlParam || "",
    () => localMediaRevision.value,
  ] as const,
  async ([source, filePath, revision], oldValues) => {
    if (source !== "local" || !filePath) {
      metadataCover.value = "";
      return;
    }
    if (!oldValues || oldValues[0] !== source || oldValues[1] !== filePath) {
      metadataCover.value = "";
    }
    const cover = await electronAPI.getLocalSongCover(String(filePath)).catch(() => "");
    if (
      localMediaRevision.value === revision &&
      props.song.source === "local" &&
      (props.song.filePath || props.song.urlParam || "") === filePath
    ) {
      metadataCover.value = cover;
    }
  },
  { immediate: true }
);
</script>

<style lang="scss" scoped>
.container {
  display: flex;
  flex-direction: row;
  width: 100%;
  height: 4rem;
  border: 1px solid transparent;
  border-radius: var(--radius-control);
  overflow: hidden;
  padding: 0 1rem;
  background: transparent;
  color: var(--text-primary);
  transition:
    background-color 0.18s ease,
    border-color 0.18s ease,
    box-shadow 0.18s ease,
    transform 0.18s ease;

  &.selectable {
    cursor: pointer;
  }

  &.selected {
    background: var(--surface-row-selected);
    border-color: var(--border-row-selected);
  }

  &:hover {
    background: var(--surface-row-hover);
    border-color: var(--border-subtle);
  }

  &.disabled {
    opacity: 0.58;

    .img-con {
      filter: grayscale(70%);
    }

    &:hover {
      background: var(--surface-row-disabled-hover);
      border-color: transparent;
    }
  }

  &.active {
    background: var(--surface-row-playing);
    border-color: transparent;

    &:hover {
      border-color: transparent;
    }

    .index,
    .info-title {
      color: var(--text-accent);
    }
  }

  .index {
    width: 48px;
    padding: 0.5rem;
    height: 100%;
    display: flex;
    align-items: center;
    justify-content: center;
  }

  .img-con {
    width: 64px;
    height: 100%;
    display: flex;
    align-items: center;
    justify-content: center;
    padding: 0.5rem;

    .img {
      width: 100%;
      height: 100%;
      object-fit: cover;
      border-radius: var(--radius-control);
      overflow: hidden;
    }
  }

  .info-con {
    flex: 1;
    min-width: 0;
    height: 100%;
    padding: 0.5rem;
    display: flex;
    flex-direction: column;
    justify-content: space-between;

    .info-title {
      display: flex;
      align-items: center;
      min-width: 0;
      font-size: 1.1rem;
      font-weight: 600;
      color: var(--text-primary);
    }

    .info-singer {
      display: flex;
      align-items: center;
      gap: 4px;
      font-size: 0.8rem;
      font-weight: 400;
      color: var(--text-secondary);

      .ic_downloaded {
        width: 16px;
        height: 16px;
        flex: none;
        color: var(--color-downloaded-icon, #22b565);
      }
    }
  }

  .collect,
  .album,
  .time {
    display: flex;
    align-items: center;
    justify-content: center;
  }

  .collect {
    width: 64px;
    height: 100%;

    .icon {
      font-size: 24px;
      cursor: pointer;
      opacity: 0.8;

      &:hover {
        opacity: 1;
      }
    }
  }

  .album {
    width: 200px;
    font-size: 0.8rem;
    color: var(--text-secondary);
  }

  .time {
    width: 64px;
    font-size: 0.8rem;
    font-weight: 400;
    color: var(--text-secondary);
  }

  .sort-handle {
    width: 50px;
    display: grid;
    place-items: center;
    border: 0;
    color: var(--text-secondary);
    background: transparent;
    cursor: grab;
    touch-action: none;
    &:hover { color: var(--text-accent); }
    &:active { cursor: grabbing; }
  }

  .op-con {
    height: 100%;
    display: flex;
    align-items: center;
    justify-content: flex-end;
    padding: 0.5rem;
    gap: 0.8rem;

    .op-btn {
      .icon {
        font-size: 24px;
        cursor: pointer;
        color: var(--text-tertiary);

        &:hover {
          color: var(--text-accent);
        }
      }
    }
  }
}
</style>
