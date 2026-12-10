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
                :style="itemStyle"
                :start-ms="activeInterlude.startMs"
                :duration-ms="activeInterlude.endMs - activeInterlude.startMs"
                :reduced-motion="reducedMotion" />
              <div
                :data-lyric-index="item.index"
                class="lyric-item"
                :class="{ active: currentIndex === item.index }"
                :style="itemStyle"
                role="button"
                tabindex="0"
                :aria-label="`跳转至 ${formatDuration(item.time)}，${item.text}`"
                :aria-current="currentIndex === item.index ? 'true' : undefined"
                @click="playbackCommands.seekSeconds(item.line.startTime / 1000)"
                @keydown.enter.prevent="playbackCommands.seekSeconds(item.line.startTime / 1000)"
                @keydown.space.prevent="playbackCommands.seekSeconds(item.line.startTime / 1000)">
                <PlayerOutroLyricLine
                  v-if="item.outroSpec"
                  class="lyric-text effect-text"
                  :spec="item.outroSpec"
                  :active="currentIndex === item.index"
                  :color="outroTextColor"
                  :font="effectFont"
                  :centered="lyricStore.setting.pureLyricMode"
                  :layout-revision="layoutRevision"
                  :reduced-motion="reducedMotion"
                  @layout="realignCurrentLine()" />
                <PlayerEffectLyricLine
                  v-else-if="effectStyle"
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
                  :layout-revision="layoutRevision"
                  :reduced-motion="reducedMotion"
                  @layout="realignCurrentLine()" />
                <PlayerDefaultLyricLine
                  v-else-if="useWordProgress"
                  class="lyric-text effect-text"
                  :line="item.line"
                  :active="currentIndex === item.index"
                  :config="lyricStore.setting.styles.default"
                  :font="effectFont"
                  :centered="lyricStore.setting.pureLyricMode"
                  :layout-revision="layoutRevision"
                  :reduced-motion="reducedMotion"
                  @layout="realignCurrentLine()" />
                <span v-else class="lyric-text" :style="getLineTextStyle(item.index)">
                  {{ item.text }}
                </span>
                <div v-if="item.secondaryText" class="lyric-secondary">
                  <PlayerSecondaryLyricLine
                    :text="item.secondaryText"
                    :line="item.line"
                    :end-time-ms="item.endTime"
                    :active="currentIndex === item.index"
                    :style-id="lyricStore.setting.style"
                    :styles="lyricStore.setting.styles"
                    :font="effectFont"
                    :centered="lyricStore.setting.pureLyricMode"
                    :word-mode="useWordProgress"
                    :layout-revision="layoutRevision"
                    :reduced-motion="reducedMotion"
                    @layout="realignCurrentLine()" />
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
import {
  findLyricLineIndex,
  getLyricLineEndTime,
  getLyricLineText,
} from "@/utils/lyricLine";
import { NScrollbar } from "naive-ui";
import { storeToRefs } from "pinia";
import { computed, nextTick, onBeforeUnmount, onMounted, provide, ref, watch } from "vue";
import { usePlaybackCommands } from "@/listenTogether/playbackCommands";
import PlayerDefaultLyricLine from "./PlayerDefaultLyricLine.vue";
import PlayerEffectLyricLine from "./PlayerEffectLyricLine.vue";
import PlayerOutroLyricLine from "./PlayerOutroLyricLine.vue";
import PlayerSecondaryLyricLine from "./PlayerSecondaryLyricLine.vue";
import PlayerLyricInterludeDots from "./PlayerLyricInterludeDots.vue";
import { buildPlayerLyricInterludes } from "@/lyricStyles/playerLyricInterludes";
import { buildLyricOutroLine, type LyricOutroSpec } from "@/lyricStyles/lyricOutroEffect";
import { getPlayerStyleTextColor, isPlayerEffectStyle } from "@/lyricStyles/playerLyricConfig";
import { getLyricStyleEffectPadding, type EffectFont } from "@/lyricStyles/lyricStyleEffects";
import { LyricScrollCascade } from "@/lyricStyles/lyricScrollSpring";
import { LYRIC_CLOCK_KEY, LyricClockBus } from "@/lyricStyles/lyricClockBus";
import { FrameRateLimiter } from "@/utils/frameRateLimiter";
import { renderPerfMonitor } from "@/theme/refreshed/renderPerfMonitor";

const playerStore = useAudioStore();
const lyricStore = useLyricStore();
const playbackCommands = usePlaybackCommands();
const { currentTime, isPlaying, effectivePlaybackRate } = storeToRefs(playerStore);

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
const initialTimeMs = secondsToMs(currentTime.value);
const clockBus = new LyricClockBus(initialTimeMs);
provide(LYRIC_CLOCK_KEY, clockBus);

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

const itemStyle = computed(() => ({
  fontSize: `${lyricStore.setting.lyricFontSize}px`,
  fontWeight: lyricStore.setting.lyricFontWeight ? "bold" : "normal",
  fontFamily: lyricStore.setting.lyricFont !== "follow" ? lyricStore.setting.lyricFont : "",
  paddingInline: effectStyle.value
    ? `min(${getLyricStyleEffectPadding(effectStyle.value, lyricStore.setting.styles[effectStyle.value], lyricStore.setting.lyricFontSize)}px, 12%)`
    : undefined,
}));

let anchorTimeMs = initialTimeMs;
let anchorRafTimeMs = 0;
let rafId: number | null = null;

const outroTextColor = computed(() => {
  const styleId = lyricStore.setting.style;
  const styles = lyricStore.setting.styles;
  switch (styleId) {
    case "typewriter":
      return styles.typewriter.textColor;
    case "ink":
      return styles.ink.highlightStartColor;
    case "bounce":
      return styles.bounce.sungColor;
    case "spotlight":
      return styles.spotlight.sungColor;
    case "neon":
      return styles.neon.colorMid;
    case "ocean":
      return styles.ocean.sungColor;
    default:
      return styles.default.highlightColor;
  }
});
const outroSpec = computed<LyricOutroSpec | null>(() => {
  const song = playerStore.currentSong;
  const rawDuration = playerStore.duration || playerStore.player?.duration() || 0;
  return buildLyricOutroLine({
    enabled: lyricStore.setting.outroEffect !== false,
    hasTimedEnds: lyricStore.preferredLyricSource === "word",
    songDurationMs: secondsToMs(rawDuration),
    songName: song?.name,
    songArtist: song?.singer,
    lines: lyricStore.preferredLyrics.map((line) => ({
      startTimeMs: line.startTime,
      endTimeMs: line.endTime,
      text: getLyricLineText(line),
      words: line.words.map((w) => ({
        text: w.word,
        startTimeMs: w.startTime,
        endTimeMs: w.endTime,
      })),
    })),
  });
});

const displayLyrics = computed(() => {
  const mode = lyricStore.effectiveSecondaryLyricMode;
  const rows = lyricStore.preferredLyrics.map((line, index) => {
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
      time: line.startTime / 1000,
      endTime: getLyricLineEndTime(lyricStore.preferredLyrics, index),
      outroSpec: null as LyricOutroSpec | null,
    };
  });
  if (outroSpec.value) {
    const spec = outroSpec.value;
    rows.push({
      index: rows.length,
      line: {
        startTime: spec.startTimeMs,
        endTime: spec.endTimeMs,
        words: [{ startTime: spec.startTimeMs, endTime: spec.endTimeMs, word: spec.text }],
      },
      text: spec.text,
      secondaryText: "",
      time: spec.startTimeMs / 1000,
      endTime: spec.endTimeMs,
      outroSpec: spec,
    });
  }
  return rows;
});

const interludes = computed(() => buildPlayerLyricInterludes(
  lyricStore.preferredLyrics,
  lyricStore.preferredLyricSource === "word",
));

type ActiveInterlude = (typeof interludes.value)[number];
const activeInterlude = ref<ActiveInterlude | undefined>(undefined);
const currentIndex = ref(-1);

const updateActiveTrackers = (timeMs: number) => {
  const nextInterlude = interludes.value.find(
    ({ startMs, endMs }) => timeMs >= startMs && timeMs < endMs,
  );
  if (
    nextInterlude?.nextLineIndex !== activeInterlude.value?.nextLineIndex ||
    nextInterlude?.startMs !== activeInterlude.value?.startMs ||
    nextInterlude?.endMs !== activeInterlude.value?.endMs
  ) {
    activeInterlude.value = nextInterlude;
  }

  let nextIdx: number;
  if (nextInterlude) {
    nextIdx = -1;
  } else if (outroSpec.value && timeMs >= outroSpec.value.startTimeMs) {
    nextIdx = lyricStore.preferredLyrics.length;
  } else {
    nextIdx = findLyricLineIndex(lyricStore.preferredLyrics, timeMs);
  }
  if (nextIdx !== currentIndex.value) {
    currentIndex.value = nextIdx;
  }
};

updateActiveTrackers(initialTimeMs);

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

watch([interludes, outroSpec], () => {
  updateActiveTrackers(clockBus.getTimeMs());
});

const stopFrameLoop = () => {
  if (rafId !== null) cancelAnimationFrame(rafId);
  rafId = null;
  lastFrameAtMs = undefined;
};

const renderFrame = (now: number) => {
  rafId = null;
  if (document.hidden || reducedMotion.value || disposed) return;

  const shouldStepClock = isPlaying.value && frameLimiter.shouldDraw(now);
  const shouldStepScroll = scrollCascade.isActive;
  if (shouldStepClock || shouldStepScroll) {
    renderPerfMonitor.measure("mp-lyric", "主播放器歌词时钟与滚动", "lyric", () => {
      if (shouldStepClock) {
        const nextTimeMs = anchorTimeMs + (now - anchorRafTimeMs) * effectivePlaybackRate.value;
        clockBus.emit(nextTimeMs);
        updateActiveTrackers(nextTimeMs);
      }
      if (shouldStepScroll) {
        scrollCascade.step(now - (lastFrameAtMs ?? now));
      }
    });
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
  anchorRafTimeMs = performance.now();
  clockBus.emit(anchorTimeMs);
  updateActiveTrackers(anchorTimeMs);
};

const getLineTextStyle = (index: number) => ({
  color: currentIndex.value === index
    ? lyricStore.setting.styles.default.highlightColor
    : lyricStore.setting.styles.default.textColor,
  textShadow: lyricStore.setting.lyricFontShadow ? "0 2px 10px rgba(0, 0, 0, 0.18)" : "none",
});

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

  scrollCascade.align(wrapper, viewport, top, snap || jump || reducedMotion.value || alignedViewport !== viewport, row);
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
watch(effectivePlaybackRate,()=>{syncTimeAnchor();scheduleFrame();});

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
  mask-image: linear-gradient(
    to bottom,
    transparent 0px,
    #000 20px,
    #000 calc(100% - 20px),
    transparent 100%
  );
  -webkit-mask-image: linear-gradient(
    to bottom,
    transparent 0px,
    #000 20px,
    #000 calc(100% - 20px),
    transparent 100%
  );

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
  }

  &.pure .lyric-secondary {
    margin-inline: auto;
  }

  &.show-time .lyric-text,
  &.show-time .lyric-secondary {
    max-width: calc(100% - 96px);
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
