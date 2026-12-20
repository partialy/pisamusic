<template>
  <span
    ref="rootRef"
    class="default-am-line"
    :class="{ 'is-active': active, 'is-centered': centered }"
    :style="rootStyle"
  >
    <span
      ref="wordHostRef"
      class="am-word-host"
      :class="{ 'is-hidden': !showAnimatedDom }"
      aria-hidden="true"
    />
    <span :class="{ 'accessible-text': showAnimatedDom }">{{ text }}</span>
  </span>
</template>

<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, ref, watch } from "vue";
import type { LyricLine } from "@/utils/common/LyricParser";
import { getLyricLineText } from "@/utils/lyricLine";
import type { EffectFont } from "@/lyricStyles/lyricStyleEffects";
import type { DefaultLyricStyleConfig } from "@/lyricStyles/defaultLyricDrawing";
import {
  createLineWordController,
  type LineWordController,
} from "@/lyricStyles/amDefaultWordEngine";

const props = defineProps<{
  line: LyricLine;
  endTimeMs: number;
  active: boolean;
  prewarm: boolean;
  playing: boolean;
  playbackRate: number;
  seekRevision: number;
  getCurrentTimeMs: () => number;
  config: DefaultLyricStyleConfig;
  font: EffectFont;
  centered: boolean;
  layoutRevision: number;
  reducedMotion: boolean;
}>();

const rootRef = ref<HTMLElement>();
const wordHostRef = ref<HTMLElement>();
const controllerReady = ref(false);
const text = computed(() => getLyricLineText(props.line));

const showAnimatedDom = computed(
  () => props.active && !props.reducedMotion && controllerReady.value,
);

const rootStyle = computed(() => ({
  color: props.active ? props.config.highlightColor : props.config.textColor,
  textAlign: props.centered ? ("center" as const) : ("left" as const),
  textShadow: props.font.shadowEnabled ? "0 2px 10px rgba(0, 0, 0, 0.18)" : "none",
}));

let controller: LineWordController | null = null;
let releaseTimer: ReturnType<typeof setTimeout> | undefined;
let measureObserver: ResizeObserver | undefined;
let disposed = false;

const stopMeasureObserver = () => {
  measureObserver?.disconnect();
  measureObserver = undefined;
};

const scheduleMeasureRetry = () => {
  if (disposed || measureObserver || !rootRef.value || typeof ResizeObserver === "undefined") {
    return;
  }
  measureObserver = new ResizeObserver(() => {
    if (disposed) {
      stopMeasureObserver();
      return;
    }
    if ((rootRef.value?.clientWidth ?? 0) > 0 && (props.active || props.prewarm)) {
      stopMeasureObserver();
      buildControllerIfNeeded();
    }
  });
  measureObserver.observe(rootRef.value);
};

const clearReleaseTimer = () => {
  if (releaseTimer !== undefined) {
    clearTimeout(releaseTimer);
    releaseTimer = undefined;
  }
};

const disposeController = () => {
  clearReleaseTimer();
  controller?.dispose();
  controller = null;
  controllerReady.value = false;
  if (wordHostRef.value) {
    wordHostRef.value.textContent = "";
  }
};

const buildControllerIfNeeded = () => {
  if (disposed || props.reducedMotion || (!props.active && !props.prewarm)) {
    return false;
  }
  const host = wordHostRef.value;
  if (!host || props.line.words.length === 0) return false;
  // 若元素被隐藏（视口裁剪导致宽度为 0），等 ResizeObserver 通知可见后再测量
  const rootWidth = rootRef.value?.clientWidth ?? 0;
  if (rootWidth <= 0) {
    scheduleMeasureRetry();
    return false;
  }
  stopMeasureObserver();

  disposeController();
  let next: LineWordController;
  // 同步进入测量态避免 display: none 导致词宽全部为 0，零闪烁零延迟
  const wasHidden = host.classList.contains("is-hidden");
  host.classList.remove("is-hidden");
  host.classList.add("is-measuring");
  try {
    next = createLineWordController(host, {
      words: props.line.words,
      lineStartMs: props.line.startTime,
      lineEndMs: Math.max(props.endTimeMs, props.line.endTime || props.line.startTime),
      textColor: props.config.textColor,
      highlightColor: props.config.highlightColor,
      shadowEnabled: props.font.shadowEnabled,
    });
  } finally {
    host.classList.remove("is-measuring");
    if (wasHidden) {
      host.classList.add("is-hidden");
    }
  }
  if (!next.ready) {
    next.dispose();
    controllerReady.value = false;
    return false;
  }
  controller = next;
  controllerReady.value = true;
  if (props.active) {
    controller.enable(props.getCurrentTimeMs(), props.playing, props.playbackRate);
  }
  return true;
};

const syncActiveState = () => {
  if (disposed) return;
  if (props.reducedMotion) {
    disposeController();
    return;
  }
  if (props.active) {
    clearReleaseTimer();
    if (!controller || !controller.ready) {
      buildControllerIfNeeded();
    } else {
      controller.enable(props.getCurrentTimeMs(), props.playing, props.playbackRate);
    }
    return;
  }
  if (props.prewarm) {
    clearReleaseTimer();
    if (!controller || !controller.ready) {
      buildControllerIfNeeded();
    }
    return;
  }
  if (controller) {
    controller.disable(props.getCurrentTimeMs(), props.playbackRate);
    clearReleaseTimer();
    // 等待上浮回落过渡结束后再释放 DOM / WAAPI 资源
    releaseTimer = setTimeout(() => {
      releaseTimer = undefined;
      if (!disposed && !props.active && !props.prewarm) {
        disposeController();
      }
    }, 650);
  }
};

watch(() => [props.active, props.prewarm, props.reducedMotion], syncActiveState, {
  flush: "post",
});

watch(
  () => [
    props.line,
    props.endTimeMs,
    props.config.textColor,
    props.config.highlightColor,
    props.font.fontFamily,
    props.font.fontSize,
    props.font.fontWeight,
    props.font.shadowEnabled,
    props.layoutRevision,
  ],
  () => {
    if (props.active || props.prewarm) {
      buildControllerIfNeeded();
    } else if (controller) {
      disposeController();
    }
  },
  { flush: "post" },
);

watch(
  () => props.playing,
  (playing) => {
    controller?.setPlaying(playing, props.getCurrentTimeMs(), props.playbackRate);
  },
  { flush: "post" },
);

watch(
  () => props.playbackRate,
  (rate) => {
    controller?.setPlaybackRate(rate);
  },
  { flush: "post" },
);

watch(
  () => props.seekRevision,
  () => {
    if (props.active && controller) {
      controller.syncTime(props.getCurrentTimeMs(), props.playing, props.playbackRate);
    }
  },
  { flush: "post" },
);

onMounted(() => {
  if (props.active || props.prewarm) {
    buildControllerIfNeeded();
  }
});

onBeforeUnmount(() => {
  disposed = true;
  stopMeasureObserver();
  disposeController();
});
</script>

<style scoped lang="scss">
.default-am-line {
  display: block;
  position: relative;
  width: 100%;
  line-height: 1.45;
  white-space: normal;
  overflow-wrap: break-word;
  word-break: normal;
}

.am-word-host {
  display: inline;
  white-space: normal;
  overflow-wrap: break-word;
  word-break: normal;

  &.is-hidden {
    display: none;
  }

  &.is-measuring {
    display: block;
    position: absolute;
    left: 0;
    top: 0;
    width: 100%;
    visibility: hidden;
    pointer-events: none;
  }
}

:deep(.am-word-group) {
  display: inline-block;
  white-space: nowrap;
}

:deep(.am-word) {
  display: inline-block;
  white-space: pre;
  will-change: transform, mask-position;
}

:deep(.am-word-emphasize:not(.am-word-dual)) {
  padding: 0.5em;
  margin: -0.5em;

  > span {
    display: inline-block;
    padding: 0.5em;
    margin: -0.5em;
  }
}

:deep(.am-word-dual) {
  position: relative;

  &.am-word-emphasize {
    .am-word-base,
    .am-word-lit {
      padding: 0.5em;
      margin: -0.5em;

      > span {
        display: inline-block;
        padding: 0.5em;
        margin: -0.5em;
      }
    }
  }
}

:deep(.am-word-base) {
  display: inline-block;
}

:deep(.am-word-lit) {
  position: absolute;
  inset: 0;
  display: inline-block;
  pointer-events: none;
  will-change: mask-position;
}

.accessible-text {
  position: absolute;
  width: 1px;
  height: 1px;
  padding: 0;
  margin: -1px;
  overflow: hidden;
  clip: rect(0, 0, 0, 0);
  white-space: nowrap;
  border: 0;
}
</style>
