<template>
  <div class="fm-radio-stage" :class="{ 'fader-dragging': faderActive }">
    <canvas
      ref="canvasRef"
      class="fm-radio-canvas"
      @pointerdown="handlePointerDown"
      @pointermove="handlePointerMove"
      @pointerup="handlePointerUp"
      @pointercancel="handlePointerUp"
      @wheel="handleWheel"
    />

    <!-- K source scene/station selector overlay anchored on glass pill -->
    <n-popselect
      v-if="fmStore.activeSource === 'K'"
      :value="kSelectedValue"
      :options="kDropdownOptions"
      trigger="click"
      to="body"
      scrollable
      @update:value="handleKDropdownSelect"
    >
      <button
        type="button"
        class="radio-dropdown-anchor k-anchor"
        aria-label="选择场景或频道"
      />
    </n-popselect>

    <!-- Q source similar seed selector overlay anchored on seed pill -->
    <n-popselect
      v-if="fmStore.activeSource === 'Q' && qDropdownOptions.length > 0"
      :value="fmStore.qSelectedSeedId"
      :options="qDropdownOptions"
      trigger="click"
      to="body"
      scrollable
      @update:value="handleQDropdownSelect"
    >
      <button
        type="button"
        class="radio-dropdown-anchor q-anchor"
        aria-label="选择相似种子"
      />
    </n-popselect>
  </div>
</template>

<script setup lang="ts">
import {
  computed,
  onActivated,
  onBeforeUnmount,
  onDeactivated,
  onMounted,
  ref,
  watch,
} from "vue";
import { NPopselect, type SelectGroupOption, type SelectOption } from "naive-ui";
import { useAudioStore } from "@/store/audio";
import { useFmStore, Y_SCENE_ITEMS } from "@/store/fm";
import { useThemeStore } from "@/store/theme";
import type { WyFmMoodKey } from "@/types/fm";
import { FmRadioFaderAudio } from "./fmRadioFaderAudio";
import {
  clampVolume,
  RADIO_LOGICAL_HEIGHT,
  RADIO_LOGICAL_WIDTH,
  stepVolumeByWheel,
  VOLUME_MAX,
  volumeFromLogicalX,
} from "./fmRadioFaderMath";
import {
  renderDesktopFmRadio,
  type RadioHitRegion,
} from "./fmRadioRenderer";

const fmStore = useFmStore();
const audioStore = useAudioStore();
const themeStore = useThemeStore();

const canvasRef = ref<HTMLCanvasElement | null>(null);
const faderActive = ref(false);

const faderAudio = new FmRadioFaderAudio();
const coverCache = new Map<string, HTMLImageElement>();

let hitRegions: RadioHitRegion[] = [];
let faderDragId: number | null = null;
let pressKey: string | null = null;
let discAngle = 0;
let shimmerHeadDeg = -90;
let needleFreq = fmStore.targetFreq;
let volumeHighlightSec = 0;
let rafId: number | null = null;
let lastFrameTs = 0;
let isActiveView = true;
let isPageHidden = typeof document !== "undefined" ? document.hidden : false;
let prefersReducedMotion =
  typeof window !== "undefined" &&
  window.matchMedia?.("(prefers-reduced-motion: reduce)").matches;

const isDark = computed(() => themeStore.runtimeProfile.surfaceScheme === "dark");

const currentVolumeInt = computed(() => clampVolume(audioStore.volume * VOLUME_MAX));

const kSelectedValue = computed(() => {
  if (fmStore.kActiveStation) return `station:${fmStore.kActiveStation.fmId}`;
  return `scene:${fmStore.kSelectedSceneTagId}`;
});

const kDropdownOptions = computed<Array<SelectOption | SelectGroupOption>>(() => {
  const groups: Array<SelectOption | SelectGroupOption> = [
    {
      type: "group",
      label: "场景波段",
      key: "group-scenes",
      children: fmStore.kScenes.map((sc) => ({
        label: `${sc.name} (${sc.freqMHz.toFixed(1)} MHz)`,
        value: `scene:${sc.tagId}`,
      })),
    },
  ];
  if (fmStore.kCatalog.recommended.length) {
    groups.push({
      type: "group",
      label: "精选频道",
      key: "group-stations",
      children: fmStore.kCatalog.recommended.slice(0, 12).map((st) => ({
        label: st.name,
        value: `station:${st.fmId}`,
      })),
    });
  }
  return groups;
});

const qDropdownOptions = computed<SelectOption[]>(() =>
  fmStore.qGuessSeeds.map((seed) => ({
    label: `相似 · ${seed.singer}（${seed.name}）`,
    value: seed.id,
  })),
);

const kDropdownLabel = computed(() => {
  if (fmStore.kActiveStation) return fmStore.kActiveStation.name;
  const sc = fmStore.kScenes.find((item) => item.tagId === fmStore.kSelectedSceneTagId);
  return sc?.name || "场景波段";
});

const qDropdownLabel = computed(() => {
  const seed =
    fmStore.qGuessSeeds.find((item) => item.id === fmStore.qSelectedSeedId) ||
    fmStore.qSimilarBundle?.seedSong;
  if (!seed) return "选择相似种子";
  return `相似 · ${seed.singer}（${seed.name}）`;
});

const trackSubtitle = computed(() => {
  const track = fmStore.displayTrack;
  const artist = track?.singer || "";
  if (fmStore.activeSource === "Y" && fmStore.yScene === "BPM") {
    return artist ? `${artist} · 跑步 ${fmStore.yBpm} BPM` : `跑步 ${fmStore.yBpm} BPM`;
  }
  if (fmStore.activeSource === "Y" && fmStore.yScene) {
    const matched = Y_SCENE_ITEMS.find((item) => item.key === fmStore.yScene);
    const label = matched?.title || fmStore.yScene;
    return artist ? `${artist} · ${label}` : label;
  }
  return artist || "选择频道或场景开始收听";
});

function getCoverImage(url: string | undefined): HTMLImageElement | null {
  if (!url) return null;
  const cached = coverCache.get(url);
  if (cached) return cached;
  const img = new Image();
  img.crossOrigin = "anonymous";
  img.onload = () => {
    drawOnce();
  };
  img.src = url;
  coverCache.set(url, img);
  return img;
}

function needsContinuousAnimation(): boolean {
  if (!isActiveView || isPageHidden) return false;
  if (prefersReducedMotion) return false;
  const animating =
    fmStore.isFmPlaying ||
    audioStore.loading ||
    fmStore.isFetchingNext ||
    Math.abs(needleFreq - fmStore.targetFreq) > 0.02 ||
    volumeHighlightSec > 0 ||
    fmStore.activeSource === "Q";
  return animating;
}

function drawOnce(dt = 0, nowMs = performance.now()): void {
  const canvas = canvasRef.value;
  if (!canvas) return;
  const ctx = canvas.getContext("2d");
  if (!ctx) return;

  const dpr = Math.max(1, Math.min(window.devicePixelRatio || 1, 3));
  const targetW = Math.round(RADIO_LOGICAL_WIDTH * dpr);
  const targetH = Math.round(RADIO_LOGICAL_HEIGHT * dpr);
  if (canvas.width !== targetW || canvas.height !== targetH) {
    canvas.width = targetW;
    canvas.height = targetH;
  }

  if (!prefersReducedMotion) {
    if (fmStore.isFmPlaying && !fmStore.isFetchingNext && !audioStore.loading) {
      discAngle = (discAngle + dt * 0.42) % (Math.PI * 2);
    }
    if (audioStore.loading || fmStore.isFetchingNext) {
      shimmerHeadDeg = (shimmerHeadDeg + (360 / 1.02) * dt) % 360;
    }
    needleFreq += (fmStore.targetFreq - needleFreq) * Math.min(1, dt * 8);
  } else {
    needleFreq = fmStore.targetFreq;
  }

  if (volumeHighlightSec > 0) {
    volumeHighlightSec = Math.max(0, volumeHighlightSec - dt);
  }

  const track = fmStore.displayTrack;
  hitRegions = renderDesktopFmRadio(ctx, dpr, {
    source: fmStore.activeSource,
    dark: isDark.value,
    isPlaying: fmStore.isFmPlaying,
    isBuffering: audioStore.loading,
    isFetching: fmStore.isFetchingNext,
    songProgress: fmStore.songProgress,
    shimmerHeadDeg,
    discAngle,
    needleFreq,
    volume: currentVolumeInt.value,
    volumeHighlightSec,
    faderActive: faderActive.value,
    pressKey,
    trackTitle: track?.name || "点击播放开启 FM 电台",
    trackSubtitle: trackSubtitle.value,
    coverImage: getCoverImage(track?.cover),
    yMode: fmStore.yMode,
    yHasScene: Boolean(fmStore.yScene),
    kDropdownLabel: kDropdownLabel.value,
    qDropdownLabel: qDropdownLabel.value,
    nowMs,
  });
}

function stopLoop(): void {
  if (rafId !== null) {
    cancelAnimationFrame(rafId);
    rafId = null;
  }
}

function scheduleLoop(): void {
  if (!isActiveView || isPageHidden) {
    stopLoop();
    return;
  }
  drawOnce(0, performance.now());
  if (!needsContinuousAnimation()) {
    stopLoop();
    return;
  }
  if (rafId !== null) return;
  lastFrameTs = performance.now();
  const tick = (now: number) => {
    const dt = Math.min(0.05, Math.max(0, (now - lastFrameTs) / 1000));
    lastFrameTs = now;
    drawOnce(dt, now);
    if (needsContinuousAnimation()) {
      rafId = requestAnimationFrame(tick);
    } else {
      rafId = null;
    }
  };
  rafId = requestAnimationFrame(tick);
}

function applyVolumeInt(nextVol: number): void {
  const prev = currentVolumeInt.value;
  const clamped = clampVolume(nextVol);
  volumeHighlightSec = 1.6;
  if (clamped === prev) {
    if (nextVol < 0 || nextVol > VOLUME_MAX) {
      faderAudio.playDetent("limit");
    }
    scheduleLoop();
    return;
  }
  faderAudio.playDetent(clamped > prev ? "up" : "down");
  audioStore.setVolume(clamped / VOLUME_MAX);
  scheduleLoop();
}

function getLogicalPoint(e: PointerEvent | WheelEvent): { x: number; y: number } {
  const canvas = canvasRef.value;
  if (!canvas) return { x: 0, y: 0 };
  const rect = canvas.getBoundingClientRect();
  return {
    x: (e.clientX - rect.left) * (RADIO_LOGICAL_WIDTH / rect.width),
    y: (e.clientY - rect.top) * (RADIO_LOGICAL_HEIGHT / rect.height),
  };
}

function handlePointerDown(e: PointerEvent): void {
  faderAudio.ensureContext();
  const pt = getLogicalPoint(e);
  const hit = hitRegions.find(
    (r) => pt.x >= r.x && pt.x <= r.x + r.w && pt.y >= r.y && pt.y <= r.y + r.h,
  );
  if (!hit) return;

  if (hit.id === "volume_fader") {
    canvasRef.value?.setPointerCapture(e.pointerId);
    faderDragId = e.pointerId;
    faderActive.value = true;
    applyVolumeInt(volumeFromLogicalX(pt.x));
    return;
  }

  pressKey = hit.id;
  drawOnce();
  void handleAction(hit.id);
}

function handlePointerMove(e: PointerEvent): void {
  if (faderDragId === null || e.pointerId !== faderDragId) return;
  const pt = getLogicalPoint(e);
  applyVolumeInt(volumeFromLogicalX(pt.x));
}

function handlePointerUp(e: PointerEvent): void {
  if (pressKey !== null) {
    pressKey = null;
    drawOnce();
  }
  if (faderDragId !== null && e.pointerId === faderDragId) {
    faderDragId = null;
    faderActive.value = false;
    drawOnce();
  }
}

function handleWheel(e: WheelEvent): void {
  const pt = getLogicalPoint(e);
  const hit = hitRegions.find(
    (r) =>
      r.id === "volume_fader" &&
      pt.x >= r.x &&
      pt.x <= r.x + r.w &&
      pt.y >= r.y &&
      pt.y <= r.y + r.h,
  );
  if (!hit) return;
  e.preventDefault();
  faderAudio.ensureContext();
  applyVolumeInt(stepVolumeByWheel(currentVolumeInt.value, e.deltaY));
}

async function handleAction(id: string): Promise<void> {
  if (id === "play") {
    await fmStore.togglePlay();
  } else if (id === "next") {
    await fmStore.nextTrack("next");
  } else if (id === "skip") {
    await fmStore.nextTrack("skip");
  } else if (id === "prev") {
    await fmStore.prevTrack();
  } else if (id === "q_cycle") {
    await fmStore.cycleQqSeed();
  } else if (id.startsWith("y_mode_")) {
    const mode = id.replace("y_mode_", "") as WyFmMoodKey;
    await fmStore.startWyMood(mode);
  }
}

function handleKDropdownSelect(val: string): void {
  if (val.startsWith("scene:")) {
    const tagId = Number(val.replace("scene:", ""));
    const scene = fmStore.kScenes.find((s) => s.tagId === tagId);
    if (scene) void fmStore.startKgScene(scene);
  } else if (val.startsWith("station:")) {
    const fmId = val.replace("station:", "");
    const station =
      fmStore.kCatalog.recommended.find((s) => s.fmId === fmId) ||
      fmStore.kCatalog.categories
        .flatMap((c) => c.stations)
        .find((s) => s.fmId === fmId);
    if (station) void fmStore.startKgStation(station);
  }
}

function handleQDropdownSelect(seedId: string): void {
  const seed = fmStore.qGuessSeeds.find((s) => s.id === seedId);
  if (seed) void fmStore.loadQqSimilarForSeed(seed, true);
}

function handleVisibilityChange(): void {
  isPageHidden = document.hidden;
  if (isPageHidden) {
    stopLoop();
  } else {
    scheduleLoop();
  }
}

function handleGlobalPointerUp(): void {
  if (pressKey !== null) {
    pressKey = null;
    drawOnce();
  }
}

watch(
  () => fmStore.faderSoundEnabled,
  (enabled) => {
    faderAudio.setEnabled(enabled);
  },
  { immediate: true },
);

watch(
  () => audioStore.volume,
  () => {
    volumeHighlightSec = Math.max(volumeHighlightSec, 1.0);
    scheduleLoop();
  },
);

watch(
  [
    () => fmStore.activeSource,
    () => isDark.value,
    () => fmStore.isFmPlaying,
    () => audioStore.loading,
    () => fmStore.isFetchingNext,
    () => fmStore.songProgress,
    () => fmStore.targetFreq,
    () => fmStore.displayTrack?.id,
    () => fmStore.yMode,
    () => fmStore.yScene,
    () => fmStore.kSelectedSceneTagId,
    () => fmStore.kActiveStation?.fmId,
    () => fmStore.qSelectedSeedId,
  ],
  () => {
    scheduleLoop();
  },
);

onMounted(() => {
  isActiveView = true;
  document.addEventListener("visibilitychange", handleVisibilityChange);
  window.addEventListener("pointerup", handleGlobalPointerUp);
  scheduleLoop();
});

onActivated(() => {
  isActiveView = true;
  scheduleLoop();
});

onDeactivated(() => {
  isActiveView = false;
  stopLoop();
});

onBeforeUnmount(() => {
  isActiveView = false;
  stopLoop();
  faderAudio.dispose();
  document.removeEventListener("visibilitychange", handleVisibilityChange);
  window.removeEventListener("pointerup", handleGlobalPointerUp);
});
</script>

<style scoped lang="scss">
.fm-radio-stage {
  width: 100%;
  max-width: 596px;
  position: relative;
  user-select: none;
}

.fm-radio-canvas {
  width: 100%;
  height: auto;
  display: block;
  cursor: pointer;
}

.fm-radio-stage.fader-dragging .fm-radio-canvas {
  cursor: ew-resize;
}

.radio-dropdown-anchor {
  position: absolute;
  z-index: 6;
  background: transparent;
  border: none;
  padding: 0;
  margin: 0;
  cursor: pointer;
  border-radius: 999px;
}

.k-anchor {
  left: 72.48%;
  top: 15.75%;
  width: 21.14%;
  height: 10.24%;
}

.q-anchor {
  left: 42.28%;
  top: 15.75%;
  width: 38.26%;
  height: 10.24%;
}
</style>
