import crypto from "node:crypto";
import os from "node:os";
import { EventEmitter } from "node:events";
import { nowMonotonicUs } from "./clockSync";
import { LanLinkClientSession, type LanLinkClientSnapshot } from "./clientSession";
import { LanDiscoveryService, type DiscoveredLanHost } from "./discoveryService";
import { LanLinkHostService } from "./hostService";
import { pickPrimaryLanInterface } from "./networkInterface";
import {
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
  readonly hostId: string;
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
    this.hostId = crypto.randomUUID();
    this.deviceName = options?.deviceName || os.hostname() || "Pisa Music PC";
    this.appVersion = options?.appVersion || "3.4.0";
  }

  get snapshot(): LanLinkManagerSnapshot {
    const primary = pickPrimaryLanInterface();
    const localIp = primary?.address ?? null;
    const port = this.hostService?.port ?? 0;
    const pinRequired = this.hostService?.currentPinRequired ?? true;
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
      localIp,
      hostId: this.hostId,
      deviceName: this.deviceName,
      wsPort: port,
      pinRequired,
      pinCode,
      syncConfig:
        this.hostService?.currentSyncConfig ??
        this.clientSession?.snapshot.syncConfig ?? {
          driftToleranceMs: 20,
          syncBufferMs: 250,
        },
      calibrationTone: this.calibrationTone,
      scanning: this.scanning,
      discoveredHosts: [...this.discoveredHosts],
      members: this.hostService?.members ?? [],
      clientState: this.clientSession?.snapshot ?? null,
      qrUri,
    };
  }

  private ensureDiscovery(): LanDiscoveryService {
    if (this.discovery) return this.discovery;
    const disc = new LanDiscoveryService();
    disc.on("hostsChanged", (list: DiscoveredLanHost[]) => {
      this.discoveredHosts = list;
      this.emitState();
    });
    this.discovery = disc;
    return disc;
  }

  async startHost(pinRequired = true): Promise<LanLinkManagerSnapshot> {
    await this.stopAll();
    const host = new LanLinkHostService({
      hostId: this.hostId,
      deviceName: this.deviceName,
      platform: this.detectPlatform(),
      appVersion: this.appVersion,
      pinRequired,
    });
    host.on("membersChanged", () => this.emitState());
    host.on("metricsUpdated", () => this.emitState());

    const boundPort = await host.start();
    this.hostService = host;
    this.role = "HOST";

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
    this.emitState();
    return this.snapshot;
  }

  async startScanning(): Promise<LanLinkManagerSnapshot> {
    if (this.role === "HOST") {
      await this.stopAll();
    }
    const disc = this.ensureDiscovery();
    this.scanning = true;
    await disc.startScanning(this.hostId, this.detectPlatform());
    this.emitState();
    return this.snapshot;
  }

  async stopScanning(): Promise<LanLinkManagerSnapshot> {
    this.scanning = false;
    await this.discovery?.stopScanning();
    this.discoveredHosts = [];
    this.emitState();
    return this.snapshot;
  }

  async connectToHost(params: {
    hostIp: string;
    wsPort: number;
    pin?: string | null;
    deviceOffsetMs?: number;
  }): Promise<LanLinkManagerSnapshot> {
    await this.stopAll();
    this.role = "CLIENT";

    const session = new LanLinkClientSession({
      clientId: this.hostId,
      deviceName: this.deviceName,
      platform: this.detectPlatform(),
      appVersion: this.appVersion,
    });
    session.on("stateChanged", () => this.emitState());
    session.on("streamReset", (payload) => this.emit("clientStreamReset", payload));
    session.on("audioFrame", (frame, playAtClientUs) => {
      const leadUs = playAtClientUs - nowMonotonicUs();
      this.emit("clientAudioFrame", {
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
      this.calibrationTone = Boolean(payload?.enabled);
      this.emitState();
    });
    session.on("terminated", () => {
      this.role = "IDLE";
      this.clientSession = null;
      this.emitState();
    });

    this.clientSession = session;
    session.connect(params);
    this.emitState();
    return this.snapshot;
  }

  pushHostPcmFrame(pcmPayload: Uint8Array, sampleCount?: number): void {
    if (this.role !== "HOST" || !this.hostService?.isRunning) return;
    this.hostService.broadcastPcmFrame(pcmPayload, { sampleCount });
  }

  updateTrack(track: LanLinkTrackSnapshot | null, resetStream = true): void {
    this.lastTrack = track;
    if (this.role === "HOST") {
      this.hostService?.updateTrack(track, resetStream);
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
      this.hostService?.updatePlaybackState(status, positionMs, playbackRate, resetReason);
    }
  }

  setPinPolicy(pinRequired: boolean, pinCode?: string): void {
    this.hostService?.setPinPolicy(pinRequired, pinCode);
    this.emitState();
  }

  regeneratePin(): string | null {
    const code = this.hostService?.regeneratePin() ?? null;
    this.emitState();
    return code;
  }

  updateSyncConfig(partial: Partial<LanLinkSyncConfig>): void {
    this.hostService?.updateSyncConfig(partial);
    this.emitState();
  }

  setCalibrationTone(enabled: boolean): void {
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

  async stopAll(): Promise<LanLinkManagerSnapshot> {
    this.calibrationTone = false;
    this.scanning = false;
    this.discoveredHosts = [];
    await this.discovery?.stopScanning();
    if (this.hostService) {
      const id = this.hostService.hostId;
      await this.discovery?.stopHostAnnounce(id);
      await this.hostService.stop("HOST_STOPPED");
      this.hostService = null;
    }
    if (this.clientSession) {
      this.clientSession.disconnect("USER_LEFT");
      this.clientSession = null;
    }
    this.role = "IDLE";
    this.emitState();
    return this.snapshot;
  }

  async dispose(): Promise<void> {
    await this.stopAll();
    await this.discovery?.dispose();
    this.discovery = null;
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
