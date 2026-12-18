/**
 * Pisa Music LAN Link Protocol v1 (pm-lan-link/1)
 * 桌面端 (yixi) 主进程与渲染进程共享协议契约、常量、校验及 24B 二进制音频帧编解码器。
 */

export const LAN_LINK_PROTOCOL_VERSION = 1 as const;
export const LAN_LINK_UDP_MAGIC = "PMLK" as const;
export const LAN_LINK_UDP_PORT = 41234 as const;
export const LAN_LINK_DEFAULT_WS_PORT = 41235 as const;
export const LAN_LINK_MDNS_TYPE = "_pisamusic-lan._tcp." as const;
export const LAN_LINK_WS_PATH = "/lan-link/v1" as const;
export const LAN_LINK_COVER_PATH_PREFIX = "/lan-link/v1/cover/" as const;

export const LAN_LINK_AUDIO = {
  codec: "pcm_s16le",
  sampleRate: 48_000,
  channels: 2,
  bitsPerSample: 16,
  frameDurationMs: 5,
  samplesPerChannelPerFrame: 240,
  pcmBytesPerFrame: 960,
  maxSamplesPerChannelPerFrame: 960,
} as const;

export const LAN_LINK_BINARY = {
  magic: 0x504d,
  headerBytes: 24,
  frameType: {
    AUDIO: 0x01,
    SILENCE_KEEPALIVE: 0x02,
    CALIBRATION_PULSE: 0x03,
    END_OF_STREAM: 0x04,
  },
  codec: {
    PCM_S16LE_48K_2CH: 0x01,
    OPUS_V2_RESERVED: 0x02,
  },
  flag: {
    EPOCH_START: 0x01,
    DISCONTINUITY: 0x02,
  },
} as const;

export const LAN_LINK_SYNC_BOUNDS = {
  driftToleranceMs: { min: 5, max: 50, default: 15, step: 5 },
  syncBufferMs: { min: 40, max: 400, default: 80, step: 10 },
  deviceOffsetMs: { min: -300, max: 300, default: 0, step: 5 },
  deadbandMaxMs: 0.5,
  deadbandToleranceRatio: 0.05,
  softResampleMaxDeltaRatio: 0.001,
  hardResyncCrossfadeMs: 5,
  hostClientSendQueueMaxFrames: 64,
} as const;

export type LanLinkRole = "IDLE" | "HOST" | "CLIENT";
export type AudioTransport = "UDP" | "WS";
export type LanLinkPlatform = "android" | "windows" | "macos" | "linux";
export type LanLinkSyncState = "CALIBRATING" | "BUFFERING" | "SYNCED" | "RESYNCING";
export type LanLinkPlaybackStatus = "PLAYING" | "PAUSED" | "BUFFERING" | "STOPPED";
export type LanLinkResetReason =
  | "TRACK_CHANGE"
  | "SEEK"
  | "PAUSE"
  | "RESUME"
  | "BUFFER_CHANGED"
  | "FORMAT_CHANGED"
  | "CALIBRATION_START"
  | "CALIBRATION_STOP";
export type LanLinkRejectCode =
  | "INVALID_PIN"
  | "ROOM_FULL"
  | "VERSION_MISMATCH"
  | "CODEC_UNSUPPORTED"
  | "HOST_BUSY"
  | "AUTH_TIMEOUT";

export type LanLinkDriftZone = "DEADBAND" | "SOFT_RESAMPLE" | "HARD_RESYNC";

export interface LanLinkNowPlayingBrief {
  title: string;
  artist: string;
  playing: boolean;
}

export interface UdpHostAnnounce {
  magic: typeof LAN_LINK_UDP_MAGIC;
  v: typeof LAN_LINK_PROTOCOL_VERSION;
  type: "host_announce";
  hostId: string;
  deviceName: string;
  platform: LanLinkPlatform;
  appVersion: string;
  wsPort: number;
  pinRequired: boolean;
  clientCount: number;
  maxClients: number;
  nowPlaying: LanLinkNowPlayingBrief | null;
  sentAtUs: number;
}

export interface UdpClientProbe {
  magic: typeof LAN_LINK_UDP_MAGIC;
  v: typeof LAN_LINK_PROTOCOL_VERSION;
  type: "client_probe";
  clientId: string;
  platform: LanLinkPlatform;
  minVersion: number;
  maxVersion: number;
}

export interface UdpHostBye {
  magic: typeof LAN_LINK_UDP_MAGIC;
  v: typeof LAN_LINK_PROTOCOL_VERSION;
  type: "host_bye";
  hostId: string;
}

export type LanLinkUdpPacket = UdpHostAnnounce | UdpClientProbe | UdpHostBye;

export interface LanLinkAudioFormat {
  codec: "pcm_s16le";
  sampleRate: 48000;
  channels: 2;
  bitsPerSample: 16;
  frameDurationMs: 5;
}

export interface LanLinkSyncConfig {
  driftToleranceMs: number;
  syncBufferMs: number;
}

export interface LanLinkPlaybackSnapshot {
  status: LanLinkPlaybackStatus;
  positionMs: number;
  hostTimeUs: number;
  playbackRate: number;
}

export interface LanLinkTrackSnapshot {
  trackId: string;
  title: string;
  artist: string;
  album: string;
  durationMs: number;
  sourceBadge: string | null;
  coverPath: string | null;
}

export interface LanLinkMemberSummary {
  transport: AudioTransport;
  clientId: string;
  deviceName: string;
  platform: LanLinkPlatform;
  ip: string;
  state: LanLinkSyncState;
  rttMs: number;
  driftMs: number;
  deviceOffsetMs: number;
  muted: boolean;
}

export interface LanLinkWsPayloadMap {
  "auth.hello": {
    clientId: string;
    deviceName: string;
    platform: LanLinkPlatform;
    appVersion: string;
    pin: string | null;
    resumeToken: string | null;
    deviceOffsetMs: number;
    hasSavedOffset?: boolean;
    capabilities: {
      udpAudioV1?: boolean;
      codecs: string[];
      sampleRates: number[];
      outputLatencyHintMs: number;
    };
  };
  "auth.welcome": {
    udpAudio?: { port: number; key: string };
    sessionId: string;
    sessionToken: string;
    hostId: string;
    hostName: string;
    audioFormat: LanLinkAudioFormat;
    syncConfig: LanLinkSyncConfig;
    epoch: number;
    playback: LanLinkPlaybackSnapshot;
    track: LanLinkTrackSnapshot | null;
  };
  "auth.reject": {
    code: LanLinkRejectCode;
    message: string;
  };
  "clock.ping": {
    pingId: number;
    cSendUs: number;
  };
  "clock.pong": {
    pingId: number;
    cSendUs: number;
    hRecvUs: number;
    hSendUs: number;
  };
  "sync.config_update": LanLinkSyncConfig;
  "audio.transport": { mode: AudioTransport; epoch?: number; seq?: number };
  "audio.fallback": Record<string, never>;
  "sync.client_control": {
    muted?: boolean;
    volume?: number;
    deviceOffsetMs?: number;
  };
  "sync.client_offset": {
    deviceOffsetMs: number;
  };
  "sync.calibration_tone": {
    enabled: boolean;
    intervalMs: number;
  };
  "sync.metrics_report": {
    lostFrames?: number;
    state: LanLinkSyncState;
    rttMs: number;
    driftMs: number;
    bufferFillMs: number;
    deviceOffsetMs: number;
    muted: boolean;
    droppedFrames: number;
    underruns: number;
    hardResyncCount: number;
  };
  "stream.reset": {
    epoch: number;
    reason: LanLinkResetReason;
    clearBuffer: boolean;
  };
  "playback.track": LanLinkTrackSnapshot | null;
  "playback.state": LanLinkPlaybackSnapshot;
  "session.members": {
    members: LanLinkMemberSummary[];
  };
  "session.kick": { reason: string };
  "session.close": { reason: string };
  "session.leave": { reason: string };
}

export type LanLinkWsMessageType = keyof LanLinkWsPayloadMap;

export type LanLinkWsEnvelope<T extends LanLinkWsMessageType = LanLinkWsMessageType> = {
  v: typeof LAN_LINK_PROTOCOL_VERSION;
  type: T;
  seq: number;
  payload: LanLinkWsPayloadMap[T];
};

export interface LanLinkBinaryHeader {
  version: number;
  frameType: number;
  codec: number;
  flags: number;
  sampleCount: number;
  epoch: number;
  seq: number;
  playAtHostUs: bigint;
}

export interface LanLinkBinaryFrame {
  header: LanLinkBinaryHeader;
  payload: Uint8Array;
}

export function clampSyncConfig(config: Partial<LanLinkSyncConfig>): LanLinkSyncConfig {
  const clamp = (value: number, min: number, max: number) =>
    Number.isFinite(value) ? Math.min(max, Math.max(min, Math.round(value))) : min;
  const tol = LAN_LINK_SYNC_BOUNDS.driftToleranceMs;
  const buf = LAN_LINK_SYNC_BOUNDS.syncBufferMs;
  return {
    driftToleranceMs: clamp(config.driftToleranceMs ?? tol.default, tol.min, tol.max),
    syncBufferMs: clamp(config.syncBufferMs ?? buf.default, buf.min, buf.max),
  };
}

export function clampDeviceOffsetMs(offsetMs: number): number {
  if (!Number.isFinite(offsetMs)) return 0;
  const bounds = LAN_LINK_SYNC_BOUNDS.deviceOffsetMs;
  return Math.min(bounds.max, Math.max(bounds.min, Math.round(offsetMs)));
}

/** 根据四时间戳计算 RTT 与时钟偏移量 (hostUs ≈ clientUs + offsetUs) */
export function computeClockSample(
  cSendUs: number,
  hRecvUs: number,
  hSendUs: number,
  cRecvUs: number,
): { rttUs: number; offsetUs: number } {
  const rttUs = Math.max(0, cRecvUs - cSendUs - (hSendUs - hRecvUs));
  const offsetUs = Math.round(((hRecvUs - cSendUs) + (hSendUs - cRecvUs)) / 2);
  return { rttUs, offsetUs };
}

/** 三段式漂移分级，保证实际误差不超过用户设定的 driftToleranceMs */
export function classifyDriftZone(driftMs: number, driftToleranceMs: number): LanLinkDriftZone {
  const absDrift = Math.abs(driftMs);
  const deadband = Math.min(
    LAN_LINK_SYNC_BOUNDS.deadbandMaxMs,
    driftToleranceMs * LAN_LINK_SYNC_BOUNDS.deadbandToleranceRatio,
  );
  if (absDrift <= deadband) return "DEADBAND";
  if (absDrift <= driftToleranceMs) return "SOFT_RESAMPLE";
  return "HARD_RESYNC";
}

/** 编码 24 字节 Big-Endian 帧头 + PCM Payload */
export function encodeAudioFrame(header: LanLinkBinaryHeader, payload: Uint8Array): Uint8Array {
  const out = new Uint8Array(LAN_LINK_BINARY.headerBytes + payload.byteLength);
  const view = new DataView(out.buffer, out.byteOffset, out.byteLength);
  view.setUint16(0, LAN_LINK_BINARY.magic, false);
  view.setUint8(2, header.version & 0xff);
  view.setUint8(3, header.frameType & 0xff);
  view.setUint8(4, header.codec & 0xff);
  view.setUint8(5, header.flags & 0xff);
  view.setUint16(6, header.sampleCount & 0xffff, false);
  view.setUint32(8, header.epoch >>> 0, false);
  view.setUint32(12, header.seq >>> 0, false);
  view.setBigUint64(16, header.playAtHostUs, false);
  if (payload.byteLength > 0) {
    out.set(payload, LAN_LINK_BINARY.headerBytes);
  }
  return out;
}

/** 解码二进制音频帧，零拷贝切出 payload 视图 */
export function decodeAudioFrame(buffer: Uint8Array): LanLinkBinaryFrame | null {
  if (buffer.byteLength < LAN_LINK_BINARY.headerBytes) return null;
  const view = new DataView(buffer.buffer, buffer.byteOffset, buffer.byteLength);
  if (view.getUint16(0, false) !== LAN_LINK_BINARY.magic) return null;
  const version = view.getUint8(2);
  if (version !== LAN_LINK_PROTOCOL_VERSION) return null;
  const frameType = view.getUint8(3);
  const codec = view.getUint8(4);
  const flags = view.getUint8(5);
  const sampleCount = view.getUint16(6, false);
  const epoch = view.getUint32(8, false);
  const seq = view.getUint32(12, false);
  const playAtHostUs = view.getBigUint64(16, false);
  const payload = buffer.subarray(LAN_LINK_BINARY.headerBytes);

  if (
    codec !== LAN_LINK_BINARY.codec.PCM_S16LE_48K_2CH ||
    frameType < LAN_LINK_BINARY.frameType.AUDIO || frameType > LAN_LINK_BINARY.frameType.END_OF_STREAM ||
    sampleCount > LAN_LINK_AUDIO.maxSamplesPerChannelPerFrame ||
    payload.byteLength !== sampleCount * LAN_LINK_AUDIO.channels * 2
  ) {
    return null;
  }

  return {
    header: { version, frameType, codec, flags, sampleCount, epoch, seq, playAtHostUs },
    payload,
  };
}
