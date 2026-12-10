<!-- SpectrumVisualizer.vue -->
<!-- 高颜值细条音频频谱仪：支持封面提取主色调自适应渐变、单次批处理高密度细条、物理缓降峰值点与 60FPS 节能限频 -->
<template>
  <div ref="containerRef" class="spectrum-visualizer-container">
    <canvas ref="canvasRef" class="spectrum-canvas" />
  </div>
</template>

<script setup lang="ts">
import { ref, onMounted, onBeforeUnmount, watch, computed } from "vue";
import { storeToRefs } from "pinia";
import { useAudioStore, useThemeStore } from "@/store";
import { audioAnalyser } from "@/utils/audioAnalyser";
import { getColorFromUrl } from "@/utils/common";
import { FrameRateLimiter } from "@/utils/frameRateLimiter";
import { renderPerfMonitor } from "@/theme/refreshed/renderPerfMonitor";

const props = withDefaults(
  defineProps<{
    coverUrl?: string;
    barCount?: number;
    barGap?: number;
    maxHeight?: number;
    enablePeaks?: boolean;
  }>(),
  {
    coverUrl: "",
    barCount: 88,
    barGap: 2.5,
    maxHeight: 46,
    enablePeaks: true,
  }
);

const containerRef = ref<HTMLDivElement>();
const canvasRef = ref<HTMLCanvasElement>();

const audioStore = useAudioStore();
const themeStore = useThemeStore();
const { isPlaying, currentSong } = storeToRefs(audioStore);
const { accentColor } = storeToRefs(themeStore);

// 提取自封面的主题主色
const extractedCoverColor = ref<string>("");

const activeColor = computed(() => {
  return extractedCoverColor.value || accentColor.value || "#2897ff";
});

let animationFrameId: number | null = null;
let resizeObserver: ResizeObserver | null = null;
let cachedCtx: CanvasRenderingContext2D | null = null;
let cssWidth = 0;
let cssHeight = 0;
let cachedGradient: CanvasGradient | null = null;
let cachedGradientKey = "";

// 频谱稳定限频至 60 FPS，避免 120/144Hz 屏上产生无意义双倍开销
const frameLimiter = new FrameRateLimiter(60);

// 记录当前高度与峰值高度数组
const currentHeights: number[] = [];
const peakHeights: number[] = [];
const peakHoldTimes: number[] = [];

const PEAK_GRAVITY = 0.65;
const PEAK_HOLD_FRAMES = 10;
const DECAY_RATE = 0.88;

watch(
  () => props.coverUrl,
  async (url) => {
    if (!url) {
      extractedCoverColor.value = "";
      return;
    }
    try {
      const color = await getColorFromUrl(url);
      if (color) {
        extractedCoverColor.value = color;
      }
    } catch {
      extractedCoverColor.value = "";
    }
  },
  { immediate: true }
);

const updateCanvasSize = () => {
  const canvas = canvasRef.value;
  const container = containerRef.value;
  if (!canvas || !container) return;

  const dpr = Math.min(window.devicePixelRatio || 1, 2);
  const rect = container.getBoundingClientRect();
  const width = Math.floor(rect.width);
  const height = Math.floor(rect.height) || props.maxHeight;

  if (width <= 0 || height <= 0) return;

  cssWidth = width;
  cssHeight = height;
  canvas.width = Math.floor(width * dpr);
  canvas.height = Math.floor(height * dpr);
  canvas.style.width = `${width}px`;
  canvas.style.height = `${height}px`;

  cachedCtx = canvas.getContext("2d");
  if (cachedCtx) {
    cachedCtx.setTransform(dpr, 0, 0, dpr, 0, 0);
  }
  cachedGradient = null;
  cachedGradientKey = "";
};

const getBarGradient = (ctx: CanvasRenderingContext2D, height: number, baseColor: string) => {
  const key = `${height}:${baseColor}`;
  if (cachedGradient && cachedGradientKey === key) {
    return cachedGradient;
  }
  const gradient = ctx.createLinearGradient(0, height, 0, 0);
  gradient.addColorStop(0, `${baseColor}15`);
  gradient.addColorStop(0.35, `${baseColor}70`);
  gradient.addColorStop(0.8, `${baseColor}dd`);
  gradient.addColorStop(1, "#ffffff");
  cachedGradient = gradient;
  cachedGradientKey = key;
  return gradient;
};

/**
 * 绘制单帧高密度细条频谱（全批处理绘制，零逐柱 shadowBlur / save / restore）
 */
const drawFrame = (now: number) => {
  animationFrameId = null;
  if (typeof document !== "undefined" && document.hidden) {
    return;
  }

  if (!frameLimiter.shouldDraw(now)) {
    animationFrameId = requestAnimationFrame(drawFrame);
    return;
  }

  const perfStart = renderPerfMonitor.isEnabled ? performance.now() : 0;
  const ctx = cachedCtx;
  const width = cssWidth;
  const height = cssHeight || props.maxHeight;
  if (!ctx || width <= 0 || height <= 0) {
    animationFrameId = requestAnimationFrame(drawFrame);
    return;
  }

  ctx.clearRect(0, 0, width, height);

  const freqData = audioAnalyser.getFrequencyData();
  const count = props.barCount;
  const gap = props.barGap;
  const totalBarWidth = (width - (count - 1) * gap) / count;
  const barWidth = Math.max(1.8, totalBarWidth);
  const radius = Math.min(barWidth / 2, 1.5);

  while (currentHeights.length < count) {
    currentHeights.push(0);
    peakHeights.push(0);
    peakHoldTimes.push(0);
  }

  const baseColor = activeColor.value;
  const gradient = getBarGradient(ctx, height, baseColor);

  let hasMotion = false;
  const freqLength = freqData ? freqData.length : 0;
  const center = (count - 1) / 2;

  // 第一步：先更新全部柱条与峰值高度
  for (let i = 0; i < count; i++) {
    let targetHeight = 0;

    if (isPlaying.value && freqData && freqLength > 0) {
      const normalizedDist = Math.abs(i - center) / center;
      const freqIndex = Math.min(
        freqLength - 1,
        Math.floor(Math.pow(normalizedDist, 1.45) * (freqLength * 0.78))
      );

      const prevVal = freqData[Math.max(0, freqIndex - 1)] || 0;
      const curVal = freqData[freqIndex] || 0;
      const nextVal = freqData[Math.min(freqLength - 1, freqIndex + 1)] || 0;
      const rawValue = curVal * 0.6 + (prevVal + nextVal) * 0.2;

      const boost = 1.05 + Math.sin(normalizedDist * Math.PI) * 0.28;
      targetHeight = Math.min(height - 4, ((rawValue * boost) / 255) * (height - 6));
    }

    if (targetHeight > currentHeights[i]) {
      currentHeights[i] = currentHeights[i] * 0.25 + targetHeight * 0.75;
    } else {
      currentHeights[i] = currentHeights[i] * DECAY_RATE;
    }

    if (currentHeights[i] < 1.5) {
      currentHeights[i] = 1.5;
    } else {
      hasMotion = true;
    }

    const curH = Math.min(height - 4, Math.max(1.5, currentHeights[i]));
    currentHeights[i] = curH;

    if (props.enablePeaks) {
      if (curH >= peakHeights[i]) {
        peakHeights[i] = curH;
        peakHoldTimes[i] = PEAK_HOLD_FRAMES;
      } else if (peakHoldTimes[i] > 0) {
        peakHoldTimes[i]--;
      } else {
        peakHeights[i] = Math.max(1.5, peakHeights[i] - PEAK_GRAVITY);
      }
      if (peakHeights[i] > 2) {
        hasMotion = true;
      }
    }
  }

  // 第二步：单次批处理绘制柔和辉光底座（替代每柱昂贵的 shadowBlur）
  ctx.fillStyle = `${baseColor}2e`;
  ctx.beginPath();
  for (let i = 0; i < count; i++) {
    const curH = currentHeights[i];
    if (curH <= 8) continue;
    const x = i * (barWidth + gap) - 0.8;
    const y = height - curH - 1;
    ctx.rect(x, y, barWidth + 1.6, curH + 1);
  }
  ctx.fill();

  // 第三步：单次批处理绘制全部 88 根渐变圆角柱条
  ctx.fillStyle = gradient;
  ctx.beginPath();
  for (let i = 0; i < count; i++) {
    const curH = currentHeights[i];
    const x = i * (barWidth + gap);
    const y = height - curH;
    ctx.roundRect(x, y, barWidth, curH, [radius, radius, 0, 0]);
  }
  ctx.fill();

  // 第四步：单次批处理绘制全部峰值小点
  if (props.enablePeaks) {
    ctx.fillStyle = "rgba(255, 255, 255, 0.92)";
    ctx.beginPath();
    for (let i = 0; i < count; i++) {
      if (peakHeights[i] > currentHeights[i] + 2) {
        const x = i * (barWidth + gap);
        const peakY = height - peakHeights[i];
        ctx.rect(x, peakY, barWidth, 1.5);
      }
    }
    ctx.fill();
  }

  if (perfStart > 0) {
    renderPerfMonitor.record(
      "mp-spectrum",
      "主播放器频谱仪(88柱)",
      "main-player",
      performance.now() - perfStart
    );
  }

  if (!isPlaying.value && !hasMotion) {
    return;
  }

  animationFrameId = requestAnimationFrame(drawFrame);
};

const startLoop = () => {
  if (animationFrameId !== null) return;
  frameLimiter.reset();
  animationFrameId = requestAnimationFrame(drawFrame);
};

const stopLoop = () => {
  if (animationFrameId !== null) {
    cancelAnimationFrame(animationFrameId);
    animationFrameId = null;
  }
};

const handleVisibilityChange = () => {
  if (document.hidden) {
    stopLoop();
  } else if (isPlaying.value) {
    startLoop();
  }
};

watch(
  () => isPlaying.value,
  (playing) => {
    if (playing) {
      void audioAnalyser.resume();
    }
    startLoop();
  },
  { immediate: true }
);

watch(
  () => currentSong.value?.id,
  () => {
    startLoop();
  }
);

onMounted(() => {
  updateCanvasSize();
  if (containerRef.value) {
    resizeObserver = new ResizeObserver(() => {
      updateCanvasSize();
    });
    resizeObserver.observe(containerRef.value);
  }
  document.addEventListener("visibilitychange", handleVisibilityChange);
  startLoop();
});

onBeforeUnmount(() => {
  stopLoop();
  document.removeEventListener("visibilitychange", handleVisibilityChange);
  if (resizeObserver) {
    resizeObserver.disconnect();
    resizeObserver = null;
  }
});
</script>

<style lang="scss" scoped>
.spectrum-visualizer-container {
  width: 100%;
  height: 46px;
  display: flex;
  align-items: flex-end;
  justify-content: center;
  pointer-events: none;
  user-select: none;
  overflow: visible;
  /* 左右两端平滑渐变羽化，消除生硬截断感 */
  -webkit-mask-image: linear-gradient(
    to right,
    transparent 0%,
    rgba(0, 0, 0, 0.85) 3%,
    black 8%,
    black 92%,
    rgba(0, 0, 0, 0.85) 97%,
    transparent 100%
  );
  mask-image: linear-gradient(
    to right,
    transparent 0%,
    rgba(0, 0, 0, 0.85) 3%,
    black 8%,
    black 92%,
    rgba(0, 0, 0, 0.85) 97%,
    transparent 100%
  );

  .spectrum-canvas {
    display: block;
    width: 100%;
    height: 100%;
  }
}
</style>
