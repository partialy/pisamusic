import { computed, ref, watch } from "vue";
import { defineStore } from "pinia";
import type {
  LanLinkManagerSnapshot,
  LanLinkSyncConfig,
  LanLinkTrackSnapshot,
} from "@/types/lanLink";
import { equalizerService } from "@/utils/equalizerService";
import {
  LanClientAudioPlayer,
  type LanClientAudioFrameEvent,
  type LanClientAudioMetrics,
} from "@/utils/lanLink/lanClientAudio";
import { useAudioStore } from "./audio";
import { useListenTogetherStore } from "./listenTogether";

const DEFAULT_SNAPSHOT: LanLinkManagerSnapshot = {
  role: "IDLE",
  localIp: null,
  hostId: "",
  deviceName: "Pisa Music PC",
  wsPort: 0,
  pinRequired: true,
  pinCode: "",
  syncConfig: { driftToleranceMs: 20, syncBufferMs: 250 },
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
  let initialized = false;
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

  async function syncHostAudioGraph(): Promise<void> {
    if (snapshot.value.role !== "HOST") {
      await equalizerService.setLanHostCapture({ active: false });
      return;
    }
    await equalizerService.setLanHostCapture({
      active: true,
      syncBufferMs: snapshot.value.syncConfig.syncBufferMs,
      calibrationTone: snapshot.value.calibrationTone,
      onPcmFrame: (pcm) => {
        window.electronAPI?.lanLinkSendHostPcm(pcm, 960);
      },
    });
  }

  async function syncClientAudioPlayer(): Promise<void> {
    const cs = snapshot.value.clientState;
    if (snapshot.value.role !== "CLIENT" || !cs?.connected) {
      clientAudioPlayer.stop();
      return;
    }
    await clientAudioPlayer.start({
      driftToleranceMs: cs.syncConfig.driftToleranceMs,
      muted: cs.muted,
      volume: cs.volume,
      onMetrics: (m) => {
        localMetrics.value = m;
        window.electronAPI?.lanLinkSendClientMetrics(m);
      },
    });
    clientAudioPlayer.updateConfig({
      driftToleranceMs: cs.syncConfig.driftToleranceMs,
      muted: cs.muted,
      volume: cs.volume,
    });
  }

  function applySnapshot(next: LanLinkManagerSnapshot): void {
    const prevRole = snapshot.value.role;
    const prevBuf = snapshot.value.syncConfig.syncBufferMs;
    const prevCal = snapshot.value.calibrationTone;
    const prevClientConnected = snapshot.value.clientState?.connected ?? false;

    snapshot.value = next;

    if (
      next.role !== prevRole ||
      next.syncConfig.syncBufferMs !== prevBuf ||
      next.calibrationTone !== prevCal
    ) {
      void syncHostAudioGraph();
    }

    const nowConnected = next.clientState?.connected ?? false;
    if (next.role === "CLIENT") {
      if (nowConnected && !prevClientConnected) {
        const audio = useAudioStore();
        if (audio.isPlaying) audio.pause();
      }
      void syncClientAudioPlayer();
    } else if (prevRole === "CLIENT") {
      clientAudioPlayer.stop();
    }
  }

  function ensureMutualExclusion(): boolean {
    const listenTogether = useListenTogetherStore();
    if (listenTogether.enabled) {
      window.$message?.warning?.("请先退出「一起听」房间，再开启局域网联动");
      return false;
    }
    return true;
  }

  async function init(): Promise<void> {
    if (initialized || !window.electronAPI?.lanLinkGetState) return;
    initialized = true;

    unsubscribers.push(
      window.electronAPI.onLanLinkStateChanged((next) => {
        applySnapshot(next);
      }),
    );
    unsubscribers.push(
      window.electronAPI.onLanLinkClientStreamReset((payload) => {
        if (payload?.clearBuffer) clientAudioPlayer.resetBuffer();
      }),
    );
    unsubscribers.push(
      window.electronAPI.onLanLinkClientAudioFrame((frame: LanClientAudioFrameEvent) => {
        clientAudioPlayer.pushFrame(frame);
      }),
    );

    const audio = useAudioStore();
    const stopTrackWatch = watch(
      () => audio.currentSong,
      () => {
        if (snapshot.value.role === "HOST") {
          void window.electronAPI?.lanLinkUpdateTrack({
            track: buildTrackSnapshot(),
            resetStream: true,
          });
        }
      },
    );
    const stopPlayWatch = watch(
      () => audio.isPlaying,
      (playing) => {
        if (snapshot.value.role === "HOST") {
          void window.electronAPI?.lanLinkUpdatePlayback({
            status: playing ? "PLAYING" : "PAUSED",
            positionMs: Math.round((audio.currentTime || 0) * 1000),
            playbackRate: audio.effectivePlaybackRate || 1,
            resetReason: playing ? "RESUME" : "PAUSE",
          });
        }
      },
    );
    unsubscribers.push(stopTrackWatch, stopPlayWatch);

    try {
      const current = await window.electronAPI.lanLinkGetState();
      applySnapshot(current);
    } catch (err) {
      console.warn("[LanLinkStore] 初始化读取状态失败:", err);
    }
  }

  async function startHost(pinRequired = true): Promise<boolean> {
    if (!ensureMutualExclusion()) return false;
    await init();
    busy.value = true;
    try {
      const next = await window.electronAPI.lanLinkStartHost(pinRequired);
      applySnapshot(next);
      const audio = useAudioStore();
      await window.electronAPI.lanLinkUpdateTrack({
        track: buildTrackSnapshot(),
        resetStream: false,
      });
      await window.electronAPI.lanLinkUpdatePlayback({
        status: audio.isPlaying ? "PLAYING" : "PAUSED",
        positionMs: Math.round((audio.currentTime || 0) * 1000),
        playbackRate: audio.effectivePlaybackRate || 1,
      });
      return true;
    } finally {
      busy.value = false;
    }
  }

  async function stopAll(): Promise<void> {
    busy.value = true;
    try {
      const next = await window.electronAPI.lanLinkStop();
      applySnapshot(next);
    } finally {
      busy.value = false;
    }
  }

  async function startScan(): Promise<void> {
    await init();
    const next = await window.electronAPI.lanLinkStartScan();
    applySnapshot(next);
  }

  async function stopScan(): Promise<void> {
    const next = await window.electronAPI.lanLinkStopScan();
    applySnapshot(next);
  }

  async function connectToHost(params: {
    hostIp: string;
    wsPort: number;
    pin?: string | null;
    deviceOffsetMs?: number;
  }): Promise<boolean> {
    if (!ensureMutualExclusion()) return false;
    await init();
    busy.value = true;
    try {
      const audio = useAudioStore();
      if (audio.isPlaying) audio.pause();
      const next = await window.electronAPI.lanLinkConnect(params);
      applySnapshot(next);
      return true;
    } finally {
      busy.value = false;
    }
  }

  async function disconnect(): Promise<void> {
    const next = await window.electronAPI.lanLinkDisconnect();
    applySnapshot(next);
  }

  async function setPinPolicy(pinRequired: boolean, pinCode?: string): Promise<void> {
    const next = await window.electronAPI.lanLinkSetPinPolicy({ pinRequired, pinCode });
    applySnapshot(next);
  }

  async function regeneratePin(): Promise<string | null> {
    const code = await window.electronAPI.lanLinkRegenPin();
    const next = await window.electronAPI.lanLinkGetState();
    applySnapshot(next);
    return code;
  }

  async function updateSyncConfig(partial: Partial<LanLinkSyncConfig>): Promise<void> {
    const next = await window.electronAPI.lanLinkUpdateSyncConfig(partial);
    applySnapshot(next);
  }

  async function setCalibrationTone(enabled: boolean): Promise<void> {
    const next = await window.electronAPI.lanLinkSetCalibrationTone(enabled);
    applySnapshot(next);
  }

  async function controlClient(payload: {
    clientId: string;
    muted?: boolean;
    volume?: number;
    deviceOffsetMs?: number;
  }): Promise<void> {
    const next = await window.electronAPI.lanLinkControlClient(payload);
    applySnapshot(next);
  }

  async function kickClient(clientId: string): Promise<void> {
    const next = await window.electronAPI.lanLinkKickClient(clientId);
    applySnapshot(next);
  }

  async function setLocalClientOffset(offsetMs: number): Promise<void> {
    const next = await window.electronAPI.lanLinkSetClientOffset(offsetMs);
    applySnapshot(next);
  }

  async function setLocalClientMuted(muted: boolean): Promise<void> {
    const next = await window.electronAPI.lanLinkSetClientMuted(muted);
    applySnapshot(next);
  }

  function dispose(): void {
    unsubscribers.forEach((fn) => fn());
    unsubscribers = [];
    initialized = false;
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
