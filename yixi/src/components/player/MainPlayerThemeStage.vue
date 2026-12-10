<template>
  <div class="mp-theme-stage" aria-hidden="true">
    <canvas ref="bgCanvasRef" class="mp-stage-canvas mp-stage-bg" />
    <div class="mp-stage-vignette" />
    <canvas ref="particleCanvasRef" class="mp-stage-canvas mp-stage-particles" />
  </div>
</template>

<script setup lang="ts">
import { onBeforeUnmount, onMounted, ref, watchEffect } from "vue";
import { storeToRefs } from "pinia";
import { useAudioStore, useCommonStore, useLowPowerStore, useThemeStore } from "@/store";
import { mainPlayerFrameScheduler } from "@/theme/refreshed/frameScheduler";
import {
  MainPlayerBackdropState,
  renderMainPlayerBackdrop,
} from "@/theme/refreshed/mainPlayerBackdropRenderer";
import { MainPlayerParticleEngine } from "@/theme/refreshed/mainPlayerParticleEngine";
import { renderPerfMonitor } from "@/theme/refreshed/renderPerfMonitor";

// 慢变化氛围背景独立降频至 30 FPS 并以 0.5x 分辨率渲染（拉伸更柔和且大幅降低 GPU 填充率）
const BACKDROP_RENDER_INTERVAL_MS = 1000 / 30;
const BACKDROP_SCALE = 0.5;

const themeStore = useThemeStore();
const audioStore = useAudioStore();
const commonStore = useCommonStore();
const lowPowerStore = useLowPowerStore();
const { isPlaying } = storeToRefs(audioStore);
const { showPlayer } = storeToRefs(commonStore);

const bgCanvasRef = ref<HTMLCanvasElement | null>(null);
const particleCanvasRef = ref<HTMLCanvasElement | null>(null);

const backdropState = new MainPlayerBackdropState();
const particleEngine = new MainPlayerParticleEngine();

let bgCtx: CanvasRenderingContext2D | null = null;
let particleCtx: CanvasRenderingContext2D | null = null;
let cssW = 0;
let cssH = 0;
let resizeObserver: ResizeObserver | null = null;
let unsubscribe: (() => void) | null = null;
let simTimeScaled = 0;

let lastBackdropDrawMs = 0;
let backdropDirty = true;
let particlesDirty = true;
let lastBackdropKey = "";
let lastParticleKey = "";

function resizeCanvases(): void {
  const bgEl = bgCanvasRef.value;
  const pEl = particleCanvasRef.value;
  if (!bgEl || !pEl) return;
  const rect = bgEl.getBoundingClientRect();
  if (rect.width < 2 || rect.height < 2) return;
  const dpr = Math.min(window.devicePixelRatio || 1, 2);
  cssW = rect.width;
  cssH = rect.height;

  // 背景画布使用 0.5x 逻辑分辨率，省下 75%+ GPU 像素填充与显存
  bgEl.width = Math.max(2, Math.round(cssW * BACKDROP_SCALE));
  bgEl.height = Math.max(2, Math.round(cssH * BACKDROP_SCALE));
  bgCtx = bgEl.getContext("2d");
  bgCtx?.setTransform(BACKDROP_SCALE, 0, 0, BACKDROP_SCALE, 0, 0);

  // 合并为单张前景粒子/波纹画布，减少一张全屏 HiDPI 合成层
  pEl.width = Math.round(cssW * dpr);
  pEl.height = Math.round(cssH * dpr);
  particleCtx = pEl.getContext("2d");
  particleCtx?.setTransform(dpr, 0, 0, dpr, 0, 0);

  backdropDirty = true;
  particlesDirty = true;
}

function handlePointerMove(x: number, y: number, width: number): void {
  particleEngine.setPointer(x, y, width);
}

function handlePointerLeave(): void {
  particleEngine.clearPointer();
}

function triggerRipple(x: number, y: number, light = false): void {
  const cfg = themeStore.mainPlayerTheme;
  if (!cfg.clickRipple) return;
  particleEngine.spawnRipple(x, y, cfg.backdrop, cfg.tint, light);
  particlesDirty = true;
}

defineExpose({
  handlePointerMove,
  handlePointerLeave,
  triggerRipple,
});

watchEffect(() => {
  const cfg = themeStore.mainPlayerTheme;
  particleEngine.configure(cfg.particles, cfg.density);
  mainPlayerFrameScheduler.setTargetFps(cfg.targetFps);
  mainPlayerFrameScheduler.setSuspended(
    lowPowerStore.active || !themeStore.isMainPlayerRefreshed || !showPlayer.value
  );
  mainPlayerFrameScheduler.setActiveMotion(isPlaying.value || !cfg.pauseFreeze);

  const bgKey = `${cfg.backdrop}:${cfg.tint}`;
  if (bgKey !== lastBackdropKey) {
    lastBackdropKey = bgKey;
    backdropDirty = true;
  }
  const pKey = `${cfg.particles}:${cfg.density}`;
  if (pKey !== lastParticleKey) {
    lastParticleKey = pKey;
    particlesDirty = true;
  }
});

onMounted(() => {
  resizeCanvases();
  if (bgCanvasRef.value && typeof ResizeObserver !== "undefined") {
    resizeObserver = new ResizeObserver(resizeCanvases);
    resizeObserver.observe(bgCanvasRef.value);
  }
  window.addEventListener("resize", resizeCanvases);

  unsubscribe = mainPlayerFrameScheduler.subscribe(({ now, dt, activeMotion }) => {
    const cfg = themeStore.mainPlayerTheme;
    const speedRatio = cfg.speed / 100;
    if (activeMotion) {
      simTimeScaled += dt * speedRatio;
    }

    // 1. 背景层：30 FPS 降频 + 静止态短路跳过重绘
    const shouldDrawBackdrop =
      backdropDirty ||
      (activeMotion && now - lastBackdropDrawMs >= BACKDROP_RENDER_INTERVAL_MS);
    if (shouldDrawBackdrop && bgCtx && cssW > 1 && cssH > 1) {
      const bgDt =
        lastBackdropDrawMs > 0 ? Math.min(0.1, (now - lastBackdropDrawMs) / 1000) : dt;
      lastBackdropDrawMs = now;
      backdropDirty = false;
      renderPerfMonitor.measure("mp-backdrop", "主播放器背景画布(30fps/0.5x)", "main-player", () => {
        backdropState.step(bgDt, cfg.backdrop, activeMotion, cssW, cssH);
        renderMainPlayerBackdrop(
          bgCtx!,
          cssW,
          cssH,
          cfg.backdrop,
          simTimeScaled,
          cfg.tint,
          backdropState
        );
      });
    }

    // 2. 粒子与波纹层：暂停冻结且无活跃波纹/配置变更时短路跳过重绘
    const hasTransientFx =
      particleEngine.activeRippleCount > 0 || particleEngine.activeShardCount > 0;
    if ((activeMotion || hasTransientFx || particlesDirty) && particleCtx && cssW > 1 && cssH > 1) {
      particlesDirty = false;
      renderPerfMonitor.measure("mp-particles", "主播放器粒子与波纹", "main-player", () => {
        particleEngine.step(dt, simTimeScaled, activeMotion, speedRatio, cfg.mouseField, cssW, cssH);
        particleEngine.render(particleCtx!, particleCtx!, cssW, cssH, simTimeScaled);
      });
    }
  });
});

onBeforeUnmount(() => {
  unsubscribe?.();
  unsubscribe = null;
  resizeObserver?.disconnect();
  resizeObserver = null;
  window.removeEventListener("resize", resizeCanvases);
});
</script>

<style scoped>
.mp-theme-stage {
  position: absolute;
  inset: 0;
  pointer-events: none;
  overflow: hidden;
}

.mp-stage-canvas {
  position: absolute;
  inset: 0;
  width: 100%;
  height: 100%;
  display: block;
  pointer-events: none;
}

.mp-stage-bg {
  z-index: 98;
}

.mp-stage-vignette {
  position: absolute;
  inset: 0;
  z-index: 98;
  pointer-events: none;
  background: radial-gradient(
    ellipse 75% 70% at 50% 44%,
    transparent 32%,
    rgba(3, 8, 18, 0.40) 100%
  );
}

.mp-stage-particles {
  z-index: 99;
}
</style>
