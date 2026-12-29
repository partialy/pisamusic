import { isSongPlayable, resolvePlayableSongs } from "@/utils/songAvailability";
import { defineStore } from "pinia";
import { Howl } from "howler"; // 音频播放库
import { ref, computed, toRaw, watch } from "vue";
import type { Song } from "@/types/song";
import { getSongCover } from "../utils/common";
import { GuestPlaybackQuotaError, presentGuestPlaybackQuota } from "@/composables/useGuestPlaybackQuota";
import { getDynamicCover, getPlayableUrlByMusicApi, resolvePlayableTrackByMusicApi } from "@/utils/api/musicAPI";
import electronAPI from "@/utils/electron";
import { normalizeSong } from "@/utils/song";
import { hasLocalPlayback, refreshLocalPlaybackAvailability } from "@/utils/localPlaybackAvailability";
import { sanitizeDynamicCoverUrl } from "@/utils/songCoverUrl";
import {onLibraryIdentityChanged,captureLibraryRevision,isCurrentLibraryRevision} from "@/utils/libraryIdentity";
import { useLibraryStore } from "./library";
import { useSettingStore } from "./settingStore";
import { NoSourceSkipGuard } from "@/utils/noSourceSkipGuard";
import {reorderQueueItems} from "@/utils/queueReorder";
import * as nextQueuePolicy from "@/utils/playNextQueue";
import { useUserStore } from "./user";
import { useSleepTimerStore } from "./sleepTimer";
import { audioAnalysisService } from "@/audioAnalysis/service";
import { useLowPowerStore } from "./lowPower";
import { useEqualizerStore } from "./equalizerStore";
import { useRuntimeConfigStore } from "./runtimeConfig";
import { ALL_SONG_SOURCES } from "@/musicQuality/musicSourceRuntime";
import { listeningPlaybackAdapter } from "@/listening/listeningPlaybackAdapter";
import { reportError } from "@/utils/errorReporter";
import { showLimitedWarning } from "@/utils/limitedMessage";
import {
  getHowlerFormatHint,
  MAX_CONSECUTIVE_PLAYBACK_FAILURES,
  PlayUrlFailureCounter,
  shouldAutoSkipPlaybackFailure,
} from "@/utils/audioPlaybackPolicy";
import {
  isQualitySource,
  PLAYBACK_QUALITY_SETTING_KEY,
  type MusicQualityOption,
  type PlaybackQualityPreference,
  type QualitySource,
} from "@/utils/musicQuality";
import {
  getDefaultQualityKey,
  getQualityAccessLevel,
  isKnownQualityKey,
  isQualityKeyAllowed,
  isSelectablePlaybackQualityKey,
  normalizeQualityKeyForAccess,
} from "@/musicQuality/musicQualityPolicy";
import { audioAnalyser } from "@/utils/audioAnalyser";
import {equalizerService} from "@/utils/equalizerService";
import {resolvePlaybackTuning,type PlaybackTuningConfig} from "@/player/playbackTuning";


// 定义重复播放模式的类型
export type RepeatMode = "all" | "none" | "single" | "random";

export type QueueAppendResult = {
  added: Song[];
  existing: Song[];
  unavailable: Song[];
  cancelled: boolean;
};

type AudioStateSnapshot = {
  volume: number;
  repeatMode: RepeatMode;
  playlist: Song[];
  currentSongId?: string;
};

type InitPlayerOptions = {
  autoPlay?: boolean;
  seek?: number;
  qualityKey?: string;
  localFile?: LocalPlaybackFile;
};

type LocalPlaybackFile = Pick<Song, "id" | "source"> & { url: string };

export type ActiveSourceSwitchState = {
  songKey: string;
  originalSource: string;
  actualSource: string;
  actualSongId: string;
  isSwitched: boolean;
  fromCache: boolean;
};

/**
 * 播放器内部旁路桥接（由统一播放命令层安装）：
 * MediaSession、自然结束续播、失败自动跳过在一起听模式下交给房间状态机接管。
 * 各回调返回 true 表示已接管，audio store 跳过默认行为。
 */
type PlaybackBridge = {
  onTrackEnded: () => boolean;
  onPlaybackFailureAutoSkip: () => boolean;
  mediaPlay: () => boolean;
  mediaPause: () => boolean;
  mediaNext: () => boolean;
  mediaPrev: () => boolean;
  mediaSeek: (seconds: number) => boolean;
};

export const useAudioStore = defineStore("audio", () => {
  const libraryStore = useLibraryStore();
  const settingStore = useSettingStore();
  const noSourceGuard = new NoSourceSkipGuard();
  let noSourceSkipRevision = 0;
  const resetNoSourceGuard = () => { noSourceSkipRevision++; noSourceGuard.reset(); };
  const userStore = useUserStore();
  const lowPowerStore = useLowPowerStore();
  const equalizerStore = useEqualizerStore();
  const runtimeConfig = useRuntimeConfigStore();
  const currentAccessLevel = () => getQualityAccessLevel(userStore);
  // State (状态)
  const player = ref<Howl | null>(null); // Howl音频播放器实例
  const currentSong = ref<Song | null>(null); // 当前播放的歌曲
  const playbackRound = ref(0);
  const playlist = ref<Song[]>([]); // 播放列表
  const playNextQueue = ref<Song[]>([]);
  const isPlaying = ref(false); // 是否正在播放
  const currentTime = ref(0); // 当前播放时间(秒)
  const tuningRoomActive=ref(false);
  const effectivePlaybackRate=ref(1);
  const effectivePitchSemitones=ref(0);
  const tuningError=ref(false);
  let tuningRevision=0;
  const tuningTarget=computed(()=>resolvePlaybackTuning(settingStore.playbackTuning,tuningRoomActive.value));
  const duration = ref(0); // 歌曲总时长(秒)
  const volume = ref(0.8); // 音量(0-1)
  const repeatMode = ref<RepeatMode>("all"); // 重复模式
  const loading = ref(false); // 音频加载状态
  const firstPlay = ref(true);
  const qualityPreference = ref<PlaybackQualityPreference>({});
  const currentEffectiveQualityKey = ref<string>();
  const activeSourceSwitch = ref<ActiveSourceSwitchState | null>(null);
  let policyRecoveryInFlight = false;
  let fallbackAttemptSongKey: string | null = null;
  const failedFallbackCandidates = new Set<string>();
  let fallbackContinuationCount = 0;
  let forceOriginalSourceSongKey: string | null = null;
  const MAX_FALLBACK_CONTINUATIONS = 3;

  const isPlaybackSourceFallbackEnabledFor = (source?: string | null): boolean => {
    if (runtimeConfig.localMode) return false;
    if (source !== "kg") return false;
    const policy = runtimeConfig.playbackSourceFallback;
    return policy?.schemaVersion === 1 && policy?.rules?.kg?.enabled === true;
  };

  const isCurrentSongSwitchedActive = (): boolean => {
    const song = currentSong.value;
    const sw = activeSourceSwitch.value;
    return Boolean(song && sw && sw.isSwitched && sw.songKey === getSongQueueKey(song));
  };

  // 私有变量 - 用于更新播放进度的定时器
  // @ts-ignore
  let progressInterval: NodeJS.Timeout | null = null;
  let restoringState = false;
  let loadStatePromise: Promise<void> | null = null;
  let handlingPlaybackFailure = false;
  let failureSkipCount = 0;
  const playUrlFailures = new PlayUrlFailureCounter();
  let playbackBridge: PlaybackBridge | null = null;
  let localPlaybackFile: LocalPlaybackFile | undefined;
  let playRequestGeneration = 0;
  let pendingStart = false;
  let commentRevision = 0;
  let pendingPlaybackIntents = 0;
  const beginPlaybackIntent = () => {
    resetNoSourceGuard();
    cancelCommentVoice();
    pendingPlaybackIntents++;
    let ended = false;
    return () => { if (!ended) { ended = true; pendingPlaybackIntents--; } };
  };
  type CommentToken = { revision: number; songKey: string; howl: Howl | null; wasPlaying: boolean; cancel: () => void };
  let commentTakeover: CommentToken | null = null;

  const cancelCommentVoice = () => {
    commentRevision++;
    const token = commentTakeover;
    commentTakeover = null;
    token?.cancel();
  };

  const beginCommentVoice = (cancel: () => void): CommentToken | null => {
    const howl = player.value ? toRaw(player.value) : null;
    const media = (howl as any)?._sounds?.[0]?._node as HTMLAudioElement | undefined;
    if (commentTakeover || loading.value || pendingStart || pendingPlaybackIntents > 0 ||
        (howl && howl.state() !== "loaded") || (howl?.playing() && media && (media.seeking || media.readyState < 3))) return null;
    const token: CommentToken = { revision: ++commentRevision, songKey: currentSong.value ? getSongQueueKey(currentSong.value) : "", howl, wasPlaying: !!howl?.playing(), cancel };
    commentTakeover = token;
    if (token.wasPlaying && howl) {
      howl.pause();
      isPlaying.value = false;
      stopProgressUpdate();
      electronAPI.isPlaying(false);
      listeningPlaybackAdapter.paused(currentSong.value, duration.value * 1000);
    }
    return token;
  };

  const endCommentVoice = (token: CommentToken, restore: boolean) => {
    if (commentTakeover !== token) return;
    commentTakeover = null;
    const timer = useSleepTimerStore();
    if (!restore || !token.wasPlaying || token.revision !== commentRevision || pendingStart || loading.value ||
        (timer.enabled && timer.targetTimestamp <= Date.now()) ||
        token.songKey !== (currentSong.value ? getSongQueueKey(currentSong.value) : "") ||
        !player.value || toRaw(player.value) !== token.howl) return;
    if (shouldAttachAudioAnalyser()) void audioAnalyser.resume();
    pendingStart = true;
    token.howl?.play();
    electronAPI.isPlaying(true);
  };

  /** 由统一播放命令层安装一起听旁路桥接 */
  const setPlaybackBridge = (bridge: PlaybackBridge | null): void => {
    playbackBridge = bridge;
  };

  // Getters (计算属性)
  const progress = computed<number>(() => {
    return duration.value > 0 ? (currentTime.value / duration.value) * 100 : 0;
  });

  const origin = computed(() => {
    if (currentSong.value) {
      return currentSong.value.source;
    }
    return "kg";
  });

  // 格式化后的时间显示(MM:SS)
  const formattedTime = computed<string>(() => {
    return formatTime(currentTime.value);
  });

  // Actions (操作方法)

  const shouldAttachAudioAnalyser = (): boolean => {
    const media = (player.value as any)?._sounds?.[0]?._node as HTMLAudioElement | undefined;
    return equalizerService.lanHostActive || equalizerService.hasMediaSource(media) || !lowPowerStore.active || (equalizerStore.enabled && !equalizerStore.abBypass) || tuningTarget.value.pitchSemitones !== 0;
  };

  const attachAudioAnalyserIfNeeded = (): void => {
    if (!shouldAttachAudioAnalyser()) return;
    const audioElement = (player.value as any)?._sounds?.[0]?._node as HTMLAudioElement | undefined;
    if (audioElement) {
      audioAnalyser.attach(audioElement);
    }
    void audioAnalyser.resume();
  };

  const applyPlaybackTuning=async()=>{
    const revision=++tuningRevision;
    const target=tuningTarget.value;
    const instance=player.value?toRaw(player.value):null;
    tuningError.value=false;
    if(!instance||instance.state()!=="loaded"){
      effectivePlaybackRate.value=1;
      effectivePitchSemitones.value=0;
      await equalizerService.setPitchRatio(1);
      return;
    }
    try{
      const element=(instance as any)?._sounds?.[0]?._node as HTMLAudioElement|undefined;
      if(element)element.preservesPitch=true;
      if(instance.rate()!==target.speed)instance.rate(target.speed);
      effectivePlaybackRate.value=instance.rate();
      currentTime.value=Number(instance.seek())||0;
      if(target.pitchSemitones!==0)attachAudioAnalyserIfNeeded();
      const attached=Boolean(element&&(element as any).__pisa_equalizer_connected);
      const applied=await equalizerService.setPitchRatio(attached?target.pitchRatio:1);
      if(target.pitchSemitones!==0&&!attached){
        if(revision===tuningRevision){effectivePitchSemitones.value=0;tuningError.value=true;}
        return;
      }
      if(revision!==tuningRevision||toRaw(player.value)!==instance)return;
      effectivePitchSemitones.value=applied?target.pitchSemitones:0;
      tuningError.value=!applied;
    }catch(error){
      if(revision!==tuningRevision)return;
      tuningError.value=true;
      effectivePitchSemitones.value=0;
      console.warn("变速变调应用失败",error);
      await equalizerService.setPitchRatio(1);
    }
  };
  const setTuningRoomActive=(active:boolean)=>{
    if(tuningRoomActive.value===active)return;
    tuningRoomActive.value=active;
  };
  const updatePlaybackTuning=async(patch:Partial<PlaybackTuningConfig>)=>{
    if(tuningRoomActive.value||playbackBridge?.onPlaybackFailureAutoSkip())return false;
    await settingStore.updatePlaybackTuning(patch);
    return true;
  };
  watch(tuningTarget,()=>{void applyPlaybackTuning();},{flush:"sync"});

  /**
   * 初始化音频播放器
   * @param url 音频文件URL
   */
  const initPlayer = (url: string, options: InitPlayerOptions = {}): void => {
    cancelCommentVoice();
    destroyPlayer(); // 先销毁现有的播放器
    localPlaybackFile = options.localFile;
    currentEffectiveQualityKey.value = options.qualityKey;

    const autoPlay = options.autoPlay ?? true;
    const seekTo = Math.max(0, options.seek ?? 0);
    let trackEnded = false;

    pendingStart = autoPlay;
    const instance = new Howl({
      src: [url],
      format: getHowlerFormatHint(url),
      html5: true, // 使用HTML5 Audio API
      volume: volume.value,
      onplay: () => {
        if (toRaw(player.value) !== instance) return;
        if (commentTakeover) { instance.pause(); return; }
        if (trackEnded) {
          trackEnded = false;
          playbackRound.value++;
        }
        pendingStart = false;
        failureSkipCount = 0;
        playUrlFailures.reset();
        resetNoSourceGuard();
        handlingPlaybackFailure = false;
        isPlaying.value = true;
        attachAudioAnalyserIfNeeded();
        void applyPlaybackTuning();
        startProgressUpdate(); // 开始更新播放进度
        if (currentSong.value) {
          listeningPlaybackAdapter.active(currentSong.value, duration.value * 1000);
        }
      },
      onpause: () => {
        if (toRaw(player.value) !== instance || instance.playing()) return;
        isPlaying.value = false;
        stopProgressUpdate();
        updateCurrentTime();
        persistHistoryPosition(true);
        listeningPlaybackAdapter.paused(currentSong.value, duration.value * 1000);
      },
      onstop: () => {
        if (toRaw(player.value) !== instance) return;
        isPlaying.value = false;
        stopProgressUpdate();
        updateCurrentTime();
        persistHistoryPosition(true);
        listeningPlaybackAdapter.paused(currentSong.value, duration.value * 1000);
      },
      onend: () => {
        if (toRaw(player.value) !== instance) return;
        trackEnded = true;
        handleTrackEnd();
      },
      onload: () => {
        if (toRaw(player.value) !== instance) return;
        if (player.value) {
          if (shouldAttachAudioAnalyser()) {
            const audioElement = (player.value as any)?._sounds?.[0]?._node as HTMLAudioElement | undefined;
            if (audioElement) {
              audioAnalyser.attach(audioElement);
            }
          }
          void applyPlaybackTuning();
          duration.value = player.value.duration(); // 获取歌曲总时长
          initMediaSession();
          if (seekTo > 0) {
            const targetTime = Math.min(seekTo, duration.value || seekTo);
            player.value.seek(targetTime);
            currentTime.value = targetTime;
          }
          if (autoPlay && pendingStart && !commentTakeover) {
            if (shouldAttachAudioAnalyser()) {
              void audioAnalyser.resume();
            }
            player.value.play();
          } else {
            isPlaying.value = false;
          }
        }
      },
      onseek: () => {
        if (toRaw(player.value) !== instance) return;
        updateCurrentTime();
        persistHistoryPosition(true);
      }, // 跳转时的处理
      onloaderror: (_id, error) => {
        void electronAPI?.reportError(new Error(String(error)), { diagnosticCategory: "playback", stage: "load" });
        if (toRaw(player.value) !== instance) return;
        if (retryWithoutLocalFile()) return;
        if (!isCurrentPlaybackQualityAllowed()) { void recoverCurrentQuality(isPlaying.value || pendingStart); return; }
        if (tryFallbackContinuation()) return;
        pendingStart = false;
        listeningPlaybackAdapter.terminal(currentSong.value, duration.value * 1000, "error");
        handlePlaybackFailure();
      },
      onplayerror: (_id, error) => {
        void electronAPI?.reportError(new Error(String(error)), { diagnosticCategory: "playback", stage: "play" });
        if (toRaw(player.value) !== instance) return;
        if (retryWithoutLocalFile()) return;
        if (!isCurrentPlaybackQualityAllowed()) { void recoverCurrentQuality(isPlaying.value || pendingStart); return; }
        if (tryFallbackContinuation()) return;
        pendingStart = false;
        listeningPlaybackAdapter.terminal(currentSong.value, duration.value * 1000, "error");
        handlePlaybackFailure();
      },
    });
    player.value = instance;
  };

  /**
   * 初始化 MediaSession
   */
  const initMediaSession = () => {
    if (!("mediaSession" in navigator)) return;
    // MediaSession 是系统级旁路入口：一起听模式必须先交给房间状态机
    navigator.mediaSession.setActionHandler("play", () => {
      if (playbackBridge?.mediaPlay()) return;
      play();
    });
    navigator.mediaSession.setActionHandler("pause", () => {
      if (playbackBridge?.mediaPause()) return;
      pause();
    });
    navigator.mediaSession.setActionHandler("previoustrack", () => {
      if (playbackBridge?.mediaPrev()) return;
      prev();
    });
    navigator.mediaSession.setActionHandler("nexttrack", () => {
      if (playbackBridge?.mediaNext()) return;
      next();
    });
    // 跳转进度
    navigator.mediaSession.setActionHandler("seekto", (event) => {
      if (event.seekTime == null) return;
      if (playbackBridge?.mediaSeek(event.seekTime)) return;
      seek(event.seekTime);
    });
    navigator.mediaSession.metadata = new window.MediaMetadata({
      title: currentSong.value?.name,
      artist: currentSong.value?.singer,
      album: currentSong.value?.album,
      artwork: [
        {
          src: currentSong.value ? getSongCover(currentSong.value, 240) : "",
          sizes: "240x240",
          type: "image/png",
        },
      ],
    });
  };

  /**
   * 播放歌曲
   * @param song 要播放的歌曲(可选)
   */
  const play = async (
    song?: Song | null,
    automaticNoSource = false,
    initialPosition = 0,
    canApply: () => boolean = () => true,
    options: { skipLocalFile?: boolean; autoPlay?: boolean; skipHistory?: boolean } = {},
  ): Promise<void> => {
    if(!canApply())return;
    if (!automaticNoSource) resetNoSourceGuard();
    cancelCommentVoice();
    const requestGeneration = ++playRequestGeneration;
    let shouldSignalPlay = false;
    let preparedLocalFile: LocalPlaybackFile | undefined;
    try {
      loading.value = true;
      if (firstPlay.value) {
        firstPlay.value = false;
        if (!song) {
          song = currentSong.value || playlist.value[0] || null;
        }
      }
      if (!song && currentSong.value) {
        const [resolved] = await resolvePlayableSongs([currentSong.value]);
        if (requestGeneration !== playRequestGeneration || !canApply()) return;
        if (!isSongPlayable(resolved)) {
          window.$message?.info?.("当前歌曲在此设备不可播放");
          return;
        }
      }
      if (song) {
        [song] = await resolvePlayableSongs([song]);
        if (requestGeneration !== playRequestGeneration || !canApply()) return;
        if (!isSongPlayable(song)) {
          window.$message?.info?.(song.source === "local" ? "本地文件不可用，请在来源设备播放" : "该歌曲不可播放");
          return;
        }
        const inRoom = playbackBridge?.onPlaybackFailureAutoSkip() === true;
        const allowOfflineAttempt = runtimeConfig.localMode && !inRoom &&
          (hasLocalPlayback(song) || options.skipLocalFile);
        if (song.source !== "local" && !allowOfflineAttempt && !runtimeConfig.can(song.source, "play") && !isPlaybackSourceFallbackEnabledFor(song.source)) {
          window.$message?.info?.("当前音源暂不可播放");
          return;
        }
        const nextSongKey = getSongQueueKey(song);
        if (fallbackAttemptSongKey !== nextSongKey) {
          fallbackAttemptSongKey = nextSongKey;
          forceOriginalSourceSongKey = null;
          failedFallbackCandidates.clear();
          fallbackContinuationCount = 0;
        }
        const resolvedTrack = await resolvePlayableTrackByMusicApi(
          song,
          getPreferredQualityKey(song.source),
          {
            triggerReason: "initial",
            excludedCandidates: [...failedFallbackCandidates],
            listenTogetherActive: inRoom,
            skipLocalFile: options.skipLocalFile,
          },
        );
        if (resolvedTrack.url && (song.source === "local" || resolvedTrack.fromLocalFile)) {
          preparedLocalFile = { id: song.id, source: song.source, url: resolvedTrack.url };
        }
        if (requestGeneration !== playRequestGeneration || !canApply()) return;
        if (!inRoom && !options.skipLocalFile && !resolvedTrack.fromLocalFile && hasLocalPlayback(song)) {
          void refreshLocalPlaybackAvailability();
        }
        if (resolvedTrack.noAvailableSource) {
          activeSourceSwitch.value = null;
          stopAfterNoAvailableSource(resolvedTrack.message || "该歌曲无可用源", song, resolvedTrack.originExhausted, canApply);
          return;
        }
        const effectiveKey = resolvedTrack.qualityKey;
        song.url = resolvedTrack.url;
        if (!song.url) {
          throw new Error("play url is empty");
        }
        playUrlFailures.reset();
        resetNoSourceGuard();
        if (resolvedTrack.isSwitched && resolvedTrack.actualSource && resolvedTrack.actualSongId) {
          activeSourceSwitch.value = {
            songKey: nextSongKey,
            originalSource: song.source,
            actualSource: resolvedTrack.actualSource,
            actualSongId: resolvedTrack.actualSongId,
            isSwitched: true,
            fromCache: Boolean(resolvedTrack.fromCache),
          };
        } else {
          activeSourceSwitch.value = null;
        }
        if (preparedLocalFile) {
          const committed = await electronAPI.commitLocalPlayback(preparedLocalFile).then(() => true, () => false);
          if (requestGeneration !== playRequestGeneration || !canApply()) return;
          if (!committed) {
            if (!resolvedTrack.fromLocalFile) throw new Error("本地播放预留已失效");
            electronAPI.releaseLocalPlayback(preparedLocalFile);
            preparedLocalFile = undefined;
            void refreshLocalPlaybackAvailability();
            await play(song, automaticNoSource, initialPosition, canApply, { ...options, skipLocalFile: true });
            return;
          }
        }
        if (currentSong.value && (currentSong.value.id !== song.id || currentSong.value.source !== song.source)) {
          listeningPlaybackAdapter.terminal(currentSong.value, duration.value * 1000, "manual_next");
        }
        currentTime.value = initialPosition;
        duration.value = 0;
        currentSong.value = song;
        playbackRound.value++;
        if (!options.skipHistory) recordPlayHistory(song);
        initPlayer(song.url, {
          qualityKey: effectiveKey,
          seek: initialPosition,
          autoPlay: options.autoPlay,
          localFile: preparedLocalFile,
        });
        // 先卸载旧播放器，再发布包含 main 预留 token 的瞬时 DTO；持久化仍走裁剪 DTO。
        electronAPI.changeCurrentSong({ ...normalizeSong(song), url: song.url });
        preparedLocalFile = undefined;
        shouldSignalPlay = options.autoPlay !== false;
        return;
      }

      if (currentSong.value && !isCurrentPlaybackQualityAllowed()) {
        await recoverCurrentQuality(true);
        return;
      }
      if (currentSong.value && !player.value) { await play(currentSong.value); return; }
      if (player.value) {
        if (shouldAttachAudioAnalyser()) {
          void audioAnalyser.resume();
        }
        pendingStart = !player.value.playing();
        player.value.play(); // 开始播放
        shouldSignalPlay = true;
      }
    } catch (error) {
      if (requestGeneration !== playRequestGeneration || !canApply()) return;
      loading.value = false;
      if (error instanceof GuestPlaybackQuotaError) {
        presentGuestPlaybackQuota(error.failure);
        return;
      }
      console.error("播放歌曲失败:", error);
      void reportError(error, {
        scope: "audio",
        action: "play",
        songId: song?.id || currentSong.value?.id,
        source: song?.source || currentSong.value?.source,
      });
      if (error instanceof Error && error.message === "play url is empty") {
        handlePlayUrlFailure(song ?? currentSong.value, "播放地址获取失败", canApply);
        return;
      }
      handlePlaybackFailure();
    } finally {
      if (preparedLocalFile) electronAPI.releaseLocalPlayback(preparedLocalFile);
      if (requestGeneration === playRequestGeneration) loading.value = false;
      if (shouldSignalPlay && requestGeneration === playRequestGeneration) {
        electronAPI.isPlaying(true);
      }
    }
  };

  const retryWithoutLocalFile = (): boolean => {
    const song = currentSong.value;
    const file = localPlaybackFile;
    if (!file || !song || song.source === "local" || playbackBridge?.onPlaybackFailureAutoSkip()) return false;
    if (loading.value) return true;
    const generation = ++playRequestGeneration;
    const autoPlay = isPlaying.value || pendingStart;
    const position = currentTime.value;
    loading.value = true;
    const stillCurrent = () => generation === playRequestGeneration && localPlaybackFile === file;
    void electronAPI.reportLocalPlaybackFailure(file).catch(() => {}).then(() => {
      void refreshLocalPlaybackAvailability();
      if (!stillCurrent()) return;
      loading.value = false;
      if (playbackBridge?.onPlaybackFailureAutoSkip()) return;
      destroyPlayer();
      isPlaying.value = false;
      electronAPI.isPlaying(false);
      void play(song, false, position, () => !playbackBridge?.onPlaybackFailureAutoSkip(), {
        skipLocalFile: true,
        autoPlay,
        skipHistory: true,
      });
    });
    return true;
  };

  // 暂停播放
  const pause = (): void => {
    resetNoSourceGuard();
    cancelCommentVoice();
    playRequestGeneration++;
    pendingStart = false;
    loading.value = false;
    if (player.value) {
      player.value.pause();
      isPlaying.value = false;
      stopProgressUpdate();
      electronAPI.isPlaying(false);
      listeningPlaybackAdapter.paused(currentSong.value, duration.value * 1000);
    }
  };

  // 切换播放/暂停状态
  const togglePlay = (): void => {
    isPlaying.value ? pause() : play();
  };

  /**
   *
   * @param list 播放列表
   * @param _play 是否播放
   */
  const setPlaylist = async (list: Song[], _play?: Boolean) => {
    list = (await resolvePlayableSongs(list)).filter(isSongPlayable);
    if (playlist.value.length == 0) {
      playlist.value = list;
    } else {
      playlist.value = [...playlist.value, ...list];
    }

    if (_play && list.length) {
      await play(list[0]);
    }
  };

  /** 可用性解析结束后再读取当前队列，并同步去重追加，返回本次真实结果。 */
  const appendUniqueToPlaylist = async (songs: Song[], canApply: () => boolean = () => true): Promise<QueueAppendResult> => {
    const resolved = await resolvePlayableSongs(songs);
    const result: QueueAppendResult = { added: [], existing: [], unavailable: [], cancelled: false };
    if (!canApply()) { result.cancelled = true; return result; }
    const keyOf = (song: Song) => `${song.source}:${song.id}`;
    const known = new Set(playlist.value.map(keyOf));
    for (let index = 0; index < songs.length; index++) {
      const original = songs[index], playable = resolved[index];
      if (!isSongPlayable(playable)) { result.unavailable.push(original); continue; }
      const key = keyOf(playable);
      if (known.has(key)) result.existing.push(original);
      else { known.add(key); result.added.push(playable); }
    }
    if (result.added.length) playlist.value = [...playlist.value, ...result.added];
    return result;
  };

  /**
   * 切换列表
   * @param list song[]
   * @param autoPlay default = true
   */
  const switchPlayList = async (list: Song[], autoPlay: Boolean = true) => {
    resetNoSourceGuard();
    list = (await resolvePlayableSongs(list)).filter(isSongPlayable);
    playlist.value = list;
    playNextQueue.value = [];
    if (list.length && autoPlay) {
      await play(list[0]);
    }
  };

  /**
   * 移除歌曲
   * @param song
   */
  const restoreQueueHistory = async (queue: Song[], current: Song, position: number, pending: Song[], canApply: () => boolean): Promise<boolean> => {
    const resolved = (await resolvePlayableSongs(queue)).filter(isSongPlayable);
    if (!canApply() || playbackBridge?.onPlaybackFailureAutoSkip()) return false;
    const target = resolved.find(item => getSongQueueKey(item) === getSongQueueKey(current));
    if (!target) return false;
    const next = nextQueuePolicy.restorePlayNext(resolved,pending);
    playlist.value = resolved;
    playNextQueue.value = next;
    await play(target,false,Number.isFinite(position)?Math.max(0,position):0,()=>canApply()&&!playbackBridge?.onPlaybackFailureAutoSkip());
    return canApply() && currentSong.value !== null && getSongQueueKey(currentSong.value) === getSongQueueKey(target) && player.value !== null;
  };
  const reorderQueue = (from: number, to: number): boolean => {
    if (playbackBridge?.onPlaybackFailureAutoSkip()) return false;
    const list=reorderQueueItems(playlist.value,from,to);if(!list)return false;playlist.value=list;resetNoSourceGuard();return true;
  };
  const removeFromPlaylist = (song: Song): void => {
    const songKey = getSongQueueKey(song);
    removePlayNextItem(song);
    playlist.value = playlist.value.filter((s) => getSongQueueKey(s) !== songKey);
  };

  /**
   * 插播
   * @param song
   */
  const nextPlay = (song: Song): void => {
    if (playbackBridge?.onPlaybackFailureAutoSkip() || !isSongPlayable(song)) return;
    const key = getSongQueueKey(song);
    const pending = nextQueuePolicy.enqueuePlayNext(playNextQueue.value,song);
    if (!pending) return;
    if (!playlist.value.some(item => getSongQueueKey(item) === key)) {
      playlist.value = [...playlist.value, song];
    }
    playNextQueue.value = pending;
    resetNoSourceGuard();
    window.$message?.success?.("已添加到下一首播放");
  };

  const reorderPlayNext = (from: number, to: number): boolean => {
    if (playbackBridge?.onPlaybackFailureAutoSkip()) return false;
    const reordered = nextQueuePolicy.reorderPlayNext(playNextQueue.value, from, to);
    if (!reordered) return false;
    playNextQueue.value = reordered;
    resetNoSourceGuard();
    return true;
  };
  const removePlayNextItem = (song: Song): boolean => {
    if (playbackBridge?.onPlaybackFailureAutoSkip()) return false;
    const filtered = nextQueuePolicy.removePlayNext(playNextQueue.value,song);
    if (filtered.length === playNextQueue.value.length) return false;
    playNextQueue.value = filtered;
    resetNoSourceGuard();
    return true;
  };
  const clearPlayNext = (): boolean => {
    if (playbackBridge?.onPlaybackFailureAutoSkip()) return false;
    playNextQueue.value = nextQueuePolicy.clearPlayNext();
    resetNoSourceGuard();
    return true;
  };
  const consumePlayNext = (): Song | undefined => {
    if (playbackBridge?.onPlaybackFailureAutoSkip()) return;
    const {song,remaining} = nextQueuePolicy.consumePlayNext(playNextQueue.value);
    if (song) playNextQueue.value = remaining;
    return song;
  };

  /**
   * 销毁播放器实例
   */
  const reset = (): void => {
    resetNoSourceGuard();
    playUrlFailures.reset();
    cancelCommentVoice();
    playRequestGeneration++;
    listeningPlaybackAdapter.terminal(currentSong.value, duration.value * 1000, "stop");
    destroyPlayer(); // 销毁播放器
    activeSourceSwitch.value = null;
    fallbackAttemptSongKey = null;
    failedFallbackCandidates.clear();
    fallbackContinuationCount = 0;
    playlist.value = []; // 清空播放列表
    playNextQueue.value = [];
    currentSong.value = null; // 清空当前歌曲
    currentTime.value = 0; // 重置当前播放时间
    duration.value = 0; // 重置歌曲总时长
    volume.value = 0.8; // 重置音量
    repeatMode.value = "all"; // 重置重复模式
  };

  let fmNextInterceptor: (() => Promise<boolean> | boolean) | null = null;
  let fmEndedInterceptor: (() => Promise<boolean> | boolean) | null = null;

  const setFmNextInterceptor = (fn: (() => Promise<boolean> | boolean) | null): void => {
    fmNextInterceptor = fn;
  };

  const setFmEndedInterceptor = (fn: (() => Promise<boolean> | boolean) | null): void => {
    fmEndedInterceptor = fn;
  };

  const runDefaultNext = (): void => {
    if (!playlist.value.length) return;
    if (playlist.value.length === 1 || repeatMode.value === "single") {
      play(currentSong.value ?? playlist.value[0]);
      return;
    }
    if (repeatMode.value == "none") {
      const index = playlist.value.findIndex(
        (s) => s.id === currentSong.value?.id
      );
      if (index == playlist.value.length - 1) {
        pause();
        destroyPlayer();
        return;
      }
    }

    const nextIndex = repeatMode.value === "random"
      ? getRandomIndex()
      : (getCurrentIndex() + 1) % playlist.value.length;
    play(playlist.value[nextIndex]);
  };

  const runNextWithFm = (fallback: () => void, onHandled?: () => void): void => {
    if (fmNextInterceptor) {
      const handled = fmNextInterceptor();
      if (handled === true) {
        onHandled?.();
        return;
      }
      if (handled) {
        void handled.then((tookOver) => {
          if (tookOver) onHandled?.();
          else fallback();
        }, error => {
          void reportError(error, { scope: "audio", action: "fmNext" });
          fallback();
        });
        return;
      }
    }
    fallback();
  };

  /** 播放下一首 */
  const next = (): void => {
    cancelCommentVoice();
    resetNoSourceGuard();
    const pending = consumePlayNext();
    if (pending) { void play(pending); return; }
    runNextWithFm(runDefaultNext);
  };

  /**
   * 播放上一首
   */
  const prev = (): void => {
    cancelCommentVoice();
    if (!playlist.value.length) return;
    if (playlist.value.length === 1) {
      play(playlist.value[0]);
      return;
    }

    const currentIndex = playlist.value.findIndex(
      (s) => s.id === currentSong.value?.id
    );
    // 计算上一首的索引(循环处理)
    const prevIndex =
      (currentIndex - 1 + playlist.value.length) % playlist.value.length;
    play(playlist.value[prevIndex]);
  };

  /**
   * 跳转到指定时间
   * @param time 要跳转的时间(秒)
   */
  const seek = (time: number): void => {
    cancelCommentVoice();
    if (player.value) {
      player.value.seek(time);
      updateCurrentTime();
    }
  };

  /**
   * 设置音量
   * @param val 音量值(0-1)
   */
  const setVolume = (val: number): void => {
    volume.value = val;
    if (player.value) {
      player.value.volume(val);
    }
  };

  watch(()=> volume.value,()=>{
    setVolume(volume.value)
  })

  // 切换重复播放模式
  const toggleRepeat = (): void => {
    const modes: RepeatMode[] = ["single", "random", "all"];
    const currentIndex = modes.indexOf(repeatMode.value);
    repeatMode.value = modes[(currentIndex + 1) % modes.length];
  };

  const switchCurrentQuality = async (option: MusicQualityOption) => {
    cancelCommentVoice();
    const song = currentSong.value;
    if (!song || /^pc:(kg|wy):/.test(song.id) || !isQualitySource(song.source) || option.source !== song.source || !runtimeConfig.can(song.source, "quality")) {
      window.$message.warning("当前歌曲不支持切换音质");
      return false;
    }
    const access = currentAccessLevel();
    if (!isSelectablePlaybackQualityKey(option.source, option.key, access, runtimeConfig.bootstrapSnapshot)) {
      window.$message.warning("当前音质不可用");
      return false;
    }

    if (isCurrentSongSwitchedActive()) {
      await setPreferredQualityKey(option.source, option.key);
      window.$message.success(`已切换到 ${option.shortLabel}`);
      return true;
    }

    const requestGeneration = ++playRequestGeneration;
    const position = currentTime.value;
    const shouldResume = isPlaying.value;
    const previousUrl = song.url;
    loading.value = true;
    try {
      const routedNonVip = runtimeConfig.lowestQualityRouteEnabled && access !== "vip" && option.source !== "cloud" && option.source !== "kg-lite";
      if (routedNonVip && currentEffectiveQualityKey.value === getPreferredQualityKey(option.source)) {
        await setPreferredQualityKey(option.source, option.key);
        window.$message.success(`已切换到 ${option.shortLabel}`);
        return true;
      }
      let effectiveKey: string | undefined;
      const nextUrl = await getPlayableUrlByMusicApi(
        song,
        option.key,
        key => { effectiveKey = key; },
        { skipLocalFile: true, allowFallback: option.source === "kg-lite" ? false : undefined },
      );
      if (requestGeneration !== playRequestGeneration) return false;
      if (!nextUrl) throw new Error("play url is empty");
      if (routedNonVip || effectiveKey === option.key) await setPreferredQualityKey(option.source, option.key);
      if (requestGeneration !== playRequestGeneration) return false;
      if (routedNonVip && nextUrl === previousUrl) {
        window.$message.success(`已切换到 ${option.shortLabel}`);
        return true;
      }
      const nextSong = { ...song, url: nextUrl };
      currentSong.value = nextSong;
      replaceSongInPlaylist(nextSong);
      initPlayer(nextUrl, { autoPlay: shouldResume, seek: position, qualityKey: effectiveKey });
      electronAPI.changeCurrentSong({ ...normalizeSong(nextSong), url: nextUrl });
      if (!routedNonVip && effectiveKey !== option.key) { window.$message.info("播放音质已自动调整"); return false; }
      window.$message.success(`已切换到 ${option.shortLabel}`);
      return true;
    } catch (error) {
      if (requestGeneration !== playRequestGeneration) return false;
      song.url = previousUrl;
      if (error instanceof GuestPlaybackQuotaError) { presentGuestPlaybackQuota(error.failure); return false; }
      void reportError(error, {
        scope: "audio",
        action: "switchCurrentQuality",
        songId: song.id,
        source: song.source,
        qualityKey: option.key,
      });
      window.$message.error("音质切换失败，已保留当前播放");
      console.log("切换音质失败:", error);
      return false;
    } finally {
      if (requestGeneration === playRequestGeneration) loading.value = false;
    }
  };

  const getPreferredQualityKey = (source?: Song["source"], forDownload = false) => {
    if (!source || !isQualitySource(source)) return undefined;
    const access = currentAccessLevel();
    const saved = qualityPreference.value[source];
    if ((forDownload || access === "vip") && !saved && source !== "kg" && source !== "wy" && source !== "cloud") {
      return undefined;
    }
    return normalizeQualityKeyForAccess(source, saved, access, runtimeConfig.bootstrapSnapshot, forDownload);
  };

  const getDisplayQualityKey = (source?: Song["source"]) => {
    if (!source || !isQualitySource(source)) return "";
    const access = currentAccessLevel();
    if (runtimeConfig.lowestQualityRouteEnabled && access !== "vip" && source !== "cloud") {
      return qualityPreference.value[source] || getDefaultQualityKey(source, access, runtimeConfig.bootstrapSnapshot);
    }
    return currentEffectiveQualityKey.value || getPreferredQualityKey(source) || "";
  };

  const setPreferredQualityKey = async (source: QualitySource, qualityKey: string) => {
    const access = currentAccessLevel();
    if (!isSelectablePlaybackQualityKey(source, qualityKey, access, runtimeConfig.bootstrapSnapshot)) {
      return;
    }
    const nextPreference: PlaybackQualityPreference = {
      ...toRaw(qualityPreference.value),
      [source]: qualityKey,
    };
    qualityPreference.value = nextPreference;
    await electronAPI.setSetting(PLAYBACK_QUALITY_SETTING_KEY, nextPreference, 1);
  };

  const isCurrentPlaybackQualityAllowed = () => {
    if (localPlaybackFile) return true;
    if (isCurrentSongSwitchedActive()) return true;
    const song = currentSong.value;
    if (!song || /^pc:(kg|wy):/.test(song.id) || !isQualitySource(song.source) || song.source === "cloud" || !player.value) return true;
    return isQualityKeyAllowed(song.source, currentEffectiveQualityKey.value, currentAccessLevel(), runtimeConfig.bootstrapSnapshot);
  };

  const recoverCurrentQuality = async (autoPlay: boolean) => {
    const song = currentSong.value;
    if (!song || /^pc:(kg|wy):/.test(song.id) || !isQualitySource(song.source) || song.source === "cloud" || policyRecoveryInFlight) return;
    const position = currentTime.value;
    const generation = ++playRequestGeneration;
    policyRecoveryInFlight = true;
    pendingStart = false;
    player.value?.pause();
    destroyPlayer();
    isPlaying.value = false;
    electronAPI.isPlaying(false);
    loading.value = true;
    try {
      let effectiveKey: string | undefined;
      const url = await getPlayableUrlByMusicApi(
        song,
        getPreferredQualityKey(song.source),
        key => { effectiveKey = key; },
        { skipLocalFile: true },
      );
      if (generation !== playRequestGeneration || currentSong.value !== song) return;
      if (!url || !effectiveKey || !isQualityKeyAllowed(song.source, effectiveKey, currentAccessLevel(), runtimeConfig.bootstrapSnapshot)) {
        showLimitedWarning("播放音质策略已变化，请重新播放");
        return;
      }
      const nextSong = { ...song, url };
      currentSong.value = nextSong;
      replaceSongInPlaylist(nextSong);
      initPlayer(url, { autoPlay, seek: position, qualityKey: effectiveKey });
    } catch (error) {
      if (generation === playRequestGeneration && error instanceof GuestPlaybackQuotaError) presentGuestPlaybackQuota(error.failure);
    } finally {
      policyRecoveryInFlight = false;
      if (generation === playRequestGeneration) loading.value = false;
    }
  };

  watch(() => [currentAccessLevel(), runtimeConfig.nonVipQualityCount, runtimeConfig.lowestQualityRouteEnabled, runtimeConfig.musicSources], () => {
    if (loading.value || policyRecoveryInFlight || isCurrentPlaybackQualityAllowed()) return;
    void recoverCurrentQuality(isPlaying.value || pendingStart);
  }, { deep: true });

  // 私有方法

  const NORMAL_PROGRESS_INTERVAL_MS = 300;
  const LOW_POWER_PROGRESS_INTERVAL_MS = 2500;

  /**
   * 开始更新播放进度（低能耗模式降频至 2.5s 校准，正常模式 300ms）
   */
  const startProgressUpdate = (): void => {
    stopProgressUpdate();
    const intervalMs = lowPowerStore.active
      ? LOW_POWER_PROGRESS_INTERVAL_MS
      : NORMAL_PROGRESS_INTERVAL_MS;
    progressInterval = setInterval(updateCurrentTime, intervalMs);
  };

  // 停止更新播放进度
  const stopProgressUpdate = (): void => {
    if (progressInterval) {
      clearInterval(progressInterval);
      progressInterval = null;
    }
  };

  let lastHistoryPositionSave = 0;
  const persistHistoryPosition = (force = false) => {
    if (restoringState || playbackBridge?.onPlaybackFailureAutoSkip() || !currentSong.value ||
        playlist.value.some(s => /^pc:(kg|wy):/.test(s.id)) ||
        /^pc:(kg|wy):/.test(currentSong.value.id)) return;
    const now = Date.now();
    if (!force && now - lastHistoryPositionSave < 5000) return;
    lastHistoryPositionSave = now;
    const song = {source:currentSong.value.source,id:currentSong.value.id};
    const position = currentTime.value;
    void captureLibraryRevision().then(revision => {
      if (!isCurrentLibraryRevision(revision) || playbackBridge?.onPlaybackFailureAutoSkip()) return;
      return electronAPI.updateQueueHistoryPosition(song,position,revision);
    }).catch(error=>console.warn("保存历史队列进度失败",error));
  };

  // 更新当前播放时间
  const updateCurrentTime = (): void => {
    if (player.value) {
      currentTime.value = player.value.seek();
      persistHistoryPosition();
      if (!loading.value && !policyRecoveryInFlight && !isCurrentPlaybackQualityAllowed()) void recoverCurrentQuality(isPlaying.value || pendingStart);
    }
  };

  /**
   * 处理歌曲结束时的逻辑
   */
  const handleTrackEnd = (): void => {
    cancelCommentVoice();
    listeningPlaybackAdapter.terminal(currentSong.value, duration.value * 1000, "natural_end");

    // 一起听模式：房主按房间队列推进 / 成员等待房主指令，本地 repeatMode 不生效
    if (playbackBridge?.onTrackEnded()) return;

    // 定时关闭：等待当前歌曲播完判定
    const sleepTimerStore = useSleepTimerStore();
    if (sleepTimerStore.onSongEnded()) {
      isPlaying.value = false;
      return;
    }

    const runDefaultEnd = () => {
      if (playNextQueue.value.length) {
        next();
      } else if (repeatMode.value === "single") {
        // 单曲循环模式下重新播放当前歌曲
        play(currentSong.value);
      } else if (repeatMode.value === "all" || repeatMode.value === "random") {
        // 列表循环或随机播放模式下播放下一首
        next();
      } else {
        // 其他情况停止播放
        isPlaying.value = false;
      }
    };

    if (fmEndedInterceptor) {
      const handled = fmEndedInterceptor();
      if (handled === true) return;
      if (handled && typeof (handled as Promise<boolean>).then === "function") {
        void (handled as Promise<boolean>).then((tookOver) => {
          if (!tookOver) runDefaultEnd();
        });
        return;
      }
    }

    runDefaultEnd();
  };

  // 销毁播放器实例
  const destroyPlayer = (): void => {
    cancelCommentVoice();
    pendingStart = false;
    stopProgressUpdate();
    tuningRevision++;
    effectivePlaybackRate.value=1;
    effectivePitchSemitones.value=0;
    void equalizerService.setPitchRatio(1);
    equalizerService.releaseMedia();
    currentEffectiveQualityKey.value = undefined;
    if (player.value) {
      player.value.off(); // 移除所有事件监听
      player.value.stop(); // 停止播放
      player.value.unload();
      player.value = null;
    }
    if (localPlaybackFile) {
      electronAPI.releaseLocalPlayback(localPlaybackFile);
      localPlaybackFile = undefined;
    }
  };

  /**
   * 格式化时间为MM:SS格式
   * @param seconds 总秒数
   * @returns 格式化后的时间字符串
   */
  const formatTime = (seconds: number): string => {
    const mins = Math.floor(seconds / 60);
    const secs = Math.floor(seconds % 60);
    return `${mins}:${secs < 10 ? "0" : ""}${secs}`;
  };

  /**
   * 获取随机索引(用于随机播放)
   * @returns 随机索引
   */
  const getRandomIndex = (): number => {
    return Math.floor(Math.random() * playlist.value.length);
  };

  // 监听状态变化并持久化到localStorage
  watch(
    [volume, repeatMode, playlist, playNextQueue, currentSong],
    () => {
      saveState();
    },
    { deep: true }
  );

  const fetchWYCover = async () => {
    const song = currentSong.value;
    if (!song) return;
    if (song.d_cover && !sanitizeDynamicCoverUrl(song.d_cover)) {
      song.d_cover = undefined;
    }
    if (lowPowerStore.active) return;
    if (song.source != "wy" || /^pc:(kg|wy):/.test(song.id)) return;

    try {
      const res: any = await getDynamicCover(song.id);
      if (currentSong.value?.id !== song.id) return;
      currentSong.value.d_cover = sanitizeDynamicCoverUrl(res?.data?.videoPlayUrl);
    } catch (error) {
      void reportError(error, {
        scope: "audio",
        action: "fetchWYCover",
        songId: song.id,
        source: song.source,
      });
    }
  };

  watch(() => currentSong.value?.id, fetchWYCover);
  watch(() => equalizerStore.enabled && !equalizerStore.abBypass, active => {
    if (active && player.value) attachAudioAnalyserIfNeeded();
  });

  watch(
    () => lowPowerStore.active,
    (isLowPower) => {
      audioAnalysisService.setLowPower(isLowPower);
      if (isPlaying.value && player.value) {
        updateCurrentTime();
        startProgressUpdate();
      }
      if (!isLowPower) {
        attachAudioAnalyserIfNeeded();
        if (currentSong.value?.source === "wy" && !sanitizeDynamicCoverUrl(currentSong.value.d_cover)) {
          void fetchWYCover();
        }
      }
    },
  );

  // 状态持久化

  /**
   * 将状态保存到localStorage
   */
  const saveState = (): void => {
    if (restoringState || playbackBridge?.onPlaybackFailureAutoSkip() || playlist.value.some(s=>/^pc:(kg|wy):/.test(s.id)) || /^pc:(kg|wy):/.test(currentSong.value?.id||'')) return;
    const state = {
      volume: volume.value,
      repeatMode: repeatMode.value,
      playlist: playlist.value.map(toPersistedSong),
      currentSongId: currentSong.value?.id,
    };
    localStorage.setItem("audioState", JSON.stringify(state));
    void electronAPI.setSetting("audioState", {
      volume: volume.value,
      repeatMode: repeatMode.value,
      currentSongId: currentSong.value?.id,
    });
    const index = getCurrentIndex();
    const queue = playlist.value.map(toPersistedSong);
    const current = currentSong.value;
    const details = {
      currentSong: current ? { source: current.source, id: current.id } : undefined,
      positionSeconds: currentTime.value,
      playNextQueue: playNextQueue.value.map(toPersistedSong),
    };
    void captureLibraryRevision().then(revision => {
      if (!isCurrentLibraryRevision(revision) || playbackBridge?.onPlaybackFailureAutoSkip()) return;
      return libraryStore.saveQueueSnapshot(index, queue, details, revision);
    }).catch(error => console.warn("保存队列快照失败", error));
  };

  const handlePlaybackFailure = (): void => {
    cancelCommentVoice();
    if (handlingPlaybackFailure) return;
    handlingPlaybackFailure = true;
    loading.value = false;
    isPlaying.value = false;
    electronAPI.isPlaying(false);
    destroyPlayer();

    void reportError(new Error("playback failed"), {
      scope: "audio",
      action: "handlePlaybackFailure",
      songId: currentSong.value?.id,
      source: currentSong.value?.source,
    });

    // 一起听模式下禁止本地失败自动跳下一曲，避免成员与房间状态脱节
    if (playbackBridge?.onPlaybackFailureAutoSkip()) {
      failureSkipCount = 0;
      handlingPlaybackFailure = false;
      showLimitedWarning("播放失败，可尝试切换其他音源");
      return;
    }

    const currentKey = currentSong.value ? getSongQueueKey(currentSong.value) : null;
    if (currentKey && forceOriginalSourceSongKey === currentKey) {
      failureSkipCount = 0;
      handlingPlaybackFailure = false;
      showLimitedWarning("原音源播放失败，已停止播放");
      return;
    }

    failureSkipCount = Math.min(
      failureSkipCount + 1,
      MAX_CONSECUTIVE_PLAYBACK_FAILURES,
    );
    if (failureSkipCount === 1) {
      showLimitedWarning("播放失败，可尝试切换其他音源");
    }

    if (shouldAutoSkipPlaybackFailure(failureSkipCount, playlist.value.length)) {
      const failureGeneration = playRequestGeneration;
      setTimeout(() => {
        handlingPlaybackFailure = false;
        if (failureGeneration === playRequestGeneration) next();
      }, 300);
      return;
    }

    handlingPlaybackFailure = false;
    if (failureSkipCount > 1) {
      showLimitedWarning("连续播放失败，已停止自动切歌");
    }
  };

  const handlePlayUrlFailure = (
    failedSong: Song | null | undefined,
    message: string,
    canAutoSkip: () => boolean = () => true,
  ): void => {
    listeningPlaybackAdapter.terminal(currentSong.value, duration.value * 1000, "error");
    handlingPlaybackFailure = false;
    loading.value = false;
    isPlaying.value = false;
    destroyPlayer();
    electronAPI.isPlaying(false);
    if (!failedSong || playbackBridge?.onPlaybackFailureAutoSkip()) {
      showLimitedWarning(message);
      resetNoSourceGuard();
      return;
    }

    // 取链失败时 currentSong 仍可能是上一首，需要以本次失败曲目定位队列。
    currentSong.value = { ...failedSong, url: "" };
    activeSourceSwitch.value = null;
    currentTime.value = 0;
    duration.value = 0;
    electronAPI.changeCurrentSong({ ...normalizeSong(currentSong.value), url: "" });
    const withinLimit = playUrlFailures.recordFailure();
    if (!canAutoSkip()) {
      showLimitedWarning(message);
      resetNoSourceGuard();
      return;
    }
    if (!withinLimit) {
      showLimitedWarning("连续 4 首歌曲获取播放地址失败，已暂停播放");
      resetNoSourceGuard();
      return;
    }

    const generation = playRequestGeneration;
    const skipRevision = noSourceSkipRevision;
    const failedKey = getSongQueueKey(failedSong);
    noSourceGuard.markFailed(failedKey);
    const canContinue = () =>
      skipRevision === noSourceSkipRevision && generation === playRequestGeneration &&
      pendingPlaybackIntents === 0 && canAutoSkip() && !playbackBridge?.onPlaybackFailureAutoSkip();
    const notifySkip = () => showLimitedWarning(`${message}，已自动跳过`);
    const playFromQueue = () => {
      if (!canContinue()) return;
      const queue = playlist.value;
      const index = noSourceGuard.nextIndex(queue.map(getSongQueueKey), failedKey, repeatMode.value);
      if (index < 0) {
        showLimitedWarning(`${message}，没有其他可用歌曲，已暂停播放`);
        return;
      }
      notifySkip();
      void play(queue[index], true);
    };
    setTimeout(() => {
      if (!canContinue()) return;
      let pending = consumePlayNext();
      while (pending && noSourceGuard.hasFailed(getSongQueueKey(pending))) pending = consumePlayNext();
      if (pending) {
        notifySkip();
        void play(pending, true);
        return;
      }
      runNextWithFm(playFromQueue, notifySkip);
    }, 300);
  };

  const stopAfterNoAvailableSource = (
    message = "该歌曲无可用源",
    failedSong?: Song,
    originExhausted = false,
    canApply: () => boolean = () => true,
  ): void => {
    handlePlayUrlFailure(failedSong, message, () =>
      canApply() && originExhausted && settingStore.basic.autoSkipNoSource && !runtimeConfig.localMode && navigator.onLine !== false,
    );
  };

  const tryFallbackContinuation = (): boolean => {
    const song = currentSong.value;
    if (!song || /^pc:(kg|wy):/.test(song.id) || song.source === "local" || song.source === "cloud") return false;
    if (!isPlaybackSourceFallbackEnabledFor(song.source) && !isCurrentSongSwitchedActive()) {
      return false;
    }
    const songKey = getSongQueueKey(song);
    if (forceOriginalSourceSongKey === songKey) {
      return false;
    }
    if (fallbackAttemptSongKey !== songKey) {
      fallbackAttemptSongKey = songKey;
      forceOriginalSourceSongKey = null;
      failedFallbackCandidates.clear();
      fallbackContinuationCount = 0;
    }
    if (fallbackContinuationCount >= MAX_FALLBACK_CONTINUATIONS) {
      return false;
    }
    const sw = activeSourceSwitch.value;
    const failedKey =
      sw && sw.songKey === songKey && sw.isSwitched
        ? `${sw.actualSource}_${sw.actualSongId}`
        : `${song.source}_${song.id}`;
    if (!failedFallbackCandidates.add(failedKey) && fallbackContinuationCount > 0) {
      return false;
    }
    fallbackContinuationCount += 1;

    const generation = ++playRequestGeneration;
    const shouldResume = isPlaying.value || pendingStart;
    const excludedSnapshot = [...failedFallbackCandidates];
    pendingStart = false;
    stopProgressUpdate();
    if (player.value) {
      player.value.off();
      player.value.stop();
      player.value.unload();
      player.value = null;
    }
    isPlaying.value = false;
    electronAPI.isPlaying(false);
    loading.value = true;

    void (async () => {
      try {
        const resolved = await resolvePlayableTrackByMusicApi(
          song,
          getPreferredQualityKey(song.source),
          {
            triggerReason: "cdn_recovery",
            excludedCandidates: excludedSnapshot,
          },
        );
        if (generation !== playRequestGeneration || !currentSong.value || getSongQueueKey(currentSong.value) !== songKey) {
          return;
        }
        if (resolved.noAvailableSource) {
          activeSourceSwitch.value = null;
          stopAfterNoAvailableSource(resolved.message || "该歌曲无可用源", song, resolved.originExhausted);
          return;
        }
        if (!resolved.url) {
          handlePlayUrlFailure(song, "播放地址获取失败");
          return;
        }
        playUrlFailures.reset();
        resetNoSourceGuard();
        if (resolved.isSwitched && resolved.actualSource && resolved.actualSongId) {
          activeSourceSwitch.value = {
            songKey,
            originalSource: song.source,
            actualSource: resolved.actualSource,
            actualSongId: resolved.actualSongId,
            isSwitched: true,
            fromCache: Boolean(resolved.fromCache),
          };
        } else {
          activeSourceSwitch.value = null;
        }
        const nextSong = { ...song, url: resolved.url };
        currentSong.value = nextSong;
        replaceSongInPlaylist(nextSong);
        initPlayer(resolved.url, { autoPlay: shouldResume, seek: 0, qualityKey: resolved.qualityKey });
        electronAPI.changeCurrentSong({ ...normalizeSong(nextSong), url: resolved.url });
      } catch (error) {
        if (generation !== playRequestGeneration) return;
        loading.value = false;
        if (error instanceof GuestPlaybackQuotaError) {
          presentGuestPlaybackQuota(error.failure);
          return;
        }
        listeningPlaybackAdapter.terminal(currentSong.value, duration.value * 1000, "error");
        handlePlaybackFailure();
      } finally {
        if (generation === playRequestGeneration) {
          loading.value = false;
        }
      }
    })();

    return true;
  };

  const replayCurrentWithOriginalSource = async (): Promise<boolean> => {
    const song = currentSong.value;
    if (!song || !isCurrentSongSwitchedActive()) return false;
    if (song.source !== "local" && !runtimeConfig.can(song.source, "play")) {
      window.$message?.warning?.("原音源暂不可用");
      return false;
    }

    const songKey = getSongQueueKey(song);
    forceOriginalSourceSongKey = songKey;
    const generation = ++playRequestGeneration;
    pendingStart = false;
    stopProgressUpdate();
    if (player.value) {
      player.value.off();
      player.value.stop();
      player.value.unload();
      player.value = null;
    }
    isPlaying.value = false;
    electronAPI.isPlaying(false);
    loading.value = true;

    try {
      const resolved = await resolvePlayableTrackByMusicApi(
        song,
        getPreferredQualityKey(song.source),
        {
          forceOriginalSource: true,
          triggerReason: "manual_revert_original",
        },
      );
      if (generation !== playRequestGeneration || !currentSong.value || getSongQueueKey(currentSong.value) !== songKey) {
        return false;
      }
      if (resolved.noAvailableSource || !resolved.url) {
        stopAfterNoAvailableSource(resolved.message || resolved.errorMessage || "原音源播放地址获取失败");
        return false;
      }
      playUrlFailures.reset();
      resetNoSourceGuard();
      activeSourceSwitch.value = null;
      currentTime.value = 0;
      duration.value = 0;
      const nextSong = { ...song, url: resolved.url };
      currentSong.value = nextSong;
      replaceSongInPlaylist(nextSong);
      initPlayer(resolved.url, { autoPlay: true, seek: 0, qualityKey: resolved.qualityKey });
      electronAPI.changeCurrentSong({ ...normalizeSong(nextSong), url: resolved.url });
      return true;
    } catch (error) {
      if (generation !== playRequestGeneration) return false;
      if (error instanceof GuestPlaybackQuotaError) {
        loading.value = false;
        presentGuestPlaybackQuota(error.failure);
        return false;
      }
      const rawMsg = error instanceof Error ? error.message : String(error ?? "");
      const cleanMsg = rawMsg
        .replace(/^Error invoking remote method '[^']+':\s*(?:Error:\s*)?/i, "")
        .trim();
      stopAfterNoAvailableSource(cleanMsg || "原音源播放地址获取失败");
      return false;
    } finally {
      if (generation === playRequestGeneration) {
        loading.value = false;
      }
    }
  };


  /**
   * 从localStorage加载状态
   */
  const loadState = async (): Promise<void> => {
    if (loadStatePromise) return loadStatePromise;
    loadStatePromise = doLoadState().finally(() => {
      loadStatePromise = null;
    });
    return loadStatePromise;
  };

  const doLoadState = async (): Promise<void> => {
    restoringState = true;
    try {
      restoreFromLocalStorage();
      const [setting, , queueSnapshot] = await Promise.all([
        electronAPI.getSetting<Pick<AudioStateSnapshot, "volume" | "repeatMode" | "currentSongId">>("audioState"),
        loadQualityPreference(),
        libraryStore.loadQueueSnapshot(),
        settingStore.initPlaybackTuning(),
      ]);
      if (setting?.value) {
        volume.value = setting.value.volume ?? volume.value;
        repeatMode.value = setting.value.repeatMode ?? repeatMode.value;
      }
      if (queueSnapshot.queue.length) {
        playlist.value = queueSnapshot.queue as unknown as Song[];
        currentSong.value =
          playlist.value[queueSnapshot.currentIndex] || playlist.value[0] || null;
      } else if (setting?.value?.currentSongId) {
        currentSong.value =
          playlist.value.find((s) => s.id === setting.value.currentSongId) ||
          currentSong.value;
      }
    } finally {
      restoringState = false;
    }
  };

  const restoreFromLocalStorage = (): void => {
    const saved = localStorage.getItem("audioState");
    if (!saved) return;
    try {
      const state = JSON.parse(saved) as AudioStateSnapshot;
      volume.value = state.volume ?? volume.value;
      repeatMode.value = state.repeatMode ?? repeatMode.value;
      playlist.value = (state.playlist ?? []).map((song) => {
        if (!song || typeof song !== "object" || !("d_cover" in song) || !song.d_cover) {
          return song;
        }
        const safeDynamicCover = sanitizeDynamicCoverUrl(song.d_cover);
        if (safeDynamicCover === song.d_cover) return song;
        return { ...song, d_cover: safeDynamicCover };
      });
      if (state.currentSongId) {
        // 从播放列表中查找当前歌曲
        currentSong.value =
          playlist.value.find((s) => s.id === state.currentSongId) || null;
      }
    } catch {
      localStorage.removeItem("audioState");
    }
  };

  const toPersistedSong = (song: Song): Song => normalizeSong(song);

  const recordPlayHistory = (song: Song): void => {
    if (!/^pc:(kg|wy):/.test(song.id)) void libraryStore.addPlayHistory(toPersistedSong(song));
  };

  const loadQualityPreference = async () => {
    const record = await electronAPI.getSetting<PlaybackQualityPreference>(PLAYBACK_QUALITY_SETTING_KEY);
    qualityPreference.value = normalizeQualityPreference(record?.value);
  };

  const normalizeQualityPreference = (value?: PlaybackQualityPreference | null): PlaybackQualityPreference => {
    const next: PlaybackQualityPreference = {};
    (ALL_SONG_SOURCES.filter(isQualitySource) as QualitySource[]).forEach((source) => {
      const key = value?.[source];
      if (key && isKnownQualityKey(source, key, runtimeConfig.bootstrapSnapshot)) next[source] = key;
    });
    return next;
  };

  const replaceSongInPlaylist = (song: Song) => {
    const key = getSongQueueKey(song);
    playlist.value = playlist.value.map((item) =>
      getSongQueueKey(item) === key ? { ...item, url: song.url } : item
    );
  };

  const getCurrentIndex = (): number => {
    if (!playlist.value.length) return -1;
    if (!currentSong.value) return -1;
    const currentKey = getSongQueueKey(currentSong.value);
    return playlist.value.findIndex((s) => getSongQueueKey(s) == currentKey);
  };

  const getSongQueueKey = (song: Pick<Song, "source" | "id">): string => {
    return `${song.source}:${song.id}`;
  };

  electronAPI.onPlaybackQualityChanged?.(change => {
    const song = currentSong.value;
    if (!song || loading.value || policyRecoveryInFlight || song.url !== "pisacache://media/" + change.cacheKey || !isQualitySource(song.source)) return;
    const generation = ++playRequestGeneration;
    const shouldResume = isPlaying.value || pendingStart;
    const position = currentTime.value;
    pendingStart = false;
    destroyPlayer();
    isPlaying.value = false;
    electronAPI.isPlaying(false);
    void (async () => {
      await runtimeConfig.refresh(false).catch(() => null);
      if (generation !== playRequestGeneration || currentSong.value !== song) return;
      if (!isQualityKeyAllowed(song.source as QualitySource, change.qualityKey, currentAccessLevel(), runtimeConfig.bootstrapSnapshot)) return;
      const nextSong = { ...song, url: change.url };
      currentSong.value = nextSong;
      replaceSongInPlaylist(nextSong);
      initPlayer(change.url, { autoPlay: shouldResume, seek: position, qualityKey: change.qualityKey });
    })();
  });
  electronAPI.onGuestPlaybackQuota?.(failure => {
    if (currentSong.value?.url !== "pisacache://media/" + failure.cacheKey) return;
    pause();
    destroyPlayer();
    presentGuestPlaybackQuota(failure);
  });
  onLibraryIdentityChanged(()=>{if(/^pc:(kg|wy):/.test(currentSong.value?.id||'')||playlist.value.some(s=>/^pc:(kg|wy):/.test(s.id)))reset();});
  // 初始化 - 加载保存的状态
  void loadState();

  return {
    // State
    player,
    currentSong,
    playbackRound,
    origin,
    playlist,
    playNextQueue,
    isPlaying,
    currentTime,
    duration,
    volume,
    repeatMode,
    loading,
    qualityPreference,
    currentEffectiveQualityKey,
    activeSourceSwitch,
    tuningRoomActive,
    effectivePlaybackRate,
    effectivePitchSemitones,
    tuningError,
    setTuningRoomActive,
    updatePlaybackTuning,

    // Getters
    progress,
    formattedTime,

    // Actions
    attachAudioAnalyserIfNeeded,
    initPlayer,
    play,
    pause,
    togglePlay,
    nextPlay,
    reorderPlayNext,
    removePlayNextItem,
    clearPlayNext,
    next,
    prev,
    seek,
    setVolume,
    toggleRepeat,
    destroyPlayer,
    setPlaylist,
    appendUniqueToPlaylist,
    switchPlayList,
    reorderQueue,
    restoreQueueHistory,
    switchCurrentQuality,
    getPreferredQualityKey,
    getDisplayQualityKey,
    setPreferredQualityKey,
    getCurrentIndex,
    removeFromPlaylist,
    reset,
    saveState,
    loadState,
    setPlaybackBridge,
    setFmNextInterceptor,
    setFmEndedInterceptor,
    beginCommentVoice,
    endCommentVoice,
    cancelCommentVoice,
    beginPlaybackIntent,
    replayCurrentWithOriginalSource,
  };
});

// 为store添加类型
export type AudioStore = ReturnType<typeof useAudioStore>;
