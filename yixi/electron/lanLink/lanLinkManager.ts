import { LanLinkPreferences, type PreferenceStorage } from "./preferences";
import { logger } from "../utils/logger";
import os from "node:os";
import { EventEmitter } from "node:events";
import { nowMonotonicUs } from "./clockSync";
import { LanLinkClientSession, type LanLinkClientSnapshot } from "./clientSession";
import { LanDiscoveryService, type DiscoveredLanHost } from "./discoveryService";
import { LanLinkHostService } from "./hostService";
import { ipv4ToInt, pickPrimaryLanInterface } from "./networkInterface";
import {
  LAN_LINK_AUDIO,
  LAN_LINK_PROTOCOL_VERSION,
  type LanLinkMemberSummary,
  type LanLinkPlaybackSnapshot,
  type LanLinkResetReason,
  type LanLinkRole,
  type LanLinkSyncConfig,
  type LanLinkSyncState,
  type LanLinkTrackSnapshot,
} from "./protocol";

export interface LanLinkManagerSnapshot {
  role: LanLinkRole;
  phase: "IDLE" | "SCANNING" | "STARTING" | "HOST" | "CONNECTING" | "CALIBRATING" | "PLAYING" | "RECONNECTING" | "STOPPING";
  epoch: number;
  errorMessage: string | null;
  localIp: string | null;
  hostId: string;
  deviceName: string;
  wsPort: number;
  pinRequired: boolean;
  pinCode: string;
  syncConfig: LanLinkSyncConfig;
  calibrationTone: boolean;
  scanning: boolean;
  discoveredHosts: DiscoveredLanHost[];
  members: LanLinkMemberSummary[];
  clientState: LanLinkClientSnapshot | null;
  qrUri: string | null;
}

/**
 * 桌面端（yixi）主进程局域网联动总控：
 * - 统一管理角色互斥（IDLE / HOST / CLIENT）、发现、主服务、子会话与二维码直连 URI；
 * - 接收渲染进程采集的 20ms PCM 二进制块并分发给已连接子设备；
 * - 将子设备收到的音频帧与校准/状态变更事件回推渲染进程。
 */
export class LanLinkManager extends EventEmitter {
  private readonly preferences = new LanLinkPreferences();
  private transitions: Promise<unknown> = Promise.resolve();
  private transition: "STARTING" | "STOPPING" | null = null;
  private errorMessage: string | null = null;
  private lastIpCheck = -Infinity;
  private localIp: string | null = null;

  get hostId(): string { return this.preferences.deviceId; }

  initPreferences(storage: PreferenceStorage): void {
    this.preferences.load(storage);
  }
  readonly deviceName: string;
  readonly appVersion: string;

  private role: LanLinkRole = "IDLE";
  private scanning = false;
  private calibrationTone = false;
  private lastTrack: LanLinkTrackSnapshot | null = null;
  private lastPlaying = false;

  private discovery: LanDiscoveryService | null = null;
  private hostService: LanLinkHostService | null = null;
  private clientSession: LanLinkClientSession | null = null;
  private discoveredHosts: DiscoveredLanHost[] = [];

  constructor(options?: { deviceName?: string; appVersion?: string }) {
    super();
    this.deviceName = options?.deviceName || os.hostname() || "Pisa Music PC";
    this.appVersion = options?.appVersion || "3.4.0";
  }

  get snapshot(): LanLinkManagerSnapshot {
    const now = nowMonotonicUs();
    if (now - this.lastIpCheck > 2_000_000) {
      this.localIp = pickPrimaryLanInterface()?.address ?? null;
      this.lastIpCheck = now;
    }
    const localIp = this.localIp;
    const clientState = this.clientSession?.snapshot ?? null;
    const port = this.hostService?.port ?? 0;
    const pinRequired = this.hostService?.currentPinRequired ?? this.preferences.pinRequired;
    const pinCode = this.hostService?.currentPinCode ?? "";

    let qrUri: string | null = null;
    if (this.role === "HOST" && localIp && port > 0) {
      const qs = new URLSearchParams({
        v: String(LAN_LINK_PROTOCOL_VERSION),
        ip: localIp,
        port: String(port),
        hostId: this.hostId,
      });
      if (pinRequired && pinCode) qs.set("pin", pinCode);
      qrUri = `pisamusic://lan-link?${qs.toString()}`;
    }

    return {
      role: this.role,
      phase: this.transition ?? (this.role === "HOST" ? "HOST" : clientState?.reconnecting ? "RECONNECTING" :
        clientState?.connected ? (clientState.clock.calibrated ? "PLAYING" : "CALIBRATING") :
        clientState ? "CONNECTING" : this.scanning ? "SCANNING" : "IDLE"),
      epoch: this.hostService?.currentEpoch ?? clientState?.epoch ?? 0,
      errorMessage: this.errorMessage,
      localIp,
      hostId: this.hostId,
      deviceName: this.deviceName,
      wsPort: port,
      pinRequired,
      pinCode,
      syncConfig: this.hostService?.currentSyncConfig ?? clientState?.syncConfig ?? this.preferences.config,
      calibrationTone: this.calibrationTone,
      scanning: this.scanning,
      discoveredHosts: [...this.discoveredHosts],
      members: this.hostService?.members ?? [],
      clientState,
      qrUri,
    };
  }

  private ensureDiscovery(): LanDiscoveryService {
    if (this.discovery) return this.discovery;
    const disc = new LanDiscoveryService();
    disc.on("error", () => {
      if (this.discovery !== disc) return;
      this.errorMessage = "局域网发现暂不可用，可使用二维码或 IP 直连";
      this.emitState();
    });
    disc.on("hostsChanged", (list: DiscoveredLanHost[]) => {
      if (!this.scanning || this.discovery !== disc) return;
      this.discoveredHosts = list;
      this.emitState();
    });
    this.discovery = disc;
    return disc;
  }

  /** 生命周期命令串行，旧会话事件另用实例身份过滤，避免快速启停泄漏端口。 */
  private serialize(action: () => Promise<void>): Promise<LanLinkManagerSnapshot> {
    const next = this.transitions.then(async () => {
      this.errorMessage = null;
      try {
        await action();
      } catch (error) {
        logger.warn("内网组播操作失败", error);
        await this.shutdown();
        this.errorMessage = "内网组播启动失败，请检查网络和端口占用";
      } finally {
        this.transition = null;
        this.emitState();
      }
      return this.snapshot;
    });
    this.transitions = next.catch(() => {});
    return next;
  }

  startHost(pinRequired = this.preferences.pinRequired): Promise<LanLinkManagerSnapshot> {
    return this.serialize(() => this.openHost(pinRequired));
  }

  private async openHost(pinRequired: boolean): Promise<void> {
    if (this.role === "HOST") return;
    await this.shutdown();
    this.transition = "STARTING";
    this.emitState();
    const host = new LanLinkHostService({
      hostId: this.hostId,
      deviceName: this.deviceName,
      platform: this.detectPlatform(),
      appVersion: this.appVersion,
      pinRequired,
      initialSyncConfig: this.preferences.config,
      savedOffset: (id) => this.preferences.offset("host", id),
      onOffset: (id, offset) => this.preferences.remember("host", id, offset),
    });
    this.hostService = host;
    const publish = () => { if (this.hostService === host) this.emitState(); };
    host.on("membersChanged", publish);
    host.on("metricsUpdated", publish);
    host.on("configChanged", publish);

    const boundPort = await host.start();
    this.lastIpCheck = -Infinity;

    const disc = this.ensureDiscovery();
    await disc.startHostAnnounce(() => ({
      hostId: host.hostId,
      deviceName: host.deviceName,
      platform: this.detectPlatform(),
      appVersion: this.appVersion,
      wsPort: boundPort,
      pinRequired: host.currentPinRequired,
      clientCount: host.members.length,
      maxClients: host.maxClients,
      nowPlaying: this.lastTrack
        ? {
            title: this.lastTrack.title,
            artist: this.lastTrack.artist,
            playing: this.lastPlaying,
          }
        : null,
    }));

    if (this.lastTrack) {
      host.updateTrack(this.lastTrack, false);
    }
    this.role = "HOST";
    this.preferences.saveHost(pinRequired, host.currentSyncConfig);
  }

  startScanning(): Promise<LanLinkManagerSnapshot> {
    return this.serialize(async () => {
      if (this.role !== "IDLE") return;
      const disc = this.ensureDiscovery();
      this.discoveredHosts = [];
      this.scanning = true;
      await disc.startScanning(this.hostId, this.detectPlatform());
    });
  }

  stopScanning(): Promise<LanLinkManagerSnapshot> {
    return this.serialize(async () => {
      this.scanning = false;
      await this.discovery?.stopScanning();
      this.discoveredHosts = [];
    });
  }

  connectToHost(params: import("./clientSession").LanLinkConnectParams): Promise<LanLinkManagerSnapshot> {
    return this.serialize(async () => {
      if (ipv4ToInt(params.hostIp) === null || !Number.isInteger(params.wsPort) || params.wsPort < 1 || params.wsPort > 65535) {
        this.errorMessage = "请输入正确的主设备 IP 和端口";
        return;
      }
      await this.shutdown();
      this.transition = null;
      this.openClient(params);
    });
  }

  private openClient(params: import("./clientSession").LanLinkConnectParams): void {
    this.role = "CLIENT";

    const session = new LanLinkClientSession({
      clientId: this.hostId,
      deviceName: this.deviceName,
      platform: this.detectPlatform(),
      appVersion: this.appVersion,
    });
    const exactSaved = params.deviceOffsetMs ?? this.preferences.offset("client", params.hostIdHint);
    const initialOffset = exactSaved ?? this.preferences.lastClientOffset;
    session.on("welcome", ({ hostId }: { hostId: string }) => {
      if (this.clientSession !== session) return;
      this.calibrationTone = false;
      if (exactSaved === undefined) {
        const exact = this.preferences.offset("client", hostId);
        if (exact !== undefined) {
          session.restoreSavedOffset(exact);
        }
      }
    });
    session.on("offsetChanged", (id: string | null, ms: number) => {
      if (this.clientSession === session) this.preferences.remember("client", id ?? "", ms);
    });
    session.on("stateChanged", () => { if (this.clientSession === session) this.emitState(); });
    session.on("streamReset", (payload) => {
      if (this.clientSession === session) this.emit("clientStreamReset", payload);
    });
    session.on("audioFrame", (frame, playAtClientUs) => {
      if (this.clientSession !== session) return;
      const leadUs = playAtClientUs - nowMonotonicUs();
      this.emit("clientAudioFrame", {
        sessionId: session.activeSessionId,
        epoch: frame.header.epoch,
        seq: frame.header.seq,
        flags: frame.header.flags,
        sampleCount: frame.header.sampleCount,
        playAtClientUs,
        leadUs,
        payload: frame.payload,
      });
    });
    session.on("calibrationTone", (payload) => {
      if (this.clientSession !== session) return;
      this.calibrationTone = Boolean(payload?.enabled);
      this.emitState();
    });
    session.on("terminated", (result) => {
      if (this.clientSession !== session) return;
      this.calibrationTone = false;
      this.errorMessage = result.message ?? (result.type === "session.kick" ? "已被主设备移出" : "主设备已停止组播");
      this.role = "IDLE";
      this.clientSession = null;
      this.emitState();
    });

    this.clientSession = session;
    session.connect({ ...params, deviceOffsetMs: initialOffset, hasSavedOffset: exactSaved !== undefined });
  }

  pushHostPcmFrame(pcmPayload: Uint8Array, sampleCount: number = LAN_LINK_AUDIO.samplesPerChannelPerFrame, playAtHostUs?: number, epoch?: number): void {
    if (this.role !== "HOST" || !this.hostService?.isRunning) return;
    if (epoch !== this.hostService.currentEpoch || playAtHostUs === undefined || !Number.isSafeInteger(playAtHostUs)) return;
    const lead = playAtHostUs - nowMonotonicUs();
    if (lead < -50_000 || lead > 2_000_000) return;
    this.hostService.broadcastPcmFrame(pcmPayload, { sampleCount, playAtHostUs: BigInt(playAtHostUs) });
  }

  updateTrack(track: LanLinkTrackSnapshot | null, resetStream = true): void {
    this.lastTrack = track;
    if (this.role === "HOST") {
      this.hostService?.updateTrack(track, resetStream && !this.calibrationTone);
      this.emitState();
    }
  }

  updatePlaybackState(
    status: LanLinkPlaybackSnapshot["status"],
    positionMs: number,
    playbackRate = 1.0,
    resetReason?: LanLinkResetReason,
  ): void {
    this.lastPlaying = status === "PLAYING";
    if (this.role === "HOST") {
      if (this.calibrationTone && status === "PLAYING") {
        this.setCalibrationTone(false);
        resetReason = undefined;
      }
      this.hostService?.updatePlaybackState(status, positionMs, playbackRate, this.calibrationTone ? undefined : resetReason);
      this.emitState();
    }
  }

  setPinPolicy(pinRequired: boolean, pinCode?: string): void {
    this.hostService?.setPinPolicy(pinRequired, pinCode);
    if (this.hostService) this.preferences.saveHost(pinRequired, this.hostService.currentSyncConfig);
    this.emitState();
  }

  regeneratePin(): string | null {
    const code = this.hostService?.regeneratePin() ?? null;
    this.emitState();
    return code;
  }

  updateSyncConfig(partial: Partial<LanLinkSyncConfig>): void {
    const host = this.hostService;
    if (host) this.preferences.saveHost(host.currentPinRequired, host.updateSyncConfig(partial));
  }

  setCalibrationTone(enabled: boolean): void {
    if (this.role !== "HOST") return;
    this.calibrationTone = enabled;
    this.hostService?.setCalibrationTone(enabled);
    this.emitState();
  }

  controlClient(
    clientId: string,
    control: { muted?: boolean; volume?: number; deviceOffsetMs?: number },
  ): void {
    this.hostService?.controlClient(clientId, control);
    this.emitState();
  }

  kickClient(clientId: string): void {
    this.hostService?.kickClient(clientId);
    this.emitState();
  }

  setLocalClientOffset(offsetMs: number): void {
    this.clientSession?.setLocalDeviceOffset(offsetMs);
    this.emitState();
  }

  setLocalClientMuted(muted: boolean): void {
    this.clientSession?.setLocalMuted(muted);
    this.emitState();
  }

  updateClientTelemetry(telemetry: {
    syncState?: LanLinkSyncState;
    driftMs?: number;
    bufferFillMs?: number;
    droppedFrames?: number;
    underruns?: number;
    hardResyncCount?: number;
  }): void {
    this.clientSession?.updatePlaybackTelemetry(telemetry);
  }

  stopAll(): Promise<LanLinkManagerSnapshot> {
    return this.serialize(() => this.shutdown());
  }

  private async shutdown(): Promise<void> {
    this.transition = "STOPPING";
    const host = this.hostService;
    const session = this.clientSession;
    const discovery = this.discovery;
    this.hostService = this.clientSession = this.discovery = null;
    this.calibrationTone = this.scanning = false;
    this.discoveredHosts = [];
    this.role = "IDLE";
    host?.removeAllListeners();
    session?.removeAllListeners();
    session?.disconnect();
    if (host || session || discovery) this.emitState();
    await Promise.allSettled([host?.stop("HOST_STOPPED"), discovery?.dispose()]);
  }

  async dispose(): Promise<void> {
    this.preferences.flush();
    await this.stopAll();
  }

  private detectPlatform(): "windows" | "macos" | "linux" {
    if (process.platform === "darwin") return "macos";
    if (process.platform === "linux") return "linux";
    return "windows";
  }

  private emitState(): void {
    this.emit("stateChanged", this.snapshot);
  }
}

export const lanLinkManager = new LanLinkManager();
