<template>
    <div
        class="player-layout"
        :class="{
            'with-comments': commentSong,
            'mp-themed-root': true,
        }"
        :data-mp-btn-mat="themeStore.mainPlayerTheme.buttonMaterial !== 'none' ? themeStore.mainPlayerTheme.buttonMaterial : undefined"
        :data-mp-cover-mat="themeStore.mainPlayerTheme.coverFrameStyle"
        @pointermove="handleStagePointerMove"
        @pointerleave="handleStagePointerLeave"
    >
        <PlayerBackground
            v-if="useCoverAnimatedBackdrop"
            :config="effectivePlayerBgConfig"
            :album="coverUrl"
            :playing="isPlaying"
        />
        <MainPlayerThemeStage
            v-if="themeStore.hasMainPlayerCanvasEngine || themeStore.mainPlayerTheme.backdrop === 'image'"
            ref="themeStageRef"
        />

        <Transition name="header" mode="default">
            <div class="header-bar" v-show="isMouseActive">
                <div class="header-drag-region"></div>
                <div class="header-side">
                    <div
                        class="header-btn mp-glass-btn"
                        :class="{ active: showLyric }"
                        :title="showLyric ? '隐藏歌词' : '显示歌词'"
                        @click="toggleLyricVisibility"
                    >
                        <LyricIcon class="btn-icon" />
                    </div>
                </div>
                <div class="header-btns">
                    <div class="header-btn mp-glass-btn" @click="electronAPI.minimizeWindow" title="最小化">
                        <MiniWindowIcon class="btn-icon" />
                    </div>
                    <div class="header-btn mp-glass-btn" @click="commonStore.togglePlayerFullscreen" :title="isFullscreen ? '退出全屏' : '全屏'">
                        <RestoreIcon v-if="isFullscreen" class="btn-icon" />
                        <ScaleIcon v-else class="btn-icon" />
                    </div>
                    <div class="header-btn mp-glass-btn" @click="commonStore.hidePlayer" title="收起播放器">
                        <CloseIcon class="btn-icon" />
                    </div>
                </div>
            </div>
        </Transition>
        <!-- cover & song info -->
        <div
            ref="infoContainer"
            class="info-container"
            :class="{ 'is-immersive-hidden': isImmersiveHidden }"
        >
            <div class="glass-cover-card" :class="{ 'is-playing': isPlaying }">
                <div class="glass-cover-glow"></div>
                <div class="glass-cover-frame">
                    <video
                        v-if="dynamicCoverUrl"
                        autoplay
                        loop
                        muted
                        playsinline
                        class="cover-media"
                        :poster="coverUrl"
                        :src="dynamicCoverUrl"
                        @error="handleDynamicCoverError"
                    />
                    <img
                        v-else
                        :src="coverUrl"
                        alt=""
                        class="cover-media"
                        @error="handleCoverError"
                    />
                </div>
            </div>
            <div class="info-content">
                <div
                    ref="titleContainerRef"
                    class="info-title"
                    :class="{ 'is-overflow': isTitleOverflowing }"
                    :title="songName || '未播放'"
                    :style="{ '--marquee-duration': `${scrollDuration}s` }"
                >
                    <div
                        class="marquee-inner"
                        :class="{ 'is-playing': isPlaying }"
                    >
                        <span ref="titleTextRef" class="marquee-text"><SongTitle :name="songName || '未播放'" :song="currentSong" :switched="isCurrentSongSwitched" switch-clickable marquee @switch-click="openSourceSwitchModal" /></span>
                        <template v-if="isTitleOverflowing">
                            <span class="marquee-gap"></span>
                            <span class="marquee-text"><SongTitle :name="songName || '未播放'" :song="currentSong" :switched="isCurrentSongSwitched" switch-clickable marquee @switch-click="openSourceSwitchModal" /></span>
                            <span class="marquee-gap"></span>
                        </template>
                    </div>
                </div>
                <div
                    class="info-artist"
                    :class="{ 'is-clickable': canViewCurrentArtist }"
                    :title="currentArtistTooltip"
                    @click="handleOpenCurrentArtist"
                >
                    <span>{{ currentSong?.singer || '未知歌手' }}</span>
                </div>
                <div
                    class="info-album-pill"
                    :title="currentSong?.album || '未知专辑'"
                >
                    <n-icon :component="Disc3" :size="12" class="album-icon" />
                    <span class="album-text">{{ currentSong?.album || '未知专辑' }}</span>
                </div>
            </div>
        </div>
        <!-- 歌词 -->
        <div
            v-if="showLyric && (AMLyricView || lyricStore.hasLyric || canMatchLyric)"
            class="player-lyric"
            :class="{ 'is-centered': isLyricCentered }"
            @contextmenu="openLyricContextMenu"
        >
            <AMLyric v-if="AMLyricView" />
            <CommonLyric v-else-if="lyricStore.hasLyric" />
        </div>
        <n-dropdown
            trigger="manual"
            placement="bottom-start"
            :show="lyricContextMenu !== null"
            :x="lyricContextMenu?.x ?? 0"
            :y="lyricContextMenu?.y ?? 0"
            :options="[{ label: '匹配歌词', key: 'match-lyric' }]"
            @select="openLyricMatch"
            @clickoutside="lyricContextMenu = null"
        />
        <!-- 暗夜雨海：歌词上方轻量前景近景雨丝（关闭时零开销） -->
        <MainPlayerRainySeaForeground v-if="showRainySeaForeground" />
        <Transition name="comments-slide">
            <SongCommentsDrawer v-if="commentSong" :key="commentInstance" class="player-comments" :song="commentSong" @close="closeComments" />
        </Transition>
        <!-- 频谱仪 -->
        <SpectrumVisualizer
            class="player-spectrum"
            :cover-url="coverUrl"
            :class="{ 'docked-panel': isMouseActive, 'docked-bottom': !isMouseActive }"
        />
        <!-- 控制面板 -->
        <Transition name="ctlp" mode="default">
            <ControlPanel ref="controlPanel" class="control-panel" :controls-active="isMouseActive"
                :comments-open="Boolean(commentSong)" :local-origin="localOrigin" :tuning-active="tuningActive" v-show="isMouseActive" @toggle-comments="toggleComments" @toggle-tuning="showPlaybackTuningModal=true" />
        </Transition>

        <!-- 右侧垂直居中：副歌词切换与歌词设置按钮 -->
        <Transition name="lyric-setting-slide" mode="default">
            <div v-show="isMouseActive" class="lyric-side-actions">
                <template v-if="showLyric && lyricStore.hasSecondaryLyric">
                    <!-- 同时支持音译和翻译：上下分半药丸二选一 -->
                    <div
                        v-if="lyricStore.hasTranslation && lyricStore.hasRomanization"
                        class="lyric-secondary-pill mp-glass-pill"
                        :class="{ 'is-off': lyricStore.effectiveSecondaryLyricMode === 'off' }"
                    >
                        <button
                            type="button"
                            class="pill-half"
                            :class="{ 'is-active': lyricStore.effectiveSecondaryLyricMode === 'romanization' }"
                            title="音译（点击开启/关闭）"
                            @click="lyricStore.toggleSecondaryLyricMode('romanization')"
                        >
                            <span>音</span>
                        </button>
                        <div class="pill-divider"></div>
                        <button
                            type="button"
                            class="pill-half"
                            :class="{ 'is-active': lyricStore.effectiveSecondaryLyricMode === 'translation' }"
                            title="翻译（点击开启/关闭）"
                            @click="lyricStore.toggleSecondaryLyricMode('translation')"
                        >
                            <span>译</span>
                        </button>
                    </div>
                    <!-- 仅支持单一：圆形按钮 -->
                    <button
                        v-else
                        type="button"
                        class="lyric-side-btn lyric-secondary-btn mp-glass-btn"
                        :class="{
                            'is-active': lyricStore.effectiveSecondaryLyricMode !== 'off',
                            'is-off': lyricStore.effectiveSecondaryLyricMode === 'off',
                        }"
                        :title="singleSecondaryTitle"
                        @click="lyricStore.toggleSecondaryLyricMode(singleSecondaryTarget)"
                    >
                        <span class="secondary-label">{{ singleSecondaryLabel }}</span>
                    </button>
                </template>
                <div
                    class="lyric-side-btn lyric-setting-entry-btn mp-glass-btn"
                    title="歌词设置"
                    @click="showLyricSettingModal = true"
                >
                    <n-icon :size="20" class="btn-icon">
                        <Settings />
                    </n-icon>
                </div>
                <button
                    v-if="currentSong"
                    type="button"
                    class="lyric-side-btn mp-glass-btn"
                    :class="{ 'is-active': lyricStore.playbackLyricParser !== 'default' }"
                    title="解析器"
                    aria-label="解析器"
                    @click="showLyricParserModal = true"
                >
                    <n-icon :size="20" class="btn-icon" :component="Wrench" />
                </button>
                <button
                    v-if="showLyric && canMatchLyric"
                    type="button"
                    class="lyric-side-btn mp-glass-btn"
                    :class="{ 'is-active': lyricStore.onlineLyricMatchSource !== null }"
                    title="匹配歌词"
                    aria-label="匹配歌词"
                    @click="openLyricMatch"
                >
                    <n-icon :size="20" class="btn-icon" :component="Search" />
                </button>
            </div>
        </Transition>

        <!-- 歌词设置弹窗 -->
        <LyricSettingModal v-model:show="showLyricSettingModal" />
        <LyricParserModal v-model:show="showLyricParserModal" />
        <LocalLyricMatchModal
            v-model:show="showLyricMatchModal"
            :target="lyricMatchTarget"
            :playback-duration-ms="lyricMatchPlaybackDurationMs"
            :can-restore-original="lyricStore.onlineLyricMatchSource !== null"
            @saved="reloadMatchedLyric"
        />
        <PlaybackTuningModal v-model:show="showPlaybackTuningModal" />

        <!-- 换源播放说明与回源弹窗 -->
        <AppModal
            v-model:show="showSourceSwitchModal"
            title="换源播放说明"
            :width="400"
            mask-closable
        >
            <div class="source-switch-modal-body">
                {{ sourceSwitchMessage }}
            </div>
            <template #footer>
                <n-button @click="showSourceSwitchModal = false">取消</n-button>
                <n-button
                    type="primary"
                    :loading="revertingSource"
                    @click="handleRevertOriginalSource"
                >回源</n-button>
            </template>
        </AppModal>
    </div>
</template>

<script setup lang="ts">
import { getSourceDisplayName } from "@/musicQuality/musicSourceRuntime";
import SongTitle from "@/components/common/SongTitle.vue";
import { ref, computed, onMounted, watch, onBeforeUnmount, nextTick } from 'vue';
import { useRouter } from 'vue-router';
import { NIcon, NButton, NDropdown } from 'naive-ui';
import { Disc3, Search, Settings, Wrench } from 'lucide-vue-next';
import { storeToRefs } from 'pinia';
import { useAudioStore, useCommonStore, useLyricStore, useThemeStore } from '@/store';
import { useRuntimeConfigStore } from '@/store/runtimeConfig';
import { canOpenArtistForSong, openSongArtist } from '@/composables/useArtistNavigation';
import AppModal from '@/components/common/AppModal.vue';
import { ControlPanel, SpectrumVisualizer } from '.';

import { AMLyric, CommonLyric } from '.';
import { LyricIcon, CloseIcon, MiniWindowIcon, RestoreIcon, ScaleIcon } from '@/icons';
import electronAPI from '@/utils/electron';
import { useSongCoverUrl } from '@/composables/useSongCoverUrl';
import { sanitizeDynamicCoverUrl } from '@/utils/songCoverUrl';
import PlayerBackground from './PlayerBackground.vue';
import MainPlayerThemeStage from './MainPlayerThemeStage.vue';
import { computeGlassLightAngleDeg } from '@/theme/refreshed/liquidGlassLens';
import MainPlayerRainySeaForeground from './MainPlayerRainySeaForeground.vue';
import LyricSettingModal from './LyricSettingModal.vue';
import LyricParserModal from './LyricParserModal.vue';
import LocalLyricMatchModal from '@/components/lyricMatch/LocalLyricMatchModal.vue';
import PlaybackTuningModal from './PlaybackTuningModal.vue';
import {useSettingStore} from '@/store/settingStore';
import SongCommentsDrawer from './SongCommentsDrawer.vue';
import { isSongCommentSource } from '@/types/songComments';
import { refreshLocalSongOrigin, useLocalSongOrigin } from '@/composables/useLocalSongOrigin';
import type { Song } from '@/types/song';
import { stopActiveCommentVoice } from '@/composables/useCommentVoice';
import type { PlayerControlsVisibilityEvent } from '@/types/playerControls';
import type { MessageHandle } from '@/utils/pure/message';
const playerStore = useAudioStore()
const { currentSong, duration, isPlaying, activeSourceSwitch } = storeToRefs(playerStore)
const localOrigin = useLocalSongOrigin(currentSong);
const commonStore = useCommonStore()
const lyricStore = useLyricStore()
const themeStore = useThemeStore()
const runtimeConfig = useRuntimeConfigStore()
const router = useRouter()

const themeStageRef = ref<InstanceType<typeof MainPlayerThemeStage> | null>(null);
const useCoverAnimatedBackdrop = computed(() => {
    const bg = themeStore.mainPlayerTheme.backdrop;
    return bg === 'flow' || bg === 'dynamic' || bg === 'classic';
});
const effectivePlayerBgConfig = computed(() => {
    const bg = themeStore.mainPlayerTheme.backdrop;
    const mode = bg === 'dynamic' ? 'dynamic' : 'flow';
    return {
        ...lyricStore.setting.background,
        mode,
    };
});
const showRainySeaForeground = computed(
    () =>
        themeStore.mainPlayerTheme.backdrop === 'rainy-sea' &&
        themeStore.mainPlayerTheme.rainySeaForegroundRain
);
function handleStagePointerMove(e: PointerEvent) {
    const btn = (e.target as HTMLElement | null)?.closest?.('.mp-glass-btn, .mp-glass-pill, .glass-cover-card') as HTMLElement | null;
    if (btn) {
        const r = btn.getBoundingClientRect();
        const mx = ((e.clientX - r.left) / Math.max(1, r.width)) * 100;
        const my = ((e.clientY - r.top) / Math.max(1, r.height)) * 100;
        const angle = computeGlassLightAngleDeg(e.clientX, e.clientY, r);
        btn.style.setProperty('--mx', `${mx.toFixed(1)}%`);
        btn.style.setProperty('--my', `${my.toFixed(1)}%`);
        btn.style.setProperty('--glass-light-angle', `${angle}deg`);
    }
    if (!themeStore.isMainPlayerRefreshed || !themeStageRef.value) return;
    themeStageRef.value.handlePointerMove(e.clientX, e.clientY, window.innerWidth);
}

function handleStagePointerLeave() {
    themeStageRef.value?.handlePointerLeave();
}

const canViewCurrentArtist = computed(() => canOpenArtistForSong(currentSong.value))
const currentArtistTooltip = computed(() => {
    const singer = currentSong.value?.singer || '未知歌手';
    return canViewCurrentArtist.value ? '查看歌手：' + singer : singer;
})

function handleOpenCurrentArtist() {
    if (!currentSong.value || !canViewCurrentArtist.value) return;
    void openSongArtist(currentSong.value, router);
}

const isCurrentSongSwitched = computed(() => {
    const song = currentSong.value;
    const sw = activeSourceSwitch.value;
    if (!song || !sw || !sw.isSwitched) return false;
    return sw.songKey === `${song.source}:${song.id}`;
})

const showSourceSwitchModal = ref(false);
const revertingSource = ref(false);
const sourceSwitchMessage = computed(() => {
    const sourceCode = getSourceDisplayName(currentSong.value?.source || 'kg', currentSong.value?.showKuwoMusicServiceLabel);
    return `为减轻${sourceCode}源压力，系统自动使用不同源同版本歌曲替代，“换”表示歌曲已换源播放，若发现与同源有出入，请点击回源即可使用${sourceCode}源`;
});

function openSourceSwitchModal() {
    if (!isCurrentSongSwitched.value) return;
    showSourceSwitchModal.value = true;
}

async function handleRevertOriginalSource() {
    const song = currentSong.value;
    if (!song || !isCurrentSongSwitched.value) {
        showSourceSwitchModal.value = false;
        return;
    }
    if (song.source !== 'local' && !runtimeConfig.can(song.source, 'play')) {
        window.$message?.warning?.('原音源暂不可用');
        showSourceSwitchModal.value = false;
        return;
    }
    revertingSource.value = true;
    showSourceSwitchModal.value = false;
    try {
        await playerStore.replayCurrentWithOriginalSource();
    } finally {
        revertingSource.value = false;
    }
}

const showLyric = ref(true);
const isFullscreen = ref(false);
let fullscreenHint: MessageHandle | undefined;
const showLyricSettingModal = ref(false);
const showLyricParserModal = ref(false);
const showLyricMatchModal = ref(false);
const lyricMatchTarget = ref<Song | null>(null);
const lyricMatchPlaybackDurationMs = computed(() => {
    const target = lyricMatchTarget.value;
    const song = currentSong.value;
    if (!target || !song || target.source !== song.source || target.id !== song.id) return 0;
    return Number.isFinite(duration.value) && duration.value > 0 ? Math.round(duration.value * 1000) : 0;
});
const lyricContextMenu = ref<{ x: number; y: number } | null>(null);
const canMatchLyric = computed(() => Boolean(currentSong.value?.id && currentSong.value.playable !== false));
const showPlaybackTuningModal=ref(false);
const tuningSettings=useSettingStore();
const tuningActive=computed(()=>tuningSettings.playbackTuning.enabled&&!playerStore.tuningRoomActive);
const commentSong = ref<Song | null>(null);
const commentInstance = ref(0);
const controlPanel = ref<InstanceType<typeof ControlPanel>>();
let commentRequest = 0;
let commentsFromLocal = false;

function openLyricMatch() {
    lyricContextMenu.value = null;
    if (!canMatchLyric.value || !currentSong.value) return;
    lyricMatchTarget.value = { ...currentSong.value };
    showLyricMatchModal.value = true;
}

function openLyricContextMenu(event: MouseEvent) {
    if (!canMatchLyric.value) return;
    event.preventDefault();
    event.stopPropagation();
    lyricContextMenu.value = { x: event.clientX, y: event.clientY };
    isMouseActive.value = true;
}

function reloadMatchedLyric(song: Song) {
    if (song.source === 'local') void lyricStore.reloadLocalSongLyric(song);
    else void lyricStore.reloadOnlineSongLyric({ id: song.id, source: song.source });
}

watch([() => currentSong.value?.source, () => currentSong.value?.id], () => {
    lyricContextMenu.value = null;
    showLyricMatchModal.value = false;
    lyricMatchTarget.value = null;
    commentRequest++;
    if (commentsFromLocal && commentSong.value) closeComments();
});
watch(showLyric, visible => {
    if (!visible) lyricContextMenu.value = null;
});

async function toggleComments() {
    if (commentSong.value) {
        closeComments();
        return;
    }
    const song = currentSong.value;
    if (!song || runtimeConfig.localMode) return;
    const request = ++commentRequest;
    let target = song;
    if (song.source === 'local') {
        const origin = localOrigin.value;
        if (!origin) return;
        const original = await refreshLocalSongOrigin(song, origin, () => request === commentRequest);
        if (!original) return;
        target = original.song;
    }
    if (!isSongCommentSource(target.source) || request !== commentRequest) return;
    isMouseActive.value = true;
    commentInstance.value++;
    commentsFromLocal = song.source === 'local';
    commentSong.value = { ...target };
}

function closeComments() {
    commentRequest++;
    commentsFromLocal = false;
    stopActiveCommentVoice(true);
    commentSong.value = null;
    isMouseActive.value = true;
    electronAPI.stopPlayerControlsTracking();
    electronAPI.startPlayerControlsTracking();
    void nextTick(() => controlPanel.value?.focusComments());
}

const isImmersiveMode = computed(() => Boolean(lyricStore.setting.immersiveMode));
const hasLyricsShown = computed(() => Boolean(showLyric.value && currentSong.value?.id && lyricStore.hasLyric));
const isImmersiveHidden = computed(() => Boolean(isImmersiveMode.value && !isMouseActive.value && hasLyricsShown.value));
const isLyricCentered = computed(() => Boolean(isImmersiveMode.value && !isMouseActive.value && hasLyricsShown.value));

const toggleLyricVisibility = () => {
    showLyric.value = !showLyric.value;
    if (!showLyric.value) void commonStore.exitPlayerFullscreen();
    void setCoverBgPosition();
};

function syncFullscreenState() {
    const fullscreen = document.fullscreenElement === document.documentElement;
    if (fullscreen === isFullscreen.value) return;

    isFullscreen.value = fullscreen;
    if (fullscreen) {
        fullscreenHint = window.$message.info('按下 F11 即可退出全屏');
    } else {
        fullscreenHint?.close();
        fullscreenHint = undefined;
    }
}

const AMLyricView = computed(() => {
    return Boolean(currentSong.value?.id && lyricStore.hasLyric && lyricStore.setting.style === 'amlyric')
})

const singleSecondaryTarget = computed<"translation" | "romanization">(() => {
    return lyricStore.hasTranslation ? 'translation' : 'romanization'
})

const singleSecondaryLabel = computed(() => {
    return singleSecondaryTarget.value === 'translation' ? '译' : '音'
})

const singleSecondaryTitle = computed(() => {
    const name = singleSecondaryTarget.value === 'translation' ? '翻译' : '音译'
    return lyricStore.effectiveSecondaryLyricMode === 'off'
        ? `${name}已关闭（点击开启）`
        : `${name}已开启（点击关闭）`
})

const { coverUrl, onCoverError } = useSongCoverUrl(currentSong, 1024)

const failedDynamicCoverUrl = ref("");
const dynamicCoverUrl = computed(() => {
    const url = sanitizeDynamicCoverUrl(currentSong.value?.d_cover);
    return url && url !== failedDynamicCoverUrl.value ? url : "";
});
watch(
    () => [currentSong.value?.source, currentSong.value?.id, currentSong.value?.d_cover],
    () => {
        failedDynamicCoverUrl.value = "";
    },
);
const handleDynamicCoverError = () => {
    if (dynamicCoverUrl.value) {
        failedDynamicCoverUrl.value = dynamicCoverUrl.value;
    }
};

const songName = computed(() => {
    if (currentSong.value?.name && currentSong.value.name.includes(' - ')) {
        return currentSong.value?.name.split(' - ')[1]
    } else {
        return currentSong.value?.name
    }
})

const titleContainerRef = ref<HTMLDivElement | null>(null);
const titleTextRef = ref<HTMLSpanElement | null>(null);
const isTitleOverflowing = ref(false);
const scrollDuration = ref(12);

const checkTitleOverflow = async () => {
    isTitleOverflowing.value = false;
    await nextTick();
    if (!titleContainerRef.value || !titleTextRef.value) return;
    const containerWidth = titleContainerRef.value.clientWidth;
    const textWidth = titleTextRef.value.scrollWidth;
    if (textWidth > containerWidth - 4) {
        isTitleOverflowing.value = true;
        scrollDuration.value = Math.max(6, Math.round((textWidth + 48) / 28));
    }
};

watch(() => [songName.value, currentSong.value?.source, currentSong.value?.showKuwoMusicServiceLabel], () => {
    void checkTitleOverflow();
});



const infoContainer = ref<HTMLDivElement>()
const setCoverBgPosition = async () => {
    if (!infoContainer.value) return
    if (commentSong.value) {
        const ratio = hasLyricsShown.value ? '0.23' : '0.5';
        infoContainer.value.style.left = 'calc(var(--comment-drawer-width) + (100% - var(--comment-drawer-width)) * ' + ratio + ')';
    } else if (hasLyricsShown.value) {
        infoContainer.value.style.left = '25%'
    } else {
        infoContainer.value.style.left = '50%'
    }
}

watch([() => currentSong.value?.id, () => lyricStore.hasLyric, () => showLyric.value, commentSong], () => {
    void setCoverBgPosition()
})

const handleCoverError = (event: Event) => {
    const image = event.target as HTMLImageElement;
    if (image.getAttribute("src") === coverUrl.value) onCoverError();
}

const isMouseActive = ref(true);

const updateMouseActive = (active: boolean) => {
    if (showLyricSettingModal.value || showLyricParserModal.value || showLyricMatchModal.value || lyricContextMenu.value || showPlaybackTuningModal.value || commentSong.value) {
        isMouseActive.value = true;
        return;
    }
    if (isMouseActive.value === active) return;
    isMouseActive.value = active;
};

watch([showLyricSettingModal, showLyricParserModal, showLyricMatchModal, showPlaybackTuningModal], (dialogs) => {
    if (dialogs.some(Boolean)) {
        isMouseActive.value = true;
    }
});

let stopPlayerControlsVisibility: (() => void) | null = null;

const handlePlayerControlsVisibility = (event: PlayerControlsVisibilityEvent) => {
    updateMouseActive(event.visible);
};

const notifyRendererInteraction = () => {
    electronAPI.notifyPlayerControlsInteraction();
};

const handlePlayerKeydown = (event: KeyboardEvent) => {
    if (event.key === 'Escape' && lyricContextMenu.value) lyricContextMenu.value = null;
    if (event.key === 'F11' && document.fullscreenElement === document.documentElement) {
        event.preventDefault();
        if (!event.repeat) void commonStore.exitPlayerFullscreen();
    }
    notifyRendererInteraction();
};

const initInteractionListeners = () => {
    document.addEventListener('mousedown', notifyRendererInteraction, { passive: true });
    window.addEventListener('keydown', handlePlayerKeydown, true);
    document.addEventListener('fullscreenchange', syncFullscreenState);
    syncFullscreenState();
};

const removeInteractionListeners = () => {
    document.removeEventListener('mousedown', notifyRendererInteraction);
    window.removeEventListener('keydown', handlePlayerKeydown, true);
    document.removeEventListener('fullscreenchange', syncFullscreenState);
    fullscreenHint?.close();
};

watch(() => isMouseActive.value, (active) => {
    document.body.style.cursor = active ? 'default' : 'none';
}, { immediate: false });

onMounted(() => {
    setCoverBgPosition();
    void checkTitleOverflow();
    window.addEventListener('resize', checkTitleOverflow);
    stopPlayerControlsVisibility = electronAPI.onPlayerControlsVisibility(
        handlePlayerControlsVisibility
    );
    electronAPI.startPlayerControlsTracking();
    initInteractionListeners();
});

onBeforeUnmount(() => {
    commentRequest++;
    window.removeEventListener('resize', checkTitleOverflow);
    removeInteractionListeners();
    if (commonStore.showPlayer) void commonStore.exitPlayerFullscreen();
    stopPlayerControlsVisibility?.();
    stopPlayerControlsVisibility = null;
    electronAPI.stopPlayerControlsTracking();
    document.body.style.cursor = 'default';
});
</script>

<style lang="scss" scoped>
@keyframes titleMarquee {
    0% {
        transform: translateX(0);
    }
    100% {
        transform: translateX(-50%);
    }
}


@keyframes slide-out {
    from {
        transform: translateY(0);
    }

    to {
        transform: translateY(100%);
    }
}

@keyframes slide-in {
    0% {
        transform: translateY(100%);
    }

    100% {
        transform: translateY(0);
    }
}

@keyframes slide-down {
    from {
        transform: translateY(-100%);
    }

    to {
        transform: translateY(0);
    }
}

@keyframes slide-up {
    from {
        transform: translateY(0);
    }

    to {
        transform: translateY(-100%);
    }
}


.header-enter-active {
    animation: slide-down 0.6s ease-in-out;
}

.header-leave-active {
    animation: slide-up 0.6s ease-in-out;
}

.ctlp-enter-active {
    animation: slide-in 0.6s ease-in-out;
}

.ctlp-leave-active {
    animation: slide-out 0.6s ease-in-out;
}

.player-layout {
    width: 100vw;
    height: 100vh;
    background-color: var(--bg-color);
    overflow: hidden;
    position: fixed;
    top: 0;
    left: 0;
    z-index: 100;

    --comment-drawer-width: clamp(240px, 26vw, 384px);

    .player-comments {
        position: absolute;
        top: 60px;
        bottom: 80px;
        left: 0;
        width: var(--comment-drawer-width);
        z-index: 103;
    }

    .comments-slide-enter-active,
    .comments-slide-leave-active { transition: transform 0.24s ease; }
    .comments-slide-enter-from,
    .comments-slide-leave-to { transform: translateX(-100%); }
    .comments-slide-leave-active { pointer-events: none; }

    &.with-comments {
        .info-container {
            width: clamp(150px, 22vw, 320px);
            .glass-cover-card {
                width: min(100%, 48vh);
                height: auto;
                aspect-ratio: 1;
            }
        }
        .player-lyric {
            left: calc(var(--comment-drawer-width) + (100% - var(--comment-drawer-width)) * 0.45);
            width: calc((100% - var(--comment-drawer-width)) * 0.53);
        }
    }

    .lyric-side-actions {
        position: fixed;
        right: 24px;
        top: 50%;
        transform: translateY(-50%);
        z-index: 101;
        display: flex;
        flex-direction: column;
        align-items: center;
        gap: 12px;

        .lyric-secondary-pill {
            width: 42px;
            padding: 3px;
            border-radius: 999px;
            display: flex;
            flex-direction: column;
            align-items: stretch;
            gap: 2px;
            background: rgba(255, 255, 255, 0.12);
            border: 1px solid rgba(255, 255, 255, 0.22);
            backdrop-filter: blur(16px);
            -webkit-backdrop-filter: blur(16px);
            box-shadow: 0 6px 20px rgba(0, 0, 0, 0.28);
            box-sizing: border-box;
            user-select: none;
            transition: opacity 0.25s ease, background 0.25s ease, border-color 0.25s ease, box-shadow 0.25s ease;

            .pill-half {
                height: 34px;
                padding: 0;
                border: none;
                outline: none;
                border-radius: 999px;
                background: transparent;
                color: rgba(255, 255, 255, 0.56);
                font-size: 13px;
                font-weight: 600;
                line-height: 1;
                display: flex;
                align-items: center;
                justify-content: center;
                cursor: pointer;
                transition: background 0.2s ease, color 0.2s ease, transform 0.15s ease;

                &:hover {
                    background: rgba(255, 255, 255, 0.14);
                    color: rgba(255, 255, 255, 0.92);
                }

                &:active {
                    transform: scale(0.94);
                }

                &.is-active {
                    background: rgba(255, 255, 255, 0.26);
                    color: #ffffff;
                    box-shadow: 0 2px 8px rgba(0, 0, 0, 0.18);
                }
            }

            .pill-divider {
                height: 1px;
                margin: 0 7px;
                background: rgba(255, 255, 255, 0.14);
                pointer-events: none;
            }

            &.is-off {
                opacity: 0.3;

                .pill-half {
                    background: transparent;
                    color: rgba(255, 255, 255, 0.72);
                }

                &:hover {
                    opacity: 0.65;
                }
            }
        }

        .lyric-side-btn {
            width: 42px;
            height: 42px;
            padding: 0;
            border-radius: 50%;
            display: flex;
            align-items: center;
            justify-content: center;
            background: rgba(255, 255, 255, 0.12);
            border: 1px solid rgba(255, 255, 255, 0.22);
            backdrop-filter: blur(16px);
            -webkit-backdrop-filter: blur(16px);
            box-shadow: 0 6px 20px rgba(0, 0, 0, 0.28);
            cursor: pointer;
            user-select: none;
            transition: all 0.25s cubic-bezier(0.16, 1, 0.3, 1);

            .btn-icon,
            .secondary-label {
                color: rgba(255, 255, 255, 0.85);
                transition: transform 0.4s cubic-bezier(0.34, 1.56, 0.64, 1), color 0.2s ease, opacity 0.2s ease;
            }

            .secondary-label {
                font-size: 14px;
                font-weight: 600;
                line-height: 1;
            }

            &.is-active {
                background: rgba(255, 255, 255, 0.24);
                border-color: rgba(255, 255, 255, 0.42);

                .secondary-label {
                    color: #ffffff;
                }
            }

            &.is-off {
                opacity: 0.3;

                .secondary-label {
                    color: rgba(255, 255, 255, 0.72);
                }

                &:hover {
                    opacity: 0.65;
                }
            }

            &:hover {
                background: rgba(255, 255, 255, 0.26);
                border-color: rgba(255, 255, 255, 0.45);
                box-shadow: 0 8px 24px rgba(0, 0, 0, 0.36);
                transform: scale(1.08);

                .btn-icon,
                .secondary-label {
                    color: #ffffff;
                }

                .btn-icon {
                    transform: rotate(60deg);
                }
            }

            &:active {
                transform: scale(0.96);
            }
        }

        // 进入从右往左滑入，退出从左往右滑出
        &.lyric-setting-slide-enter-active,
        &.lyric-setting-slide-leave-active {
            transition: transform 0.4s cubic-bezier(0.16, 1, 0.3, 1), opacity 0.35s ease;
        }

        &.lyric-setting-slide-enter-from,
        &.lyric-setting-slide-leave-to {
            transform: translate(calc(100% + 36px), -50%);
            opacity: 0;
        }
    }

    .header-bar {
        width: 100vw;
        height: 60px;
        display: flex;
        justify-content: space-between;
        align-items: center;
        padding: 1rem;
        background: transparent;
        position: fixed;
        top: 0;
        left: 0;
        z-index: 101;
        pointer-events: none;

        .header-drag-region {
            position: absolute;
            top: 0;
            left: 0;
            width: 100%;
            height: 60px;
            -webkit-app-region: drag;
            pointer-events: auto;
        }

        .header-side,
        .header-btns {
            pointer-events: auto;
            -webkit-app-region: no-drag;
            position: relative;
            z-index: 1;
        }

        .header-btns {
            display: flex;
            align-items: center;
            gap: 1rem;
        }

        .header-btn {
            -webkit-app-region: no-drag;
            display: flex;
            align-items: center;
            justify-content: center;
            cursor: pointer;
            border-radius: 50%;
            width: 40px;
            height: 40px;
            background-color: #eeeeee10;

            .btn-icon {
                color: #999;
                opacity: 0.8;
                width: 24px;
                height: 24px;
            }

            &:hover {
                background-color: #eeeeee40;

                .btn-icon {
                    color: #fefefe;
                    opacity: 1;
                }
            }
        }
    }

    .info-container {
        position: absolute;
        top: 50%;
        left: 50%;
        transform: translate(-50%, -50%);
        z-index: 101;
        width: 340px;
        display: flex;
        flex-direction: column;
        align-items: center;
        transition: left 0.6s cubic-bezier(0.25, 1, 0.5, 1), opacity 0.6s cubic-bezier(0.25, 1, 0.5, 1), transform 0.6s cubic-bezier(0.25, 1, 0.5, 1), visibility 0.6s ease;
        user-select: none;

        &.is-immersive-hidden {
            opacity: 0;
            visibility: hidden;
            pointer-events: none;
            transform: translate(-50%, -50%) scale(0.92);
        }

        .glass-cover-card {
            position: relative;
            width: 340px;
            height: 340px;
            margin: 0 auto;
            border-radius: var(--radius-control);
            padding: 10px;
            background: linear-gradient(
                135deg,
                rgba(255, 255, 255, 0.24) 0%,
                rgba(255, 255, 255, 0.07) 50%,
                rgba(255, 255, 255, 0.14) 100%
            );
            border: 1px solid rgba(255, 255, 255, 0.35);
            backdrop-filter: blur(18px) saturate(150%);
            -webkit-backdrop-filter: blur(18px) saturate(150%);
            box-shadow:
                0 20px 52px rgba(0, 0, 0, 0.38),
                0 8px 20px rgba(0, 0, 0, 0.22),
                inset 0 1.5px 2px rgba(255, 255, 255, 0.65),
                inset 0 -1.5px 2px rgba(0, 0, 0, 0.15);
            transform: scale(1);
            transition: transform 0.5s cubic-bezier(0.25, 1, 0.5, 1), box-shadow 0.5s ease;
            box-sizing: border-box;

            &.is-playing {
                transform: translateY(-4px) scale(1.04);
                box-shadow:
                    0 28px 72px rgba(0, 0, 0, 0.46),
                    0 10px 26px rgba(0, 0, 0, 0.28),
                    inset 0 1.5px 2px rgba(255, 255, 255, 0.75),
                    inset 0 -1.5px 2px rgba(0, 0, 0, 0.15);

                .glass-cover-glow {
                    opacity: 0.72;
                }
            }

            .glass-cover-glow {
                position: absolute;
                inset: 6px;
                border-radius: var(--radius-control);
                background: radial-gradient(
                    circle at 50% 50%,
                    rgba(255, 255, 255, 0.24) 0%,
                    rgba(186, 230, 255, 0.10) 48%,
                    transparent 76%
                );
                opacity: 0.45;
                z-index: 0;
                pointer-events: none;
                transition: opacity 0.45s ease;
            }

            .glass-cover-frame {
                position: relative;
                z-index: 1;
                width: 100%;
                height: 100%;
                border-radius: var(--radius-control);
                overflow: hidden;
                background: rgba(0, 0, 0, 0.2);
                box-shadow: inset 0 0 0 1px rgba(255, 255, 255, 0.15);

                .cover-media {
                    width: 100%;
                    height: 100%;
                    object-fit: cover;
                    display: block;
                    border-radius: var(--radius-control);
                }
            }
        }

        .info-content {
            width: 100%;
            margin-top: 22px;
            display: flex;
            flex-direction: column;
            align-items: center;
            gap: 10px;
            text-align: center;
            color: var(--text-primary);

            .info-title {
                width: 100%;
                position: relative;
                overflow: hidden;
                display: flex;
                justify-content: center;
                align-items: center;
                box-sizing: border-box;
                padding: 0 4px;
                min-height: 32px;

                &.is-overflow {
                    justify-content: flex-start;
                    mask-image: linear-gradient(
                        90deg,
                        transparent 0%,
                        black 14px,
                        black calc(100% - 14px),
                        transparent 100%
                    );
                    -webkit-mask-image: linear-gradient(
                        90deg,
                        transparent 0%,
                        black 14px,
                        black calc(100% - 14px),
                        transparent 100%
                    );

                    .marquee-inner {
                        display: inline-flex;
                        white-space: nowrap;
                        will-change: transform;
                        animation: titleMarquee var(--marquee-duration, 12s) linear infinite;
                        animation-play-state: paused;

                        &.is-playing {
                            animation-play-state: running;
                        }
                    }
                }

                .marquee-inner {
                    display: inline-flex;
                    align-items: center;
                    white-space: nowrap;
                    font-size: 23px;
                    font-weight: 700;
                    line-height: 1.3;
                    color: #ffffff;
                    text-shadow: 0 2px 16px rgba(0, 0, 0, 0.45);
                    letter-spacing: 0.2px;

                    .marquee-text {
                        flex-shrink: 0;
                        white-space: nowrap;
                    }

                    .marquee-gap {
                        display: inline-block;
                        width: 48px;
                        flex-shrink: 0;
                    }
                }
            }

            .info-artist {
                width: 100%;
                font-size: 15px;
                font-weight: 500;
                line-height: 1.35;
                color: rgba(255, 255, 255, 0.82);
                overflow: hidden;
                text-overflow: ellipsis;
                white-space: nowrap;
                padding: 0 8px;
                box-sizing: border-box;
                text-shadow: 0 1px 8px rgba(0, 0, 0, 0.35);

                &.is-clickable {
                    cursor: pointer;
                    transition: color 0.18s ease;

                    &:hover {
                        color: rgba(255, 255, 255, 0.98);
                        text-decoration: underline;
                    }
                }
            }

            .info-album-pill {
                display: inline-flex;
                align-items: center;
                gap: 6px;
                max-width: 90%;
                margin-top: 2px;
                padding: 4px 14px;
                border-radius: var(--radius-control);
                background: rgba(255, 255, 255, 0.1);
                border: 1px solid rgba(255, 255, 255, 0.14);
                color: rgba(255, 255, 255, 0.75);
                font-size: 13px;
                font-weight: 400;
                backdrop-filter: blur(8px);
                -webkit-backdrop-filter: blur(8px);
                box-shadow: 0 2px 8px rgba(0, 0, 0, 0.15);
                box-sizing: border-box;

                .album-icon {
                    flex-shrink: 0;
                    color: rgba(255, 255, 255, 0.75);
                }

                .album-text {
                    overflow: hidden;
                    text-overflow: ellipsis;
                    white-space: nowrap;
                }
            }
        }
    }


    .player-lyric {
        z-index: 101;
        position: absolute;
        top: 50%;
        left: 45%;
        transform: translate(0, -50%);
        width: 50vw;
        height: 80vh;
        overflow: hidden;
        transition: left 0.6s cubic-bezier(0.25, 1, 0.5, 1), transform 0.6s cubic-bezier(0.25, 1, 0.5, 1);

        &.is-centered {
            left: 50%;
            transform: translate(-50%, -50%);

            :deep(.lyric-am:not(.pure) .am-lyric) {
                padding-left: 20px;
                padding-right: 20px;
                margin-left: 0;
            }
        }
    }


    .player-spectrum {
        position: absolute;
        left: 50%;
        transform: translateX(-50%);
        width: min(1200px, 92vw);
        height: 46px;
        z-index: 100;
        pointer-events: none;
        transition: bottom 0.6s ease-in-out, opacity 0.3s ease;

        &.docked-panel {
            bottom: 86px;
        }

        &.docked-bottom {
            bottom: 14px;
        }
    }

    .control-panel {
        position: absolute;
        left: 0;
        width: 100%;
        height: 80px;
        z-index: 101;
        bottom: 0;
    }
}

.source-switch-modal-body {
    font-size: 14px;
    line-height: 1.65;
    color: var(--text-secondary);
}
</style>
