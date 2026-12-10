<template>
  <div class="refreshed-bar-glass-clip" aria-hidden="true">
    <div class="refreshed-bar-ambient" :class="`ambient-${themeStore.refreshed.backdrop}`" />
    <div class="refreshed-bar-noise-layer" />
    <canvas ref="canvasRef" class="refreshed-bar-fx-canvas" />
    <div class="refreshed-bar-window-sheen" />
  </div>
</template>

<script setup lang="ts">
import { nextTick, onBeforeUnmount, onMounted, ref, watch } from "vue";
import { useCommonStore, useThemeStore } from "@/store";
import { FramePacer, refreshedFrameScheduler } from "@/theme/refreshed/frameScheduler";
import { sharedWeatherPhysics } from "@/theme/refreshed/weatherPhysicsEngine";
import { renderPerfMonitor } from "@/theme/refreshed/renderPerfMonitor";

const themeStore = useThemeStore();
const commonStore = useCommonStore();
const glassPacer = new FramePacer(themeStore.refreshed.barFxFps);
const canvasRef = ref<HTMLCanvasElement | null>(null);
let ctx: CanvasRenderingContext2D | null = null;
let cssW = 0;
let cssH = 0;
let resizeObserver: ResizeObserver | null = null;
let unsubscribe: (() => void) | null = null;
let dirty = true;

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
  dirty = true;
}

function triggerClickInteraction(xPx: number, yPx: number, barWidth: number): void {
  if (!themeStore.refreshed.barClickRipple) return;
  sharedWeatherPhysics.triggerGlassInteraction(xPx, yPx, barWidth);
  dirty = true;
}

defineExpose({ triggerClickInteraction });

watch(
  () => [
    themeStore.refreshed.weatherEffect,
    themeStore.refreshed.density,
    themeStore.refreshed.tint,
  ],
  () => {
    dirty = true;
  }
);

watch(
  () => themeStore.refreshed.barFxFps,
  (fps) => {
    glassPacer.setTargetFps(fps);
  }
);

watch(
  () => commonStore.showPlayer,
  (open) => {
    if (!open) {
      dirty = true;
      void nextTick(() => resizeCanvas());
    }
  }
);

onMounted(() => {
  resizeCanvas();
  if (canvasRef.value && typeof ResizeObserver !== "undefined") {
    resizeObserver = new ResizeObserver(resizeCanvas);
    resizeObserver.observe(canvasRef.value);
  }
  window.addEventListener("resize", resizeCanvas);

  unsubscribe = refreshedFrameScheduler.subscribe(({ now, simTime, activeMotion }) => {
    if (!ctx || cssW < 2 || cssH < 2) return;
    const hasRipples = sharedWeatherPhysics.hasActiveRipples;
    if (!activeMotion && !dirty && !hasRipples) return;
    const cfg = themeStore.refreshed;
    const schedulerFps = Math.max(cfg.targetFps, cfg.backdropFps, cfg.barFxFps);
    if (!dirty && cfg.barFxFps < schedulerFps && !glassPacer.shouldDraw(now)) {
      return;
    }
    dirty = false;
    renderPerfMonitor.measure("bar-glass", "底栏玻璃窗渗水/结霜", "mini-bar", () => {
      sharedWeatherPhysics.renderBarGlassFx(ctx!, cssW, cssH, simTime, cfg.tint);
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
.refreshed-bar-glass-clip {
  position: absolute;
  inset: 0;
  overflow: hidden;
  pointer-events: none;
  z-index: 0;
}

.refreshed-bar-ambient {
  position: absolute;
  inset: 0;
  z-index: 0;
}

.refreshed-bar-ambient.ambient-rainy {
  background: linear-gradient(
    180deg,
    rgba(186, 230, 255, 0.16) 0%,
    rgba(56, 189, 248, 0.05) 36%,
    transparent 100%
  );
}

.refreshed-bar-ambient.ambient-winter {
  background: linear-gradient(
    180deg,
    rgba(214, 240, 255, 0.18) 0%,
    rgba(147, 197, 253, 0.06) 42%,
    transparent 100%
  );
}

.refreshed-bar-ambient.ambient-water {
  background:
    radial-gradient(ellipse 50% 150% at 28% 100%, rgba(34, 211, 238, 0.22), transparent 74%),
    radial-gradient(ellipse 46% 130% at 76% 0%, rgba(125, 240, 255, 0.2), transparent 74%);
}

.refreshed-bar-ambient.ambient-planet {
  background:
    radial-gradient(ellipse 46% 140% at 32% 0%, rgba(167, 139, 250, 0.2), transparent 72%),
    radial-gradient(ellipse 44% 140% at 74% 100%, rgba(251, 191, 36, 0.15), transparent 74%);
}

.refreshed-bar-noise-layer {
  position: absolute;
  inset: 0;
  z-index: 0;
  opacity: 0;
}

.refreshed-bar-fx-canvas {
  position: absolute;
  inset: 0;
  width: 100%;
  height: 100%;
  z-index: 1;
  display: block;
}

.refreshed-bar-window-sheen {
  position: absolute;
  inset: 0;
  z-index: 2;
  background:
    linear-gradient(
      112deg,
      transparent 14%,
      rgba(255, 255, 255, 0.085) 20%,
      rgba(255, 255, 255, 0.02) 26%,
      transparent 32%,
      transparent 66%,
      rgba(255, 255, 255, 0.065) 71%,
      transparent 78%
    ),
    linear-gradient(
      180deg,
      rgba(255, 255, 255, 0.16) 0%,
      rgba(255, 255, 255, 0.02) 16%,
      transparent 45%,
      rgba(0, 0, 0, 0.12) 100%
    );
}
</style>
