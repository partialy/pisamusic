<template>
  <div class="bar-container" @pointermove="handleBarGlassPointerMove">
    <RefreshedBarGlassLayer v-if="themeStore.isRefreshedMode" />
    <RefreshedBarProgress
      v-if="themeStore.isRefreshedMode"
      :current-time="currentTime"
      :duration="duration"
      @seek="handleSeek"
    />
    <n-slider
      v-else
      class="slider"
      :class="{
        'is-colorful': themeStore.colorfulProgressBar,
        'is-paused': !isPlaying,
      }"
      :tooltip="false"
      :value="currentTime"
      :max="duration"
      :step="0.01"
      @update:value="handleSeek">
      <template #thumb>
        <n-image class="rail-img" preview-disabled :src="logo" style="width: 16px; height: 16px; border-radius: 50%" />
      </template>
    </n-slider>
    <div class="left">
      <div class="cover" @click="commonStore.openPlayer">
        <n-image
          preview-disabled
          :src="imgSrc"
          :fallback-src="defaultSongCover"
          alt="cover"
          class="cover-image" />
      </div>
      <div class="info">
        <div class="title">
          <SongTitle :name="currentSong?.name || '未知歌名'" :song="currentSong" />
        </div>
        <div class="singer-lyric">
          <span v-if="!barSetting.enabled || (!isPlaying && !barSetting.showWhenPaused)" class="singer">{{
            currentSong?.singer || "未知歌手"
          }}</span>
          <transition v-else name="fade" mode="out-in">
            <PlayerBarKaraokeLyric
              v-if="showKaraokeLyric"
              :key="currentLyricLine?.startTime"
              class="lyric text-line-1"
              :line="currentLyricLine"
              :current-time="currentTime"
              :playback-rate="effectivePlaybackRate"
              :style="barLyricStyle"
              :base-color="barTextColor"
              :active-color="barHighlightColor"
              :is-playing="isPlaying && !commonStore.showPlayer" />
            <span v-else :key="currentLyricText" class="lyric text-line-1" :style="barLyricStyle" :title="currentLyricText">{{
              currentLyricText
            }}</span>
          </transition>
          <!-- <span v-else class="lyric">{{ currentLyric }}</span> -->
        </div>
      </div>
    </div>
    <div class="middle">
      <n-button
        quaternary
        circle
        class="middle-action refreshed-glass-btn"
        title="收藏"
        :disabled="!canFavoriteCurrent"
        @click="collect.collectSong(currentSong || undefined)">
        <template #icon>
          <n-icon
            :component="CollectIcon"
            :color="collect.containsSong(currentSong || undefined) ? '#ff5d6c' : 'var(--text-secondary)'"
            size="24px" />
        </template>
      </n-button>
      <PlayControlBtn></PlayControlBtn>
      <PlayerMoreActionsPicker
        :can-download="canDownloadCurrent"
        placement="top"
        @download="songDownload.openDownloadDialog(currentSong || undefined)"
      >
        <template #default="{ active }">
          <n-button
            quaternary
            circle
            class="middle-action refreshed-glass-btn"
            :class="{ 'more-actions-active': active }"
            title="更多操作"
            aria-label="更多操作">
            <template #icon>
              <n-icon :component="EllipsisIcon" size="22px" />
            </template>
          </n-button>
        </template>
      </PlayerMoreActionsPicker>
    </div>
    <div class="right">
      <MusicQualityPicker
        :model-value="currentQualityKey"
        :options="qualityOptions"
        :loading="qualityLoading"
        :hint="qualityHint"
        :disabled="!qualityOptions.length"
        placement="top"
        @update:show="handleQualityPickerShow"
        @update:model-value="handleSwitchQuality"
        @login-required="openAccountLogin"
        @unlock-required="openQualityUnlockFeedback">
        <n-button
          quaternary
          class="quality-pill refreshed-glass-pill"
          :disabled="!qualityOptions.length"
          :title="currentQualityOption?.label || '音质'">
          {{ currentQualityOption?.shortLabel || "AUTO" }}
        </n-button>
      </MusicQualityPicker>
      <div class="time">
        {{ formatDuration(currentTime) }}/{{ formatDuration(duration) }}
      </div>
      <!-- 播放模式 -->
      <PlayModePicker
        v-model="repeatMode"
        placement="top"
        @select="handleToggleMode">
        <n-button quaternary circle class="refreshed-glass-btn">
          <template #icon>
            <n-icon :size="24" :component="playModeIcon"></n-icon>
          </template>
        </n-button>
      </PlayModePicker>
      <n-button quaternary title="桌面歌词" circle class="refreshed-glass-btn" @click="handleDesktopLyric">
        <template #icon>
          <n-icon
            :component="LyricIcon"
            :color="desktop ? 'var(--color-primary)' : 'var(--color-text-secondary)'"
            :size="24"></n-icon>
        </template>
      </n-button>
      <!-- 音量 -->
      <n-popover trigger="hover" style="padding: 0; border-radius: var(--radius-control)" arrow-point-to-center @wheel="handleWheel">
        <template #trigger>
          <n-button quaternary circle class="refreshed-glass-btn" @click="toggleMuted" @wheel="handleWheel">
            <n-icon :size="24" :component="volumeIcon" class="icon"></n-icon>
          </n-button>
        </template>
        <div style="width: 60px; height: 200px">
          <VolumePanel />
        </div>
      </n-popover>
      <!-- 播放列表 -->
      <div class="playlist-badge-wrapper">
        <n-button quaternary circle class="refreshed-glass-btn" @click="showSequence = true">
          <template #icon>
            <n-icon :component="PlayListIcon" :size="24"></n-icon>
          </template>
        </n-button>
        <span v-if="playlist.length > 0" class="playlist-count-badge">
          {{ playlist.length > 999 ? "999+" : playlist.length }}
        </span>
      </div>
      <n-drawer
        :style="{
          '--n-color': 'var(--surface-solid)',
          background: 'var(--surface-solid)',
          color: 'var(--text-primary)',
          borderLeft: '1px solid var(--border-subtle)',
          borderTopLeftRadius: 'var(--radius-control)',
          borderBottomLeftRadius: 'var(--radius-control)',
          overflow: 'hidden',
        }"
        v-model:show="showSequence"
        placement="right"
        width="400px"
        to="body"
      >
        <PlaySequence />
      </n-drawer>
    </div>
    <DownloadSongDialog :ref="songDownload.downloadDialogRef" />
    <ListenTogetherEntry headless />
  </div>
</template>

<script setup lang="ts">
import SongTitle from "@/components/common/SongTitle.vue";
const logo = `${import.meta.env.BASE_URL}pisamusic_icon_24x24.png`;
import {
  NSlider,
  NImage,
  NButton,
  NIcon,
  NDrawer,
  NPopover,
} from "naive-ui";
import { storeToRefs } from "pinia";
import { useAudioStore, useLyricFontStore, useLyricStore, useRuntimeConfigStore, useUserStore } from "@/store";
import { PlayControlBtn, PlaySequence, VolumePanel } from ".";
import { debounce, defaultSongCover, formatDuration } from '@/utils/common';
import { EMPTY_LYRIC_TEXT, getLyricLineText } from "@/utils/lyricLine";
import { computed, ref, watch } from "vue";
import { Ellipsis as EllipsisIcon } from "lucide-vue-next";
import {
  PlayListIcon,
  VolumeMutedIcon,
  VolumeMaxIcon,
  VolumeMediumIcon,
  ListRandomIcon,
  ListRepeatOffIcon,
  ListRepeatOneIcon,
  ListScrollIcon,
  LyricIcon,
  CollectIcon,
} from "@/icons";
import { useCommonStore } from "@/store/commonStore";
import type { RepeatMode } from "@/store/audio";
import { useCollectStore } from "@/store/collect";
import { getQualityOption, getQualityOptionsForSong } from "@/utils/musicQuality";
import { getQualityAccessLevel } from "@/musicQuality/musicQualityPolicy";
import MusicQualityPicker from "./MusicQualityPicker.vue";
import PlayModePicker from "./PlayModePicker.vue";
import PlayerMoreActionsPicker from "./PlayerMoreActionsPicker.vue";
import DownloadSongDialog from "./DownloadSongDialog.vue";
import { useSongDownload } from "@/composables/useSongDownload";
import { useAccountLoginDialog } from "@/composables/useAccountLoginDialog";
import { useQualityUnlockFeedback } from "@/composables/useQualityUnlockFeedback";
import { useKgLiteQualityPanel } from "@/composables/useKgLiteQualityPanel";
import { useSongCoverUrl } from "@/composables/useSongCoverUrl";
import PlayerBarKaraokeLyric from "./PlayerBarKaraokeLyric.vue";
import { usePlayerBarLyricStore } from "@/store/playerBarLyric";
import { findLyricLineIndex } from "@/utils/lyricLine";
import { usePlaybackCommands } from "@/listenTogether/playbackCommands";
import ListenTogetherEntry from "@/components/listenTogether/ListenTogetherEntry.vue";
import { useActionDialogs } from "@/action/actionDialogs";
import { useDesktopLyricStore } from "@/store/desktopLyric";
import { useThemeStore } from "@/store/theme";
import RefreshedBarGlassLayer from "./RefreshedBarGlassLayer.vue";
import RefreshedBarProgress from "./RefreshedBarProgress.vue";
import { computeGlassLightAngleDeg } from "@/theme/refreshed/liquidGlassLens";
const player = useAudioStore();
const themeStore = useThemeStore();

const userStore = useUserStore();
const runtimeConfig = useRuntimeConfigStore();
const { openAccountLogin } = useAccountLoginDialog();
const { openQualityUnlockFeedback } = useQualityUnlockFeedback();
const playbackCommands = usePlaybackCommands();
const lyric = useLyricStore();
const desktopLyric = useDesktopLyricStore();
const collect = useCollectStore();
const songDownload = useSongDownload();

const commonStore = useCommonStore();
const { currentTime, duration, currentSong, isPlaying, volume, repeatMode, playlist,effectivePlaybackRate } =
  storeToRefs(player);
const { visible: desktop } = storeToRefs(desktopLyric);

const baseQualityOptions = computed(() => {
  const song = currentSong.value;
  if (!song || !runtimeConfig.can(song.source, "quality")) return [];
  return getQualityOptionsForSong(
    song,
    getQualityAccessLevel(userStore),
    runtimeConfig.bootstrapSnapshot,
  );
});
const {
  qualityOptions,
  qualityLoading,
  qualityHint,
  handleQualityPickerShow,
} = useKgLiteQualityPanel(currentSong, baseQualityOptions);
const canFavoriteCurrent = computed(() => Boolean(
  currentSong.value
  && (currentSong.value.source === "local" || runtimeConfig.can(currentSong.value.source, "favorite")),
));
const canDownloadCurrent = computed(() => Boolean(
  currentSong.value
  && currentSong.value.source !== "local"
  && currentSong.value.playable !== false
  && runtimeConfig.downloadEnabled
  && runtimeConfig.can(currentSong.value.source, "download")
  && getQualityOptionsForSong(
    currentSong.value,
    getQualityAccessLevel(userStore),
    runtimeConfig.bootstrapSnapshot,
    true,
  ).length > 0,
));
const currentQualityKey = computed(() => player.getDisplayQualityKey(currentSong.value?.source));
const currentQualityOption = computed(() => {
  return getQualityOption(currentQualityKey.value, runtimeConfig.bootstrapSnapshot) || qualityOptions.value[0] || null;
});
const { coverUrl: imgSrc } = useSongCoverUrl(currentSong);

const barLyric = usePlayerBarLyricStore();
const lyricFontStore = useLyricFontStore();
const { setting: barSetting } = storeToRefs(barLyric);
const preferBarWord = computed(() => barSetting.value.sourceMode === "follow" ? lyric.setting.useKRC : barSetting.value.sourceMode === "word");
const barLines = computed(() => preferBarWord.value && lyric.wordLyrics.length ? lyric.wordLyrics : lyric.lineLyrics.length ? lyric.lineLyrics : lyric.wordLyrics);
const currentLyricLine = computed(() => barLines.value[findLyricLineIndex(barLines.value, lyric.currentTimeMs)] ?? null);
const currentLyricText = computed(() => {
  const text = getLyricLineText(currentLyricLine.value);
  return text || EMPTY_LYRIC_TEXT;
});
const showKaraokeLyric = computed(() => preferBarWord.value && lyric.wordLyrics.length > 0 && Boolean(currentLyricLine.value));
const barTextColor = computed(() => barSetting.value.followTheme ? "var(--text-secondary)" : barSetting.value.textColor);
const barHighlightColor = computed(() => barSetting.value.followTheme ? "var(--text-accent)" : barSetting.value.highlightColor);
const barLyricStyle = computed(() => ({
  fontSize: `${barSetting.value.fontSize}px`,
  fontFamily:
    lyricFontStore.activeFontFamily ||
    (barSetting.value.fontFamily === "follow" ? "inherit" : barSetting.value.fontFamily),
  fontWeight: barSetting.value.bold ? "bold" : "normal",
  opacity: barSetting.value.opacity,
  color: barTextColor.value,
}));

// 播放模式
const playModeIcon = computed(() => {
  switch (repeatMode.value) {
    case "none":
      return ListRepeatOffIcon;
    case "random":
      return ListRandomIcon;
    case "single":
      return ListRepeatOneIcon;
    default:
      // all
      return ListScrollIcon;
  }
});

const handleToggleMode = (key: RepeatMode) => {
  repeatMode.value = key;
};

const handleSwitchQuality = (key: string) => {
  const option = getQualityOption(key, runtimeConfig.bootstrapSnapshot);
  if (!option) return;
  void player.switchCurrentQuality(option);
};

const handleDesktopLyric = async () => {
  await desktopLyric.toggle();
};


// 音量控制
const muted = ref(false);
const volumeIcon = computed(() => {
  if (muted.value || volume.value === 0) {
    return VolumeMutedIcon;
  } else if (volume.value >= 0.5) {
    return VolumeMaxIcon;
  } else {
    return VolumeMediumIcon;
  }
});

const handleWheel = (event: WheelEvent) => {
  const delta = event.deltaY > 0 ? -0.05 : 0.05;
  const v = volume.value;
  if (v + delta < 0) {
    volume.value = 0;
  } else if (v + delta > 1) {
    volume.value = 1;
  } else {
    volume.value = v + delta;
  }
};

let originalVolume = volume.value;
const toggleMuted = () => {
  muted.value = !muted.value;
  if (muted.value) {
    originalVolume = volume.value;
    volume.value = 0;
  } else {
    volume.value = originalVolume > 0 ? originalVolume : 0.5;
  }
};

// 播放列表控制
const showSequence = ref(false);
const actionDialogs = useActionDialogs();
const commonStoreForQueue = useCommonStore();
watch(
  () => actionDialogs.playQueueVisible.value,
  (visible) => {
    if (visible && !commonStoreForQueue.showPlayer) {
      showSequence.value = true;
    } else if (!visible) {
      showSequence.value = false;
    }
  },
);
watch(showSequence, (visible) => {
  if (!visible && actionDialogs.playQueueVisible.value) {
    actionDialogs.playQueueVisible.value = false;
  }
});

const handleSeek = debounce((val: number) => {
  playbackCommands.seekSeconds(val);
}, 50);

const handleBarGlassPointerMove = (event: PointerEvent) => {
  if (
    !themeStore.isRefreshedMode ||
    (themeStore.refreshed.barSurface !== "liquid" &&
      themeStore.refreshed.barButtonMaterial !== "liquid")
  ) {
    return;
  }
  const targetBtn = (event.target as HTMLElement | null)?.closest?.(
    ".refreshed-glass-btn, .refreshed-glass-pill"
  ) as HTMLElement | null;
  if (targetBtn) {
    const rect = targetBtn.getBoundingClientRect();
    const mx = ((event.clientX - rect.left) / Math.max(1, rect.width)) * 100;
    const my = ((event.clientY - rect.top) / Math.max(1, rect.height)) * 100;
    const angle = computeGlassLightAngleDeg(event.clientX, event.clientY, rect);
    targetBtn.style.setProperty("--mx", `${mx.toFixed(1)}%`);
    targetBtn.style.setProperty("--my", `${my.toFixed(1)}%`);
    targetBtn.style.setProperty("--glass-light-angle", `${angle}deg`);
  }
};
</script>

<style lang="scss" scoped>
@keyframes fade-in {
  from {
    opacity: 0;
  }

  to {
    opacity: 1;
  }
}

@keyframes fade-out {
  from {
    opacity: 1;
  }

  to {
    opacity: 0;
  }
}

@keyframes rotate {
  from {
    transform: rotate(0deg);
  }

  to {
    transform: rotate(360deg);
  }
}

.fade-enter-active {
  animation: fade-in 0.3s;
}

.fade-leave-active {
  animation: fade-out 0.3s;
}

.slider {
  width: 100%;
  position: absolute;
  top: -8px;
  left: 0;

  .rail-img {
    will-change: auto;
    animation: rotate 12s linear infinite;
  }

  &.is-paused .rail-img {
    animation-play-state: paused;
  }
}

.bar-container {
  position: relative;
  width: 100%;
  height: 80px;
  display: flex;
  align-items: center;
  overflow: visible;
  color: var(--text-primary);
  background: var(--surface-player);
  border-top: 1px solid var(--border-player);
  box-shadow: var(--shadow-player);
  backdrop-filter: var(--filter-player);

  .left,
  .right {
    position: relative;
    z-index: 4;
    width: 35%;
    height: 100%;
    overflow: hidden;
    display: flex;
    flex-direction: row;
    align-items: center;
    gap: 12px;
  }

  .middle {
    position: relative;
    z-index: 4;
    width: 30%;
    height: 100%;
    display: flex;
    justify-content: center;
    align-items: center;
    gap: 14px;

    .middle-action {
      flex-shrink: 0;

      &.more-actions-active {
        color: var(--color-primary);
      }
    }
  }

  .left .cover {
    width: 80px;
    padding: 10px;
    cursor: pointer;
    flex-shrink: 0;

    .cover-image {
      width: 100%;
      height: 100%;
      object-fit: cover;
      border-radius: var(--radius-control);
      overflow: hidden;
    }
  }

  .info {
    width: calc(100% - 80px);

    .title {
      height: 28px;
      line-height: 28px;
      color: var(--color-text-default);
      white-space: nowrap;
      overflow: hidden;
      text-overflow: ellipsis;

      .name {
        font-size: 16px;
        white-space: nowrap;
      }
    }

    .singer,
    .lyric {
      height: 28px;
      line-height: 28px;
      font-size: 16px;
      color: var(--color-text-secondary);
    }
  }

  .right {
    display: flex;
    justify-content: flex-end;
    padding-right: 20px;

    .quality-pill {
      min-width: 54px;
      height: 30px;
      padding: 0 12px;
      border-radius: 999px;
      font-size: 12px;
      font-weight: 800;
      letter-spacing: 0;
      color: var(--color-primary);
      background: color-mix(in srgb, var(--color-primary) 12%, transparent);
    }

    .time {
      font-size: 14px;
      color: var(--color-text-secondary);
    }

    .playlist-badge-wrapper {
      position: relative;
      display: inline-flex;
      align-items: center;
    }

    .playlist-count-badge {
      position: absolute;
      top: -2px;
      right: -4px;
      min-width: 16px;
      height: 16px;
      padding: 0 4px;
      border-radius: 8px;
      background: var(--color-primary);
      color: var(--text-on-accent);
      font-size: 10px;
      line-height: 16px;
      text-align: center;
      font-weight: 600;
      pointer-events: none;
      box-shadow: 0 2px 6px rgba(0, 0, 0, 0.22);
    }
  }

  :deep(.n-button) {
    color: var(--color-text-secondary);

    &:hover {
      color: var(--color-primary);
    }
  }
}

:deep(.slider.n-slider .n-slider-rail) {
  background: var(--color-slider-rail);
  height: 5px;
  transition: all 0.2s ease-in-out;
}

:deep(.slider.n-slider .n-slider-rail .n-slider-rail__fill),
:deep(.slider.n-slider:hover .n-slider-rail .n-slider-rail__fill),
:deep(.slider.n-slider.n-slider--active .n-slider-rail .n-slider-rail__fill) {
  background-color: transparent;
  background-image: linear-gradient(
    90deg,
    color-mix(in srgb, var(--color-primary) 28%, transparent) 0%,
    color-mix(in srgb, var(--color-primary) 62%, transparent) 55%,
    var(--color-primary) 100%
  );
}

@keyframes colorfulProgressFlow {
  0% {
    background-position: 0 0;
  }
  100% {
    background-position: 240px 0;
  }
}

:deep(.slider.n-slider.is-colorful .n-slider-rail .n-slider-rail__fill),
:deep(.slider.n-slider.is-colorful:hover .n-slider-rail .n-slider-rail__fill),
:deep(.slider.n-slider.is-colorful.n-slider--active .n-slider-rail .n-slider-rail__fill) {
  overflow: hidden;
  background-color: transparent;
  background-image: linear-gradient(
    90deg,
    var(--progress-colorful-1, #20b46b) 0%,
    var(--progress-colorful-2, #38bdf8) 33.3%,
    var(--progress-colorful-3, #a78bfa) 66.6%,
    var(--progress-colorful-1, #20b46b) 100%
  );
  background-size: 240px 100%;
  background-repeat: repeat-x;
  box-shadow: 0 0 10px color-mix(in srgb, var(--progress-colorful-2, #38bdf8) 55%, transparent);
  animation: colorfulProgressFlow 2.6s linear infinite;

  &::after {
    content: "";
    position: absolute;
    top: 0;
    right: 0;
    bottom: 0;
    width: 18px;
    max-width: 100%;
    background: linear-gradient(90deg, transparent, rgba(255, 255, 255, 0.92));
    pointer-events: none;
  }
}

:deep(.slider.n-slider.is-colorful.is-paused .n-slider-rail .n-slider-rail__fill) {
  animation-play-state: paused;
}

:deep(.slider.n-slider .n-slider-handle-wrapper) {
  opacity: 0;
  transition: opacity 0.2s ease;

  .rail-img {
    scale: 0.6;
    transition: scale 0.2s ease;
  }
}

:deep(.slider.n-slider:hover .n-slider-handle-wrapper),
:deep(.slider.n-slider:active .n-slider-handle-wrapper) {
  opacity: 1;

  .rail-img {
    scale: 1;
  }
}
</style>
