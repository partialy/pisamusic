<template>
  <span ref="rootRef" class="secondary-effect-line" :style="rootStyle">
    <canvas
      v-if="active && !reducedMotion"
      ref="canvasRef"
      aria-hidden="true"
      class="secondary-effect-canvas"
      :style="canvasStyle" />
    <span :class="{ 'accessible-text': canvasReady && active && !reducedMotion }">{{ text }}</span>
  </span>
</template>

<script setup lang="ts">
import { computed, inject, nextTick, onBeforeUnmount, onMounted, ref, watch } from "vue";
import type { LyricLine } from "@/utils/common/LyricParser";
import type { PlayerLyricStyleConfigMap, PlayerLyricStyleId } from "@/lyricStyles/playerLyricConfig";
import type { EffectFont } from "@/lyricStyles/lyricStyleEffects";
import { LYRIC_CLOCK_KEY } from "@/lyricStyles/lyricClockBus";
import {
  buildSecondaryWrappedLayout,
  computeMainLineProgress,
  drawSecondaryLyricEffect,
  getSecondaryEffectPadding,
  resolveSecondaryStaticColor,
  type SecondaryLyricLayout,
} from "@/lyricStyles/secondaryLyricEffects";

const props = defineProps<{
  text: string;
  line: LyricLine;
  endTimeMs: number;
  active: boolean;
  styleId: PlayerLyricStyleId;
  styles: PlayerLyricStyleConfigMap;
  font: EffectFont;
  centered: boolean;
  wordMode: boolean;
  timeMs?: number;
  layoutRevision: number;
  reducedMotion: boolean;
}>();

const emit = defineEmits<{ layout: [] }>();
const clockBus = inject(LYRIC_CLOCK_KEY, null);
const rootRef = ref<HTMLElement>();
const canvasRef = ref<HTMLCanvasElement>();
const canvasReady = ref(false);
const layoutHeight = ref(0);

const secondaryFont = computed<EffectFont>(() => ({
  ...props.font,
  fontSize: Math.max(props.font.fontSize - 1, 11),
}));

const padding = computed(() =>
  getSecondaryEffectPadding(props.styleId, props.styles, secondaryFont.value.fontSize),
);

const rootStyle = computed(() => ({
  color: resolveSecondaryStaticColor(props.styleId, props.styles, props.active),
  textAlign: props.centered ? ("center" as const) : ("left" as const),
  minHeight: canvasReady.value && props.active && !props.reducedMotion ? `${layoutHeight.value}px` : undefined,
  textShadow: props.font.shadowEnabled ? "0 2px 10px rgba(0, 0, 0, 0.18)" : "none",
}));

const canvasStyle = computed(() => ({
  left: `${-padding.value}px`,
  top: `${-padding.value}px`,
}));

let secondaryLayout: SecondaryLyricLayout | undefined;
let context: CanvasRenderingContext2D | null = null;
let scratchCanvas: HTMLCanvasElement | null = null;
let observer: ResizeObserver | undefined;
let unsubscribeClock: (() => void) | null = null;
let disposed = false;
let lastWidth = -1;

const releaseScratch = () => {
  if (scratchCanvas) {
    scratchCanvas.width = 0;
    scratchCanvas.height = 0;
    scratchCanvas = null;
  }
};

const ensureScratchCanvas = (widthPx: number, heightPx: number): HTMLCanvasElement => {
  if (!scratchCanvas) {
    scratchCanvas = document.createElement("canvas");
  }
  if (scratchCanvas.width !== widthPx || scratchCanvas.height !== heightPx) {
    scratchCanvas.width = widthPx;
    scratchCanvas.height = heightPx;
  }
  return scratchCanvas;
};

const resolveCurrentTimeMs = () => clockBus?.getTimeMs() ?? props.timeMs ?? 0;

const draw = (timeMs = resolveCurrentTimeMs()) => {
  const canvas = canvasRef.value;
  if (!canvas || !context || !secondaryLayout || !props.active || props.reducedMotion) return;
  const ratio = Math.min(window.devicePixelRatio || 1, 2);
  const scratch = ensureScratchCanvas(canvas.width, canvas.height);
  context.setTransform(1, 0, 0, 1, 0, 0);
  context.clearRect(0, 0, canvas.width, canvas.height);
  context.setTransform(ratio, 0, 0, ratio, padding.value * ratio, padding.value * ratio);
  drawSecondaryLyricEffect(props.styleId, props.styles, {
    ctx: context,
    scratchCanvas: scratch,
    secondaryLayout,
    font: secondaryFont.value,
    progress: computeMainLineProgress(props.line, props.endTimeMs, timeMs, props.wordMode),
    elapsedMs: Math.max(0, timeMs - props.line.startTime),
    wordMode: props.wordMode,
    viewportWidth: lastWidth,
    padding: padding.value,
    ratio,
  });
};

const syncClockSubscription = () => {
  unsubscribeClock?.();
  unsubscribeClock = null;
  if (!disposed && clockBus && props.active && !props.reducedMotion) {
    unsubscribeClock = clockBus.subscribe(draw);
  }
};

const rebuild = () => {
  if (disposed) return;
  syncClockSubscription();
  const canvas = canvasRef.value;
  if (!props.active || props.reducedMotion || !canvas || !rootRef.value) {
    canvasReady.value = false;
    context = null;
    secondaryLayout = undefined;
    releaseScratch();
    return;
  }
  try {
    context = canvas.getContext("2d");
  } catch {
    context = null;
  }
  if (!context) {
    canvasReady.value = false;
    return;
  }
  lastWidth = rootRef.value.clientWidth;
  if (lastWidth <= 0) {
    canvasReady.value = false;
    return;
  }
  const font = secondaryFont.value;
  context.font = `${font.fontWeight} ${font.fontSize}px "${font.fontFamily}", sans-serif`;
  secondaryLayout = buildSecondaryWrappedLayout(context, props.text, {
    maxWidth: lastWidth,
    fontSize: font.fontSize,
    centered: props.centered,
  });
  layoutHeight.value = secondaryLayout.layout.height;
  const width = lastWidth + padding.value * 2;
  const height = secondaryLayout.layout.height + padding.value * 2;
  const ratio = Math.min(window.devicePixelRatio || 1, 2);
  canvas.width = Math.ceil(width * ratio);
  canvas.height = Math.ceil(height * ratio);
  canvas.style.width = `${width}px`;
  canvas.style.height = `${height}px`;
  ensureScratchCanvas(canvas.width, canvas.height);
  canvasReady.value = true;
  draw();
  void nextTick(() => {
    if (!disposed) emit("layout");
  });
};

watch(
  () => [props.active, props.reducedMotion, props.text, props.styleId, props.styles, props.font, props.centered, props.layoutRevision],
  rebuild,
  { deep: true, flush: "post" },
);
watch(
  () => [props.timeMs, props.wordMode, props.endTimeMs],
  () => {
    if (!clockBus || typeof props.timeMs !== "number") draw();
  },
  { flush: "post" },
);
watch(
  () => props.active,
  (active) => {
    observer?.disconnect();
    if (active && rootRef.value) observer?.observe(rootRef.value);
  },
  { flush: "post" },
);

onMounted(() => {
  observer = new ResizeObserver(() => {
    if (rootRef.value?.clientWidth !== lastWidth && props.active) rebuild();
  });
  if (props.active && rootRef.value) observer.observe(rootRef.value);
  rebuild();
});

onBeforeUnmount(() => {
  disposed = true;
  unsubscribeClock?.();
  unsubscribeClock = null;
  observer?.disconnect();
  context = null;
  secondaryLayout = undefined;
  releaseScratch();
});
</script>

<style scoped>
.secondary-effect-line {
  display: block;
  position: relative;
  width: 100%;
  line-height: 1.45;
  white-space: pre-wrap;
  overflow-wrap: anywhere;
}
.secondary-effect-canvas {
  position: absolute;
  pointer-events: none;
}
.accessible-text {
  position: absolute;
  width: 1px;
  height: 1px;
  padding: 0;
  margin: -1px;
  overflow: hidden;
  clip: rect(0, 0, 0, 0);
  white-space: nowrap;
  border: 0;
}
</style>
