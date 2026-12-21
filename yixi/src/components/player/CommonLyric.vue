<template>
  <div
    ref="containerRef"
    class="lyric-container"
    :class="{
      pure: lyricStore.setting.pureLyricMode,
      'show-time': lyricStore.setting.showTime,
      'effect-mode': effectStyle,
      'user-scroll': userScroll,
    }"
    :style="{ opacity: lyricStore.setting.lyricFontOpacity }"
  >
    <div
      ref="viewportRef"
      class="lyric-viewport"
      :style="viewportTextStyle"
      @mouseenter="handleMouseEnter"
      @mouseleave="handleMouseLeave"
      @wheel="handleWheel"
      @touchstart.passive="handleTouchStart"
      @touchmove="handleTouchMove"
      @touchend="handleTouchEnd"
    >
      <div
        v-if="activeInterlude"
        ref="interludeEl"
        class="lyric-interlude-layer"
        data-lyric-interlude
      >
        <PlayerLyricInterludeDots
          class="lyric-interlude"
          :start-ms="activeInterlude.startMs"
          :duration-ms="activeInterlude.endMs - activeInterlude.startMs"
          :reduced-motion="reducedMotion"
        />
      </div>

      <div
        v-for="item in displayLyrics"
        :key="`${item.index}-${item.line.startTime}`"
        :data-lyric-index="item.index"
        class="lyric-item"
        :class="{
          active: currentIndex === item.index,
          passed: isLinePassed(item.index),
        }"
        role="button"
        tabindex="0"
        :aria-label="`跳转至 ${formatDuration(item.time)}，${item.text}`"
        :aria-current="currentIndex === item.index ? 'true' : undefined"
        @click="handleLineSeek(item.line.startTime)"
        @keydown.enter.prevent="handleLineSeek(item.line.startTime)"
        @keydown.space.prevent="handleLineSeek(item.line.startTime)"
      >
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
          @layout="handleSingleRowLayout(item.index)"
        />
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
          @layout="handleSingleRowLayout(item.index)"
        />
        <PlayerDefaultLyricLine
          v-else-if="useWordProgress"
          class="lyric-text effect-text"
          :line="item.line"
          :end-time-ms="item.endTime"
          :active="currentIndex === item.index"
          :prewarm="item.index === currentIndex + 1"
          :playing="isPlaying"
          :playback-rate="effectivePlaybackRate"
          :seek-revision="seekRevision"
          :get-current-time-ms="getSongTimeMs"
          :config="lyricStore.setting.styles.default"
          :font="effectFont"
          :centered="lyricStore.setting.pureLyricMode"
          :layout-revision="layoutRevision"
          :reduced-motion="reducedMotion"
        />
        <span v-else class="lyric-text" :style="getLineTextStyle(item.index)">
          {{ item.text }}
        </span>

        <div v-if="item.secondaryText" class="lyric-secondary">
          <PlayerSecondaryLyricLine
            v-if="effectStyle"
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
            @layout="handleSingleRowLayout(item.index)"
          />
          <span
            v-else
            class="lyric-secondary-text"
            :style="getSecondaryTextStyle(item.index)"
          >
            {{ item.secondaryText }}
          </span>
        </div>

        <span
          v-if="lyricStore.setting.showTime"
          class="time"
          :style="{ opacity: cursorIn ? 0.6 : 0 }"
        >
          {{ formatDuration(item.time) }}
        </span>
      </div>
    </div>
  </div>
</template>

<script setup lang="ts">
import { useAudioStore, useLyricFontStore, useLyricStore } from "@/store";
import { formatDuration } from "@/utils/common";
import {
  findLyricLineIndex,
  getLyricLineEndTime,
  getLyricLineText,
} from "@/utils/lyricLine";
import { storeToRefs } from "pinia";
import {
  computed,
  nextTick,
  onBeforeUnmount,
  onMounted,
  provide,
  ref,
  watch,
} from "vue";
import { usePlaybackCommands } from "@/listenTogether/playbackCommands";
import PlayerDefaultLyricLine from "./PlayerDefaultLyricLine.vue";
import PlayerEffectLyricLine from "./PlayerEffectLyricLine.vue";
import PlayerOutroLyricLine from "./PlayerOutroLyricLine.vue";
import PlayerSecondaryLyricLine from "./PlayerSecondaryLyricLine.vue";
import PlayerLyricInterludeDots from "./PlayerLyricInterludeDots.vue";
import { buildPlayerLyricInterludes } from "@/lyricStyles/playerLyricInterludes";
import {
  buildLyricOutroLine,
  type LyricOutroSpec,
} from "@/lyricStyles/lyricOutroEffect";
import {
  getPlayerStyleTextColor,
  isPlayerEffectStyle,
} from "@/lyricStyles/playerLyricConfig";
import {
  getLyricStyleEffectPadding,
  type EffectFont,
} from "@/lyricStyles/lyricStyleEffects";
import { LyricViewportLayoutEngine } from "@/lyricStyles/amLyricSpring";
import { LYRIC_CLOCK_KEY, LyricClockBus } from "@/lyricStyles/lyricClockBus";
import { FrameRateLimiter } from "@/utils/frameRateLimiter";
import { renderPerfMonitor } from "@/theme/refreshed/renderPerfMonitor";

const DRIFT_HARD_SYNC_MS = 80;
const DRIFT_SOFT_ABSORB_FACTOR = 0.15;
const USER_SCROLL_RESET_MS = 3000;
const DEFAULT_ROW_GAP_PX = 16;
const BOUNDARY_MIN_WAIT_MS = 16;
const BOUNDARY_MAX_WAIT_MS = 300;

const playerStore = useAudioStore();
const lyricStore = useLyricStore();
const playbackCommands = usePlaybackCommands();
const { currentTime, isPlaying, effectivePlaybackRate } =
  storeToRefs(playerStore);

const cursorIn = ref(false);
const userScroll = ref(false);
const containerRef = ref<HTMLDivElement>();
const viewportRef = ref<HTMLDivElement>();
const interludeEl = ref<HTMLDivElement>();
const layoutRevision = ref(0);
const seekRevision = ref(0);
const inheritedFont = ref("sans-serif");
const motionPreference = window.matchMedia("(prefers-reduced-motion: reduce)");
const reducedMotion = ref(motionPreference.matches);

let disposed = false;
let mounted = false;
let resizeObserver: ResizeObserver | undefined;
let scrollTimeout: ReturnType<typeof setTimeout> | undefined;
let boundaryTimer: ReturnType<typeof setTimeout> | undefined;
let boundaryDuePerfMs = 0;
let touchInertiaRafId: number | null = null;
let rafId: number | null = null;
let lastFrameAtMs: number | undefined;
let lastViewportWidth = 0;
let lastViewportHeight = 0;
let cachedInterludeHeight = 48;
let userScrollOffset = 0;
let interludeLastHidden: boolean | undefined;
let interludeLastY10 = Number.NaN;

const rowEls: Array<HTMLElement | null> = [];
const rowLastHidden: boolean[] = [];
const rowLastY10: number[] = [];
const rowLastS1000: number[] = [];

const syncRowElements = () => {
  rowEls.length = 0;
  rowLastHidden.length = 0;
  rowLastY10.length = 0;
  rowLastS1000.length = 0;
  interludeLastHidden = undefined;
  interludeLastY10 = Number.NaN;
  const viewport = viewportRef.value;
  if (!viewport) return;
  const nodes = viewport.querySelectorAll<HTMLElement>("[data-lyric-index]");
  for (const node of nodes) {
    const idx = Number(node.dataset.lyricIndex);
    if (Number.isInteger(idx) && idx >= 0) {
      rowEls[idx] = node;
    }
  }
};

const secondsToMs = (seconds: number) =>
  Number.isFinite(seconds) ? Math.max(0, seconds * 1000) : 0;

const readAudioTimeMs = () => {
  const seek = playerStore.player?.seek();
  return secondsToMs(typeof seek === "number" ? seek : currentTime.value);
};

const initialTimeMs = secondsToMs(currentTime.value);
const clockBus = new LyricClockBus(initialTimeMs);
provide(LYRIC_CLOCK_KEY, clockBus);

let anchorTimeMs = initialTimeMs;
let anchorPerfMs = performance.now();

const getSongTimeMs = (now = performance.now()): number => {
  if (!isPlaying.value) return anchorTimeMs;
  const elapsed = Math.max(0, now - anchorPerfMs);
  return anchorTimeMs + elapsed * effectivePlaybackRate.value;
};

const useWordProgress = computed(() => lyricStore.isKaraokeLyricEnabled);
const lyricFontStore = useLyricFontStore();
const effectStyle = computed(() =>
  isPlayerEffectStyle(lyricStore.setting.style)
    ? lyricStore.setting.style
    : null,
);
const effectTextColor = computed(() =>
  getPlayerStyleTextColor(lyricStore.setting.style, lyricStore.setting.styles),
);
const effectFont = computed<EffectFont>(() => ({
  fontSize: lyricStore.setting.lyricFontSize,
  fontFamily:
    lyricFontStore.activeFontFamily ||
    (lyricStore.setting.lyricFont === "follow"
      ? inheritedFont.value
      : lyricStore.setting.lyricFont),
  fontWeight: lyricStore.setting.lyricFontWeight ? 700 : 400,
  shadowEnabled: lyricStore.setting.lyricFontShadow,
  autoOutline: false,
}));

const viewportTextStyle = computed(() => ({
  fontSize: `${lyricStore.setting.lyricFontSize}px`,
  fontWeight: lyricStore.setting.lyricFontWeight ? "bold" : "normal",
  fontFamily:
    lyricFontStore.activeFontFamily ||
    (lyricStore.setting.lyricFont !== "follow"
      ? lyricStore.setting.lyricFont
      : ""),
  "--lyric-effect-padding-inline": effectStyle.value
    ? `min(${getLyricStyleEffectPadding(effectStyle.value, lyricStore.setting.styles[effectStyle.value], lyricStore.setting.lyricFontSize)}px, 12%)`
    : "20px",
}));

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
  const rawDuration =
    playerStore.duration || playerStore.player?.duration() || 0;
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
        words: [
          { startTime: spec.startTimeMs, endTime: spec.endTimeMs, word: spec.text },
        ],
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

const interludes = computed(() =>
  buildPlayerLyricInterludes(
    lyricStore.preferredLyrics,
    lyricStore.preferredLyricSource === "word",
  ),
);

type ActiveInterlude = (typeof interludes.value)[number];
const activeInterlude = ref<ActiveInterlude | undefined>(undefined);
const currentIndex = ref(-1);

const layoutEngine = new LyricViewportLayoutEngine(DEFAULT_ROW_GAP_PX);
const frameLimiter = new FrameRateLimiter(lyricStore.setting.fps);

const isLinePassed = (index: number): boolean => {
  if (activeInterlude.value) {
    return index < activeInterlude.value.nextLineIndex;
  }
  return currentIndex.value >= 0 && index < currentIndex.value;
};

const getLineTextStyle = (index: number) => ({
  color:
    currentIndex.value === index
      ? lyricStore.setting.styles.default.highlightColor
      : lyricStore.setting.styles.default.textColor,
  textShadow: lyricStore.setting.lyricFontShadow
    ? "0 2px 10px rgba(0, 0, 0, 0.18)"
    : "none",
});

const getSecondaryTextStyle = (index: number) => ({
  color:
    currentIndex.value === index
      ? lyricStore.setting.styles.default.highlightColor
      : lyricStore.setting.styles.default.textColor,
  textShadow: lyricStore.setting.lyricFontShadow
    ? "0 2px 10px rgba(0, 0, 0, 0.18)"
    : "none",
});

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

const resolveTargetIndex = (): number => {
  const count = displayLyrics.value.length;
  if (count === 0) return 0;
  if (activeInterlude.value) {
    return Math.max(0, Math.min(count - 1, activeInterlude.value.nextLineIndex));
  }
  if (currentIndex.value >= 0) {
    return Math.max(0, Math.min(count - 1, currentIndex.value));
  }
  return 0;
};

const applyRowStyles = () => {
  const overscan = layoutEngine.getOverscanPx();
  const vpH = layoutEngine.getViewportHeight();
  const count = displayLyrics.value.length;
  for (let i = 0; i < count; i++) {
    const el = rowEls[i];
    if (!el) continue;
    const y = layoutEngine.getRowY(i);
    const h = layoutEngine.getRowHeight(i);
    const visible = y + h >= -overscan && y <= vpH + overscan;
    if (visible) {
      if (rowLastHidden[i] !== false) {
        rowLastHidden[i] = false;
        el.style.display = "";
      }
      const scale = layoutEngine.getRowScale(i);
      const y10 = Math.round(y * 10);
      const s1000 = Math.round(scale * 1000);
      if (rowLastY10[i] !== y10 || rowLastS1000[i] !== s1000) {
        rowLastY10[i] = y10;
        rowLastS1000[i] = s1000;
        el.style.transform = `translate3d(0,${(y10 / 10).toFixed(1)}px,0) scale(${(s1000 / 1000).toFixed(3)})`;
      }
    } else if (rowLastHidden[i] !== true) {
      rowLastHidden[i] = true;
      rowLastY10[i] = Number.NaN;
      rowLastS1000[i] = Number.NaN;
      el.style.display = "none";
    }
  }

  const dotsEl = interludeEl.value;
  if (dotsEl) {
    const dotsH = layoutEngine.getInterludeHeight();
    const dotsY = layoutEngine.getInterludeY();
    const dotsVisible =
      layoutEngine.isInterludeVisible() && dotsY + dotsH >= -overscan && dotsY <= vpH + overscan;
    if (dotsVisible) {
      if (interludeLastHidden !== false) {
        interludeLastHidden = false;
        dotsEl.style.display = "";
      }
      const y10 = Math.round(dotsY * 10);
      if (interludeLastY10 !== y10) {
        interludeLastY10 = y10;
        dotsEl.style.transform = `translate3d(0,${(y10 / 10).toFixed(1)}px,0)`;
      }
    } else if (interludeLastHidden !== true) {
      interludeLastHidden = true;
      interludeLastY10 = Number.NaN;
      dotsEl.style.display = "none";
    }
  }
};

const runLayoutCalc = (force = false) => {
  if (disposed || !mounted) return;
  const count = displayLyrics.value.length;
  if (layoutEngine.rowCount !== count) {
    layoutEngine.setRowCount(count);
  }
  const viewportHeight =
    lastViewportHeight ||
    viewportRef.value?.clientHeight ||
    containerRef.value?.clientHeight ||
    0;
  const interlude = activeInterlude.value
    ? {
        nextLineIndex: activeInterlude.value.nextLineIndex,
        height: cachedInterludeHeight,
      }
    : null;

  layoutEngine.calcLayout({
    viewportHeight,
    alignPosition: lyricStore.setting.alignPosition,
    alignAnchor: lyricStore.setting.alignAnchor,
    targetIndex: resolveTargetIndex(),
    activeIndex: currentIndex.value,
    scrollOffset: userScroll.value ? userScrollOffset : 0,
    isUserScrolling: userScroll.value,
    enableScale: !effectStyle.value && !reducedMotion.value,
    interlude,
    force: force || reducedMotion.value,
  });

  if (userScroll.value) {
    userScrollOffset = layoutEngine.clampScrollOffset(userScrollOffset);
  }

  applyRowStyles();
  scheduleNextTick();
};

/**
 * 读写分离的批量行高测量：仅在歌词变更、宽度变化、字号/字体/样式切换时执行。
 */
const measureAllRows = () => {
  if (disposed || !mounted) return;
  const viewport = viewportRef.value;
  if (!viewport) return;
  syncRowElements();
  const count = displayLyrics.value.length;
  layoutEngine.setRowCount(count);

  lastViewportWidth = viewport.clientWidth;
  lastViewportHeight = viewport.clientHeight;
  if (count === 0 || lastViewportWidth <= 0) {
    return;
  }

  // 第一阶段：统一显示（hidden 不触发绘制）
  for (let i = 0; i < count; i++) {
    const el = rowEls[i];
    if (!el) continue;
    el.style.display = "block";
    el.style.visibility = "hidden";
    el.style.transform = "none";
  }
  const dotsEl = interludeEl.value;
  if (dotsEl) {
    dotsEl.style.display = "block";
    dotsEl.style.visibility = "hidden";
    dotsEl.style.transform = "none";
  }

  // 第二阶段：集中读取所有行高
  const heights = new Array<number>(count);
  for (let i = 0; i < count; i++) {
    heights[i] = rowEls[i]?.offsetHeight ?? 0;
  }
  if (dotsEl && dotsEl.offsetHeight > 0) {
    cachedInterludeHeight = dotsEl.offsetHeight;
  }

  // 第三阶段：恢复 visibility，并重置缓存由后续 runLayoutCalc 统一写回 display/transform
  for (let i = 0; i < count; i++) {
    const el = rowEls[i];
    if (!el) continue;
    el.style.visibility = "";
  }
  if (dotsEl) {
    dotsEl.style.visibility = "";
  }
  rowLastHidden.length = 0;
  rowLastY10.length = 0;
  rowLastS1000.length = 0;
  interludeLastHidden = undefined;
  interludeLastY10 = Number.NaN;

  layoutEngine.setHeights(heights);
};

const handleSingleRowLayout = (index: number) => {
  if (disposed || !mounted) return;
  const el = rowEls[index];
  if (!el) return;
  const h = el.offsetHeight;
  if (h > 0 && layoutEngine.updateRowHeight(index, h)) {
    runLayoutCalc(false);
  }
};

const clearBoundaryTimer = () => {
  if (boundaryTimer !== undefined) {
    clearTimeout(boundaryTimer);
    boundaryTimer = undefined;
  }
  boundaryDuePerfMs = 0;
};

const stopFrameLoop = () => {
  if (rafId !== null) cancelAnimationFrame(rafId);
  rafId = null;
  lastFrameAtMs = undefined;
};

const stopTouchInertia = () => {
  if (touchInertiaRafId !== null) cancelAnimationFrame(touchInertiaRafId);
  touchInertiaRafId = null;
};

const needsContinuousRaf = (): boolean => {
  if (!mounted || document.hidden || reducedMotion.value || disposed) {
    return false;
  }
  return (
    layoutEngine.isActive || (isPlaying.value && clockBus.subscriberCount > 0)
  );
};

/**
 * 计算下一次歌词行/间奏/收尾切换时间点，用于空闲停掉 rAF 时精准唤醒。
 */
const findNextBoundaryMs = (nowSongMs: number): number | null => {
  let nextMs = Number.POSITIVE_INFINITY;
  const lines = lyricStore.preferredLyrics;
  for (let i = 0; i < lines.length; i++) {
    const start = lines[i].startTime;
    if (start > nowSongMs && start < nextMs) {
      nextMs = start;
      break;
    }
  }
  for (const it of interludes.value) {
    if (it.startMs > nowSongMs && it.startMs < nextMs) nextMs = it.startMs;
    if (it.endMs > nowSongMs && it.endMs < nextMs) nextMs = it.endMs;
  }
  if (outroSpec.value && outroSpec.value.startTimeMs > nowSongMs) {
    nextMs = Math.min(nextMs, outroSpec.value.startTimeMs);
  }
  return Number.isFinite(nextMs) ? nextMs : null;
};

const scheduleBoundaryWake = (forceReschedule = false) => {
  if (!mounted || document.hidden || disposed || !isPlaying.value) {
    clearBoundaryTimer();
    return;
  }
  const nowPerfMs = performance.now();
  const nowSongMs = getSongTimeMs(nowPerfMs);
  const nextBoundary = findNextBoundaryMs(nowSongMs);
  const rate = Math.max(0.1, effectivePlaybackRate.value);
  const rawWaitMs =
    nextBoundary !== null
      ? (nextBoundary - nowSongMs) / rate + 4
      : BOUNDARY_MAX_WAIT_MS;
  const waitMs = Math.max(
    BOUNDARY_MIN_WAIT_MS,
    Math.min(BOUNDARY_MAX_WAIT_MS, Math.ceil(rawWaitMs)),
  );
  const nextDuePerfMs = nowPerfMs + waitMs;
  // 防止 300ms currentTime 轮询反复 clearTimeout 饿死边界定时器
  if (
    !forceReschedule &&
    boundaryTimer !== undefined &&
    boundaryDuePerfMs > nowPerfMs &&
    boundaryDuePerfMs <= nextDuePerfMs + 8
  ) {
    return;
  }
  clearBoundaryTimer();
  boundaryDuePerfMs = nextDuePerfMs;
  boundaryTimer = setTimeout(() => {
    boundaryTimer = undefined;
    boundaryDuePerfMs = 0;
    if (disposed || document.hidden || !isPlaying.value) return;
    const t = getSongTimeMs();
    updateActiveTrackers(t);
    if (clockBus.subscriberCount > 0) {
      clockBus.emit(t);
    }
    scheduleNextTick(true);
  }, waitMs);
};

const renderFrame = (now: number) => {
  rafId = null;
  if (disposed || document.hidden || reducedMotion.value) return;

  const hasCanvasSubscribers = isPlaying.value && clockBus.subscriberCount > 0;
  const shouldStepSpring = layoutEngine.isActive;

  if (!hasCanvasSubscribers && !shouldStepSpring) {
    lastFrameAtMs = now;
    scheduleNextTick();
    return;
  }

  // 时钟广播与弹簧滚动统一受 frameLimiter 限频，彻底杜绝弹簧绕过用户设置的 FPS 上限
  if (!frameLimiter.shouldDraw(now)) {
    scheduleNextTick();
    return;
  }

  const dtSec = Math.max(0, (now - (lastFrameAtMs ?? now)) / 1000);
  lastFrameAtMs = now;

  renderPerfMonitor.measure("mp-lyric", "主播放器歌词时钟与滚动", "lyric", () => {
    if (hasCanvasSubscribers) {
      const nextTimeMs = getSongTimeMs(now);
      clockBus.emit(nextTimeMs);
      updateActiveTrackers(nextTimeMs);
    } else if (isPlaying.value) {
      updateActiveTrackers(getSongTimeMs(now));
    }
    if (shouldStepSpring) {
      layoutEngine.step(dtSec);
      applyRowStyles();
    }
  });

  scheduleNextTick();
};

const scheduleNextTick = (forceReschedule = false) => {
  if (!mounted || document.hidden || disposed) {
    stopFrameLoop();
    clearBoundaryTimer();
    return;
  }
  if (needsContinuousRaf()) {
    clearBoundaryTimer();
    if (rafId === null) {
      lastFrameAtMs ??= performance.now();
      rafId = requestAnimationFrame(renderFrame);
    }
    return;
  }
  stopFrameLoop();
  if (isPlaying.value) {
    scheduleBoundaryWake(forceReschedule);
  } else {
    clearBoundaryTimer();
  }
};

const syncTimeAnchor = (timeMs = readAudioTimeMs(), forceHard = false) => {
  const now = performance.now();
  const predicted = getSongTimeMs(now);
  const drift = timeMs - predicted;

  if (!forceHard && isPlaying.value && Math.abs(drift) < DRIFT_HARD_SYNC_MS) {
    // 播放中的微小轮询漂移温和吸收，不重置 WAAPI 避免逐字回拉抖动，但仍推进当前行追踪
    anchorTimeMs = predicted + drift * DRIFT_SOFT_ABSORB_FACTOR;
    anchorPerfMs = now;
    updateActiveTrackers(anchorTimeMs);
    return;
  }

  anchorTimeMs = timeMs;
  anchorPerfMs = now;
  seekRevision.value += 1;
  clockBus.emit(anchorTimeMs);
  updateActiveTrackers(anchorTimeMs);
};

const resetUserScroll = () => {
  userScroll.value = false;
  userScrollOffset = 0;
  stopTouchInertia();
  clearTimeout(scrollTimeout);
  scrollTimeout = undefined;
};

const handleLineSeek = (startTimeMs: number) => {
  resetUserScroll();
  void playbackCommands.seekSeconds(startTimeMs / 1000);
};

const refreshLayout = (force = false) => {
  if (disposed || !mounted) return;
  inheritedFont.value = containerRef.value
    ? getComputedStyle(containerRef.value)
        .fontFamily.split(",")[0]
        .trim()
        .replace(/^["']|["']$/g, "")
    : "sans-serif";
  void nextTick(() => {
    if (disposed || !mounted) return;
    measureAllRows();
    layoutRevision.value += 1;
    runLayoutCalc(force);
  });
};

const handleVisibilityChange = () => {
  stopFrameLoop();
  clearBoundaryTimer();
  stopTouchInertia();
  syncTimeAnchor(readAudioTimeMs(), true);
  if (!document.hidden) {
    frameLimiter.reset();
    runLayoutCalc(true);
    scheduleNextTick();
  }
};

const handleMotionChange = () => {
  reducedMotion.value = motionPreference.matches;
  stopFrameLoop();
  clearBoundaryTimer();
  syncTimeAnchor(readAudioTimeMs(), true);
  runLayoutCalc(true);
  scheduleNextTick();
};

watch(
  () => lyricStore.setting.fps,
  (fps) => {
    frameLimiter.setTargetFps(fps);
  },
);

watch([interludes, outroSpec], () => {
  updateActiveTrackers(getSongTimeMs());
});

watch(
  [currentIndex, activeInterlude],
  () => {
    if (!mounted || disposed) return;
    runLayoutCalc(false);
  },
  { flush: "post" },
);

watch(effectivePlaybackRate, () => {
  syncTimeAnchor(readAudioTimeMs(), true);
  scheduleNextTick(true);
});

watch(
  currentTime,
  (time) => {
    syncTimeAnchor(secondsToMs(time), false);
    scheduleNextTick(false);
  },
  { immediate: true },
);

watch(
  isPlaying,
  (playing) => {
    syncTimeAnchor(readAudioTimeMs(), true);
    if (playing) frameLimiter.reset();
    scheduleNextTick(true);
  },
  { immediate: true },
);

watch(
  () => lyricStore.preferredLyrics,
  () => {
    resetUserScroll();
    syncTimeAnchor(readAudioTimeMs(), true);
    refreshLayout(true);
  },
  { flush: "post" },
);

watch(
  () => displayLyrics.value.length,
  () => {
    refreshLayout(true);
  },
  { flush: "post" },
);

watch(
  () => [
    lyricStore.setting.style,
    lyricStore.effectiveSecondaryLyricMode,
    lyricStore.setting.showTime,
    lyricStore.setting.pureLyricMode,
    lyricStore.setting.lyricFontSize,
    lyricStore.setting.lyricFont,
    lyricStore.setting.lyricFontWeight,
  ],
  () => refreshLayout(true),
  { flush: "post" },
);

watch(
  () => [lyricStore.setting.alignPosition, lyricStore.setting.alignAnchor],
  () => runLayoutCalc(false),
  { flush: "post" },
);

const handleFontsLoaded = () => refreshLayout(true);

onMounted(() => {
  mounted = true;
  resizeObserver = new ResizeObserver((entries) => {
    const rect = entries[0]?.contentRect;
    if (!rect) return;
    const widthChanged = Math.abs(rect.width - lastViewportWidth) > 0.5;
    const heightChanged = Math.abs(rect.height - lastViewportHeight) > 0.5;
    if (!widthChanged && !heightChanged) return;
    lastViewportHeight = rect.height;
    if (widthChanged) {
      lastViewportWidth = rect.width;
      measureAllRows();
      layoutRevision.value += 1;
      runLayoutCalc(true);
    } else {
      runLayoutCalc(true);
    }
  });
  if (viewportRef.value) resizeObserver.observe(viewportRef.value);
  document.addEventListener("visibilitychange", handleVisibilityChange);
  motionPreference.addEventListener("change", handleMotionChange);
  document.fonts?.addEventListener("loadingdone", handleFontsLoaded);
  void document.fonts?.ready.then(handleFontsLoaded);
  syncTimeAnchor(readAudioTimeMs(), true);
  refreshLayout(true);
});

onBeforeUnmount(() => {
  disposed = true;
  mounted = false;
  stopFrameLoop();
  clearBoundaryTimer();
  stopTouchInertia();
  resizeObserver?.disconnect();
  clearTimeout(scrollTimeout);
  layoutEngine.reset();
  document.removeEventListener("visibilitychange", handleVisibilityChange);
  motionPreference.removeEventListener("change", handleMotionChange);
  document.fonts?.removeEventListener("loadingdone", handleFontsLoaded);
});

const handleMouseEnter = () => {
  cursorIn.value = true;
};

const handleMouseLeave = () => {
  cursorIn.value = false;
  if (userScroll.value) {
    resetUserScroll();
    runLayoutCalc(false);
  }
};

const scheduleUserScrollReset = () => {
  clearTimeout(scrollTimeout);
  scrollTimeout = setTimeout(() => {
    resetUserScroll();
    runLayoutCalc(false);
  }, USER_SCROLL_RESET_MS);
};

const handleWheel = (evt: WheelEvent) => {
  if (displayLyrics.value.length === 0) return;
  evt.preventDefault();
  stopTouchInertia();
  if (!userScroll.value) {
    userScroll.value = true;
  }
  const delta =
    evt.deltaMode === evt.DOM_DELTA_PIXEL ? evt.deltaY : evt.deltaY * 50;
  userScrollOffset = layoutEngine.clampScrollOffset(userScrollOffset + delta);
  runLayoutCalc(evt.deltaMode === evt.DOM_DELTA_PIXEL);
  scheduleUserScrollReset();
};

let touchStartY = 0;
let touchStartOffset = 0;
let touchLastY = 0;
let touchLastTime = 0;
let touchVelocity = 0;

const handleTouchStart = (evt: TouchEvent) => {
  if (displayLyrics.value.length === 0 || evt.touches.length === 0) return;
  stopTouchInertia();
  userScroll.value = true;
  touchStartY = evt.touches[0].screenY;
  touchLastY = touchStartY;
  touchStartOffset = userScrollOffset;
  touchLastTime = performance.now();
  touchVelocity = 0;
  scheduleUserScrollReset();
};

const handleTouchMove = (evt: TouchEvent) => {
  if (displayLyrics.value.length === 0 || evt.touches.length === 0) return;
  evt.preventDefault();
  const y = evt.touches[0].screenY;
  const now = performance.now();
  const dt = Math.max(1, now - touchLastTime);
  touchVelocity = ((touchLastY - y) / dt) * 1000;
  touchLastY = y;
  touchLastTime = now;
  userScrollOffset = layoutEngine.clampScrollOffset(
    touchStartOffset + (touchStartY - y),
  );
  runLayoutCalc(true);
  scheduleUserScrollReset();
};

const handleTouchEnd = () => {
  if (!userScroll.value) return;
  scheduleUserScrollReset();
  let lastTime = performance.now();
  let speed = touchVelocity;
  if (Math.abs(speed) < 30) return;
  const stepInertia = (now: number) => {
    if (!userScroll.value || disposed) {
      touchInertiaRafId = null;
      return;
    }
    const dt = Math.min(0.05, Math.max(0, (now - lastTime) / 1000));
    lastTime = now;
    const next = layoutEngine.clampScrollOffset(userScrollOffset + speed * dt);
    const hitEdge = Math.abs(next - userScrollOffset) < 0.05;
    userScrollOffset = next;
    runLayoutCalc(true);
    speed *= Math.pow(0.06, dt);
    if (!hitEdge && Math.abs(speed) > 20) {
      touchInertiaRafId = requestAnimationFrame(stepInertia);
    } else {
      touchInertiaRafId = null;
    }
  };
  touchInertiaRafId = requestAnimationFrame(stepInertia);
};
</script>

<style scoped lang="scss">
.lyric-container {
  position: relative;
  width: 100%;
  height: 100%;
  overflow: hidden;
  mask-image: linear-gradient(
    to bottom,
    transparent 0px,
    #000 24px,
    #000 calc(100% - 24px),
    transparent 100%
  );
  -webkit-mask-image: linear-gradient(
    to bottom,
    transparent 0px,
    #000 24px,
    #000 calc(100% - 24px),
    transparent 100%
  );

  .lyric-viewport {
    position: relative;
    width: 100%;
    height: 100%;
    overflow: hidden;
    touch-action: none;
  }

  .lyric-interlude-layer {
    position: absolute;
    top: 0;
    left: 0;
    width: 100%;
    box-sizing: border-box;
    pointer-events: none;
    will-change: transform;
  }

  &.pure {
    text-align: center;

    .lyric-interlude {
      justify-content: center;
    }

    .lyric-item {
      transform-origin: center;
    }
  }

  .lyric-item {
    position: absolute;
    top: 0;
    left: 0;
    box-sizing: border-box;
    width: 100%;
    padding: 16px var(--lyric-effect-padding-inline, 20px);
    border-radius: var(--radius-control);
    font-weight: inherit;
    opacity: 0.42;
    transform-origin: left;
    backface-visibility: hidden;
    contain: layout style;
    will-change: transform, opacity;
    transition: opacity 0.3s ease-out, background-color 0.2s ease-out;
    cursor: pointer;
    line-height: 1.45;
    overflow-wrap: break-word;
    word-break: normal;

    &.passed {
      opacity: 0.24;
    }

    &.active {
      opacity: 1;
    }

    &:focus-visible {
      outline: 2px solid var(--text-accent);
      outline-offset: -2px;
    }

    &:hover {
      background-color: #ffffff4f;
      opacity: 0.85;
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

  &.user-scroll .lyric-item {
    opacity: 0.85;
  }

  .lyric-text {
    display: inline-block;
    max-width: 100%;
    transition: color 0.2s ease;
    white-space: normal;
    overflow-wrap: break-word;
    word-break: normal;
  }

  .lyric-secondary {
    display: block;
    max-width: 100%;
    margin-top: 0.38em;
    font-size: max(calc(1em - 1px), 11px);
    font-weight: inherit;
    line-height: 1.45;
    white-space: normal;
    overflow-wrap: break-word;
    word-break: normal;
  }

  .lyric-secondary-text {
    display: inline-block;
    opacity: 0.55;
    transition: opacity 0.3s ease-out, color 0.2s ease;
  }

  .lyric-item.active .lyric-secondary-text {
    opacity: 0.88;
  }

  &.pure .lyric-secondary {
    margin-inline: auto;
  }

  &.show-time .lyric-text,
  &.show-time .lyric-secondary {
    max-width: calc(100% - 96px);
  }

  &.effect-mode .lyric-item {
    opacity: 0.65;
  }

  &.effect-mode .lyric-item.active {
    opacity: 1;
  }

  .effect-text {
    display: block;
  }

  &.pure .effect-text {
    margin-inline: auto;
  }
}

@media (prefers-reduced-motion: reduce) {
  .lyric-container .lyric-item,
  .lyric-container .lyric-secondary-text {
    transition: none;
  }
}
</style>
