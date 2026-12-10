<template>
  <canvas
    v-show="themeStore.refreshed.upperWeatherEnabled && themeStore.refreshed.weatherEffect !== 'none'"
    ref="canvasRef"
    class="refreshed-upper-weather"
    aria-hidden="true"
  />
</template>

<script setup lang="ts">
import { onBeforeUnmount, onMounted, ref, watch } from "vue";
import { useThemeStore } from "@/store";
import { FramePacer, refreshedFrameScheduler } from "@/theme/refreshed/frameScheduler";
import { sharedWeatherPhysics } from "@/theme/refreshed/weatherPhysicsEngine";
import { renderPerfMonitor } from "@/theme/refreshed/renderPerfMonitor";

const themeStore = useThemeStore();
const canvasRef = ref<HTMLCanvasElement | null>(null);
const weatherPacer = new FramePacer(themeStore.refreshed.targetFps);
let ctx: CanvasRenderingContext2D | null = null;
let cssW = 0;
let cssH = 0;
let resizeObserver: ResizeObserver | null = null;
let unsubscribe: (() => void) | null = null;
let dirty = true;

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
  dirty = true;
}

watch(
  () => [
    themeStore.refreshed.weatherEffect,
    themeStore.refreshed.density,
    themeStore.refreshed.upperWeatherEnabled,
  ],
  () => {
    dirty = true;
  }
);

watch(
  () => themeStore.refreshed.targetFps,
  (fps) => {
    weatherPacer.setTargetFps(fps);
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
    const cfg = themeStore.refreshed;
    if (!activeMotion && !dirty) return;
    const schedulerFps = Math.max(cfg.targetFps, cfg.backdropFps, cfg.barFxFps);
    if (!dirty && cfg.targetFps < schedulerFps && !weatherPacer.shouldDraw(now)) {
      return;
    }
    dirty = false;
    renderPerfMonitor.measure("app-upper-weather", "业务区前景天气", "app", () => {
      sharedWeatherPhysics.renderUpperWeather(
        ctx!,
        cssW,
        cssH,
        simTime,
        cfg.upperWeatherEnabled
      );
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
.refreshed-upper-weather {
  position: fixed;
  top: 0;
  left: 0;
  right: 0;
  bottom: 80px;
  width: 100%;
  height: calc(100vh - 80px);
  z-index: 95;
  pointer-events: none;
  display: block;
}
</style>
