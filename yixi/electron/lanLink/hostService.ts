import crypto from "node:crypto";
import { EventEmitter } from "node:events";
import type http from "node:http";
import { nowMonotonicUs } from "./clockSync";
import {
  LAN_LINK_AUDIO,
  LAN_LINK_BINARY,
  LAN_LINK_COVER_PATH_PREFIX,
  LAN_LINK_DEFAULT_WS_PORT,
  LAN_LINK_PROTOCOL_VERSION,
  LAN_LINK_SYNC_BOUNDS,
  LAN_LINK_WS_PATH,
  clampDeviceOffsetMs,
  clampSyncConfig,
  encodeAudioFrame,
  type LanLinkMemberSummary,
  type LanLinkPlatform,
  type LanLinkPlaybackSnapshot,
  type LanLinkRejectCode,
  type LanLinkResetReason,
  type LanLinkSyncConfig,
  type LanLinkSyncState,
  type LanLinkTrackSnapshot,
  type LanLinkWsEnvelope,
  type LanLinkWsMessageType,
  type LanLinkWsPayloadMap,
} from "./protocol";
import { MinimalLanWsServer, type MinimalWsConnection } from "./wsServer";

export interface LanLinkHostOptions {
  hostId?: string;
  deviceName: string;
  platform?: LanLinkPlatform;
  appVersion?: string;
  preferredPort?: number;
  bindHost?: string;
  pinRequired?: boolean;
  pinCode?: string;
  maxClients?: number;
  authTimeoutMs?: number;
  coverResolver?: (coverId: string) => Promise<{ contentType: string; data: Buffer } | null>;
}

interface AuthenticatedClient {
  conn: MinimalWsConnection;
  clientId: string;
  sessionId: string;
  sessionToken: string;
  deviceName: string;
  platform: LanLinkPlatform;
  ip: string;
  state: LanLinkSyncState;
  rttMs: number;
  driftMs: number;
  deviceOffsetMs: number;
  muted: boolean;
  droppedFrames: number;
  hardResyncCount: number;
  outSeq: number;
}

interface SavedResumeState {
  clientId: string;
  deviceOffsetMs: number;
  muted: boolean;
  expiresAtMs: number;
}

/**
 * 局域网联动主设备服务端（HOST）：
 * - 单端口承载 `/lan-link/v1` WebSocket 与 `/lan-link/v1/cover/:id` 本地封面代理；
 * - 管理 PIN / resumeToken 鉴权、I/O 线程直回 clock.pong、容差配置、单设备控制、成员汇总；
 * - 广播 24B 头部二进制 PCM 音频帧，并对每个子设备独立执行 15 帧背压队列隔离。
 */
export class LanLinkHostService extends EventEmitter {
  readonly hostId: string;
  readonly deviceName: string;
  readonly platform: LanLinkPlatform;
  readonly appVersion: string;
  readonly maxClients: number;

  private readonly preferredPort: number;
  private readonly bindHost: string;
  private readonly authTimeoutMs: number;
  private readonly coverResolver?: LanLinkHostOptions["coverResolver"];

  private pinRequired: boolean;
  private pinCode: string;
  private syncConfig: LanLinkSyncConfig = clampSyncConfig({});
  private epoch = 1;
  private frameSeq = 0;
  private epochStartPending = true;
  private calibrationToneEnabled = false;

  private playback: LanLinkPlaybackSnapshot = {
    status: "STOPPED",
    positionMs: 0,
    hostTimeUs: nowMonotonicUs(),
    playbackRate: 1.0,
  };
  private track: LanLinkTrackSnapshot | null = null;

  private server: MinimalLanWsServer | null = null;
  private clients = new Map<string, AuthenticatedClient>();
  private resumeTokens = new Map<string, SavedResumeState>();
  private membersTimer: ReturnType<typeof setInterval> | null = null;
  private started = false;

  constructor(options: LanLinkHostOptions) {
    super();
    this.hostId = options.hostId ?? crypto.randomUUID();
    this.deviceName = options.deviceName;
    this.platform = options.platform ?? "windows";
    this.appVersion = options.appVersion ?? "3.4.0";
    this.preferredPort = options.preferredPort ?? LAN_LINK_DEFAULT_WS_PORT;
    this.bindHost = options.bindHost ?? "0.0.0.0";
    this.pinRequired = options.pinRequired ?? true;
    this.pinCode = options.pinCode ?? this.generatePin();
    this.maxClients = Math.max(1, Math.min(12, options.maxClients ?? 8));
    this.authTimeoutMs = options.authTimeoutMs ?? 3000;
    this.coverResolver = options.coverResolver;
  }

  get isRunning(): boolean {
    return this.started;
  }

  get port(): number {
    return this.server?.port ?? 0;
  }

  get currentPinRequired(): boolean {
    return this.pinRequired;
  }

  get currentPinCode(): string {
    return this.pinCode;
  }

  get currentEpoch(): number {
    return this.epoch;
  }

  get currentSyncConfig(): LanLinkSyncConfig {
    return { ...this.syncConfig };
  }

  get members(): LanLinkMemberSummary[] {
    return [...this.clients.values()].map((c) => ({
      clientId: c.clientId,
      deviceName: c.deviceName,
      platform: c.platform,
      ip: c.ip,
      state: c.state,
      rttMs: c.rttMs,
      driftMs: c.driftMs,
      deviceOffsetMs: c.deviceOffsetMs,
      muted: c.muted,
    }));
  }

  private generatePin(): string {
    return String(crypto.randomInt(1000, 10000));
  }

  async start(): Promise<number> {
    if (this.started && this.server) return this.server.port;
    const server = new MinimalLanWsServer({
      wsPath: LAN_LINK_WS_PATH,
      httpHandler: (req, res) => {
        void this.handleHttpRequest(req, res);
      },
      onConnection: (conn) => this.handleIncomingConnection(conn),
    });
    const bound = await server.listen(this.preferredPort, this.bindHost);
    this.server = server;
    this.started = true;
    this.membersTimer = setInterval(() => this.broadcastMembers(), 2000);
    return bound;
  }

  async stop(reason = "HOST_STOPPED"): Promise<void> {
    if (!this.started) return;
    this.started = false;
    if (this.membersTimer) {
      clearInterval(this.membersTimer);
      this.membersTimer = null;
    }
    for (const c of [...this.clients.values()]) {
      this.sendEnvelope(c, "session.close", { reason });
      c.conn.close(1000, reason);
    }
    this.clients.clear();
    this.resumeTokens.clear();
    if (this.server) {
      await this.server.close();
      this.server = null;
    }
    this.emit("membersChanged", []);
  }

  setPinPolicy(pinRequired: boolean, pinCode?: string): string {
    this.pinRequired = pinRequired;
    if (pinCode && /^\d{4}$/.test(pinCode)) {
      this.pinCode = pinCode;
    } else if (pinRequired && !/^\d{4}$/.test(this.pinCode)) {
      this.pinCode = this.generatePin();
    }
    return this.pinCode;
  }

  regeneratePin(): string {
    this.pinCode = this.generatePin();
    return this.pinCode;
  }

  updateSyncConfig(partial: Partial<LanLinkSyncConfig>): LanLinkSyncConfig {
    const prevBuffer = this.syncConfig.syncBufferMs;
    this.syncConfig = clampSyncConfig({ ...this.syncConfig, ...partial });
    this.broadcastEnvelope("sync.config_update", this.syncConfig);
    if (this.syncConfig.syncBufferMs !== prevBuffer) {
      this.advanceEpoch("BUFFER_CHANGED", true);
    }
    return this.currentSyncConfig;
  }

  setCalibrationTone(enabled: boolean, intervalMs = 1000): void {
    this.calibrationToneEnabled = enabled;
    this.broadcastEnvelope("sync.calibration_tone", { enabled, intervalMs });
  }

  updateTrack(track: LanLinkTrackSnapshot | null, resetStream = true): void {
    this.track = track;
    this.broadcastEnvelope("playback.track", track);
    if (resetStream) {
      this.advanceEpoch("TRACK_CHANGE", true);
    }
  }

  updatePlaybackState(
    status: LanLinkPlaybackSnapshot["status"],
    positionMs: number,
    playbackRate = 1.0,
    resetReason?: LanLinkResetReason,
  ): void {
    this.playback = {
      status,
      positionMs: Math.max(0, Math.round(positionMs)),
      hostTimeUs: nowMonotonicUs(),
      playbackRate,
    };
    this.broadcastEnvelope("playback.state", this.playback);
    if (resetReason) {
      this.advanceEpoch(resetReason, true);
    }
  }

  advanceEpoch(reason: LanLinkResetReason, clearBuffer = true): number {
    this.epoch += 1;
    this.frameSeq = 0;
    this.epochStartPending = true;
    this.broadcastEnvelope("stream.reset", {
      epoch: this.epoch,
      reason,
      clearBuffer,
    });
    return this.epoch;
  }

  controlClient(
    clientId: string,
    control: { muted?: boolean; volume?: number; deviceOffsetMs?: number },
  ): boolean {
    const c = this.clients.get(clientId);
    if (!c) return false;
    if (typeof control.muted === "boolean") c.muted = control.muted;
    if (typeof control.deviceOffsetMs === "number") {
      c.deviceOffsetMs = clampDeviceOffsetMs(control.deviceOffsetMs);
    }
    this.sendEnvelope(c, "sync.client_control", {
      muted: control.muted,
      volume: control.volume,
      deviceOffsetMs:
        typeof control.deviceOffsetMs === "number" ? c.deviceOffsetMs : undefined,
    });
    this.broadcastMembers();
    return true;
  }

  kickClient(clientId: string, reason = "REMOVED_BY_HOST"): boolean {
    const c = this.clients.get(clientId);
    if (!c) return false;
    this.resumeTokens.delete(c.sessionToken);
    this.sendEnvelope(c, "session.kick", { reason });
    c.conn.close(1000, reason);
    this.clients.delete(clientId);
    this.broadcastMembers();
    return true;
  }

  /**
   * 广播一帧 20ms PCM 音频数据到全部已连接子设备。
   * 对每台子设备独立执行 15 帧背压队列上限，并在发生丢帧时为下一帧打上 DISCONTINUITY 标记。
   */
  broadcastPcmFrame(
    pcmPayload: Uint8Array,
    options?: {
      sampleCount?: number;
      frameType?: number;
      playAtHostUs?: bigint;
    },
  ): { epoch: number; seq: number; playAtHostUs: bigint; totalDropped: number } {
    const sampleCount = options?.sampleCount ?? LAN_LINK_AUDIO.samplesPerChannelPerFrame;
    const frameType =
      options?.frameType ??
      (this.calibrationToneEnabled
        ? LAN_LINK_BINARY.frameType.CALIBRATION_PULSE
        : LAN_LINK_BINARY.frameType.AUDIO);
    const playAtHostUs =
      options?.playAtHostUs ??
      BigInt(nowMonotonicUs() + this.syncConfig.syncBufferMs * 1000);

    const baseFlags = this.epochStartPending ? LAN_LINK_BINARY.flag.EPOCH_START : 0;
    this.epochStartPending = false;
    const seq = this.frameSeq++;
    const epoch = this.epoch;

    let cachedDefaultFrame: Uint8Array | null = null;
    let totalDropped = 0;

    for (const c of this.clients.values()) {
      const hasDisc = c.conn.consumeDiscontinuityFlag();
      const flags = baseFlags | (hasDisc ? LAN_LINK_BINARY.flag.DISCONTINUITY : 0);
      let frameBytes: Uint8Array;
      if (flags === baseFlags) {
        if (!cachedDefaultFrame) {
          cachedDefaultFrame = encodeAudioFrame(
            {
              version: LAN_LINK_PROTOCOL_VERSION,
              frameType,
              codec: LAN_LINK_BINARY.codec.PCM_S16LE_48K_2CH,
              flags,
              sampleCount,
              epoch,
              seq,
              playAtHostUs,
            },
            pcmPayload,
          );
        }
        frameBytes = cachedDefaultFrame;
      } else {
        frameBytes = encodeAudioFrame(
          {
            version: LAN_LINK_PROTOCOL_VERSION,
            frameType,
            codec: LAN_LINK_BINARY.codec.PCM_S16LE_48K_2CH,
            flags,
            sampleCount,
            epoch,
            seq,
            playAtHostUs,
          },
          pcmPayload,
        );
      }
      const res = c.conn.enqueueAudioFrame(
        frameBytes,
        LAN_LINK_SYNC_BOUNDS.hostClientSendQueueMaxFrames,
      );
      if (res.dropped > 0) {
        c.droppedFrames += res.dropped;
        totalDropped += res.dropped;
      }
    }

    return { epoch, seq, playAtHostUs, totalDropped };
  }

  private async handleHttpRequest(
    req: http.IncomingMessage,
    res: http.ServerResponse,
  ): Promise<void> {
    const rawUrl = req.url ?? "/";
    if (!rawUrl.startsWith(LAN_LINK_COVER_PATH_PREFIX) || req.method !== "GET") {
      res.writeHead(404);
      res.end("Not Found");
      return;
    }
    const qIndex = rawUrl.indexOf("?");
    const pathname = qIndex >= 0 ? rawUrl.slice(0, qIndex) : rawUrl;
    const search = qIndex >= 0 ? rawUrl.slice(qIndex + 1) : "";
    const token = new URLSearchParams(search).get("token");
    const validToken =
      token &&
      ([...this.clients.values()].some((c) => c.sessionToken === token) ||
        this.resumeTokens.has(token));
    if (!validToken) {
      res.writeHead(401);
      res.end("Unauthorized");
      return;
    }
    const coverId = decodeURIComponent(
      pathname.slice(LAN_LINK_COVER_PATH_PREFIX.length),
    );
    if (!coverId || !this.coverResolver) {
      res.writeHead(404);
      res.end("Cover Not Found");
      return;
    }
    try {
      const resolved = await this.coverResolver(coverId);
      if (!resolved) {
        res.writeHead(404);
        res.end("Cover Not Found");
        return;
      }
      res.writeHead(200, {
        "Content-Type": resolved.contentType,
        "Cache-Control": "private, max-age=300",
      });
      res.end(resolved.data);
    } catch {
      res.writeHead(500);
      res.end("Cover Error");
    }
  }

  private handleIncomingConnection(conn: MinimalWsConnection): void {
    let authed: AuthenticatedClient | null = null;
    const authTimer = setTimeout(() => {
      if (!authed && !conn.closed) {
        this.rejectRaw(conn, "AUTH_TIMEOUT", "连接鉴权超时");
      }
    }, this.authTimeoutMs);

    conn.onClose(() => {
      clearTimeout(authTimer);
      if (authed && this.clients.get(authed.clientId) === authed) {
        this.clients.delete(authed.clientId);
        // 保留 60 秒免 PIN 重连上下文
        this.resumeTokens.set(authed.sessionToken, {
          clientId: authed.clientId,
          deviceOffsetMs: authed.deviceOffsetMs,
          muted: authed.muted,
          expiresAtMs: Date.now() + 60_000,
        });
        this.broadcastMembers();
      }
    });

    conn.onText((text) => {
      const recvUs = nowMonotonicUs();
      let msg: LanLinkWsEnvelope;
      try {
        msg = JSON.parse(text) as LanLinkWsEnvelope;
      } catch {
        return;
      }
      if (!msg || typeof msg.type !== "string" || typeof msg.payload !== "object") return;

      if (!authed) {
        if (msg.type !== "auth.hello") {
          this.rejectRaw(conn, "AUTH_TIMEOUT", "请先发送 auth.hello 完成握手");
          return;
        }
        clearTimeout(authTimer);
        authed = this.handleAuthHello(conn, msg as LanLinkWsEnvelope<"auth.hello">);
        return;
      }

      this.handleClientMessage(authed, msg, recvUs);
    });
  }

  private handleAuthHello(
    conn: MinimalWsConnection,
    msg: LanLinkWsEnvelope<"auth.hello">,
  ): AuthenticatedClient | null {
    if (msg.v !== LAN_LINK_PROTOCOL_VERSION) {
      this.rejectRaw(conn, "VERSION_MISMATCH", "协议版本不兼容");
      return null;
    }
    const p = msg.payload;
    if (!p.capabilities?.codecs?.includes(LAN_LINK_AUDIO.codec)) {
      this.rejectRaw(conn, "CODEC_UNSUPPORTED", "不支持 48kHz PCM 音频流");
      return null;
    }

    const existing = this.clients.get(p.clientId);
    if (!existing && this.clients.size >= this.maxClients) {
      this.rejectRaw(conn, "ROOM_FULL", "主设备连接数已达上限");
      return null;
    }

    let resumed: SavedResumeState | undefined;
    if (p.resumeToken) {
      const saved = this.resumeTokens.get(p.resumeToken);
      if (saved && saved.clientId === p.clientId && saved.expiresAtMs > Date.now()) {
        resumed = saved;
        this.resumeTokens.delete(p.resumeToken);
      }
    }

    if (this.pinRequired && !resumed && p.pin !== this.pinCode) {
      this.rejectRaw(conn, "INVALID_PIN", "配对码错误，请重新输入");
      return null;
    }

    if (existing) {
      existing.conn.close(1000, "REPLACED");
      this.clients.delete(p.clientId);
    }

    const sessionToken = `tok_${crypto.randomBytes(12).toString("hex")}`;
    const client: AuthenticatedClient = {
      conn,
      clientId: p.clientId,
      sessionId: `sess_${crypto.randomBytes(8).toString("hex")}`,
      sessionToken,
      deviceName: p.deviceName || "Pisa Music 设备",
      platform: p.platform || "android",
      ip: conn.remoteAddress,
      state: "CALIBRATING",
      rttMs: 0,
      driftMs: 0,
      deviceOffsetMs: clampDeviceOffsetMs(resumed?.deviceOffsetMs ?? p.deviceOffsetMs ?? 0),
      muted: resumed?.muted ?? false,
      droppedFrames: 0,
      hardResyncCount: 0,
      outSeq: 0,
    };

    this.clients.set(client.clientId, client);
    this.sendEnvelope(client, "auth.welcome", {
      sessionId: client.sessionId,
      sessionToken: client.sessionToken,
      hostId: this.hostId,
      hostName: this.deviceName,
      audioFormat: {
        codec: "pcm_s16le",
        sampleRate: 48000,
        channels: 2,
        bitsPerSample: 16,
        frameDurationMs: 20,
      },
      syncConfig: this.currentSyncConfig,
      epoch: this.epoch,
      playback: this.playback,
      track: this.track,
    });
    this.broadcastMembers();
    return client;
  }

  private handleClientMessage(
    client: AuthenticatedClient,
    msg: LanLinkWsEnvelope,
    recvUs: number,
  ): void {
    switch (msg.type) {
      case "clock.ping": {
        const p = msg.payload as LanLinkWsPayloadMap["clock.ping"];
        // I/O 线程直回，最小化驻留时间
        this.sendEnvelope(client, "clock.pong", {
          pingId: p.pingId,
          cSendUs: p.cSendUs,
          hRecvUs: recvUs,
          hSendUs: nowMonotonicUs(),
        });
        break;
      }
      case "sync.metrics_report": {
        const p = msg.payload as LanLinkWsPayloadMap["sync.metrics_report"];
        client.state = p.state;
        client.rttMs = p.rttMs;
        client.driftMs = p.driftMs;
        client.deviceOffsetMs = clampDeviceOffsetMs(p.deviceOffsetMs);
        client.muted = Boolean(p.muted);
        client.hardResyncCount = p.hardResyncCount ?? client.hardResyncCount;
        this.emit("metricsUpdated", this.members);
        break;
      }
      case "sync.client_offset": {
        const p = msg.payload as LanLinkWsPayloadMap["sync.client_offset"];
        client.deviceOffsetMs = clampDeviceOffsetMs(p.deviceOffsetMs);
        this.broadcastMembers();
        break;
      }
      case "session.leave": {
        this.resumeTokens.delete(client.sessionToken);
        client.conn.close(1000, "USER_LEFT");
        this.clients.delete(client.clientId);
        this.broadcastMembers();
        break;
      }
      default:
        break;
    }
  }

  private rejectRaw(conn: MinimalWsConnection, code: LanLinkRejectCode, message: string): void {
    const env: LanLinkWsEnvelope<"auth.reject"> = {
      v: LAN_LINK_PROTOCOL_VERSION,
      type: "auth.reject",
      seq: 0,
      payload: { code, message },
    };
    conn.sendText(JSON.stringify(env));
    conn.close(1008, code);
  }

  private sendEnvelope<T extends LanLinkWsMessageType>(
    client: AuthenticatedClient,
    type: T,
    payload: LanLinkWsPayloadMap[T],
  ): void {
    const env: LanLinkWsEnvelope<T> = {
      v: LAN_LINK_PROTOCOL_VERSION,
      type,
      seq: ++client.outSeq,
      payload,
    };
    client.conn.sendText(JSON.stringify(env));
  }

  private broadcastEnvelope<T extends LanLinkWsMessageType>(
    type: T,
    payload: LanLinkWsPayloadMap[T],
  ): void {
    for (const c of this.clients.values()) {
      this.sendEnvelope(c, type, payload);
    }
  }

  private broadcastMembers(): void {
    const list = this.members;
    this.broadcastEnvelope("session.members", { members: list });
    this.emit("membersChanged", list);
  }
}
