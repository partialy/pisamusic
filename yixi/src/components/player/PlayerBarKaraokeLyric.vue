<template>
  <span class="player-bar-karaoke" :title="lineText">
    <span
      v-for="(word, index) in words"
      :key="`${word.startTime}-${index}-${word.word}`"
      class="karaoke-word"
      :style="getWordStyle(word)">
      {{ word.word }}
    </span>
  </span>
</template>

<script setup lang="ts">
import { computed, onBeforeUnmount, ref, watch } from "vue";
import type { LyricLine, LyricWord } from "@/utils/common/LyricParser";
import { EMPTY_LYRIC_TEXT, getLyricLineText, normalizePlaybackTimeToMs } from "@/utils/lyricLine";
import { FrameRateLimiter } from "@/utils/frameRateLimiter";
import { renderPerfMonitor } from "@/theme/refreshed/renderPerfMonitor";

const props = withDefaults(
  defineProps<{
    line: LyricLine | null;
    currentTime: number;
    isPlaying?: boolean;
    playbackRate?:number;
    activeColor?: string;
    baseColor?: string;
  }>(),
  {
    isPlaying: false,
    playbackRate:1,
    activeColor: "var(--color-primary)",
    baseColor: "var(--color-text-secondary)",
  }
);

const animatedTimeMs = ref(normalizePlaybackTimeToMs(props.currentTime));
let anchorTimeMs = animatedTimeMs.value;
let anchorRafTimeMs = 0;
let rafId: number | null = null;

const words = computed(() => props.line?.words ?? []);
const lineText = computed(() => getLyricLineText(props.line) || EMPTY_LYRIC_TEXT);

const frameLimiter = new FrameRateLimiter(60);

const stopAnimation = () => {
  if (rafId === null) return;
  cancelAnimationFrame(rafId);
  rafId = null;
};

const renderFrame = (now: number) => {
  if (!props.isPlaying) {
    stopAnimation();
    return;
  }
  if (frameLimiter.shouldDraw(now)) {
    renderPerfMonitor.measure("bar-karaoke", "底栏逐字歌词(隐藏时仍在跑)", "lyric", () => {
      animatedTimeMs.value = anchorTimeMs + (now - anchorRafTimeMs) * props.playbackRate;
    });
  }
  rafId = requestAnimationFrame(renderFrame);
};

const startAnimation = () => {
  if (!props.isPlaying || rafId !== null) return;
  frameLimiter.reset();
  anchorTimeMs = normalizePlaybackTimeToMs(props.currentTime);
  animatedTimeMs.value = anchorTimeMs;
  anchorRafTimeMs = performance.now();
  rafId = requestAnimationFrame(renderFrame);
};

watch(
  () => [props.currentTime,props.playbackRate] as const,
  ([time]) => {
    anchorTimeMs = normalizePlaybackTimeToMs(time);
    animatedTimeMs.value = anchorTimeMs;
    anchorRafTimeMs = performance.now();
    startAnimation();
  },
  { immediate: true }
);

watch(
  () => props.isPlaying,
  (playing) => {
    if (playing) {
      startAnimation();
    } else {
      stopAnimation();
      animatedTimeMs.value = normalizePlaybackTimeToMs(props.currentTime);
    }
  },
  { immediate: true }
);

watch(
  () => props.line?.startTime,
  () => {
    anchorTimeMs = normalizePlaybackTimeToMs(props.currentTime);
    animatedTimeMs.value = anchorTimeMs;
    anchorRafTimeMs = performance.now();
  }
);

onBeforeUnmount(stopAnimation);

const getWordStyle = (word: LyricWord) => {
  const startTime = Number(word.startTime || props.line?.startTime || 0);
  const endTime = Number(word.endTime || props.line?.endTime || startTime);
  const duration = Math.max(endTime - startTime, 1);
  const progress = Math.max(0, Math.min(1, (animatedTimeMs.value - startTime) / duration));
  const percent = progress * 100;

  return {
    backgroundImage: `linear-gradient(to right, ${props.activeColor} ${percent}%, ${props.baseColor} ${percent}%)`,
  };
};
</script>

<style scoped lang="scss">
.player-bar-karaoke {
  display: block;
  width: 100%;
  height: 28px;
  line-height: 28px;
  overflow: hidden;
  white-space: nowrap;
  text-overflow: ellipsis;

  .karaoke-word {
    display: inline;
    color: transparent;
    background-clip: text;
    -webkit-background-clip: text;
  }
}
</style>
