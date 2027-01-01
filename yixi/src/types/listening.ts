import { getSourceDisplayName } from "@/musicQuality/musicSourceRuntime";

export type ListeningSource = "kg" | "kg-lite" | "wy" | "kw" | "cloud" | "local";
export type ListeningTerminalReason = "natural_end" | "manual_next" | "stop" | "error" | "app_exit";

export type ListeningTrackSnapshot = {
  source: ListeningSource;
  songId: string;
  title: string;
  artist: string;
  album: string;
  trackDurationMs: number | null;
  coverUrl?: string | null;
};

export type ListeningPlaybackObservation = {
  track: ListeningTrackSnapshot | null;
  active: boolean;
  terminalReason: ListeningTerminalReason | null;
};

export type ListeningFragment = ListeningTrackSnapshot & {
  eventId: string;
  playSessionId: string;
  startedAtMs: number;
  endedAtMs: number;
  activeDurationMs: number;
  terminalReason: ListeningTerminalReason | null;
};

export type ListeningSummary = {
  totalMs: number;
  totalMinutes: number;
  level: { level: number; minMinutes: number; maxMinutes: number | null };
};

export type ListeningTrackStat = {
  source: string;
  songId: string;
  title: string;
  artist: string;
  album: string;
  durationMs: number | null;
  coverUrl?: string | null;
  listenedMs: number;
  playCount: number;
  completedCount: number;
  firstListenedAt: number;
  lastListenedAt: number;
};

export type ListeningTracksPage = {
  list: ListeningTrackStat[];
  total: number;
  offset: number;
  limit: number;
  hasMore: boolean;
};

export type ListeningBatchResult = {
  accepted: string[];
  duplicate: string[];
  rejected: Array<{ eventId: string; reason: string }>;
  summary: ListeningSummary;
  serverTimeMs: number;
};

export type ListeningTrackQuery = {
  offset?: number;
  limit?: number;
  source?: ListeningSource;
  sort?: "listenedMs" | "playCount" | "lastListenedAt";
};
export type ListeningInsights = {
  days: 7 | 30;
  summary: ListeningSummary;
  overview: {
    trackCount: number; totalPlays: number; totalCompleted: number; completionRate: number;
    topArtist: string | null; topTrack: ListeningTrackStat | null;
    periodTotalMs: number; dailyAvgMinutes: number;
  };
  dailyTrend: Array<{dayKey: string; listenedMs: number; minutes: number}>;
  timeSlots: {
    peakHour: number | null;
    peakSlot: string | null;
    slots: Array<{key: string; listenedMs: number; minutes: number; ratio: number}>;
  };
  platforms: {androidMs:number; desktopMs:number; androidRatio:number; desktopRatio:number};
  sources: Array<{source:ListeningSource; listenedMs:number; ratio:number}>;
};
export const LISTENING_SOURCE_LABELS: Record<string,string> = {
  kg: getSourceDisplayName("kg"),
  "kg-lite": getSourceDisplayName("kg-lite"),
  wy: getSourceDisplayName("wy"),
  kw: getSourceDisplayName("kw"),
  cloud: getSourceDisplayName("cloud"),
  local: getSourceDisplayName("local"),
};
export function listeningSourceLabel(source:string) {
  return LISTENING_SOURCE_LABELS[source.toLowerCase()] ?? "—";
}
