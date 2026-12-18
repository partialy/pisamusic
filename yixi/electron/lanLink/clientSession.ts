import crypto from "node:crypto";
import { EventEmitter } from "node:events";
import { MonotonicClockFilter, nowMonotonicUs, type ClockFilterSnapshot } from "./clockSync";
import {
  LAN_LINK_AUDIO,
  LAN_LINK_BINARY,
  LAN_LINK_PROTOCOL_VERSION,
  LAN_LINK_WS_PATH,
  clampDeviceOffsetMs,
  clampSyncConfig,
  decodeAudioFrame,
  type LanLinkBinaryFrame,
  type LanLinkMemberSummary,
  type LanLinkPlatform,
  type LanLinkPlaybackSnapshot,
  type LanLinkRejectCode,
  type LanLinkSyncConfig,
  type LanLinkSyncState,
  type LanLinkTrackSnapshot,
  type LanLinkWsEnvelope,
  type LanLinkWsMessageType,
  type LanLinkWsPayloadMap,
} from "./protocol";

export interface LanLinkConnectParams {
  hostIp: string;
  wsPort: number;
  pin?: string | null;
  deviceOffsetMs?: number;
}

export interface LanLinkClientOptions {
  clientId?: string;
  deviceName: string;
  platform?: LanLinkPlatform;
  appVersion?: string;
  outputLatencyHintMs?: number;
  autoReconnect?: boolean;
  calibrationIntervalMs?: number;
  steadyClockIntervalMs?: number;
  metricsIntervalMs?: number;
}

export interface LanLinkClientSnapshot {
  connected: boolean;
  reconnecting: boolean;
  hostId: string | null;
  hostName: string | null;
  sessionId: string | null;
  epoch: number;
  syncState: LanLinkSyncState;
  syncConfig: LanLinkSyncConfig;
  deviceOffsetMs: number;
  muted: boolean;
  volume: number;
  clock: ClockFilterSnapshot;
  playback: LanLinkPlaybackSnapshot | null;
  track: LanLinkTrackSnapshot | null;
  members: LanLinkMemberSummary[];
  lastReject: { code: LanLinkRejectCode; message: string } | null;
}

const RECONNECT_BACKOFF_MS = [500, 1000, 2000, 2000, 2000];

/**
 * 局域网联动子设备会话管理器（CLIENT）：
 * - 基于 Node 22 / Electron 37 原生 WebSocket；
 * - 完成 auth.hello 握手、8 次快扫 + 2s 稳态单调时钟校时；
 * - 执行旧 epoch 丢弃、新 epoch+EPOCH_START 抢先切流、1Hz 遥测上报与免 PIN 退避重连。
 */
export class LanLinkClientSession extends EventEmitter {
  readonly clientId: string;
  readonly deviceName: string;
  readonly platform: LanLinkPlatform;
  readonly appVersion: string;
  readonly outputLatencyHintMs: number;

  private readonly autoReconnect: boolean;
  private readonly calibrationIntervalMs: number;
  private readonly steadyClockIntervalMs: number;
  private readonly metricsIntervalMs: number;

  private ws: WebSocket | null = null;
  private connectParams: LanLinkConnectParams | null = null;
  private resumeToken: string | null = null;
  private intentionalClose = false;
  private reconnectAttempt = 0;
  private reconnectTimer: ReturnType<typeof setTimeout> | null = null;

  private clockFilter = new MonotonicClockFilter();
  private pingSeq = 0;
  private outSeq = 0;
  private calibrationBurstLeft = 0;
  private clockTimer: ReturnType<typeof setTimeout> | null = null;
  private metricsTimer: ReturnType<typeof setInterval> | null = null;

  private connected = false;
  private reconnecting = false;
  private hostId: string | null = null;
  private hostName: string | null = null;
  private sessionId: string | null = null;
  private currentEpoch = 0;
  private syncState: LanLinkSyncState = "CALIBRATING";
  private syncConfig: LanLinkSyncConfig = clampSyncConfig({});
  private deviceOffsetMs = 0;
  private muted = false;
  private volume = 1.0;
  private playback: LanLinkPlaybackSnapshot | null = null;
  private track: LanLinkTrackSnapshot | null = null;
  private members: LanLinkMemberSummary[] = [];
  private lastReject: { code: LanLinkRejectCode; message: string } | null = null;

  // 由下游音频渲染层实时回填的指标
  private lastDriftMs = 0;
  private lastBufferFillMs = 0;
  private droppedFrames = 0;
  private underruns = 0;
  private hardResyncCount = 0;

  constructor(options: LanLinkClientOptions) {
    super();
    this.clientId = options.clientId ?? crypto.randomUUID();
    this.deviceName = options.deviceName;
    this.platform = options.platform ?? "windows";
    this.appVersion = options.appVersion ?? "3.4.0";
    this.outputLatencyHintMs = options.outputLatencyHintMs ?? 25;
    this.autoReconnect = options.autoReconnect ?? true;
    this.calibrationIntervalMs = options.calibrationIntervalMs ?? 120;
    this.steadyClockIntervalMs = options.steadyClockIntervalMs ?? 2000;
    this.metricsIntervalMs = options.metricsIntervalMs ?? 1000;
  }

  get snapshot(): LanLinkClientSnapshot {
    return {
      connected: this.connected,
      reconnecting: this.reconnecting,
      hostId: this.hostId,
      hostName: this.hostName,
      sessionId: this.sessionId,
      epoch: this.currentEpoch,
      syncState: this.syncState,
      syncConfig: { ...this.syncConfig },
      deviceOffsetMs: this.deviceOffsetMs,
      muted: this.muted,
      volume: this.volume,
      clock: this.clockFilter.snapshot(),
      playback: this.playback ? { ...this.playback } : null,
      track: this.track ? { ...this.track } : null,
      members: [...this.members],
      lastReject: this.lastReject ? { ...this.lastReject } : null,
    };
  }

  connect(params: LanLinkConnectParams): void {
    this.disconnectInternal(false);
    this.intentionalClose = false;
    this.connectParams = { ...params };
    this.deviceOffsetMs = clampDeviceOffsetMs(params.deviceOffsetMs ?? this.deviceOffsetMs);
    this.lastReject = null;
    this.reconnectAttempt = 0;
    this.openSocket();
  }

  disconnect(reason = "USER_LEFT"): void {
    this.intentionalClose = true;
    this.resumeToken = null;
    if (this.ws && this.ws.readyState === WebSocket.OPEN) {
      this.sendEnvelope("session.leave", { reason });
    }
    this.disconnectInternal(true);
  }

  setLocalDeviceOffset(offsetMs: number): void {
    this.deviceOffsetMs = clampDeviceOffsetMs(offsetMs);
    if (this.connected) {
      this.sendEnvelope("sync.client_offset", { deviceOffsetMs: this.deviceOffsetMs });
    }
    this.emitState();
  }

  setLocalMuted(muted: boolean): void {
    this.muted = muted;
    this.emitState();
  }

  /** 由音频播放线程回填最新漂移与缓冲水位，随 1Hz 心跳上报给主设备 */
  updatePlaybackTelemetry(telemetry: {
    syncState?: LanLinkSyncState;
    driftMs?: number;
    bufferFillMs?: number;
    droppedFrames?: number;
    underruns?: number;
    hardResyncCount?: number;
  }): void {
    if (telemetry.syncState) this.syncState = telemetry.syncState;
    if (typeof telemetry.driftMs === "number") this.lastDriftMs = telemetry.driftMs;
    if (typeof telemetry.bufferFillMs === "number") this.lastBufferFillMs = telemetry.bufferFillMs;
    if (typeof telemetry.droppedFrames === "number") this.droppedFrames = telemetry.droppedFrames;
    if (typeof telemetry.underruns === "number") this.underruns = telemetry.underruns;
    if (typeof telemetry.hardResyncCount === "number") this.hardResyncCount = telemetry.hardResyncCount;
  }

  /** 将帧头 playAtHostUs 换算为本机单调时钟微秒 */
  resolvePlayAtClientUs(playAtHostUs: bigint): number {
    return this.clockFilter.hostToClientUs(playAtHostUs, this.deviceOffsetMs);
  }

  private openSocket(): void {
    const params = this.connectParams;
    if (!params) return;

    const url = `ws://${params.hostIp}:${params.wsPort}${LAN_LINK_WS_PATH}`;
    const ws = new WebSocket(url);
    ws.binaryType = "arraybuffer";
    this.ws = ws;

    ws.addEventListener("open", () => {
      if (this.ws !== ws) return;
      this.outSeq = 0;
      this.sendEnvelope("auth.hello", {
        clientId: this.clientId,
        deviceName: this.deviceName,
        platform: this.platform,
        appVersion: this.appVersion,
        pin: this.resumeToken ? null : (params.pin ?? null),
        resumeToken: this.resumeToken,
        deviceOffsetMs: this.deviceOffsetMs,
        capabilities: {
          codecs: [LAN_LINK_AUDIO.codec],
          sampleRates: [LAN_LINK_AUDIO.sampleRate],
          outputLatencyHintMs: this.outputLatencyHintMs,
        },
      });
    });

    ws.addEventListener("message", (ev) => {
      if (this.ws !== ws) return;
      if (typeof ev.data === "string") {
        this.handleTextMessage(ev.data);
      } else if (ev.data instanceof ArrayBuffer) {
        this.handleBinaryFrame(new Uint8Array(ev.data));
      }
    });

    ws.addEventListener("close", () => {
      if (this.ws !== ws) return;
      this.ws = null;
      const wasConnected = this.connected;
      this.connected = false;
      this.stopTimers();
      this.emitState();

      if (!this.intentionalClose && this.autoReconnect && this.connectParams && !this.lastReject) {
        if (this.reconnectAttempt < RECONNECT_BACKOFF_MS.length) {
          const delay = RECONNECT_BACKOFF_MS[this.reconnectAttempt++];
          this.reconnecting = true;
          this.emitState();
          this.reconnectTimer = setTimeout(() => this.openSocket(), delay);
          return;
        }
      }
      this.reconnecting = false;
      if (wasConnected) this.emit("disconnected");
      this.emitState();
    });

    ws.addEventListener("error", () => {
      // close 事件会接管重连或退出
    });
  }

  private handleTextMessage(raw: string): void {
    let msg: LanLinkWsEnvelope;
    try {
      msg = JSON.parse(raw) as LanLinkWsEnvelope;
    } catch {
      return;
    }

    switch (msg.type) {
      case "auth.welcome": {
        const p = msg.payload as LanLinkWsPayloadMap["auth.welcome"];
        this.connected = true;
        this.reconnecting = false;
        this.reconnectAttempt = 0;
        this.hostId = p.hostId;
        this.hostName = p.hostName;
        this.sessionId = p.sessionId;
        this.resumeToken = p.sessionToken;
        this.syncConfig = clampSyncConfig(p.syncConfig);
        this.currentEpoch = p.epoch;
        this.playback = p.playback;
        this.track = p.track;
        this.syncState = "CALIBRATING";
        this.clockFilter.reset();
        this.startClockLoop();
        this.startMetricsLoop();
        this.emit("welcome", p);
        this.emitState();
        break;
      }
      case "auth.reject": {
        const p = msg.payload as LanLinkWsPayloadMap["auth.reject"];
        this.lastReject = { code: p.code, message: p.message };
        this.intentionalClose = true;
        this.emit("rejected", p);
        this.emitState();
        break;
      }
      case "clock.pong": {
        const cRecvUs = nowMonotonicUs();
        const p = msg.payload as LanLinkWsPayloadMap["clock.pong"];
        const snap = this.clockFilter.addTimestampExchange(
          p.cSendUs,
          p.hRecvUs,
          p.hSendUs,
          cRecvUs,
        );
        if (snap.calibrated && this.syncState === "CALIBRATING") {
          this.syncState = "BUFFERING";
        }
        this.emit("clockUpdated", snap);
        this.emitState();
        break;
      }
      case "sync.config_update": {
        this.syncConfig = clampSyncConfig(msg.payload as LanLinkSyncConfig);
        this.emit("syncConfigChanged", this.syncConfig);
        this.emitState();
        break;
      }
      case "sync.client_control": {
        const p = msg.payload as LanLinkWsPayloadMap["sync.client_control"];
        if (typeof p.muted === "boolean") this.muted = p.muted;
        if (typeof p.volume === "number") this.volume = Math.max(0, Math.min(1, p.volume));
        if (typeof p.deviceOffsetMs === "number") {
          this.deviceOffsetMs = clampDeviceOffsetMs(p.deviceOffsetMs);
        }
        this.emit("clientControl", p);
        this.emitState();
        break;
      }
      case "sync.calibration_tone": {
        this.emit("calibrationTone", msg.payload);
        break;
      }
      case "stream.reset": {
        const p = msg.payload as LanLinkWsPayloadMap["stream.reset"];
        if (p.epoch >= this.currentEpoch) {
          this.currentEpoch = p.epoch;
          this.emit("streamReset", p);
          this.emitState();
        }
        break;
      }
      case "playback.track": {
        this.track = msg.payload as LanLinkTrackSnapshot | null;
        this.emit("trackChanged", this.track);
        this.emitState();
        break;
      }
      case "playback.state": {
        this.playback = msg.payload as LanLinkPlaybackSnapshot;
        this.emit("playbackStateChanged", this.playback);
        this.emitState();
        break;
      }
      case "session.members": {
        const p = msg.payload as LanLinkWsPayloadMap["session.members"];
        this.members = p.members ?? [];
        this.emit("membersChanged", this.members);
        this.emitState();
        break;
      }
      case "session.kick":
      case "session.close": {
        this.intentionalClose = true;
        this.resumeToken = null;
        this.emit("terminated", { type: msg.type, payload: msg.payload });
        this.disconnectInternal(true);
        break;
      }
      default:
        break;
    }
  }

  private handleBinaryFrame(bytes: Uint8Array): void {
    const frame: LanLinkBinaryFrame | null = decodeAudioFrame(bytes);
    if (!frame) return;

    // 规则 1：静默丢弃旧代次帧，彻底防止切歌/Seek 串音
    if (frame.header.epoch < this.currentEpoch) {
      return;
    }
    // 规则 2：若收到更新代次且带 EPOCH_START，即使 stream.reset 尚未到达也抢先切流
    if (frame.header.epoch > this.currentEpoch) {
      const isStart = (frame.header.flags & LAN_LINK_BINARY.flag.EPOCH_START) !== 0;
      if (!isStart) return;
      this.currentEpoch = frame.header.epoch;
      this.emit("streamReset", {
        epoch: frame.header.epoch,
        reason: "TRACK_CHANGE",
        clearBuffer: true,
      });
    }

    if (frame.header.frameType === LAN_LINK_BINARY.frameType.SILENCE_KEEPALIVE) {
      return;
    }

    // 首次 clock.pong 尚未返回时，两台设备的单调时钟原点差尚未抵消，丢弃未校时音频帧
    if (this.clockFilter.snapshot().sampleCount <= 0) {
      return;
    }

    const playAtClientUs = this.resolvePlayAtClientUs(frame.header.playAtHostUs);
    this.emit("audioFrame", frame, playAtClientUs);
  }

  private startClockLoop(): void {
    if (this.clockTimer) clearTimeout(this.clockTimer);
    this.calibrationBurstLeft = 8;
    const sendNext = () => {
      if (!this.connected) return;
      this.sendEnvelope("clock.ping", {
        pingId: ++this.pingSeq,
        cSendUs: nowMonotonicUs(),
      });
      const interval =
        this.calibrationBurstLeft > 0
          ? this.calibrationIntervalMs
          : this.steadyClockIntervalMs;
      if (this.calibrationBurstLeft > 0) this.calibrationBurstLeft--;
      this.clockTimer = setTimeout(sendNext, interval);
    };
    sendNext();
  }

  private startMetricsLoop(): void {
    if (this.metricsTimer) clearInterval(this.metricsTimer);
    this.metricsTimer = setInterval(() => {
      if (!this.connected) return;
      const clockSnap = this.clockFilter.snapshot();
      this.sendEnvelope("sync.metrics_report", {
        state: this.syncState,
        rttMs: Number((clockSnap.bestRttUs / 1000).toFixed(2)),
        driftMs: Number(this.lastDriftMs.toFixed(2)),
        bufferFillMs: Math.round(this.lastBufferFillMs),
        deviceOffsetMs: this.deviceOffsetMs,
        muted: this.muted,
        droppedFrames: this.droppedFrames,
        underruns: this.underruns,
        hardResyncCount: this.hardResyncCount,
      });
    }, this.metricsIntervalMs);
  }

  private sendEnvelope<T extends LanLinkWsMessageType>(
    type: T,
    payload: LanLinkWsPayloadMap[T],
  ): void {
    if (!this.ws || this.ws.readyState !== WebSocket.OPEN) return;
    const env: LanLinkWsEnvelope<T> = {
      v: LAN_LINK_PROTOCOL_VERSION,
      type,
      seq: ++this.outSeq,
      payload,
    };
    this.ws.send(JSON.stringify(env));
  }

  private stopTimers(): void {
    if (this.clockTimer) {
      clearTimeout(this.clockTimer);
      this.clockTimer = null;
    }
    if (this.metricsTimer) {
      clearInterval(this.metricsTimer);
      this.metricsTimer = null;
    }
    if (this.reconnectTimer) {
      clearTimeout(this.reconnectTimer);
      this.reconnectTimer = null;
    }
  }

  private disconnectInternal(emitReset: boolean): void {
    this.stopTimers();
    const ws = this.ws;
    this.ws = null;
    if (ws) {
      try {
        ws.close();
      } catch {
        // ignore
      }
    }
    this.connected = false;
    this.reconnecting = false;
    if (emitReset) {
      this.hostId = null;
      this.hostName = null;
      this.sessionId = null;
      this.members = [];
      this.emitState();
    }
  }

  private emitState(): void {
    this.emit("stateChanged", this.snapshot);
  }
}
