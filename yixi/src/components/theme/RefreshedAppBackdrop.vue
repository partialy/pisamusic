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
}

watchEffect(() => {
  const cfg = themeStore.refreshed;
  sharedWeatherPhysics.configure(cfg.weatherEffect, cfg.density);
  refreshedFrameScheduler.setTargetFps(cfg.targetFps);
  refreshedFrameScheduler.setSuspended(
    lowPowerStore.active || !themeStore.isRefreshedMode || showPlayer.value
  );
  refreshedFrameScheduler.setActiveMotion(isPlaying.value || !cfg.pauseFreeze);
});

onMounted(() => {
  resizeCanvas();
  if (canvasRef.value && typeof ResizeObserver !== "undefined") {
    resizeObserver = new ResizeObserver(resizeCanvas);
    resizeObserver.observe(canvasRef.value);
  }
  window.addEventListener("resize", resizeCanvas);

  // 由底层背景组件统一驱动每帧一次物理步进，前景天气与底栏玻璃窗只做只读绘制
  unsubscribe = refreshedFrameScheduler.subscribe(({ dt, simTime, activeMotion }) => {
    const cfg = themeStore.refreshed;
    renderPerfMonitor.measure("app-weather-physics", "雨雪物理场步进", "app", () => {
      sharedWeatherPhysics.step(dt, simTime, activeMotion, cfg.upperWeatherEnabled);
    });
    if (ctx && cssW > 1 && cssH > 1) {
      renderPerfMonitor.measure("app-backdrop", "全窗动态背景画布", "app", () => {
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
