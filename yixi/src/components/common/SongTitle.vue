<template>
  <span class="song-title-with-source" :class="{ 'is-marquee': marquee }">
    <span class="song-title-text">{{ name }}</span>
    <n-tag
      v-if="label"
      class="song-source-tag"
      size="tiny"
      :title="getSourceDisplayName(song?.source, song?.showKuwoMusicServiceLabel)"
      :aria-label="getSourceDisplayName(song?.source, song?.showKuwoMusicServiceLabel)"
      :color="{ textColor: color, borderColor: color, color: 'transparent' }"
    >{{ label }}</n-tag>
    <n-tag
      v-if="switched"
      class="song-source-tag song-switched-tag"
      :class="{ 'is-clickable': switchClickable }"
      size="tiny"
      type="primary"
      :title="switchClickable ? '已自动切换可用音源播放，点击查看说明或回源' : '已自动切换可用音源播放'"
      @click="handleSwitchClick"
    >换</n-tag>
  </span>
</template>

<script setup lang="ts">
import { computed } from "vue";
import { NTag } from "naive-ui";
import { getSourceDisplayName, getSourceTagColor, getSourceTagLabel } from "@/musicQuality/musicSourceRuntime";

const props = defineProps<{
  name?: string | null;
  song?: { source?: string | null; showKuwoMusicServiceLabel?: boolean } | null;
  marquee?: boolean;
  switched?: boolean;
  switchClickable?: boolean;
}>();

const emit = defineEmits<{
  (event: "switchClick"): void;
}>();

function handleSwitchClick(event: MouseEvent) {
  if (!props.switchClickable) return;
  event.stopPropagation();
  emit("switchClick");
}

const label = computed(() => getSourceTagLabel(props.song?.source, props.song?.showKuwoMusicServiceLabel));
const color = computed(() => getSourceTagColor(props.song?.source));
</script>

<style scoped>
.song-title-with-source {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  min-width: 0;
  max-width: 100%;
  vertical-align: middle;
}
.song-title-text {
  min-width: 0;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.song-source-tag {
  flex-shrink: 0;
  border-radius: 4px;
  font-weight: 700;
  text-shadow: none;
}
.song-switched-tag.is-clickable {
  cursor: pointer;
  pointer-events: auto;
  -webkit-app-region: no-drag;
  transition: transform 0.15s ease, opacity 0.15s ease;
}
.song-switched-tag.is-clickable:hover {
  opacity: 0.85;
  transform: scale(1.06);
}
.is-marquee {
  max-width: none;
}
.is-marquee .song-title-text {
  flex-shrink: 0;
}
</style>
