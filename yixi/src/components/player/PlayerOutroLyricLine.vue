<template>
  <span ref="rootRef" class="outro-line" :style="rootStyle">
    <canvas
      v-if="active && !reducedMotion"
      ref="canvasRef"
      aria-hidden="true"
      class="outro-canvas"
      :style="canvasStyle" />
    <span :class="{ 'accessible-text': canvasReady && active && !reducedMotion }">{{ spec.text }}</span>
  </span>
</template>

<script setup lang="ts">
import { computed, inject, nextTick, onBeforeUnmount, onMounted, ref, watch } from "vue";
import type { LyricLine } from "@/utils/common/LyricParser";
import type { EffectFont } from "@/lyricStyles/lyricStyleEffects";
import { LYRIC_CLOCK_KEY } from "@/lyricStyles/lyricClockBus";
import {
  drawOutroDisintegration,
  sampleOutroParticlePool,
  type LyricOutroSpec,
  type OutroLineDrawRow,
  type OutroParticlePool,
} from "@/lyricStyles/lyricOutroEffect";
import { buildWrappedLyricLayout } from "@/lyricStyles/wrappedLyricLayout";

const props = defineProps<{
  spec: LyricOutroSpec;
  active: boolean;
  color: string;
  font: EffectFont;
  centered: boolean;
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
const padding = computed(() => Math.ceil(Math.max(48, props.font.fontSize * 1.4)));

const rootStyle = computed(() => ({
  color: props.color,
  textAlign: props.centered ? ("center" as const) : ("left" as const),
  minHeight: canvasReady.value && props.active && !props.reducedMotion ? `${layoutHeight.value}px` : undefined,
  textShadow: props.font.shadowEnabled ? "0 2px 10px rgba(0, 0, 0, 0.18)" : "none",
}));

const canvasStyle = computed(() => ({
  left: `${-padding.value}px`,
  top: `${-padding.value}px`,
}));

let drawRows: OutroLineDrawRow[] = [];
let particlePool: OutroParticlePool | undefined;
let context: CanvasRenderingContext2D | null = null;
let scratchCanvas: HTMLCanvasElement | null = null;
let sampleCanvas: HTMLCanvasElement | null = null;
let observer: ResizeObserver | undefined;
let unsubscribeClock: (() => void) | null = null;
let disposed = false;
let lastWidth = -1;

const releaseOffscreenCanvases = () => {
  if (scratchCanvas) {
    scratchCanvas.width = 0;
    scratchCanvas.height = 0;
    scratchCanvas = null;
  }
  if (sampleCanvas) {
    sampleCanvas.width = 0;
    sampleCanvas.height = 0;
    sampleCanvas = null;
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
  if (!canvas || !context || !particlePool || !props.active || props.reducedMotion) return;
  const ratio = Math.min(window.devicePixelRatio || 1, 2);
  const scratch = ensureScratchCanvas(canvas.width, canvas.height);
  context.setTransform(1, 0, 0, 1, 0, 0);
  context.clearRect(0, 0, canvas.width, canvas.height);
  context.setTransform(ratio, 0, 0, ratio, padding.value * ratio, padding.value * ratio);
  drawOutroDisintegration(
    context,
    scratch,
    particlePool,
    drawRows,
    props.font,
    props.color,
    Math.max(0, timeMs - props.spec.startTimeMs),
    Math.max(1, props.spec.endTimeMs - props.spec.startTimeMs),
    padding.value,
    ratio,
    { reducedMotion: props.reducedMotion },
  );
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
    particlePool = undefined;
    drawRows = [];
    releaseOffscreenCanvases();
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

  const font = props.font;
  context.font = `${font.fontWeight} ${font.fontSize}px "${font.fontFamily}", sans-serif`;
  const syntheticLine: LyricLine = {
    startTime: props.spec.startTimeMs,
    endTime: props.spec.endTimeMs,
    words: [{ startTime: props.spec.startTimeMs, endTime: props.spec.endTimeMs, word: props.spec.text }],
  };
  const wrapped = buildWrappedLyricLayout(context, syntheticLine, {
    maxWidth: lastWidth,
    fontSize: font.fontSize,
    centered: props.centered,
  });

  const groups: Array<{ text: string; x: number; baselineY: number; width: number }> = [];
  for (const glyph of wrapped.glyphs) {
    const current = groups[groups.length - 1];
    if (!current || Math.abs(current.baselineY - glyph.y) > 0.5) {
      groups.push({ text: glyph.text, x: glyph.x, baselineY: glyph.y, width: glyph.width });
    } else {
      current.text += glyph.text;
      current.width += glyph.width;
    }
  }
  drawRows = groups;
  if (!sampleCanvas) {
    sampleCanvas = document.createElement("canvas");
  }
  particlePool = sampleOutroParticlePool(drawRows, font, sampleCanvas);
  layoutHeight.value = wrapped.height;

  const width = lastWidth + padding.value * 2;
  const height = wrapped.height + padding.value * 2;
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
  () => [props.active, props.reducedMotion, props.spec, props.color, props.font, props.centered, props.layoutRevision],
  rebuild,
  { deep: true, flush: "post" },
);
watch(
  () => props.timeMs,
  (t) => {
    if (!clockBus && typeof t === "number") draw(t);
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
  particlePool = undefined;
  drawRows = [];
  releaseOffscreenCanvases();
});
</script>

<style scoped>
.outro-line {
  display: block;
  position: relative;
  width: 100%;
  line-height: 1.45;
  white-space: pre-wrap;
  overflow-wrap: anywhere;
}
.outro-canvas {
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
