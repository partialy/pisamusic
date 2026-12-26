import { defineStore } from "pinia";
import { computed, ref, watch } from "vue";
import { useAudioStore } from "./audio";
import { useListenTogetherStore } from "./listenTogether";
import { useRuntimeConfigStore } from "./runtimeConfig";
import {
  getKgConceptScenes,
  getKgFmCatalog,
  getKgSceneSongs,
  getKgStationSongs,
  getQqGuessRecommend,
  getQqSimilarSongs,
  getWyDailyStyleConfigs,
  getWyDailyStyleSongs,
  getWyPersonalFm,
  getWySportBpm,
} from "@/utils/api/fmAPI";
import { FmStreamEngine, fmSongKey } from "@/utils/fmStreamEngine";
import type {
  FmSessionMeta,
  FmSource,
  KgConceptSceneDto,
  KgFmCatalogDto,
  KgFmStationDto,
  QqSimilarBundleDto,
  WyDailyStyleDimDto,
  WyFmMoodKey,
  WyFmSceneKey,
} from "@/types/fm";
import type { Song } from "@/types/song";

export const Y_MODES: { id: WyFmMoodKey; name: string; freq: number }[] = [
  { id: "DEFAULT", name: "默认", freq: 88.6 },
  { id: "FAMILIAR", name: "熟悉", freq: 94.2 },
  { id: "EXPLORE", name: "探索", freq: 101.6 },
  { id: "aidj", name: "AI", freq: 106.4 },
];

export const Y_SCENE_ITEMS: {
  key: WyFmSceneKey;
  title: string;
  sub: string;
  freq: number;
}[] = [
  { key: "EXERCISE", title: "运动", sub: "高能节拍 · 3 首续拉", freq: 96.4 },
  { key: "FOCUS", title: "专注", sub: "沉心独处 · 3 首续拉", freq: 100.8 },
  { key: "NIGHT_EMO", title: "深夜", sub: "晚风微醺 · 3 首续拉", freq: 105.2 },
];

const FALLBACK_KG_SCENES: KgConceptSceneDto[] = [
  { sceneId: "red_heart_radio", name: "红心", tagId: -1, freqMHz: 88.8, tone: "rose" },
  { sceneId: "niche_radio", name: "小众", tagId: -2, freqMHz: 91.2, tone: "violet" },
  { sceneId: "hot", name: "热门", tagId: 88104, freqMHz: 93.6, tone: "amber" },
  { sceneId: "focus", name: "专注", tagId: 112807, freqMHz: 96.4, tone: "sky" },
  { sceneId: "sport", name: "运动", tagId: 112815, freqMHz: 98.9, tone: "emerald" },
  { sceneId: "sleep", name: "睡前", tagId: 112806, freqMHz: 101.1, tone: "indigo" },
  { sceneId: "travel", name: "出行", tagId: 112816, freqMHz: 103.5, tone: "cyan" },
  { sceneId: "home", name: "宅家", tagId: 112817, freqMHz: 105.7, tone: "orange" },
  { sceneId: "party", name: "欢聚", tagId: 112818, freqMHz: 107.6, tone: "pink" },
];

const FM_SOURCE_STORAGE_KEY = "pisa-fm-active-source";
const FM_REQUEST_FAILED_MESSAGE = "请求失败，请登录对应三方账号。";
const FM_DAILY_STYLE_MISMATCH_MESSAGE = "每日风格尚未生效，请重试。";

function reportFmRequestError(target: { value: string }, err?: unknown): void {
  const msg =
    err instanceof Error && err.message.includes(FM_DAILY_STYLE_MISMATCH_MESSAGE)
      ? FM_DAILY_STYLE_MISMATCH_MESSAGE
      : FM_REQUEST_FAILED_MESSAGE;
  target.value = msg;
  window.$message?.error(msg);
}

function loadSavedSource(): FmSource {
  try {
    const raw = localStorage.getItem(FM_SOURCE_STORAGE_KEY);
    if (raw === "Y" || raw === "K" || raw === "Q") return raw;
  } catch {
    // ignore storage errors
  }
  return "Y";
}

function saveSourcePreference(source: FmSource): void {
  try {
    localStorage.setItem(FM_SOURCE_STORAGE_KEY, source);
  } catch {
    // ignore storage errors
  }
}

export function fmSourceToRuntimeKey(source: FmSource): "wy" | "kg" | "qq" {
  if (source === "Y") return "wy";
  if (source === "K") return "kg";
  return "qq";
}

export const useFmStore = defineStore("fm", () => {
  const audioStore = useAudioStore();
  const listenTogetherStore = useListenTogetherStore();
  const runtimeConfig = useRuntimeConfigStore();

  const activeSource = ref<FmSource>(loadSavedSource());
  const targetFreq = ref<number>(88.6);
  const faderSoundEnabled = ref<boolean>(true);
  const loadingSource = ref<boolean>(false);
  const errorMessage = ref<string>("");

  // Reactive snapshots mirrored from FmStreamEngine
  const fmSessionActive = ref<boolean>(false);
  const activeSession = ref<FmSessionMeta | null>(null);
  const currentFmSong = ref<Song | null>(null);
  const fmHistory = ref<Song[]>([]);
  const isFetchingNext = ref<boolean>(false);

  // Source Y state
  const yMode = ref<WyFmMoodKey>("DEFAULT");
  const yScene = ref<WyFmSceneKey | "BPM" | string | null>(null);
  const yBpm = ref<number>(125);
  const yStyleDims = ref<WyDailyStyleDimDto[]>([]);
  const ySelectedDimId = ref<number>(0);
  const ySelectedTagId = ref<number | null>(null);
  const yStyleLoaded = ref<boolean>(false);

  // Source K state
  const kScenes = ref<KgConceptSceneDto[]>([...FALLBACK_KG_SCENES]);
  const kSelectedSceneTagId = ref<number>(112807);
  const kCatalog = ref<KgFmCatalogDto>({ recommended: [], categories: [] });
  const kCatalogLoaded = ref<boolean>(false);
  const kSelectedCategory = ref<string>("");
  const kActiveStation = ref<KgFmStationDto | null>(null);
  let kStationOffset = 0;

  // Source Q state
  const qGuessSeeds = ref<Song[]>([]);
  const qSelectedSeedId = ref<string>("");
  const qSimilarBundle = ref<QqSimilarBundleDto | null>(null);
  const qLoadingSeeds = ref<boolean>(false);
  const qLoadingSimilar = ref<boolean>(false);

  let internalPlaybackGuard = false;

  const engine = new FmStreamEngine({
    onStateChange: () => {
      fmSessionActive.value = engine.isActive();
      activeSession.value = engine.getSession();
      currentFmSong.value = engine.getCurrentSong();
      fmHistory.value = engine.getHistory();
      isFetchingNext.value = engine.isFetchingNext();
    },
    onPlaySong: async (song, playlistSnapshot) => {
      internalPlaybackGuard = true;
      try {
        const list = playlistSnapshot.length ? playlistSnapshot : [song];
        const idx = list.findIndex((item) => fmSongKey(item) === fmSongKey(song));
        if (idx <= 0) {
          await audioStore.switchPlayList(list, true);
        } else {
          await audioStore.switchPlayList(list, false);
          await audioStore.play(song);
        }
      } finally {
        internalPlaybackGuard = false;
      }
    },
    onAppendSongs: async (songs) => {
      if (!songs.length) return;
      await audioStore.appendUniqueToPlaylist(songs);
    },
  });

  // Register lightweight audio interceptors
  audioStore.setFmNextInterceptor(async () => {
    if (!engine.isActive()) return false;
    return engine.playNext("next");
  });

  audioStore.setFmEndedInterceptor(async () => {
    if (!engine.isActive()) return false;
    return engine.playNext("ended");
  });

  // Sync external playback: if user plays a song outside FM, yield FM interception
  watch(
    () => audioStore.currentSong,
    (song) => {
      if (internalPlaybackGuard) return;
      if (!engine.isActive()) return;
      engine.syncExternalCurrentSong(song);
    },
  );

  const isSourceAvailable = (source: FmSource): boolean => {
    const key = fmSourceToRuntimeKey(source);
    return runtimeConfig.can(key, "play");
  };

  const activeSourceAvailable = computed(() => isSourceAvailable(activeSource.value));

  const displayTrack = computed<Song | null>(() => {
    if (fmSessionActive.value && activeSession.value?.source === activeSource.value) {
      return currentFmSong.value || audioStore.currentSong;
    }
    if (activeSource.value === "Q" && qSimilarBundle.value?.seedSong) {
      return qSimilarBundle.value.seedSong;
    }
    if (currentFmSong.value) return currentFmSong.value;
    return audioStore.currentSong;
  });

  const isFmPlaying = computed<boolean>(() => {
    if (!fmSessionActive.value) return false;
    return audioStore.isPlaying;
  });

  const songProgress = computed<number>(() => {
    if (!fmSessionActive.value || audioStore.duration <= 0) return 0;
    return Math.max(0, Math.min(1, audioStore.currentTime / audioStore.duration));
  });

  async function confirmExitListenTogetherIfNeeded(): Promise<boolean> {
    if (!listenTogetherStore.room) return true;
    if (!window.$dialog) {
      await listenTogetherStore.leaveRoom();
      return true;
    }
    return new Promise<boolean>((resolve) => {
      let settled = false;
      const done = (value: boolean) => {
        if (settled) return;
        settled = true;
        resolve(value);
      };
      window.$dialog.warning({
        title: "退出一起听房间",
        content: "收听 FM 电台将退出当前一起听房间，是否继续？",
        positiveText: "退出并收听",
        negativeText: "取消",
        onPositiveClick: async () => {
          await listenTogetherStore.leaveRoom();
          done(true);
        },
        onNegativeClick: () => {
          done(false);
        },
        onClose: () => {
          done(false);
        },
      });
    });
  }

  async function ensureSourceLoaded(source: FmSource): Promise<void> {
    errorMessage.value = "";
    if (!isSourceAvailable(source)) return;
    loadingSource.value = true;
    try {
      if (source === "Y") {
        if (!yStyleLoaded.value) {
          const dims = await getWyDailyStyleConfigs().catch(() => []);
          if (dims.length) {
            yStyleDims.value = dims;
            if (!ySelectedDimId.value) {
              ySelectedDimId.value = dims[0].categoryId;
            }
            yStyleLoaded.value = true;
          }
        }
      } else if (source === "K") {
        const tasks: Promise<unknown>[] = [];
        tasks.push(
          getKgConceptScenes()
            .then((scenes) => {
              if (scenes.length) kScenes.value = scenes;
            })
            .catch(() => {}),
        );
        if (!kCatalogLoaded.value) {
          tasks.push(
            getKgFmCatalog()
              .then((cat) => {
                kCatalog.value = cat;
                if (!kSelectedCategory.value && cat.categories.length) {
                  kSelectedCategory.value = cat.categories[0].className;
                }
                if (cat.recommended.length || cat.categories.length) {
                  kCatalogLoaded.value = true;
                }
              })
              .catch(() => {}),
          );
        }
        await Promise.all(tasks);
      } else if (source === "Q") {
        if (!qGuessSeeds.value.length) {
          await refreshQqGuessSeeds(false);
        }
      }
    } catch {
      reportFmRequestError(errorMessage);
    } finally {
      loadingSource.value = false;
    }
  }

  async function setActiveSource(source: FmSource): Promise<void> {
    activeSource.value = source;
    saveSourcePreference(source);
    if (source === "Y") {
      const m = Y_MODES.find((item) => item.id === yMode.value);
      targetFreq.value = m?.freq ?? 88.6;
    } else if (source === "K") {
      const sc = kScenes.value.find((item) => item.tagId === kSelectedSceneTagId.value);
      targetFreq.value = sc?.freqMHz ?? 96.4;
    }
    await ensureSourceLoaded(source);
  }

  // ==================== Source Y Actions ====================
  async function startWyMood(mode: WyFmMoodKey): Promise<void> {
    if (!isSourceAvailable("Y")) return;
    if (!(await confirmExitListenTogetherIfNeeded())) return;
    activeSource.value = "Y";
    yMode.value = mode;
    yScene.value = null;
    ySelectedTagId.value = null;
    targetFreq.value = Y_MODES.find((m) => m.id === mode)?.freq ?? 88.6;
    errorMessage.value = "";

    const session: FmSessionMeta = {
      sessionKey: `Y:mood:${mode}`,
      source: "Y",
      mode: "single_fetch",
      title: `私人 FM · ${Y_MODES.find((m) => m.id === mode)?.name ?? mode}`,
    };
    try {
      await engine.startSession(session, [], () => getWyPersonalFm({ mode }));
    } catch {
      reportFmRequestError(errorMessage);
    }
  }

  async function startWyScene(scene: WyFmSceneKey): Promise<void> {
    if (!isSourceAvailable("Y")) return;
    if (!(await confirmExitListenTogetherIfNeeded())) return;
    activeSource.value = "Y";
    yScene.value = scene;
    ySelectedTagId.value = null;
    targetFreq.value = Y_SCENE_ITEMS.find((s) => s.key === scene)?.freq ?? 100.0;
    errorMessage.value = "";

    const session: FmSessionMeta = {
      sessionKey: `Y:scene:${scene}`,
      source: "Y",
      mode: "batch_refill",
      title: `场景电台 · ${Y_SCENE_ITEMS.find((s) => s.key === scene)?.title ?? scene}`,
    };
    try {
      await engine.startSession(session, [], () =>
        getWyPersonalFm({ mode: "SCENE_RCMD", submode: scene }),
      );
    } catch {
      reportFmRequestError(errorMessage);
    }
  }

  async function startWySportBpm(bpm = yBpm.value): Promise<void> {
    if (!isSourceAvailable("Y")) return;
    if (!(await confirmExitListenTogetherIfNeeded())) return;
    activeSource.value = "Y";
    yBpm.value = Math.max(100, Math.min(180, Math.round(bpm)));
    yScene.value = "BPM";
    ySelectedTagId.value = null;
    targetFreq.value = Number((88 + ((yBpm.value - 100) / 80) * 19).toFixed(1));
    errorMessage.value = "";

    const session: FmSessionMeta = {
      sessionKey: `Y:bpm:${yBpm.value}`,
      source: "Y",
      mode: "single_fetch",
      title: `跑步步频 · ${yBpm.value} BPM`,
    };
    try {
      await engine.startSession(session, [], () => getWySportBpm(yBpm.value));
    } catch {
      reportFmRequestError(errorMessage);
    }
  }

  async function startWyStyleTag(
    categoryId: number,
    tagId: number,
    tagName: string,
  ): Promise<void> {
    if (!isSourceAvailable("Y")) return;
    if (!(await confirmExitListenTogetherIfNeeded())) return;
    activeSource.value = "Y";
    errorMessage.value = "";

    const session: FmSessionMeta = {
      sessionKey: `Y:style:${categoryId}:${tagId}`,
      source: "Y",
      mode: "fixed_batch",
      title: `每日风格 · ${tagName}`,
    };
    try {
      const songs = await getWyDailyStyleSongs({ categoryId, tagId });
      const started = await engine.startSession(session, songs, null);
      if (started) {
        ySelectedTagId.value = tagId;
        yScene.value = tagName;
        targetFreq.value = Number((91 + (tagName.length % 10) * 1.5).toFixed(1));
      } else {
        reportFmRequestError(errorMessage);
      }
    } catch (err) {
      reportFmRequestError(errorMessage, err);
    }
  }

  // ==================== Source K Actions ====================
  async function startKgScene(scene: KgConceptSceneDto): Promise<void> {
    if (!isSourceAvailable("K")) return;
    if (!(await confirmExitListenTogetherIfNeeded())) return;
    activeSource.value = "K";
    kSelectedSceneTagId.value = scene.tagId;
    kActiveStation.value = null;
    targetFreq.value = scene.freqMHz;
    errorMessage.value = "";

    const session: FmSessionMeta = {
      sessionKey: `K:scene:${scene.tagId}`,
      source: "K",
      mode: "batch_refill",
      title: `场景波段 · ${scene.name}`,
    };
    try {
      await engine.startSession(session, [], () => getKgSceneSongs(scene.tagId));
    } catch {
      reportFmRequestError(errorMessage);
    }
  }

  async function startKgStation(station: KgFmStationDto): Promise<void> {
    if (!isSourceAvailable("K")) return;
    if (!(await confirmExitListenTogetherIfNeeded())) return;
    activeSource.value = "K";
    kActiveStation.value = station;
    kStationOffset = 0;
    const numericFmId = Number.parseInt(station.fmId, 10) || 1;
    targetFreq.value = Number((89 + (numericFmId % 18)).toFixed(1));
    errorMessage.value = "";

    const session: FmSessionMeta = {
      sessionKey: `K:station:${station.fmId}`,
      source: "K",
      mode: "batch_refill",
      title: `频道 · ${station.name}`,
    };
    try {
      await engine.startSession(session, [], async () => {
        const page = await getKgStationSongs({
          fmId: station.fmId,
          fmType: station.fmType,
          offset: kStationOffset,
          size: 20,
        });
        kStationOffset = page.nextOffset;
        return page.songs;
      });
    } catch {
      reportFmRequestError(errorMessage);
    }
  }

  // ==================== Source Q Actions ====================
  async function refreshQqGuessSeeds(autoSelectFirst = true): Promise<void> {
    if (!isSourceAvailable("Q")) return;
    qLoadingSeeds.value = true;
    errorMessage.value = "";
    try {
      const seeds = await getQqGuessRecommend();
      qGuessSeeds.value = seeds.slice(0, 5);
      if (qGuessSeeds.value.length) {
        const target = qGuessSeeds.value[0];
        qSelectedSeedId.value = target.id;
        await loadQqSimilarForSeed(target, autoSelectFirst);
      }
    } catch {
      reportFmRequestError(errorMessage);
    } finally {
      qLoadingSeeds.value = false;
    }
  }

  async function loadQqSimilarForSeed(seedSong: Song, startPlaying = true): Promise<void> {
    if (!isSourceAvailable("Q")) return;
    if (startPlaying && !(await confirmExitListenTogetherIfNeeded())) return;
    activeSource.value = "Q";
    qSelectedSeedId.value = seedSong.id;
    qLoadingSimilar.value = true;
    errorMessage.value = "";
    try {
      const bundle = await getQqSimilarSongs(seedSong);
      qSimilarBundle.value = bundle;
      const initialList = [
        seedSong,
        ...bundle.songs.filter((s) => s.id !== seedSong.id),
      ];
      if (startPlaying) {
        const session: FmSessionMeta = {
          sessionKey: `Q:similar:${seedSong.id}`,
          source: "Q",
          mode: "similar_snowball",
          title: `相似漫游 · ${seedSong.name}`,
        };
        await engine.startSession(session, initialList, async ({ currentSong }) => {
          const nextSeed = currentSong || seedSong;
          const nextBundle = await getQqSimilarSongs(nextSeed);
          qSimilarBundle.value = nextBundle;
          return nextBundle.songs;
        });
      }
    } catch {
      reportFmRequestError(errorMessage);
    } finally {
      qLoadingSimilar.value = false;
    }
  }

  async function playQqSimilarTrack(song: Song): Promise<void> {
    if (!isSourceAvailable("Q")) return;
    if (!(await confirmExitListenTogetherIfNeeded())) return;
    const bundle = qSimilarBundle.value;
    const list = bundle ? [bundle.seedSong, ...bundle.songs.filter((s) => s.id !== bundle.seedSong.id)] : [song];
    const startIndex = Math.max(0, list.findIndex((s) => s.id === song.id));
    const session: FmSessionMeta = {
      sessionKey: `Q:similar:${bundle?.seedSong.id ?? song.id}`,
      source: "Q",
      mode: "similar_snowball",
      title: `相似漫游 · ${song.name}`,
    };
    await engine.startSession(
      session,
      list,
      async ({ currentSong }) => {
        const nextSeed = currentSong || song;
        const nextBundle = await getQqSimilarSongs(nextSeed);
        qSimilarBundle.value = nextBundle;
        return nextBundle.songs;
      },
      { startIndex, autoPlay: true },
    );
  }

  async function cycleQqSeed(): Promise<void> {
    if (!qGuessSeeds.value.length) {
      await refreshQqGuessSeeds(true);
      return;
    }
    const idx = qGuessSeeds.value.findIndex((s) => s.id === qSelectedSeedId.value);
    const nextSeed = qGuessSeeds.value[(idx + 1) % qGuessSeeds.value.length];
    await loadQqSimilarForSeed(nextSeed, true);
  }

  // ==================== Radio Hardware Controls ====================
  async function togglePlay(): Promise<void> {
    if (fmSessionActive.value && activeSession.value?.source === activeSource.value) {
      audioStore.togglePlay();
      return;
    }
    if (activeSource.value === "Y") {
      if (yScene.value === "BPM") {
        await startWySportBpm(yBpm.value);
      } else if (
        yScene.value === "EXERCISE" ||
        yScene.value === "FOCUS" ||
        yScene.value === "NIGHT_EMO"
      ) {
        await startWyScene(yScene.value);
      } else if (ySelectedTagId.value !== null) {
        const matchedDim = yStyleDims.value.find((dim) =>
          dim.tags.some((t) => t.tagId === ySelectedTagId.value),
        );
        const matchedTag = matchedDim?.tags.find((t) => t.tagId === ySelectedTagId.value);
        if (matchedDim && matchedTag) {
          await startWyStyleTag(matchedDim.categoryId, matchedTag.tagId, matchedTag.tagName);
        } else {
          await startWyMood(yMode.value);
        }
      } else {
        await startWyMood(yMode.value);
      }
      return;
    }
    if (activeSource.value === "K") {
      if (kActiveStation.value) {
        await startKgStation(kActiveStation.value);
      } else {
        const scene =
          kScenes.value.find((s) => s.tagId === kSelectedSceneTagId.value) ??
          kScenes.value[0];
        if (scene) await startKgScene(scene);
      }
      return;
    }
    const seed =
      qGuessSeeds.value.find((s) => s.id === qSelectedSeedId.value) ??
      qGuessSeeds.value[0];
    if (seed) {
      await loadQqSimilarForSeed(seed, true);
    } else {
      await refreshQqGuessSeeds(true);
    }
  }

  async function nextTrack(reason: "next" | "skip" = "next"): Promise<void> {
    if (fmSessionActive.value && activeSession.value?.source === activeSource.value) {
      try {
        await engine.playNext(reason);
      } catch {
        reportFmRequestError(errorMessage);
      }
      return;
    }
    await togglePlay();
  }

  async function prevTrack(): Promise<void> {
    if (fmSessionActive.value && activeSession.value?.source === activeSource.value) {
      const ok = await engine.playPrev();
      if (!ok) {
        audioStore.prev();
      }
      return;
    }
    audioStore.prev();
  }

  async function playHistorySong(song: Song): Promise<void> {
    if (!(await confirmExitListenTogetherIfNeeded())) return;
    if (fmSessionActive.value) {
      await engine.playHistorySong(song);
      return;
    }
    await audioStore.play(song);
  }

  return {
    activeSource,
    activeSourceAvailable,
    targetFreq,
    faderSoundEnabled,
    loadingSource,
    errorMessage,
    fmSessionActive,
    activeSession,
    currentFmSong,
    displayTrack,
    isFmPlaying,
    songProgress,
    fmHistory,
    isFetchingNext,
    yMode,
    yScene,
    yBpm,
    yStyleDims,
    ySelectedDimId,
    ySelectedTagId,
    kScenes,
    kSelectedSceneTagId,
    kCatalog,
    kSelectedCategory,
    kActiveStation,
    qGuessSeeds,
    qSelectedSeedId,
    qSimilarBundle,
    qLoadingSeeds,
    qLoadingSimilar,
    isSourceAvailable,
    ensureSourceLoaded,
    setActiveSource,
    startWyMood,
    startWyScene,
    startWySportBpm,
    startWyStyleTag,
    startKgScene,
    startKgStation,
    refreshQqGuessSeeds,
    loadQqSimilarForSeed,
    playQqSimilarTrack,
    cycleQqSeed,
    togglePlay,
    nextTrack,
    prevTrack,
    playHistorySong,
  };
});
