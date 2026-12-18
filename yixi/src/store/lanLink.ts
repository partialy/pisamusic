import { computed, ref, watch } from "vue";
import { defineStore } from "pinia";
import type {
  LanLinkManagerSnapshot,
  LanLinkSyncConfig,
  LanLinkTrackSnapshot,
} from "@/types/lanLink";
import { LanAudioTimeline } from "@/utils/lanLink/lanAudioTimeline";
import { reportError } from "@/utils/errorReporter";
import { equalizerService } from "@/utils/equalizerService";
import {
  LanClientAudioPlayer,
  type LanClientAudioMetrics,
} from "@/utils/lanLink/lanClientAudio";
import { useAudioStore } from "./audio";
import { useListenTogetherStore } from "./listenTogether";

const DEFAULT_SNAPSHOT: LanLinkManagerSnapshot = {
  role: "IDLE",
  phase: "IDLE",
  epoch: 0,
  errorMessage: null,
  localIp: null,
  hostId: "",
  deviceName: "Pisa Music桌面端",
  wsPort: 0,
  pinRequired: true,
  pinCode: "",
  syncConfig: { driftToleranceMs: 15, syncBufferMs: 80 },
  calibrationTone: false,
  scanning: false,
  discoveredHosts: [],
  members: [],
  clientState: null,
  qrUri: null,
};

function toSourceBadge(source?: string | null): string | null {
  const s = (source || "").toLowerCase();
  if (s === "kg" || s === "kugou") return "KG";
  if (s === "kg-lite" || s === "kl" || s === "kgl") return "KL";
  if (s === "wy" || s === "netease") return "WY";
  if (s === "qq" || s === "tx") return "QQ";
  if (s === "local") return "LOCAL";
  return s ? s.toUpperCase() : null;
}

export const useLanLinkStore = defineStore("lanLink", () => {
  const snapshot = ref<LanLinkManagerSnapshot>({ ...DEFAULT_SNAPSHOT });
  const localMetrics = ref<LanClientAudioMetrics>({
    syncState: "CALIBRATING",
    driftMs: 0,
    bufferFillMs: 0,
    droppedFrames: 0,
    underruns: 0,
    hardResyncCount: 0,
  });
  const busy = ref(false);

  const clientAudioPlayer = new LanClientAudioPlayer();
  const timeline = new LanAudioTimeline();
  let initialization: Promise<void> | null = null;
  let stateVersion = 0;
  let hostRevision = 0;
  let unsubscribers: Array<() => void> = [];

  const isHost = computed(() => snapshot.value.role === "HOST");
  const isClient = computed(() => snapshot.value.role === "CLIENT");
  const isActive = computed(() => snapshot.value.role !== "IDLE");

  function buildTrackSnapshot(): LanLinkTrackSnapshot | null {
    const audio = useAudioStore();
    const song: any = audio.currentSong;
    if (!song) return null;
    const singer =
      typeof song.singer === "string"
        ? song.singer
        : Array.isArray(song.artists)
          ? song.artists.map((a: any) => a?.name).filter(Boolean).join(" / ")
          : song.artist || "";
    return {
      trackId: `${song.source || "unknown"}:${song.id || song.hash || song.name || ""}`,
      title: song.name || song.title || "未知歌曲",
      artist: singer || "未知歌手",
      album: song.album || song.albumName || "",
      durationMs: Math.round((audio.duration || 0) * 1000),
      sourceBadge: toSourceBadge(song.source),
      coverPath: null,
    };
  }

  function reportFailure(error: unknown, text = "局域网操作失败，请重试"): void {
    window.$message?.error?.(text);
    void reportError(error, { scope: "lanLink" });
  }

  function notifyPlayback(resetReason?: "PAUSE" | "RESUME" | "SEEK" | "FORMAT_CHANGED") {
    const audio = useAudioStore();
    return window.electronAPI.lanLinkUpdatePlayback({
      status: audio.isPlaying ? "PLAYING" : "PAUSED",
      positionMs: Math.round((audio.currentTime || 0) * 1000),
      playbackRate: audio.effectivePlaybackRate || 1,
      resetReason,
    });
  }

  async function syncHostAudioGraph(): Promise<void> {
    const revision = ++hostRevision;
    if (!isHost.value) {
      await equalizerService.setLanHostCapture({ active: false });
      return;
    }
    const audio = useAudioStore();
    try {
      const ready = await equalizerService.setLanHostCapture({
        active: true,
        epoch: snapshot.value.epoch,
        playing: audio.isPlaying,
        syncBufferMs: snapshot.value.syncConfig.syncBufferMs,
        calibrationTone: snapshot.value.calibrationTone,
        onBoundary: (reason) => {
          if (isHost.value) void notifyPlayback(reason).catch((err) => reportFailure(err));
        },
        onPcmFrame: (pcm, context, firstOutputSec, epoch) => {
          if (!isHost.value || snapshot.value.epoch !== epoch) return;
          const playAtHostUs = timeline.toMainUs(context, firstOutputSec);
          if (playAtHostUs !== null) window.electronAPI.lanLinkSendHostPcm(pcm, pcm.byteLength >> 2, playAtHostUs, epoch);
        },
      });
      if (revision !== hostRevision) return;
      if (!ready) throw new Error("局域网音频采集不可用");
      if (audio.isPlaying) audio.attachAudioAnalyserIfNeeded();
    } catch (error) {
      if (revision !== hostRevision) return;
      reportFailure(error, "局域网音频采集失败，已停止广播");
      await stopAll();
    }
  }

  function applySnapshot(next: LanLinkManagerSnapshot): void {
    const prev = snapshot.value;
    stateVersion++;
    snapshot.value = next;

    if (isActive.value) {
      timeline.start(() => window.electronAPI.lanLinkClockUs(), (err) => {
        reportFailure(err, "音频校时失败，正在重试");
      });
    } else {
      timeline.stop();
    }
    if (next.role !== prev.role || (next.role === "HOST" &&
        (next.epoch !== prev.epoch || next.syncConfig.syncBufferMs !== prev.syncConfig.syncBufferMs ||
         next.calibrationTone !== prev.calibrationTone))) {
      void syncHostAudioGraph();
    }

    const client = next.clientState;
    if (next.role !== "CLIENT" || !client?.connected) {
      if (prev.clientState?.connected) clientAudioPlayer.stop();
      return;
    }
    const config = {
      driftToleranceMs: client.syncConfig.driftToleranceMs,
      muted: client.muted,
      volume: client.volume,
    };
    if (prev.clientState?.connected && prev.clientState.sessionId === client.sessionId) {
      clientAudioPlayer.updateConfig(config);
      return;
    }
    // 在鉴权成功后再暂停，避免错误配对码或连接失败打断本机音乐。
    const audio = useAudioStore();
    if (audio.isPlaying) audio.pause();
    localMetrics.value = {
      syncState: "CALIBRATING", driftMs: 0, bufferFillMs: 0,
      droppedFrames: 0, underruns: 0, hardResyncCount: 0,
    };
    void clientAudioPlayer.start(config, (metrics) => {
      localMetrics.value = metrics;
      window.electronAPI.lanLinkSendClientMetrics(metrics);
    }).catch((error) => {
      if (snapshot.value.clientState?.sessionId === client.sessionId) {
        reportFailure(error, "音频播放初始化失败，已断开连接");
        void disconnect();
      }
    });
  }

  function ensureMutualExclusion(): boolean {
    if (useListenTogetherStore().enabled) {
      window.$message?.warning?.("请先退出「一起听」房间，再开启局域网联动");
      return false;
    }
    return true;
  }

  /** 推送是主数据源，忽略晚于新版状态抵达的 invoke 返回值。 */
  async function invoke(action: () => Promise<LanLinkManagerSnapshot>): Promise<boolean> {
    const version = stateVersion;
    try {
      const next = await action();
      if (version === stateVersion) applySnapshot(next);
      return !next.errorMessage;
    } catch (error) {
      reportFailure(error);
      return false;
    }
  }

  const audio = useAudioStore();
  // 在 Pinia 作用域内监听，最小化及弹窗卸载不会停止推流状态通知。
  watch(() => audio.currentSong, () => {
    if (isHost.value) {
      void window.electronAPI.lanLinkUpdateTrack({
        track: buildTrackSnapshot(), resetStream: !snapshot.value.calibrationTone,
      }).catch((err) => reportFailure(err));
    }
  });
  watch(() => audio.isPlaying, (playing) => {
    if (isHost.value) {
      void notifyPlayback(playing ? "RESUME" : "PAUSE").catch((err) => reportFailure(err));
    } else if (playing && snapshot.value.clientState?.connected) {
      audio.pause();
      window.$message?.info?.("请先断开局域网连接，再播放本机音乐");
    }
  }, { flush: "sync" });
  watch(() => audio.effectivePlaybackRate, () => {
    if (isHost.value && audio.isPlaying) {
      void notifyPlayback("FORMAT_CHANGED").catch((err) => reportFailure(err));
    }
  });

  async function init(): Promise<void> {
    if (initialization) return initialization;
    const api = window.electronAPI;
    if (!api?.lanLinkGetState) return;
    unsubscribers.push(
      api.onLanLinkStateChanged(applySnapshot),
      api.onLanLinkClientStreamReset((payload) => {
        if (payload?.clearBuffer && payload.epoch >= (snapshot.value.clientState?.epoch ?? 0)) {
          clientAudioPlayer.resetBuffer();
        }
      }),
      api.onLanLinkClientAudioFrame((frame) => {
        const client = snapshot.value.clientState;
        if (!client?.connected || frame.sessionId !== client.sessionId || frame.epoch < client.epoch) return;
        clientAudioPlayer.pushFrame(frame, timeline);
      }),
    );
    initialization = invoke(() => api.lanLinkGetState()).then(() => {});
    return initialization;
  }

  async function startHost(pinRequired = true): Promise<boolean> {
    if (busy.value || !ensureMutualExclusion()) return false;
    busy.value = true;
    try {
      await init();
      if (isActive.value || !await invoke(() => window.electronAPI.lanLinkStartHost(pinRequired))) return false;
      if (!isHost.value) return false;
      await window.electronAPI.lanLinkUpdateTrack({ track: buildTrackSnapshot(), resetStream: false });
      await notifyPlayback();
      return isHost.value;
    } catch (error) {
      reportFailure(error);
      await stopAll();
      return false;
    } finally {
      busy.value = false;
    }
  }

  async function stopAll(): Promise<void> {
    busy.value = true;
    try {
      await invoke(() => window.electronAPI.lanLinkStop());
    } finally {
      busy.value = false;
    }
  }

  async function startScan(): Promise<void> {
    await init();
    if (!isActive.value) await invoke(() => window.electronAPI.lanLinkStartScan());
  }

  async function stopScan(): Promise<void> {
    await invoke(() => window.electronAPI.lanLinkStopScan());
  }

  async function connectToHost(params: {
    hostIp: string;
    wsPort: number;
    pin?: string | null;
    deviceOffsetMs?: number;
    hostIdHint?: string;
  }): Promise<boolean> {
    if (busy.value || !ensureMutualExclusion()) return false;
    busy.value = true;
    try {
      await init();
      return !isActive.value && await invoke(() => window.electronAPI.lanLinkConnect(params));
    } finally {
      busy.value = false;
    }
  }

  async function disconnect() {
    await invoke(() => window.electronAPI.lanLinkDisconnect());
  }

  async function setPinPolicy(pinRequired: boolean, pinCode?: string) {
    await invoke(() => window.electronAPI.lanLinkSetPinPolicy({ pinRequired, pinCode }));
  }

  async function regeneratePin() {
    try {
      return await window.electronAPI.lanLinkRegenPin();
    } catch (error) {
      reportFailure(error);
      return null;
    }
  }

  async function updateSyncConfig(partial: Partial<LanLinkSyncConfig>) {
    if (isHost.value) await invoke(() => window.electronAPI.lanLinkUpdateSyncConfig(partial));
  }

  async function setCalibrationTone(enabled: boolean) {
    if (!isHost.value) return;
    if (enabled && audio.isPlaying) audio.pause();
    await invoke(() => window.electronAPI.lanLinkSetCalibrationTone(enabled));
  }

  async function controlClient(payload: {
    clientId: string; muted?: boolean; volume?: number; deviceOffsetMs?: number;
  }) {
    await invoke(() => window.electronAPI.lanLinkControlClient(payload));
  }

  async function kickClient(clientId: string) {
    await invoke(() => window.electronAPI.lanLinkKickClient(clientId));
  }

  async function setLocalClientOffset(offsetMs: number) {
    await invoke(() => window.electronAPI.lanLinkSetClientOffset(offsetMs));
  }

  async function setLocalClientMuted(muted: boolean) {
    await invoke(() => window.electronAPI.lanLinkSetClientMuted(muted));
  }

  function dispose(): void {
    unsubscribers.forEach((fn) => fn());
    unsubscribers = [];
    initialization = null;
    stateVersion++;
    hostRevision++;
    snapshot.value = { ...DEFAULT_SNAPSHOT };
    timeline.stop();
    clientAudioPlayer.stop();
    void equalizerService.setLanHostCapture({ active: false });
  }

  return {
    snapshot,
    localMetrics,
    busy,
    isHost,
    isClient,
    isActive,
    init,
    startHost,
    stopAll,
    startScan,
    stopScan,
    connectToHost,
    disconnect,
    setPinPolicy,
    regeneratePin,
    updateSyncConfig,
    setCalibrationTone,
    controlClient,
    kickClient,
    setLocalClientOffset,
    setLocalClientMuted,
    dispose,
  };
});
