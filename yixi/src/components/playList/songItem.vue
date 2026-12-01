<template>
  <div class="song-item" @dblclick="handleDbclick" :class="{ active: active }">
    <div class="index">
      <span v-if="!active || !player.isPlaying">{{ index + 1 }}</span>
      <span v-else style="
          width: 24px;
          height: 24px;
          display: flex;
          justify-content: center;
          align-items: center;
        ">
        <Playing />
      </span>
    </div>
    <div class="song-img">
      <n-image
        lazy
        preview-disabled
        :src="getSongCover(song, 240)"
        :fallback-src="defaultSongCover"
        class="image" />
    </div>
    <div class="song-info">
      <div class="song-name" :style="{
        color: active ? 'var(--color-primary)' : 'var(--color-text-default)',
      }">
        <SongTitle :name="song?.name" :song="song" />
      </div>
      <div class="song-artist" :style="{
        color: active ? 'var(--color-primary)' : 'var(--color-text-default)',
        opacity: active ? '1' : '0.6',
      }">
        <span>{{ song?.singer }}</span>
      </div>
    </div>
    <div class="album-name">
      <span>{{ song?.album }}</span>
    </div>
    <div class="duration">
      <span>{{ formatDuration(song?.duration) }}</span>
    </div>
    <div class="operation">
      <n-button text circle @click="handleLove">
        <n-icon :component="CollectIcon" size="24" :color="isLove ? '#ff5d6c' : 'var(--text-secondary)'"></n-icon>
      </n-button>
    </div>
  </div>
</template>

<script setup lang="ts">
import SongTitle from "@/components/common/SongTitle.vue";
import { Playing } from ".";
import { defaultSongCover, formatDuration, getSongCover } from "@/utils/common";
import { useAudioStore } from "@/store";
import type { Song } from "@/types/song";
import { CollectIcon } from "@/icons";
const player = useAudioStore();

const props = defineProps<{
  song: Song;
  index: number;
  origin: "kg" | "wy" | "qq" | "kw";
  isLove: boolean;
  active: boolean;
}>();
const emits = defineEmits<{
  (e: "play", song: Song): void;
  (e: "add", song: Song): void;
  (e: "love", song: Song): void;
  (e: "next-play", song: Song): void;
}>();

const handleDbclick = () => {
  emits("play", props.song);
};

const handleLove = () => {
  emits("love", props.song);
};
</script>

<style scoped lang="scss">
.song-item {
  display: flex;
  align-items: center;
  flex-direction: row;
  width: 100%;
  height: 60px;
  padding: 5px;
  border-radius: var(--radius-control);
  overflow: hidden;
  background: transparent;

  &:hover {
    background: var(--surface-row-hover);
  }

  .index {
    display: flex;
    justify-content: center;
    align-items: center;
    width: 4%;
    height: 100%;
    color: var(--text-tertiary);
    opacity: 0.8;
  }

  .song-img {
    margin: 0 10px;
    display: flex;
    align-items: center;

    .image {
      width: 50px;
      height: 50px;
      border-radius: var(--radius-control);
      overflow: hidden;
    }
  }

  .song-info {
    display: flex;
    flex-direction: column;
    justify-content: center;
    width: 30%;
    margin-right: 10px;

    .song-name {
      font-size: 16px;
      overflow: hidden;
      text-overflow: ellipsis;
      white-space: nowrap;
      color: var(--text-primary);
    }

    .song-artist {
      font-size: 12px;
      overflow: auto;
      white-space: nowrap;
      color: var(--text-secondary);
    }
  }

  .album-name {
    font-size: 14px;
    color: var(--text-secondary);
    opacity: 0.8;
    width: 30%;
    margin-right: 10px;
  }

  .duration {
    font-size: 14px;
    color: var(--text-secondary);
    opacity: 0.8;
    width: 10%;
    text-align: center;
    margin-right: 10px;
  }

  .operation {
    width: 20%;
    opacity: 0.8;
    display: flex;
    justify-content: center;
    align-items: center;

    span {
      cursor: pointer;

      &:hover {
        opacity: 1;
        color: var(--color-primary);
      }
    }
  }
}
</style>
