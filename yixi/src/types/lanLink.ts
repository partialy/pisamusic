export type LanLinkRole = "IDLE" | "HOST" | "CLIENT";
export type LanLinkPhase = "IDLE" | "SCANNING" | "STARTING" | "HOST" | "CONNECTING"
  | "CALIBRATING" | "PLAYING" | "RECONNECTING" | "STOPPING";
export type LanLinkTransport = "WS" | "UDP";
export type LanLinkPlatform = "android" | "windows" | "macos" | "linux";
export type LanLinkSyncState = "CALIBRATING" | "BUFFERING" | "SYNCED" | "RESYNCING";

export interface LanLinkSyncConfig {
  driftToleranceMs: number;
  syncBufferMs: number;
}

export interface LanLinkNowPlayingBrief {
  title: string;
  artist: string;
  playing: boolean;
}

export interface DiscoveredLanHost {
  hostId: string;
  deviceName: string;
  platform: LanLinkPlatform;
  appVersion: string;
  ip: string;
  wsPort: number;
  pinRequired: boolean;
  clientCount: number;
  maxClients: number;
  nowPlaying: LanLinkNowPlayingBrief | null;
  lastSeenAtMs: number;
}

export interface LanLinkMemberSummary {
  transport: LanLinkTransport;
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

export interface LanLinkTrackSnapshot {
  trackId: string;
  title: string;
  artist: string;
  album: string;
  durationMs: number;
  sourceBadge: string | null;
  coverPath: string | null;
}

export interface LanLinkPlaybackSnapshot {
  status: "PLAYING" | "PAUSED" | "BUFFERING" | "STOPPED";
  positionMs: number;
  hostTimeUs: number;
  playbackRate: number;
}

export interface LanLinkClockSnapshot {
  calibrated: boolean;
  sampleCount: number;
  offsetUs: number;
  skewPpm?: number;
  bestRttUs: number;
  lastRttUs: number;
}

export interface LanLinkClientSnapshot {
  transport: LanLinkTransport;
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
  clock: LanLinkClockSnapshot;
  playback: LanLinkPlaybackSnapshot | null;
  track: LanLinkTrackSnapshot | null;
  members: LanLinkMemberSummary[];
  lastReject: { code: string; message: string } | null;
}

export interface LanLinkManagerSnapshot {
  role: LanLinkRole;
  phase: LanLinkPhase;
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
