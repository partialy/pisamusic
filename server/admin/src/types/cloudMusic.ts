import type { StorageUploadTicket } from "../utils/storageUpload";
import type { PaginatedListData } from "./config";

export type CloudMusicStatus =
  | "temp"
  | "active"
  | "disabled"
  | "offline"
  | "pending_review"
  | "rejected"
  | "deleting"
  | "deleted";

export type CloudMusicUploadState =
  | "reserved"
  | "uploaded"
  | "processing"
  | "ready"
  | "failed";

export type CloudMusicAssetKind = "audio" | "cover-uploaded" | "cover-extracted" | "lyrics";

export type CloudMusicOwner =
  | { type: "system"; userId: null; displayName: "system" }
  | { type: "user"; userId: string; displayName: string };

export type CloudMusicFileInfo = {
  bucket: string;
  objectKey: string;
  assetId: string;
  fileRecordId: string;
  trackUuid: string;
  kind: CloudMusicAssetKind;
  fileName: string;
  mimeType: string;
  fileSize: number;
  hash: string;
};

export type CloudMusicTrack = {
  uuid: string;
  source: "cloud";
  owner: CloudMusicOwner;
  status: CloudMusicStatus;
  uploadState: CloudMusicUploadState;
  statusReason: string;
  title: string;
  artist: string;
  album: string;
  durationMs: number;
  format: string;
  codec: string;
  bitrate: number;
  sampleRate: number;
  channels: number;
  year: number | null;
  trackNo: number | null;
  playable: boolean;
  cover: { source: "uploaded" | "embedded" | "default"; url: string };
  lyrics: null | { format: CloudMusicLyricsFormat; fileName: string };
  audioFile: CloudMusicFileInfo | null;
  createdAt: number;
  updatedAt: number;
  reviewedAt: number | null;
  reviewedBy: string;
};

export type CloudMusicListFilter = {
  keyword?: string;
  status?: CloudMusicStatus | "all";
  uploadState?: CloudMusicUploadState | "all";
  offset?: number;
  limit?: number;
};

export type CloudMusicListResponse = PaginatedListData<CloudMusicTrack>;

export type CloudMusicAssetUploadTicket = {
  assetId: string;
  fileRecordId: string;
  kind: CloudMusicAssetKind;
} & StorageUploadTicket;

export type CloudMusicUploadSession = {
  uuid: string;
  track: CloudMusicTrack;
  tickets: CloudMusicAssetUploadTicket[];
};

export type CloudMusicParsedSpecs = {
  format?: string;
  codec?: string;
  bitrate?: number;
  sampleRate?: number;
  channels?: number;
  year?: number | null;
  trackNo?: number | null;
};

export type CloudMusicAdminCompleteAudioInput = CloudMusicParsedSpecs & {
  title?: string;
  artist?: string;
  album?: string;
  durationMs?: number;
};

export type CloudMusicAdminSaveInput = CloudMusicParsedSpecs & {
  title: string;
  artist: string;
  album: string;
  durationMs: number;
  status: "active" | "disabled" | "offline";
  statusReason?: string;
};

export type CloudMusicReviewInput =
  | { decision: "approve"; targetStatus: "active" | "disabled"; reason?: string }
  | { decision: "reject"; reason: string }
  | { decision: "resubmit"; reason?: string }
  | { decision: "ban_destroy"; reason: string };

export type CloudMusicResourceUrls = {
  audioUrl: string;
  audioExpiresAt: number;
  coverUrl: string;
  lyricsUrl: string | null;
  lyricsExpiresAt: number | null;
};

type CloudMusicLyricsFormat = "lrc" | "txt" | "krc" | "yrc";
export type CloudMusicLyricsText = { text: string; format: CloudMusicLyricsFormat; fileName: string };

export type CloudMusicTempSummary = {
  total: { count: number; bytes: number };
  olderThan24h: { count: number; bytes: number };
  olderThan72h: { count: number; bytes: number };
  staleAssets: { count: number; bytes: number };
};

export type CloudMusicTempCleanupResult = {
  scanned: number;
  deleted: number;
  failed: Array<{ uuid: string; message: string }>;
};

export type CloudMusicSelectedFiles = {
  audio: File;
  cover?: File;
  lyrics?: File;
};

export type CloudMusicBatchDraftItem = {
  id: string;
  audioFile: File;
  parseWarning?: string;
  title: string;
  artist: string;
  album: string;
  durationMs: number;
  durationStr: string;
  status: "active" | "disabled" | "offline";
  statusReason: string;
  specs: CloudMusicParsedSpecs;
  coverSource: "embedded" | "matched" | "manual" | "none";
  coverFile: File | null;
  coverPreviewUrl: string | null;
  lyricsSource: "embedded" | "matched" | "manual" | "none";
  lyricsText: string;
  lyricsFormat: "lrc" | "txt";
  lyricsFileName: string;
};

export type CloudMusicUploadTaskPhase =
  | "waiting"
  | "reserving"
  | "audio"
  | "cover"
  | "lyrics"
  | "saving"
  | "done"
  | "error";

export type CloudMusicUploadTaskItem = {
  id: string;
  draft: CloudMusicBatchDraftItem;
  state: "queued" | "uploading" | "completed" | "failed";
  phase: CloudMusicUploadTaskPhase;
  percent: number;
  errorMessage?: string;
  resultTrack?: CloudMusicTrack;
  createdAt: number;
  finishedAt?: number;
};
