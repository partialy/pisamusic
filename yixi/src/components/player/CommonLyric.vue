<template>
  <div
    ref="containerRef"
    class="lyric-container"
    :class="{ pure: lyricStore.setting.pureLyricMode, 'show-time': lyricStore.setting.showTime, 'effect-mode': effectStyle, 'user-scroll': userScroll }"
    :style="{ opacity: lyricStore.setting.lyricFontOpacity }">
    <Transition name="fade" mode="out-in">
      <n-scrollbar @mouseenter="handleMouseEnter" @mouseleave="handleMouseLeave" @wheel.passive="handleManualScroll" @touchmove.passive="handleManualScroll">
        <template #default>
          <div ref="wrapperRef" class="lyric-wrapper" :style="wrapperStyle">
            <template v-for="item in displayLyrics" :key="`${item.index}-${item.line.startTime}`">
              <PlayerLyricInterludeDots
                v-if="activeInterlude && activeInterlude.nextLineIndex === item.index"
                class="lyric-interlude"
                data-lyric-interlude
                :style="getItemStyle()"
                :elapsed-ms="currentTimeMs - activeInterlude.startMs"
                :duration-ms="activeInterlude.endMs - activeInterlude.startMs"
                :reduced-motion="reducedMotion" />
              <div
                :data-lyric-index="item.index"
                class="lyric-item"
                :class="{ active: currentIndex === item.index }"
                :style="getItemStyle()"
                role="button"
                tabindex="0"
                :aria-label="`跳转至 ${formatDuration(item.time)}，${item.text}`"
                :aria-current="currentIndex === item.index ? 'true' : undefined"
                @click="playbackCommands.seekSeconds(item.line.startTime / 1000)"
                @keydown.enter.prevent="playbackCommands.seekSeconds(item.line.startTime / 1000)"
                @keydown.space.prevent="playbackCommands.seekSeconds(item.line.startTime / 1000)">
                <PlayerEffectLyricLine
                  v-if="effectStyle"
                  class="lyric-text effect-text"
                  :line="item.line"
                  :end-time-ms="item.endTime"
                  :active="currentIndex === item.index"
                  :effect-style="effectStyle"
                  :config="lyricStore.setting.styles[effectStyle]"
                  :font="effectFont"
                  :text-color="effectTextColor"
                  :centered="lyricStore.setting.pureLyricMode"
                  :word-mode="useWordProgress"
                  :time-ms="currentIndex === item.index ? currentTimeMs : 0"
                  :layout-revision="layoutRevision"
                  :reduced-motion="reducedMotion"
                  @layout="realignCurrentLine()" />
                <span v-else-if="useWordProgress" class="lyric-text word-line">
                  <span
                    v-for="(word, wordIndex) in item.line.words"
                    :key="`${word.startTime}-${wordIndex}-${word.word}`"
                    class="word"
                    :style="getWordStyle(item.index, word)">
                    {{ word.word }}
                  </span>
                </span>
                <span v-else class="lyric-text" :style="getLineTextStyle(item.index)">
                  {{ item.text }}
                </span>
                <div v-if="item.secondaryText" class="lyric-secondary">
                  <template v-if="currentIndex === item.index">
                    <span
                      v-for="(ch, chIdx) in item.secondaryChars"
                      :key="chIdx"
                      class="secondary-char"
                      :style="getSecondaryCharStyle(item.index, item.line, item.endTime, chIdx, item.secondaryChars.length)">{{ ch }}</span>
                  </template>
                  <span v-else class="secondary-plain" :style="getSecondaryPlainStyle()">
                    {{ item.secondaryText }}
                  </span>
                </div>
                <span
                  v-if="lyricStore.setting.showTime"
                  class="time"
                  :style="{ opacity: cursorIn ? 0.6 : 0 }">
                  {{ formatDuration(item.time) }}
                </span>
              </div>
            </template>
          </div>
        </template>
      </n-scrollbar>
    </Transition>
  </div>
</template>

<script setup lang="ts">
import { useAudioStore, useLyricStore } from "@/store";
import { formatDuration } from "@/utils/common";
import type { LyricLine, LyricWord } from "@/utils/common/LyricParser";
import {
  findLyricLineIndex,
  getLyricLineEndTime,
  getLyricLineText,
} from "@/utils/lyricLine";
import { NScrollbar } from "naive-ui";
import { storeToRefs } from "pinia";
import { computed, nextTick, onBeforeUnmount, onMounted, ref, watch } from "vue";
import { usePlaybackCommands } from "@/listenTogether/playbackCommands";
import PlayerEffectLyricLine from "./PlayerEffectLyricLine.vue";
import PlayerLyricInterludeDots from "./PlayerLyricInterludeDots.vue";
import { buildPlayerLyricInterludes } from "@/lyricStyles/playerLyricInterludes";
import { getPlayerStyleTextColor, isPlayerEffectStyle } from "@/lyricStyles/playerLyricConfig";
import { getLyricStyleEffectPadding, type EffectFont } from "@/lyricStyles/lyricStyleEffects";
import { colorWithAlpha } from "@/lyricStyles/lyricEffectDrawing";
import { LyricScrollCascade } from "@/lyricStyles/lyricScrollSpring";
import { FrameRateLimiter } from "@/utils/frameRateLimiter";

const playerStore = useAudioStore();
const lyricStore = useLyricStore();
const playbackCommands = usePlaybackCommands();
const { currentTime, isPlaying } = storeToRefs(playerStore);

const cursorIn = ref(false);
const userScroll = ref(false);
const containerRef = ref<HTMLDivElement>();
const wrapperRef = ref<HTMLDivElement>();
const viewportHeight = ref(0);
const layoutRevision = ref(0);
const inheritedFont = ref("sans-serif");
const motionPreference = window.matchMedia("(prefers-reduced-motion: reduce)");
const reducedMotion = ref(motionPreference.matches);
let disposed = false;
let mounted = false;
let resizeObserver: ResizeObserver | undefined;
let observedRow: HTMLElement | undefined;
let scrollTimeout: ReturnType<typeof setTimeout> | undefined;
const getViewport = () => containerRef.value?.querySelector<HTMLElement>(".n-scrollbar-container");
const wrapperStyle = computed(() => ({
  paddingTop: `${viewportHeight.value * lyricStore.setting.alignPosition}px`,
  paddingBottom: `${viewportHeight.value * (1 - lyricStore.setting.alignPosition)}px`,
}));
const secondsToMs = (seconds: number) => Number.isFinite(seconds) ? Math.max(0, seconds * 1000) : 0;
const readAudioTimeMs = () => {
  const seek = playerStore.player?.seek();
  return secondsToMs(typeof seek === "number" ? seek : currentTime.value);
};
const currentTimeMs = ref(secondsToMs(currentTime.value));
const useWordProgress = computed(() => lyricStore.isKaraokeLyricEnabled);
const effectStyle = computed(() => isPlayerEffectStyle(lyricStore.setting.style) ? lyricStore.setting.style : null);
const effectTextColor = computed(() => getPlayerStyleTextColor(lyricStore.setting.style, lyricStore.setting.styles));
const effectFont = computed<EffectFont>(() => ({
  fontSize: lyricStore.setting.lyricFontSize,
  fontFamily: lyricStore.setting.lyricFont === "follow" ? inheritedFont.value : lyricStore.setting.lyricFont,
  fontWeight: lyricStore.setting.lyricFontWeight ? 700 : 400,
  shadowEnabled: lyricStore.setting.lyricFontShadow,
  autoOutline: false,
}));

let anchorTimeMs = currentTimeMs.value;
let anchorRafTimeMs = 0;
let rafId: number | null = null;

const displayLyrics = computed(() => {
  const mode = lyricStore.effectiveSecondaryLyricMode;
  return lyricStore.preferredLyrics.map((line, index) => {
    const secondaryText =
      mode === "translation"
        ? line.translatedLyric?.trim() || ""
        : mode === "romanization"
          ? line.romanLyric?.trim() || ""
          : "";
    return {
      index,
      line,
      text: getLyricLineText(line),
      secondaryText,
      secondaryChars: secondaryText ? Array.from(secondaryText) : [],
      time: line.startTime / 1000,
      endTime: getLyricLineEndTime(lyricStore.preferredLyrics, index),
    };
  });
});

const interludes = computed(() => buildPlayerLyricInterludes(
  lyricStore.preferredLyrics,
  lyricStore.preferredLyricSource === "word",
));
const activeInterlude = computed(() => interludes.value.find(
  ({ startMs, endMs }) => currentTimeMs.value >= startMs && currentTimeMs.value < endMs,
));
const currentIndex = computed(() => activeInterlude.value
  ? -1
  : findLyricLineIndex(lyricStore.preferredLyrics, currentTimeMs.value)
);

const frameLimiter = new FrameRateLimiter(lyricStore.setting.fps);
const scrollCascade = new LyricScrollCascade();
let alignedViewport: HTMLElement | undefined;
let lastFrameAtMs: number | undefined;
let alignmentQueued = false;
let snapAlignment = false;

watch(
  () => lyricStore.setting.fps,
  (fps) => {
    frameLimiter.setTargetFps(fps);
  },
);

const stopFrameLoop = () => {
  if (rafId !== null) cancelAnimationFrame(rafId);
  rafId = null;
  lastFrameAtMs = undefined;
};

const renderFrame = (now: number) => {
  rafId = null;
  if (document.hidden || reducedMotion.value || disposed) return;

  if (isPlaying.value && frameLimiter.shouldDraw(now)) {
    currentTimeMs.value = anchorTimeMs + (now - anchorRafTimeMs);
  }
  if (scrollCascade.isActive) {
    scrollCascade.step(now - (lastFrameAtMs ?? now));
  }
  lastFrameAtMs = now;
  scheduleFrame();
};

const scheduleFrame = () => {
  if (!mounted || document.hidden || reducedMotion.value || disposed || rafId !== null) return;
  if (!isPlaying.value && !scrollCascade.isActive) {
    lastFrameAtMs = undefined;
    return;
  }
  lastFrameAtMs ??= performance.now();
  rafId = requestAnimationFrame(renderFrame);
};

const syncTimeAnchor = (timeMs = readAudioTimeMs()) => {
  anchorTimeMs = timeMs;
  currentTimeMs.value = anchorTimeMs;
  anchorRafTimeMs = performance.now();
};

const getItemStyle = () => ({
  fontSize: `${lyricStore.setting.lyricFontSize}px`,
  fontWeight: lyricStore.setting.lyricFontWeight ? "bold" : "normal",
  fontFamily: lyricStore.setting.lyricFont !== "follow" ? lyricStore.setting.lyricFont : "",
  paddingInline: effectStyle.value
    ? `min(${getLyricStyleEffectPadding(effectStyle.value, lyricStore.setting.styles[effectStyle.value], lyricStore.setting.lyricFontSize)}px, 12%)`
    : undefined,
});

const getLineTextStyle = (index: number) => ({
  color: currentIndex.value === index
    ? lyricStore.setting.styles.default.highlightColor
    : lyricStore.setting.styles.default.textColor,
  textShadow: lyricStore.setting.lyricFontShadow ? "0 2px 10px rgba(0, 0, 0, 0.18)" : "none",
});

const getLineProgress = (index: number, line: LyricLine, endTimeMs: number): number => {
  if (currentIndex.value !== index) return 0;

  if (useWordProgress.value && line.words.length > 1) {
    let totalWeight = 0;
    let sungWeight = 0;
    for (const word of line.words) {
      const weight = Math.max(1, word.word.length);
      totalWeight += weight;
      const start = Number(word.startTime || 0);
      const end = Number(word.endTime || start);
      if (currentTimeMs.value >= end) {
        sungWeight += weight;
      } else if (currentTimeMs.value > start) {
        const dur = Math.max(1, end - start);
        sungWeight += weight * Math.min(1, (currentTimeMs.value - start) / dur);
      }
    }
    return totalWeight > 0 ? Math.max(0, Math.min(1, sungWeight / totalWeight)) : 0;
  }

  const startTime = Number(line.startTime || 0);
  const duration = Math.max(1, endTimeMs - startTime);
  return Math.max(0, Math.min(1, (currentTimeMs.value - startTime) / duration));
};

const parseRgbChannels = (color: string): [number, number, number] | null => {
  const trimmed = color.trim();
  const hex = trimmed.match(/^#([0-9a-f]{3}|[0-9a-f]{6})(?:[0-9a-f]{2})?$/i)?.[1];
  if (hex) {
    if (hex.length === 3) {
      return [
        parseInt(hex[0] + hex[0], 16),
        parseInt(hex[1] + hex[1], 16),
        parseInt(hex[2] + hex[2], 16),
      ];
    }
    return [
      parseInt(hex.slice(0, 2), 16),
      parseInt(hex.slice(2, 4), 16),
      parseInt(hex.slice(4, 6), 16),
    ];
  }
  const rgb = trimmed.match(/^rgba?\(\s*([\d.]+)\s*[,\s]\s*([\d.]+)\s*[,\s]\s*([\d.]+)/i);
  if (rgb) {
    return [Number(rgb[1]), Number(rgb[2]), Number(rgb[3])];
  }
  return null;
};

const interpolateGradientColor = (colors: string[], ratio: number, fallback: string): string => {
  if (colors.length === 0) return fallback;
  if (colors.length === 1) return colors[0];
  const clamped = Math.max(0, Math.min(1, ratio));
  const scaled = clamped * (colors.length - 1);
  const index = Math.min(colors.length - 2, Math.floor(scaled));
  const t = scaled - index;
  const c0 = parseRgbChannels(colors[index]);
  const c1 = parseRgbChannels(colors[index + 1]);
  if (!c0 || !c1) return colors[Math.round(scaled)] ?? fallback;
  const r = Math.round(c0[0] + (c1[0] - c0[0]) * t);
  const g = Math.round(c0[1] + (c1[1] - c0[1]) * t);
  const b = Math.round(c0[2] + (c1[2] - c0[2]) * t);
  return `rgb(${r}, ${g}, ${b})`;
};

const resolveSecondaryColors = (
  charIndex = 0,
  totalChars = 1,
): { baseColor: string; activeColor: string } => {
  const styleId = lyricStore.setting.style;
  const styles = lyricStore.setting.styles;
  const ratio = totalChars > 1 ? charIndex / (totalChars - 1) : 0.5;
  switch (styleId) {
    case "typewriter":
      return {
        baseColor: colorWithAlpha(styles.typewriter.textColor, 0.45),
        activeColor: styles.typewriter.textColor,
      };
    case "ink":
      return {
        baseColor: styles.ink.unlitColor,
        activeColor: interpolateGradientColor(
          [styles.ink.highlightStartColor, styles.ink.highlightTipColor],
          ratio,
          styles.ink.highlightStartColor,
        ),
      };
    case "bounce":
      return {
        baseColor: styles.bounce.unlitColor,
        activeColor: styles.bounce.sungColor,
      };
    case "spotlight":
      return {
        baseColor: styles.spotlight.unlitColor,
        activeColor: styles.spotlight.sungColor,
      };
    case "neon":
      return {
        baseColor: styles.neon.unlitColor,
        activeColor: interpolateGradientColor(
          [styles.neon.colorStart, styles.neon.colorMid, styles.neon.colorEnd],
          ratio,
          styles.neon.colorMid,
        ),
      };
    case "ocean":
      return {
        baseColor: styles.ocean.unlitColor,
        activeColor: styles.ocean.sungColor,
      };
    default:
      return {
        baseColor: styles.default.textColor,
        activeColor: styles.default.highlightColor,
      };
  }
};

const getSecondaryPlainStyle = () => ({
  color: effectStyle.value ? effectTextColor.value : lyricStore.setting.styles.default.textColor,
  textShadow: lyricStore.setting.lyricFontShadow ? "0 2px 10px rgba(0, 0, 0, 0.18)" : "none",
});

const getSecondaryCharStyle = (
  index: number,
  line: LyricLine,
  endTimeMs: number,
  charIndex: number,
  totalChars: number
) => {
  const { baseColor, activeColor } = resolveSecondaryColors(charIndex, totalChars);
  const textShadow = lyricStore.setting.lyricFontShadow ? "0 2px 10px rgba(0, 0, 0, 0.18)" : "none";
  const progress = getLineProgress(index, line, endTimeMs);
  const charProgress = Math.max(0, Math.min(1, progress * totalChars - charIndex));

  if (charProgress <= 0) {
    return { color: baseColor, textShadow };
  }
  if (charProgress >= 1) {
    return { color: activeColor, textShadow };
  }
  const percent = charProgress * 100;
  return {
    color: "transparent",
    textShadow,
    backgroundImage: `linear-gradient(to right, ${activeColor} ${percent}%, ${baseColor} ${percent}%)`,
  };
};

const getWordStyle = (index: number, word: LyricWord) => {
  const baseColor = lyricStore.setting.styles.default.textColor;
  const activeColor = lyricStore.setting.styles.default.highlightColor;
  const textShadow = lyricStore.setting.lyricFontShadow
    ? "0 2px 10px rgba(0, 0, 0, 0.18)"
    : "none";

  if (currentIndex.value !== index) {
    return {
      color: baseColor,
      textShadow,
      backgroundImage: `linear-gradient(to right, ${baseColor}, ${baseColor})`,
    };
  }

  const startTime = Number(word.startTime || 0);
  const endTime = Number(word.endTime || startTime);
  const duration = Math.max(endTime - startTime, 1);
  const progress = Math.max(0, Math.min(1, (currentTimeMs.value - startTime) / duration));
  const percent = progress * 100;

  return {
    color: "transparent",
    textShadow,
    backgroundImage: `linear-gradient(to right, ${activeColor} ${percent}%, ${baseColor} ${percent}%)`,
  };
};

const findCurrentRow = () => wrapperRef.value?.querySelector<HTMLElement>(activeInterlude.value
  ? "[data-lyric-interlude]"
  : `[data-lyric-index="${currentIndex.value}"]`
);
const observeCurrentRow = () => {
  const nextRow = findCurrentRow() ?? undefined;
  if (nextRow === observedRow) return;
  if (observedRow) resizeObserver?.unobserve(observedRow);
  observedRow = nextRow;
  if (observedRow) resizeObserver?.observe(observedRow);
};

const lyricsScroll = (snap = false) => {
  if (userScroll.value) return;
  const row = findCurrentRow();
  const viewport = getViewport();
  const wrapper = wrapperRef.value;
  if (!row || !viewport || !wrapper || viewport.clientHeight === 0) return;
  const anchor = { top: 0, center: 0.5, bottom: 1 }[lyricStore.setting.alignAnchor];
  const target = row.offsetTop + row.offsetHeight * anchor - viewport.clientHeight * lyricStore.setting.alignPosition;
  const top = Math.max(0, Math.min(target, wrapper.offsetHeight - viewport.clientHeight));
  const jump = Math.abs(top - viewport.scrollTop) > viewport.clientHeight * 1.5;

  scrollCascade.align(wrapper, viewport, top, snap || jump || reducedMotion.value || alignedViewport !== viewport);
  alignedViewport = viewport;
  scheduleFrame();
};

const realignCurrentLine = (snap = false) => {
  if (disposed) return;
  snapAlignment ||= snap;
  if (alignmentQueued) return;
  alignmentQueued = true;
  void nextTick(() => {
    alignmentQueued = false;
    const snap = snapAlignment;
    snapAlignment = false;
    if (disposed || document.hidden) return;
    observeCurrentRow();
    lyricsScroll(snap);
  });
};

const refreshLayout = () => {
  if (disposed) return;
  inheritedFont.value = containerRef.value
    ? getComputedStyle(containerRef.value).fontFamily.split(",")[0].trim().replace(/^["']|["']$/g, "")
    : "sans-serif";
  viewportHeight.value = getViewport()?.clientHeight ?? containerRef.value?.clientHeight ?? 0;
  layoutRevision.value++;
  realignCurrentLine();
};

const handleVisibilityChange = () => {
  stopFrameLoop();
  alignedViewport = undefined;
  scrollCascade.reset();
  syncTimeAnchor();
  if (!document.hidden) {
    frameLimiter.reset();
    scheduleFrame();
    realignCurrentLine();
  }
};

const handleMotionChange = () => {
  reducedMotion.value = motionPreference.matches;
  stopFrameLoop();
  syncTimeAnchor();
  realignCurrentLine(true);
  scheduleFrame();
};

watch([currentIndex, activeInterlude], () => realignCurrentLine(), { flush: "post" });

watch(
  currentTime,
  (time) => {
    syncTimeAnchor(secondsToMs(time));
    scheduleFrame();
  },
  { immediate: true }
);

watch(
  isPlaying,
  (playing) => {
    syncTimeAnchor();
    if (playing) frameLimiter.reset();
    scheduleFrame();
  },
  { immediate: true }
);

watch(
  () => lyricStore.preferredLyrics,
  () => {
    syncTimeAnchor();
    clearTimeout(scrollTimeout);
    userScroll.value = false;
    layoutRevision.value++;
    realignCurrentLine(true);
  },
  { flush: "post" }
);

watch(
  () => [lyricStore.setting.style, lyricStore.effectiveSecondaryLyricMode, lyricStore.setting.showTime, lyricStore.setting.alignPosition, lyricStore.setting.alignAnchor, lyricStore.setting.pureLyricMode, lyricStore.setting.lyricFontSize, lyricStore.setting.lyricFont, lyricStore.setting.lyricFontWeight],
  refreshLayout,
  { flush: "post" }
);

onMounted(() => {
  mounted = true;
  resizeObserver = new ResizeObserver(() => {
    // 高度变化只需重新对齐；宽度与字号变化由当前行自己的观察器重排。
    viewportHeight.value = getViewport()?.clientHeight ?? containerRef.value?.clientHeight ?? 0;
    realignCurrentLine();
  });
  if (containerRef.value) resizeObserver.observe(containerRef.value);
  if (wrapperRef.value) resizeObserver.observe(wrapperRef.value);
  observeCurrentRow();
  document.addEventListener("visibilitychange", handleVisibilityChange);
  motionPreference.addEventListener("change", handleMotionChange);
  document.fonts?.addEventListener("loadingdone", refreshLayout);
  void document.fonts?.ready.then(refreshLayout);
  refreshLayout();
  syncTimeAnchor();
  scheduleFrame();
});

onBeforeUnmount(() => {
  disposed = true;
  mounted = false;
  stopFrameLoop();
  scrollCascade.reset();
  resizeObserver?.disconnect();
  clearTimeout(scrollTimeout);
  document.removeEventListener("visibilitychange", handleVisibilityChange);
  motionPreference.removeEventListener("change", handleMotionChange);
  document.fonts?.removeEventListener("loadingdone", refreshLayout);
});

const handleMouseEnter = () => {
  cursorIn.value = true;
};

const handleMouseLeave = () => {
  cursorIn.value = false;
  userScroll.value = false;
  clearTimeout(scrollTimeout);
  realignCurrentLine();
};

const handleManualScroll = () => {
  userScroll.value = true;
  if (scrollCascade.isActive && alignedViewport) scrollCascade.interrupt(alignedViewport, findCurrentRow());
  clearTimeout(scrollTimeout);
  scrollTimeout = setTimeout(() => {
    userScroll.value = false;
    realignCurrentLine();
  }, 2000);
};
</script>

<style scoped lang="scss">
.lyric-container {
  width: 100%;
  height: 100%;

  .lyric-wrapper {
    position: relative;
    display: flex;
    flex-direction: column;
    justify-content: center;
    align-items: center;
  }

  &.pure {
    text-align: center;

    .lyric-interlude {
      justify-content: center;
    }
  }

  .lyric-item {
    box-sizing: border-box;
    width: 100%;
    padding: 20px;
    border-radius: var(--radius-control);
    font-weight: 600;
    opacity: 0.2;
    margin-bottom: 20px;
    transition: opacity 0.32s ease-out, background-color 0.2s ease-out;
    position: relative;
    cursor: pointer;
    line-height: 1.45;
    overflow-wrap: anywhere;

    &:focus-visible {
      outline: 2px solid var(--text-accent);
      outline-offset: -2px;
    }

    &:hover {
      background-color: #ffffff4f;
      opacity: 0.6;
    }

    .time {
      font-size: 24px;
      font-weight: 400;
      position: absolute;
      right: 10px;
      top: 50%;
      color: #ffffff9f;
      transform: translateY(-50%);
      transition: opacity 0.2s ease;
    }
  }

  .lyric-text {
    display: inline-block;
    max-width: 100%;
    background-clip: text;
    -webkit-background-clip: text;
    transition: color 0.2s ease;
    white-space: pre-wrap;
    overflow-wrap: anywhere;
  }

  .lyric-secondary {
    display: block;
    max-width: 100%;
    margin-top: 0.38em;
    font-size: max(calc(1em - 1px), 11px);
    font-weight: inherit;
    line-height: 1.45;
    opacity: 1;
    white-space: pre-wrap;
    overflow-wrap: anywhere;
    transition: opacity 0.2s ease;

    .secondary-char {
      display: inline;
      background-clip: text;
      -webkit-background-clip: text;
    }

    .secondary-plain {
      transition: color 0.2s ease;
    }
  }

  &.pure .lyric-secondary {
    margin-inline: auto;
  }

  &.show-time .lyric-text,
  &.show-time .lyric-secondary {
    max-width: calc(100% - 96px);
  }

  .word-line {
    .word {
      display: inline;
      background-clip: text;
      -webkit-background-clip: text;
      transition: color 0.2s ease;
    }
  }

  &.effect-mode .lyric-item { opacity: 0.65; }
  .lyric-item.active { opacity: 1; }
  .effect-text { display: block; }
  &.pure .effect-text { margin-inline: auto; }
}

:deep(.n-scrollbar-rail) {
  opacity: 0;
}

:deep(.n-scrollbar-container) {
  scroll-behavior: auto;
}

.lyric-container:not(.user-scroll) :deep(.n-scrollbar-container) {
  overflow-anchor: none;
}

@media (prefers-reduced-motion: reduce) {
  .lyric-container .lyric-item { transition: none; }
}
</style>
