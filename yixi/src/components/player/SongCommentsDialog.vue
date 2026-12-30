<template>
  <n-drawer
    :show="Boolean(song)"
    :width="'min(460px, 100vw)'"
    class="song-comments-overlay"
    @update:show="visible => { if (!visible) emit('close') }"
  >
    <SongCommentsDrawer
      v-if="song"
      :key="`${song.source}:${song.id}`"
      class="standalone-comments"
      :song="song"
      @close="emit('close')"
    />
  </n-drawer>
</template>

<script setup lang="ts">
import { NDrawer } from "naive-ui";
import SongCommentsDrawer from "./SongCommentsDrawer.vue";
import type { Song } from "@/types/song";

defineProps<{ song: Song | null }>();
const emit = defineEmits<{ close: [] }>();
</script>

<style scoped>
.standalone-comments {
  height: 100%;
  min-height: 0;
  padding: 16px;
  background: var(--color-bg-elevated, var(--color-bg-surface));
  --comment-text: var(--color-text-default);
  --comment-muted: var(--text-secondary);
  --comment-divider: var(--border-subtle);
  --comment-subtle: var(--color-bg-hover);
  --comment-text-shadow: none;
  scrollbar-color: auto;
}
.standalone-comments :deep(svg) { filter: none; }
</style>
