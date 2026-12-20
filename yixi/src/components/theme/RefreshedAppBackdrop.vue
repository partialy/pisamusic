<template>
  <div class="refreshed-app-backdrop" aria-hidden="true">
    <div v-if="isImageBackdrop" class="refreshed-backdrop-image" :style="imageBackdropStyle" />
    <div
      v-if="isImageBackdrop"
      class="refreshed-backdrop-image-mask"
      :style="{ opacity: imageMaskOpacity }"
    />
    <canvas v-show="!isImageBackdrop" ref="canvasRef" class="refreshed-backdrop-canvas" />
    <div class="refreshed-backdrop-scrim" />
  </div>
</template>

<script setup lang="ts">
import { computed, nextTick, onBeforeUnmount, onMounted, ref, watchEffect } from "vue";
import { storeToRefs } from "pinia";
import { useAudioStore, useCommonStore, useLowPowerStore, useThemeStore } from "@/store";
import { renderRefreshedAppBackground } from "@/theme/refreshed/appBackgroundRenderer";
import { FramePacer, refreshedFrameScheduler } from "@/theme/refreshed/frameScheduler";
import type { RefreshedTargetFps } from "@/theme/refreshed/types";
import { sharedWeatherPhysics } from "@/theme/refreshed/weatherPhysicsEngine";
import { renderPerfMonitor } from "@/theme/refreshed/renderPerfMonitor";

// 整窗慢变化背景以 0.5x 分辨率渲染并支持用户自定义帧率（默认 30 FPS）
const BACKDROP_SCALE = 0.5;
const backdropPacer = new FramePacer(30);
const physicsPacer = new FramePacer(120);

const themeStore = useThemeStore();
const audioStore = useAudioStore();
const commonStore = useCommonStore();
const lowPowerStore = useLowPowerStore();
const { isPlaying } = storeToRefs(audioStore);
const { showPlayer } = storeToRefs(commonStore);

const isImageBackdrop = computed(() => themeStore.refreshed.backdrop === "image");
const imageBackdropStyle = computed(() => {
  const blur = Math.max(0, Math.min(100, themeStore.backgroundBlur));
  const brightness = Math.max(0, Math.min(100, themeStore.backgroundBrightness));
  return {
    backgroundImage: themeStore.backgroundImage
      ? `url(${JSON.stringify(themeStore.backgroundImage)})`
      : "none",
    filter: `blur(${(blur * 0.4).toFixed(1)}px) brightness(${(brightness / 100).toFixed(2)})`,
    transform: blur > 0 ? "scale(1.08)" : "none",
  };
});
const imageMaskOpacity = computed(
  () => Math.max(0, Math.min(80, themeStore.refreshed.imageMask)) / 100
);

const canvasRef = ref<HTMLCanvasElement | null>(null);
let ctx: CanvasRenderingContext2D | null = null;
let cssW = 0;
let cssH = 0;
let resizeObserver: ResizeObserver | null = null;
let unsubscribe: (() => void) | null = null;
let backdropDirty = true;
let lastBackdropId = "";
let lastPhysicsMs = 0;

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
  const schedulerFps = Math.max(
    cfg.targetFps,
    cfg.backdropFps,
    cfg.barFxFps
  ) as RefreshedTargetFps;
  refreshedFrameScheduler.setTargetFps(schedulerFps);
  backdropPacer.setTargetFps(cfg.backdropFps);
  physicsPacer.setTargetFps(cfg.targetFps);
  refreshedFrameScheduler.setSuspended(
    lowPowerStore.active || !themeStore.isRefreshedMode || showPlayer.value
  );
  refreshedFrameScheduler.setActiveMotion(isPlaying.value || !cfg.pauseFreeze);
  if (cfg.backdrop !== lastBackdropId) {
    const leavingImage = lastBackdropId === "image" && cfg.backdrop !== "image";
    lastBackdropId = cfg.backdrop;
    backdropDirty = cfg.backdrop !== "image";
    if (leavingImage) {
      void nextTick(() => resizeCanvas());
    }
  }
});

onMounted(() => {
  resizeCanvas();
  if (canvasRef.value && typeof ResizeObserver !== "undefined") {
    resizeObserver = new ResizeObserver(resizeCanvas);
    resizeObserver.observe(canvasRef.value);
  }
  window.addEventListener("resize", resizeCanvas);

  // 由底层背景组件统一驱动物理步进与背景重绘，各层按各自目标帧率独立节流
  unsubscribe = refreshedFrameScheduler.subscribe(({ now, dt, simTime, activeMotion }) => {
    const cfg = themeStore.refreshed;
    const schedulerFps = Math.max(cfg.targetFps, cfg.backdropFps, cfg.barFxFps);

    if (activeMotion) {
      const shouldStepPhysics =
        cfg.targetFps >= schedulerFps || physicsPacer.shouldDraw(now);
      if (shouldStepPhysics) {
        const physicsDt =
          lastPhysicsMs > 0 ? Math.min(0.06, Math.max(0.001, (now - lastPhysicsMs) / 1000)) : dt;
        lastPhysicsMs = now;
        renderPerfMonitor.measure("app-weather-physics", "雨雪物理场步进", "app", () => {
          sharedWeatherPhysics.step(physicsDt, simTime, activeMotion, cfg.upperWeatherEnabled);
        });
      }
    } else {
      lastPhysicsMs = 0;
    }

    const shouldDrawBg =
      cfg.backdrop !== "image" &&
      (backdropDirty ||
        (activeMotion && (cfg.backdropFps >= schedulerFps || backdropPacer.shouldDraw(now))));
    if (shouldDrawBg && ctx && cssW > 1 && cssH > 1) {
      backdropDirty = false;
      renderPerfMonitor.measure(
        "app-backdrop",
        `全窗动态背景画布(${cfg.backdropFps}fps/0.5x)`,
        "app",
        () => {
          renderRefreshedAppBackground(ctx!, cssW, cssH, cfg.backdrop, simTime);
        }
      );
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

.refreshed-backdrop-image {
  position: absolute;
  inset: 0;
  background-position: center;
  background-size: cover;
  background-repeat: no-repeat;
  background-color: #081220;
}

.refreshed-backdrop-image-mask {
  position: absolute;
  inset: 0;
  background: #040a16;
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
