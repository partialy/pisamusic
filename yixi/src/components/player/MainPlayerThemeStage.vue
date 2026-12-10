<template>
  <div class="mp-theme-stage" aria-hidden="true">
    <canvas ref="bgCanvasRef" class="mp-stage-canvas mp-stage-bg" />
    <canvas ref="midCanvasRef" class="mp-stage-canvas mp-stage-mid" />
    <div class="mp-stage-vignette" />
    <canvas ref="fgCanvasRef" class="mp-stage-canvas mp-stage-fg" />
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

const themeStore = useThemeStore();
const audioStore = useAudioStore();
const commonStore = useCommonStore();
const lowPowerStore = useLowPowerStore();
const { isPlaying } = storeToRefs(audioStore);
const { showPlayer } = storeToRefs(commonStore);

const bgCanvasRef = ref<HTMLCanvasElement | null>(null);
const midCanvasRef = ref<HTMLCanvasElement | null>(null);
const fgCanvasRef = ref<HTMLCanvasElement | null>(null);

const backdropState = new MainPlayerBackdropState();
const particleEngine = new MainPlayerParticleEngine();

let bgCtx: CanvasRenderingContext2D | null = null;
let midCtx: CanvasRenderingContext2D | null = null;
let fgCtx: CanvasRenderingContext2D | null = null;
let cssW = 0;
let cssH = 0;
let resizeObserver: ResizeObserver | null = null;
let unsubscribe: (() => void) | null = null;
let simTimeScaled = 0;

function resizeCanvases(): void {
  const el = bgCanvasRef.value;
  if (!el) return;
  const rect = el.getBoundingClientRect();
  if (rect.width < 2 || rect.height < 2) return;
  const dpr = Math.min(window.devicePixelRatio || 1, 2);
  cssW = rect.width;
  cssH = rect.height;

  const list = [bgCanvasRef.value, midCanvasRef.value, fgCanvasRef.value];
  const ctxs = list.map((canvas) => {
    if (!canvas) return null;
    canvas.width = Math.round(cssW * dpr);
    canvas.height = Math.round(cssH * dpr);
    const context = canvas.getContext("2d");
    context?.setTransform(dpr, 0, 0, dpr, 0, 0);
    return context;
  });
  bgCtx = ctxs[0];
  midCtx = ctxs[1];
  fgCtx = ctxs[2];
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
});

onMounted(() => {
  resizeCanvases();
  if (bgCanvasRef.value && typeof ResizeObserver !== "undefined") {
    resizeObserver = new ResizeObserver(resizeCanvases);
    resizeObserver.observe(bgCanvasRef.value);
  }
  window.addEventListener("resize", resizeCanvases);

  unsubscribe = mainPlayerFrameScheduler.subscribe(({ dt, activeMotion }) => {
    const cfg = themeStore.mainPlayerTheme;
    const speedRatio = cfg.speed / 100;
    if (activeMotion) {
      simTimeScaled += dt * speedRatio;
    }

    renderPerfMonitor.measure("mp-backdrop", "主播放器背景画布", "main-player", () => {
      backdropState.step(dt, cfg.backdrop, activeMotion, cssW, cssH);
      if (bgCtx && cssW > 1 && cssH > 1) {
        renderMainPlayerBackdrop(
          bgCtx,
          cssW,
          cssH,
          cfg.backdrop,
          simTimeScaled,
          cfg.tint,
          backdropState
        );
      }
    });

    renderPerfMonitor.measure("mp-particles", "主播放器粒子与波纹", "main-player", () => {
      particleEngine.step(dt, simTimeScaled, activeMotion, speedRatio, cfg.mouseField, cssW, cssH);
      if (midCtx && fgCtx && cssW > 1 && cssH > 1) {
        particleEngine.render(midCtx, fgCtx, cssW, cssH, simTimeScaled);
      }
    });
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

.mp-stage-mid {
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

.mp-stage-fg {
  z-index: 100;
}
</style>
