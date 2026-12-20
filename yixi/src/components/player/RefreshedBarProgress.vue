<template>
  <div
    ref="wrapRef"
    class="refreshed-bar-progress-wrap"
    role="slider"
    aria-label="播放进度"
    :aria-valuemin="0"
    :aria-valuemax="Math.max(0, Math.round(duration))"
    :aria-valuenow="Math.max(0, Math.round(displayTime))"
    @pointerenter="hovering = true"
    @pointerleave="hovering = false"
    @pointerdown="handlePointerDown"
    @pointermove="handlePointerMove"
    @pointerup="handlePointerUp"
    @pointercancel="handlePointerUp"
  >
    <canvas ref="canvasRef" class="refreshed-bar-progress-canvas" />
  </div>
</template>

<script setup lang="ts">
import { computed, nextTick, onBeforeUnmount, onMounted, ref, watch } from "vue";
import { useCommonStore, useThemeStore } from "@/store";
import { renderRefreshedBarProgress } from "@/theme/refreshed/barProgressRenderer";
import { FramePacer, refreshedFrameScheduler } from "@/theme/refreshed/frameScheduler";
import { sharedWeatherPhysics } from "@/theme/refreshed/weatherPhysicsEngine";
import { renderPerfMonitor } from "@/theme/refreshed/renderPerfMonitor";

const props = defineProps<{
  currentTime: number;
  duration: number;
}>();

const emit = defineEmits<{
  (e: "seek", seconds: number): void;
}>();

const themeStore = useThemeStore();
const commonStore = useCommonStore();
const progressPacer = new FramePacer(themeStore.refreshed.barFxFps);
const wrapRef = ref<HTMLDivElement | null>(null);
const canvasRef = ref<HTMLCanvasElement | null>(null);
const hovering = ref(false);
const dragging = ref(false);
const dragTime = ref(0);

const displayTime = computed(() => (dragging.value ? dragTime.value : props.currentTime));

let ctx: CanvasRenderingContext2D | null = null;
let cssW = 0;
let cssH = 0;
let resizeObserver: ResizeObserver | null = null;
let unsubscribe: (() => void) | null = null;
let lastSeekEmitTs = 0;
let immediateDirty = true;
let timeDirty = true;
let lastDrawnPct = -1;

function resizeCanvas(): void {
  const el = canvasRef.value;
  if (!el) return;
  const w = el.clientWidth;
  const h = el.clientHeight;
  if (w < 2 || h < 2) return;
  const dpr = Math.min(window.devicePixelRatio || 1, 2);
  cssW = w;
  cssH = h;
  el.width = Math.round(cssW * dpr);
  el.height = Math.round(cssH * dpr);
  ctx = el.getContext("2d");
  ctx?.setTransform(dpr, 0, 0, dpr, 0, 0);
  immediateDirty = true;
  lastDrawnPct = -1;
}

watch(
  () => [displayTime.value, props.duration],
  () => {
    timeDirty = true;
  }
);

watch(
  () => [
    hovering.value,
    dragging.value,
    themeStore.refreshed.progressStyle,
    themeStore.refreshed.weatherEffect,
    themeStore.refreshed.tint,
  ],
  () => {
    immediateDirty = true;
    lastDrawnPct = -1;
  }
);

watch(
  () => themeStore.refreshed.barFxFps,
  (fps) => {
    progressPacer.setTargetFps(fps);
  }
);

watch(
  () => commonStore.showPlayer,
  (open) => {
    if (!open) {
      immediateDirty = true;
      lastDrawnPct = -1;
      void nextTick(() => resizeCanvas());
    }
  }
);

function calcPctFromEvent(e: PointerEvent): number {
  const el = wrapRef.value;
  if (!el) return 0;
  const rect = el.getBoundingClientRect();
  return Math.max(0, Math.min(1, (e.clientX - rect.left) / Math.max(1, rect.width)));
}

function emitSeek(seconds: number, force = false): void {
  const now = performance.now();
  if (!force && now - lastSeekEmitTs < 50) return;
  lastSeekEmitTs = now;
  emit("seek", seconds);
}

function handlePointerDown(e: PointerEvent): void {
  const el = wrapRef.value;
  if (!el || props.duration <= 0) return;
  dragging.value = true;
  el.setPointerCapture?.(e.pointerId);
  const pct = calcPctFromEvent(e);
  dragTime.value = pct * props.duration;
  sharedWeatherPhysics.brushSnowAt(pct);
  emitSeek(dragTime.value, true);
}

function handlePointerMove(e: PointerEvent): void {
  const pct = calcPctFromEvent(e);
  if (dragging.value && props.duration > 0) {
    dragTime.value = pct * props.duration;
    sharedWeatherPhysics.brushSnowAt(pct);
    emitSeek(dragTime.value, false);
  } else if (hovering.value) {
    sharedWeatherPhysics.brushSnowAt(pct);
  }
}

function handlePointerUp(e: PointerEvent): void {
  if (!dragging.value) return;
  dragging.value = false;
  wrapRef.value?.releasePointerCapture?.(e.pointerId);
  emitSeek(dragTime.value, true);
}

onMounted(() => {
  resizeCanvas();
  if (canvasRef.value && typeof ResizeObserver !== "undefined") {
    resizeObserver = new ResizeObserver(resizeCanvas);
    resizeObserver.observe(canvasRef.value);
  }
  window.addEventListener("resize", resizeCanvas);

  unsubscribe = refreshedFrameScheduler.subscribe(({ now, simTime, activeMotion }) => {
    if (!ctx || cssW < 2 || cssH < 2) return;
    const hasTransient =
      sharedWeatherPhysics.sillSplashes.length > 0 || sharedWeatherPhysics.snowPuffs.length > 0;
    if (!activeMotion && !immediateDirty && !timeDirty && !hasTransient) return;
    const cfg = themeStore.refreshed;
    const schedulerFps = Math.max(cfg.targetFps, cfg.backdropFps, cfg.barFxFps);
    if (
      !dragging.value &&
      !immediateDirty &&
      cfg.barFxFps < schedulerFps &&
      !progressPacer.shouldDraw(now)
    ) {
      return;
    }
    const dur = props.duration > 0 ? props.duration : 1;
    const pct = displayTime.value / dur;
    if (!immediateDirty && !dragging.value && cfg.progressStyle === "classic" && !hasTransient) {
      const hasSnowVisual =
        cfg.weatherEffect === "snow" && sharedWeatherPhysics.averageSnowProgress > 0.002;
      if (!hasSnowVisual && Math.abs(pct - lastDrawnPct) * cssW < 0.35) {
        timeDirty = false;
        return;
      }
    }
    immediateDirty = false;
    timeDirty = false;
    lastDrawnPct = pct;
    renderPerfMonitor.measure("bar-progress", "底栏主题进度条", "mini-bar", () => {
      renderRefreshedBarProgress({
        ctx: ctx!,
        w: cssW,
        h: cssH,
        pct,
        simTime,
        expanded: hovering.value || dragging.value,
        progressStyle: cfg.progressStyle,
        weatherEffect: cfg.weatherEffect,
        tint: cfg.tint,
        physics: sharedWeatherPhysics,
      });
    });
  });
});

onBeforeUnmount(() => {
  unsubscribe?.();
  unsubscribe = null;
  resizeObserver?.disconnect();
  resizeObserver = null;
  window.removeEventListener("resize", resizeCanvas);
});
</script>

<style scoped>
.refreshed-bar-progress-wrap {
  position: absolute;
  top: -22px;
  left: 0;
  right: 0;
  height: 44px;
  z-index: 16;
  cursor: pointer;
  touch-action: none;
}

.refreshed-bar-progress-canvas {
  width: 100%;
  height: 100%;
  display: block;
}
</style>
