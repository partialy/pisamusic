<template>
  <div class="refreshed-app-backdrop" aria-hidden="true">
    <canvas ref="canvasRef" class="refreshed-backdrop-canvas" />
    <div class="refreshed-backdrop-scrim" />
  </div>
</template>

<script setup lang="ts">
import { onBeforeUnmount, onMounted, ref, watchEffect } from "vue";
import { storeToRefs } from "pinia";
import { useAudioStore, useCommonStore, useLowPowerStore, useThemeStore } from "@/store";
import { renderRefreshedAppBackground } from "@/theme/refreshed/appBackgroundRenderer";
import { refreshedFrameScheduler } from "@/theme/refreshed/frameScheduler";
import { sharedWeatherPhysics } from "@/theme/refreshed/weatherPhysicsEngine";
import { renderPerfMonitor } from "@/theme/refreshed/renderPerfMonitor";

// 整窗慢变化背景降频至 30 FPS + 0.5x 分辨率，降低 GPU 填充率并减少全屏 backdrop-filter 重算频次
const BACKDROP_RENDER_INTERVAL_MS = 1000 / 30;
const BACKDROP_SCALE = 0.5;

const themeStore = useThemeStore();
const audioStore = useAudioStore();
const commonStore = useCommonStore();
const lowPowerStore = useLowPowerStore();
const { isPlaying } = storeToRefs(audioStore);
const { showPlayer } = storeToRefs(commonStore);

const canvasRef = ref<HTMLCanvasElement | null>(null);
let ctx: CanvasRenderingContext2D | null = null;
let cssW = 0;
let cssH = 0;
let resizeObserver: ResizeObserver | null = null;
let unsubscribe: (() => void) | null = null;
let lastBackdropDrawMs = 0;
let backdropDirty = true;
let lastBackdropId = "";

function resizeCanvas(): void {
  const el = canvasRef.value;
  if (!el) return;
  const rect = el.getBoundingClientRect();
  if (rect.width < 2 || rect.height < 2) return;
  cssW = rect.width;
  cssH = rect.height;
  el.width = Math.max(2, Math.round(cssW * BACKDROP_SCALE));
  el.height = Math.max(2, Math.round(cssH * BACKDROP_SCALE));
  ctx = el.getContext("2d");
  ctx?.setTransform(BACKDROP_SCALE, 0, 0, BACKDROP_SCALE, 0, 0);
  backdropDirty = true;
}

watchEffect(() => {
  const cfg = themeStore.refreshed;
  sharedWeatherPhysics.configure(cfg.weatherEffect, cfg.density);
  refreshedFrameScheduler.setTargetFps(cfg.targetFps);
  refreshedFrameScheduler.setSuspended(
    lowPowerStore.active || !themeStore.isRefreshedMode || showPlayer.value
  );
  refreshedFrameScheduler.setActiveMotion(isPlaying.value || !cfg.pauseFreeze);
  if (cfg.backdrop !== lastBackdropId) {
    lastBackdropId = cfg.backdrop;
    backdropDirty = true;
  }
});

onMounted(() => {
  resizeCanvas();
  if (canvasRef.value && typeof ResizeObserver !== "undefined") {
    resizeObserver = new ResizeObserver(resizeCanvas);
    resizeObserver.observe(canvasRef.value);
  }
  window.addEventListener("resize", resizeCanvas);

  // 由底层背景组件统一驱动每帧一次物理步进，前景天气与底栏玻璃窗只做只读绘制
  unsubscribe = refreshedFrameScheduler.subscribe(({ now, dt, simTime, activeMotion }) => {
    const cfg = themeStore.refreshed;
    if (activeMotion) {
      renderPerfMonitor.measure("app-weather-physics", "雨雪物理场步进", "app", () => {
        sharedWeatherPhysics.step(dt, simTime, activeMotion, cfg.upperWeatherEnabled);
      });
    }
    const shouldDrawBg =
      backdropDirty ||
      (activeMotion && now - lastBackdropDrawMs >= BACKDROP_RENDER_INTERVAL_MS);
    if (shouldDrawBg && ctx && cssW > 1 && cssH > 1) {
      lastBackdropDrawMs = now;
      backdropDirty = false;
      renderPerfMonitor.measure("app-backdrop", "全窗动态背景画布(30fps/0.5x)", "app", () => {
        renderRefreshedAppBackground(ctx!, cssW, cssH, cfg.backdrop, simTime);
      });
    }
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
.refreshed-app-backdrop {
  position: fixed;
  inset: 0;
  z-index: 0;
  pointer-events: none;
  overflow: hidden;
}

.refreshed-backdrop-canvas {
  width: 100%;
  height: 100%;
  display: block;
}

.refreshed-backdrop-scrim {
  position: absolute;
  inset: 0;
  background: radial-gradient(
    ellipse 80% 75% at 55% 40%,
    rgba(6, 12, 24, 0.06) 0%,
    rgba(4, 10, 22, 0.34) 100%
  );
}
</style>
