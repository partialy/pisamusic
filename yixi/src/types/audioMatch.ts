export type AudioMatchMode = "wy" | "kg" | "dual";

export interface AudioMatchRequest {
  pcmBase64: string;
  mode?: AudioMatchMode;
  timeoutMs?: number;
}

export interface AudioMatchTrack {
  source: "wy" | "kg";
  id: string;
  name: string;
  artist: string;
  artists: string[];
  album: string;
  coverUrl: string;
  durationMs: number | null;
  startTimeMs: number | null;
  kgMixSongId?: string | null;
  dist?: string | null;
}

export interface AudioMatchSourceStatus {
  attempted: boolean;
  matched: boolean;
  count: number;
  error?: string;
}

export interface AudioMatchResult {
  primary: AudioMatchTrack | null;
  candidates: AudioMatchTrack[];
  sources: {
    wy: AudioMatchSourceStatus;
    kg: AudioMatchSourceStatus;
  };
}

export interface AudioMatchHistoryItem {
  recordId: string;
  recognizedAt: number;
  track: AudioMatchTrack;
}
