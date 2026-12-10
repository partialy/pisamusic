<template>
  <div class="interlude-dots" aria-hidden="true">
    <span class="dot-group" :style="groupStyle">
      <span v-for="(opacity, index) in dotOpacities" :key="index" class="dot" :style="{ opacity }" />
    </span>
  </div>
</template>

<script setup lang="ts">
import { computed, inject, onBeforeUnmount, onMounted, ref, watch } from "vue";
import { LYRIC_CLOCK_KEY } from "@/lyricStyles/lyricClockBus";

const props = defineProps<{
  startMs?: number;
  elapsedMs?: number;
  durationMs: number;
  reducedMotion: boolean;
}>();

const clockBus = inject(LYRIC_CLOCK_KEY, null);
const liveElapsedMs = ref(
  typeof props.elapsedMs === "number"
    ? props.elapsedMs
    : Math.max(0, (clockBus?.getTimeMs() ?? 0) - (props.startMs ?? 0)),
);

let unsubscribeClock: (() => void) | null = null;

watch(
  () => props.elapsedMs,
  (val) => {
    if (typeof val === "number") {
      liveElapsedMs.value = val;
    }
  },
);

onMounted(() => {
  if (clockBus && typeof props.startMs === "number") {
    liveElapsedMs.value = Math.max(0, clockBus.getTimeMs() - props.startMs);
    unsubscribeClock = clockBus.subscribe((timeMs) => {
      liveElapsedMs.value = Math.max(0, timeMs - (props.startMs ?? 0));
    });
  }
});

onBeforeUnmount(() => {
  unsubscribeClock?.();
  unsubscribeClock = null;
});

const clampProgress = (value: number) => Math.min(1, Math.max(0, value));
const dotOpacities = computed(() => {
  const progress = clampProgress(liveElapsedMs.value / Math.max(1, props.durationMs - 750));
  return [0, 1, 2].map((index) => {
    const light = clampProgress(progress * 3 - index);
    return 0.25 + 0.75 * light ** 2 * (3 - 2 * light);
  });
});
const groupStyle = computed(() => {
  if (props.reducedMotion) return undefined;

  const fade = Math.min(
    clampProgress(liveElapsedMs.value / 450),
    clampProgress((props.durationMs - liveElapsedMs.value) / 375),
  );
  const scale = 1 - 0.05 * Math.cos((liveElapsedMs.value / 1500) * 2 * Math.PI);
  return { opacity: fade, transform: `scale(${scale})` };
});
</script>

<style scoped lang="scss">
.interlude-dots {
  display: flex;
  box-sizing: border-box;
  width: 100%;
  padding: 0.65em 20px;
  pointer-events: none;
}

.dot-group {
  display: flex;
  gap: calc(0.175em + 3px);
}

.dot {
  width: clamp(0.35em, 0.7vh, 2.1em);
  aspect-ratio: 1;
  border-radius: 50%;
  background: #fff;
}
</style>
