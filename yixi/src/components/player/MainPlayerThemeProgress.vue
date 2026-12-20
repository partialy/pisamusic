<template>
  <div
    ref="wrapRef"
    class="mp-theme-progress-wrap"
    role="slider"
    aria-label="播放进度"
    :aria-valuemin="0"
    :aria-valuemax="Math.max(0, Math.round(duration))"
    :aria-valuenow="Math.max(0, Math.round(displayTime))"
    @pointerdown="handlePointerDown"
    @pointermove="handlePointerMove"
    @pointerup="handlePointerUp"
    @pointercancel="handlePointerUp"
  >
    <canvas ref="canvasRef" class="mp-theme-progress-canvas" />
  </div>
</template>

<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, ref, watch } from "vue";
import { useThemeStore } from "@/store";
import { FramePacer, mainPlayerFrameScheduler } from "@/theme/refreshed/frameScheduler";
import {
  renderMainPlayerProgress,
  type ScrubSpark,
} from "@/theme/refreshed/mainPlayerProgressRenderer";
import { renderPerfMonitor } from "@/theme/refreshed/renderPerfMonitor";

const props = defineProps<{
  currentTime: number;
  duration: number;
}>();

const emit = defineEmits<{
  (e: "seek", seconds: number): void;
}>();

const themeStore = useThemeStore();
const progressPacer = new FramePacer(themeStore.mainPlayerTheme.progressFps);
const wrapRef = ref<HTMLDivElement | null>(null);
const canvasRef = ref<HTMLCanvasElement | null>(null);
const dragging = ref(false);
const dragTime = ref(0);

const displayTime = computed(() => (dragging.value ? dragTime.value : props.currentTime));

const sparks: ScrubSpark[] = [];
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
  const rect = el.getBoundingClientRect();
  if (rect.width < 2 || rect.height < 2) return;
  const dpr = Math.min(window.devicePixelRatio || 1, 2);
  cssW = rect.width;
  cssH = rect.height;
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
    dragging.value,
    themeStore.mainPlayerTheme.progressStyle,
    themeStore.mainPlayerTheme.planetThumb,
    themeStore.mainPlayerTheme.tint,
  ],
  () => {
    immediateDirty = true;
    lastDrawnPct = -1;
  }
);

watch(
  () => themeStore.mainPlayerTheme.progressFps,
  (fps) => {
    progressPacer.setTargetFps(fps);
  }
);

function seekFromEvent(e: PointerEvent, force = false): void {
  const el = wrapRef.value;
  if (!el || props.duration <= 0) return;
  const rect = el.getBoundingClientRect();
  const pad = 16;
  const pct = Math.max(0, Math.min(1, (e.clientX - rect.left - pad) / Math.max(1, rect.width - pad * 2)));
  dragTime.value = pct * props.duration;

  if (sparks.length < 56) {
    const px = pad + pct * (rect.width - pad * 2);
    const py = rect.height * 0.5;
    for (let i = 0; i < 2; i++) {
      sparks.push({
        x: px + (Math.random() - 0.5) * 8,
        y: py + (Math.random() - 0.5) * 6,
        vx: (Math.random() - 0.5) * 38,
        vy: -16 - Math.random() * 32,
        r: 1.5 + Math.random() * 2.5,
        age: 0,
        maxAge: 0.5 + Math.random() * 0.35,
      });
    }
  }

  const now = performance.now();
  if (force || now - lastSeekEmitTs >= 50) {
    lastSeekEmitTs = now;
    emit("seek", dragTime.value);
  }
}

function handlePointerDown(e: PointerEvent): void {
  const el = wrapRef.value;
  if (!el || props.duration <= 0) return;
  dragging.value = true;
  el.setPointerCapture?.(e.pointerId);
  seekFromEvent(e, true);
}

function handlePointerMove(e: PointerEvent): void {
  if (!dragging.value) return;
  seekFromEvent(e, false);
}

function handlePointerUp(e: PointerEvent): void {
  if (!dragging.value) return;
  dragging.value = false;
  wrapRef.value?.releasePointerCapture?.(e.pointerId);
  emit("seek", dragTime.value);
}

onMounted(() => {
  resizeCanvas();
  if (canvasRef.value && typeof ResizeObserver !== "undefined") {
    resizeObserver = new ResizeObserver(resizeCanvas);
    resizeObserver.observe(canvasRef.value);
  }
  window.addEventListener("resize", resizeCanvas);

  let lastDrawMs = 0;
  unsubscribe = mainPlayerFrameScheduler.subscribe(({ now, dt, simTime, activeMotion }) => {
    if (!ctx || cssW < 2 || cssH < 2) return;
    if (!activeMotion && !immediateDirty && !timeDirty && sparks.length === 0) {
      lastDrawMs = 0;
      return;
    }
    const cfg = themeStore.mainPlayerTheme;
    const schedulerFps = Math.max(cfg.targetFps, cfg.backdropFps, cfg.progressFps);
    if (
      !dragging.value &&
      !immediateDirty &&
      cfg.progressFps < schedulerFps &&
      !progressPacer.shouldDraw(now)
    ) {
      return;
    }
    const dur = props.duration > 0 ? props.duration : 1;
    const pct = displayTime.value / dur;
    if (
      !immediateDirty &&
      !dragging.value &&
      cfg.progressStyle === "classic" &&
      sparks.length === 0 &&
      Math.abs(pct - lastDrawnPct) * cssW < 0.35
    ) {
      timeDirty = false;
      return;
    }
    const drawDt =
      lastDrawMs > 0 ? Math.min(0.06, Math.max(0.001, (now - lastDrawMs) / 1000)) : dt;
    lastDrawMs = now;
    immediateDirty = false;
    timeDirty = false;
    lastDrawnPct = pct;
    renderPerfMonitor.measure("mp-progress", "主播放器主题进度条", "main-player", () => {
      renderMainPlayerProgress({
        ctx: ctx!,
        w: cssW,
        h: cssH,
        pct,
        simTime,
        dt: drawDt,
        scrubbing: dragging.value,
        progressStyle: cfg.progressStyle,
        planetThumb: cfg.planetThumb,
        tint: cfg.tint,
        sparks,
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
.mp-theme-progress-wrap {
  position: relative;
  width: 100%;
  height: 36px;
  cursor: pointer;
  touch-action: none;
}

.mp-theme-progress-canvas {
  width: 100%;
  height: 100%;
  display: block;
}
</style>
