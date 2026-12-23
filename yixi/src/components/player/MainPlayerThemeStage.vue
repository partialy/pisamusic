<template>
  <div ref="stageRef" class="mp-theme-stage" aria-hidden="true">
    <div v-if="isImageBackdrop" class="mp-stage-image" :style="imageStageStyle" />
    <div
      v-if="isImageBackdrop"
      class="mp-stage-image-mask"
      :style="{ opacity: imageMaskOpacity }"
    />
    <canvas v-show="isDynamicCanvasBackdrop" ref="bgCanvasRef" class="mp-stage-canvas mp-stage-bg" />
    <div v-if="isDynamicCanvasBackdrop && themeStore.mainPlayerTheme.backdrop !== 'rainy-sea'" class="mp-stage-vignette" />
    <canvas
      v-show="hasParticlesOrRainySea"
      ref="particleCanvasRef"
      class="mp-stage-canvas mp-stage-particles"
      :class="{ 'is-below-lyrics': themeStore.mainPlayerTheme.backdrop === 'rainy-sea' }"
    />
  </div>
</template>

<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, ref, watchEffect } from "vue";
import { storeToRefs } from "pinia";
import { useAudioStore, useCommonStore, useLowPowerStore, useThemeStore } from "@/store";
import { useLyricStore } from "@/store/lyricStore";
import { FramePacer, mainPlayerFrameScheduler } from "@/theme/refreshed/frameScheduler";
import type { RefreshedTargetFps } from "@/theme/refreshed/types";
import {
  MainPlayerBackdropState,
  renderMainPlayerBackdrop,
} from "@/theme/refreshed/mainPlayerBackdropRenderer";
import { MainPlayerParticleEngine } from "@/theme/refreshed/mainPlayerParticleEngine";
import { sharedRainySeaEngine } from "@/theme/refreshed/rainySeaEngine";
import { renderPerfMonitor } from "@/theme/refreshed/renderPerfMonitor";

// 氛围背景以 0.5x 分辨率渲染并支持用户自定义帧率（默认 30 FPS）
const BACKDROP_SCALE = 0.5;
const backdropPacer = new FramePacer(30);
const particlePacer = new FramePacer(120);

const themeStore = useThemeStore();
const lyricStore = useLyricStore();
const audioStore = useAudioStore();
const commonStore = useCommonStore();
const lowPowerStore = useLowPowerStore();
const { isPlaying } = storeToRefs(audioStore);
const { showPlayer } = storeToRefs(commonStore);

const isImageBackdrop = computed(() => themeStore.mainPlayerTheme.backdrop === "image");
const isDynamicCanvasBackdrop = computed(() => themeStore.hasMainPlayerDynamicBackdrop);
const hasParticlesOrRainySea = computed(
  () =>
    themeStore.mainPlayerTheme.particles !== "none" ||
    themeStore.mainPlayerTheme.backdrop === "rainy-sea"
);
const playerImageCfg = computed(() => lyricStore.setting.background.image);
const effectiveImageUrl = computed(
  () => playerImageCfg.value.url || themeStore.backgroundImage || ""
);
const imageStageStyle = computed(() => {
  const blur = Math.max(0, Math.min(100, playerImageCfg.value.blur));
  const brightness = Math.max(0, Math.min(100, playerImageCfg.value.brightness));
  return {
    backgroundImage: effectiveImageUrl.value
      ? `url(${JSON.stringify(effectiveImageUrl.value)})`
      : "none",
    filter: `blur(${(blur * 0.4).toFixed(1)}px) brightness(${(brightness / 100).toFixed(2)})`,
    transform: blur > 0 ? "scale(1.08)" : "none",
  };
});
const imageMaskOpacity = computed(
  () => Math.max(0, Math.min(80, playerImageCfg.value.mask)) / 100
);

const stageRef = ref<HTMLElement | null>(null);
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
let unsubscribeWake: (() => void) | null = null;
let simTimeScaled = 0;

let lastBackdropDrawMs = 0;
let lastParticleDrawMs = 0;
let backdropDirty = true;
let particlesDirty = true;
let lastBackdropKey = "";
let lastParticleKey = "";

function resizeCanvases(): void {
  const stageEl = stageRef.value;
  const bgEl = bgCanvasRef.value;
  const pEl = particleCanvasRef.value;
  if (!stageEl || !bgEl || !pEl) return;
  const rect = stageEl.getBoundingClientRect();
  if (rect.width < 2 || rect.height < 2) return;
  const dpr = Math.min(window.devicePixelRatio || 1, 2);
  cssW = rect.width;
  cssH = rect.height;

  // 背景画布使用 0.5x 逻辑分辨率，省下 75%+ GPU 像素填充与显存
  bgEl.width = Math.max(2, Math.round(cssW * BACKDROP_SCALE));
  bgEl.height = Math.max(2, Math.round(cssH * BACKDROP_SCALE));
  bgCtx = bgEl.getContext("2d");
  bgCtx?.setTransform(BACKDROP_SCALE, 0, 0, BACKDROP_SCALE, 0, 0);

  // 粒子层采用 1x 逻辑像素渲染，柔粒子画质无损且大幅降低全屏 clearRect 与 GPU 填充开销
  pEl.width = Math.max(2, Math.round(cssW));
  pEl.height = Math.max(2, Math.round(cssH));
  particleCtx = pEl.getContext("2d");
  particleCtx?.setTransform(1, 0, 0, 1, 0, 0);

  backdropDirty = true;
  particlesDirty = true;
}

function handlePointerMove(x: number, y: number, width: number): void {
  particleEngine.setPointer(x, y, width);
}

function handlePointerLeave(): void {
  particleEngine.clearPointer();
}

defineExpose({
  handlePointerMove,
  handlePointerLeave,
});

watchEffect(() => {
  const cfg = themeStore.mainPlayerTheme;
  particleEngine.configure(cfg.particles, cfg.density);
  const schedulerFps = Math.max(
    cfg.targetFps,
    cfg.backdropFps,
    cfg.progressFps
  ) as RefreshedTargetFps;
  mainPlayerFrameScheduler.setTargetFps(schedulerFps);
  backdropPacer.setTargetFps(cfg.backdropFps);
  particlePacer.setTargetFps(cfg.targetFps);
  mainPlayerFrameScheduler.setSuspended(
    lowPowerStore.active || !themeStore.hasMainPlayerCanvasEngine || !showPlayer.value
  );
  mainPlayerFrameScheduler.setActiveMotion(isPlaying.value || !cfg.pauseFreeze);

  const bgKey = `${cfg.backdrop}:${cfg.tint}:${cfg.rainySeaLightningEnabled}:${cfg.rainySeaWindEnabled}:${cfg.rainySeaWindAngleDeg}:${cfg.rainySeaDropScale}:${cfg.rainySeaForegroundRain}`;
  if (bgKey !== lastBackdropKey) {
    lastBackdropKey = bgKey;
    backdropDirty = true;
    particlesDirty = true;
  }
  const pKey = `${cfg.particles}:${cfg.density}`;
  if (pKey !== lastParticleKey) {
    lastParticleKey = pKey;
    particlesDirty = true;
  }
});

onMounted(() => {
  resizeCanvases();
  if (stageRef.value && typeof ResizeObserver !== "undefined") {
    resizeObserver = new ResizeObserver(resizeCanvases);
    resizeObserver.observe(stageRef.value);
  }
  window.addEventListener("resize", resizeCanvases);
  unsubscribeWake = sharedRainySeaEngine.onWake(() => {
    backdropDirty = true;
    particlesDirty = true;
  });

  unsubscribe = mainPlayerFrameScheduler.subscribe(({ now, dt, activeMotion }) => {
    const cfg = themeStore.mainPlayerTheme;
    const isRainySea = cfg.backdrop === "rainy-sea";
    const isDynamicCanvas = themeStore.hasMainPlayerDynamicBackdrop;
    const schedulerFps = Math.max(cfg.targetFps, cfg.backdropFps, cfg.progressFps);
    const speedRatio = cfg.speed / 100;
    if (activeMotion) {
      simTimeScaled += dt * speedRatio;
    }

    if (isRainySea && cssW > 1 && cssH > 1) {
      sharedRainySeaEngine.step(
        dt,
        activeMotion,
        speedRatio,
        cfg.density,
        {
          lightningEnabled: cfg.rainySeaLightningEnabled,
          windEnabled: cfg.rainySeaWindEnabled,
          windAngleDeg: cfg.rainySeaWindAngleDeg,
          dropScale: cfg.rainySeaDropScale,
          foregroundRain: cfg.rainySeaForegroundRain,
        },
        cssW,
        cssH
      );
    }

    // 1. 背景层：按用户自选帧率（默认 30 FPS）渲染；暗夜雨海闪电激活时临时绕过限频直通高刷
    const bypassBackdropPacer =
      isRainySea && sharedRainySeaEngine.flashIntensity > 0.01;
    const shouldDrawBackdrop =
      isDynamicCanvas &&
      (backdropDirty ||
        bypassBackdropPacer ||
        (activeMotion && (cfg.backdropFps >= schedulerFps || backdropPacer.shouldDraw(now))));
    if (shouldDrawBackdrop && bgCtx && cssW > 1 && cssH > 1) {
      const bgDt =
        lastBackdropDrawMs > 0 ? Math.min(0.1, (now - lastBackdropDrawMs) / 1000) : dt;
      lastBackdropDrawMs = now;
      backdropDirty = false;
      renderPerfMonitor.measure(
        "mp-backdrop",
        isRainySea
          ? `主播放器暗夜雨海背景(${bypassBackdropPacer ? `${schedulerFps}fps闪电直通` : `${cfg.backdropFps}fps`}/0.5x)`
          : `主播放器背景画布(${cfg.backdropFps}fps/0.5x)`,
        "main-player",
        () => {
          if (isRainySea) {
            sharedRainySeaEngine.renderBackdrop(bgCtx!, cssW, cssH);
          } else {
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
          }
        }
      );
    }

    // 2. 粒子层：暂停冻结且无配置变更时短路跳过重绘
    const hasTransientFx =
      isRainySea &&
      (sharedRainySeaEngine.activeRippleCount > 0 || sharedRainySeaEngine.isLightningActive);
    const wantParticles = activeMotion || hasTransientFx || particlesDirty;
    const shouldDrawParticles =
      wantParticles &&
      (particlesDirty ||
        bypassBackdropPacer ||
        cfg.targetFps >= schedulerFps ||
        particlePacer.shouldDraw(now));
    if (shouldDrawParticles && particleCtx && cssW > 1 && cssH > 1) {
      const pDt =
        lastParticleDrawMs > 0
          ? Math.min(0.06, Math.max(0.001, (now - lastParticleDrawMs) / 1000))
          : dt;
      lastParticleDrawMs = now;
      particlesDirty = false;
      renderPerfMonitor.measure("mp-particles", "主播放器粒子", "main-player", () => {
        particleEngine.step(pDt, simTimeScaled, activeMotion, speedRatio, cfg.mouseField, cssW, cssH);
        particleEngine.render(particleCtx!, particleCtx!, cssW, cssH, simTimeScaled);
        if (isRainySea) {
          sharedRainySeaEngine.renderMidRainAndRipples(particleCtx!, cssW, cssH);
        }
      });
    } else if (!wantParticles) {
      lastParticleDrawMs = 0;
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

.mp-stage-image {
  position: absolute;
  inset: 0;
  z-index: 96;
  background-position: center;
  background-size: cover;
  background-repeat: no-repeat;
  background-color: #081220;
  pointer-events: none;
}

.mp-stage-image-mask {
  position: absolute;
  inset: 0;
  z-index: 97;
  background: #040a16;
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

/* 粒子层位于所有 backdrop-filter 玻璃控件之上（低于评论抽屉与弹窗），彻底避免 120FPS 粒子击穿触发 20 块高斯模糊重算 */
.mp-stage-particles {
  z-index: 102;
}

/* 暗夜雨海：远/中景雨幕与水面波纹位于歌词层下方（前景近景雨丝单独由 MainPlayer 歌词上方轻量层绘制） */
.mp-stage-particles.is-below-lyrics {
  z-index: 99;
}
</style>
