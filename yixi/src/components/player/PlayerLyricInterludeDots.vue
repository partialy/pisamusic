<template>
  <div class="interlude-dots" aria-hidden="true">
    <span class="dot-group" :style="groupStyle">
      <span v-for="(opacity, index) in dotOpacities" :key="index" class="dot" :style="{ opacity }" />
    </span>
  </div>
</template>

<script setup lang="ts">
import { computed } from "vue";

const props = defineProps<{
  elapsedMs: number;
  durationMs: number;
  reducedMotion: boolean;
}>();

const clampProgress = (value: number) => Math.min(1, Math.max(0, value));
const dotOpacities = computed(() => {
  const progress = clampProgress(props.elapsedMs / Math.max(1, props.durationMs - 750));
  return [0, 1, 2].map((index) => {
    const light = clampProgress(progress * 3 - index);
    return 0.25 + 0.75 * light ** 2 * (3 - 2 * light);
  });
});
const groupStyle = computed(() => {
  if (props.reducedMotion) return undefined;

  const fade = Math.min(clampProgress(props.elapsedMs / 450), clampProgress((props.durationMs - props.elapsedMs) / 375));
  const scale = 1 - 0.05 * Math.cos(props.elapsedMs / 1500 * 2 * Math.PI);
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
