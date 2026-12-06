<template>
  <div
    class="kg-recommend-song"
    @click="playOnClick && handlePlay()"
    @dblclick="!playOnClick && handlePlay()"
    @contextmenu="emit('contextmenu', $event, song)">
    <div class="image">
      <n-image preview-disabled :src="cover" lazy />
    </div>
    <div class="info">
      <div class="name"><SongTitle :name="props.song.name" :song="props.song" /></div>
      <div class="singer">{{props.song.singer}}</div>
    </div>
    <div class="operate">
      <n-button text title="播放" @click.stop="handlePlay">
        <n-icon size="24" color="var(--color-primary)" class="icon" :component="PlaylistPlayIcon" />
      </n-button>

      <n-button text title="收藏" @click.stop="handleCollect">
        <n-icon size="24" :color="collected ? '#ff5d6c' : 'var(--text-secondary)'" class="icon"
          :component="CollectIcon" />
      </n-button>
      <n-button text title="更多" @click.stop="handleMore">
        <n-icon size="24" color="#b4b2b2" class="icon" :component="MoreIcon" />
      </n-button>
    </div>
  </div>
</template>

<script setup lang="ts">
import SongTitle from "@/components/common/SongTitle.vue";
import { PlaylistPlayIcon, CollectIcon, MoreIcon } from "@/icons";
import type { Song } from "@/types/song";
import { getSongCover } from "@/utils/common";
import { computed } from "vue";
const props = defineProps<{
  song: Song;
  collected: boolean;
  playOnClick?: boolean;
}>();

const emit = defineEmits<{
  play: [song: Song];
  collect: [song: Song];
  more: [event: MouseEvent, song: Song];
  contextmenu: [event: MouseEvent, song: Song];
}>();

const cover = computed(() => {
  return getSongCover(props.song, 240);
});

const handleCollect = () => {
  emit("collect", props.song);
}

const handlePlay = () => {
  emit("play", props.song);
};

const handleMore = (event: MouseEvent) => {
  emit("more", event, props.song);
};
</script>

<style lang="scss" scoped>
.icon {
  cursor: pointer;
}

.kg-recommend-song {
  width: 100%;
  height: 100%;
  padding: 0.5rem 0.8rem;
  display: flex;
  flex-direction: row;
  border-radius: var(--radius-control);
  align-items: center;
  cursor: pointer;

  .image {
    width: 60px;
    height: 60px;
    margin-right: 1rem;
    border-radius: var(--radius-control);
    overflow: hidden;
  }

  .info {
    flex: 1;
    display: flex;
    flex-direction: column;
    justify-content: space-between;
    overflow: hidden;

    .name {
      font-size: 1.1rem;
      font-weight: 500;
      text-overflow: ellipsis;
      overflow: hidden;
      white-space: nowrap;
      color: var(--text-primary);
    }

    .singer {
      font-size: 1rem;
      text-overflow: ellipsis;
      overflow: hidden;
      color: var(--text-secondary);
      white-space: nowrap;
    }
  }

  .operate {
    display: flex;
    align-items: center;
    justify-content: flex-end;
    flex-direction: row;
    gap: 6px;
    display: none;
    margin-left: 10px;
  }

  &:hover {
    background-color: var(--surface-row-hover);

    .operate {
      display: flex;
    }
  }
}
</style>
