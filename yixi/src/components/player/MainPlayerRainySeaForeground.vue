<template>
  <canvas ref="fgCanvasRef" class="mp-rainy-sea-fg" aria-hidden="true" />
</template>

<script setup lang="ts">
import { onBeforeUnmount, onMounted, ref } from "vue";
import { FramePacer, mainPlayerFrameScheduler } from "@/theme/refreshed/frameScheduler";
import { sharedRainySeaEngine } from "@/theme/refreshed/rainySeaEngine";
import { useThemeStore } from "@/store";

const themeStore = useThemeStore();
const fgCanvasRef = ref<HTMLCanvasElement | null>(null);
const fgPacer = new FramePacer(120);

let fgCtx: CanvasRenderingContext2D | null = null;
let cssW = 0;
let cssH = 0;
let resizeObserver: ResizeObserver | null = null;
let unsubscribe: (() => void) | null = null;
let unsubscribeWake: (() => void) | null = null;
let fgDirty = true;

function resizeCanvas(): void {
  const el = fgCanvasRef.value;
  if (!el) return;
  const rect = el.getBoundingClientRect();
  if (rect.width < 2 || rect.height < 2) return;
  const dpr = Math.min(window.devicePixelRatio || 1, 2);
  cssW = rect.width;
  cssH = rect.height;
  el.width = Math.round(cssW * dpr);
  el.height = Math.round(cssH * dpr);
  fgCtx = el.getContext("2d");
  fgCtx?.setTransform(dpr, 0, 0, dpr, 0, 0);
  fgDirty = true;
}

onMounted(() => {
  resizeCanvas();
  if (fgCanvasRef.value && typeof ResizeObserver !== "undefined") {
    resizeObserver = new ResizeObserver(resizeCanvas);
    resizeObserver.observe(fgCanvasRef.value);
  }
  window.addEventListener("resize", resizeCanvas);
  unsubscribeWake = sharedRainySeaEngine.onWake(() => {
    fgDirty = true;
  });

  unsubscribe = mainPlayerFrameScheduler.subscribe(({ now, activeMotion }) => {
    const cfg = themeStore.mainPlayerTheme;
    fgPacer.setTargetFps(cfg.targetFps);
    const schedulerFps = Math.max(cfg.targetFps, cfg.backdropFps, cfg.progressFps);
    const wantDraw =
      fgDirty ||
      activeMotion ||
      sharedRainySeaEngine.isLightningActive;
    const shouldDraw =
      wantDraw &&
      (fgDirty ||
        sharedRainySeaEngine.flashIntensity > 0.01 ||
        cfg.targetFps >= schedulerFps ||
        fgPacer.shouldDraw(now));
    if (shouldDraw && fgCtx && cssW > 1 && cssH > 1) {
      fgDirty = false;
      sharedRainySeaEngine.renderForegroundRain(fgCtx, cssW, cssH);
    }
  });
});

onBeforeUnmount(() => {
  unsubscribe?.();
  unsubscribe = null;
  unsubscribeWake?.();
  unsubscribeWake = null;
  resizeObserver?.disconnect();
  resizeObserver = null;
  window.removeEventListener("resize", resizeCanvas);
});
</script>

<style scoped>
.mp-rainy-sea-fg {
  position: absolute;
  inset: 0;
  width: 100%;
  height: 100%;
  display: block;
  z-index: 102;
  pointer-events: none;
}
</style>
