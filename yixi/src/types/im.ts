// 联系作者 IM 两端共享协议类型与纯规则（禁止引入 Vue / Electron / Node 依赖）

export type ImRole = "user" | "author" | "guest";
export type ImMessageType = "text" | "image" | "file" | (string & {});
export type ImMessageVisibility = "visible" | "hidden" | "deleted";
export type ImMessageModerationAction = "hide" | "unhide" | "delete";
export type ImAttachmentFilterMode = "blacklist" | "whitelist";
export type ImSystemNotificationStyle = "heads_up" | "status_bar";
export type ImConnectionState = "disconnected" | "connecting" | "connected" | "reconnecting";
export type ImMessageSendStatus = "sending" | "sent" | "read" | "failed";

export const IM_DEFAULT_IMAGE_MAX_SIZE_BYTES = 10 * 1024 * 1024;
export const IM_DEFAULT_FILE_MAX_SIZE_BYTES = 1024 * 1024 * 1024;
export const IM_IMAGE_COMPRESS_SKIP_BYTES = 300 * 1024;
export const IM_IMAGE_COMPRESS_MAX_EDGE = 1920;
export const IM_IMAGE_COMPRESS_QUALITY = 90;

export const IM_FATAL_CONNECT_ERRORS: ReadonlySet<string> = new Set([
  "IM_UNAUTHORIZED",
  "ACCOUNT_BANNED",
  "IM_DISABLED",
  "IM_AUTHOR_UNAVAILABLE",
  "SETUP_REQUIRED",
]);

export interface ImAttachmentPolicyDto {
  imageMaxSizeBytes: number;
  fileMaxSizeBytes: number;
  filterMode: ImAttachmentFilterMode;
  filterTypes: string[];
}

export interface ImPeerProfile {
  userId: string;
  displayName: string;
  avatarUrl: string;
  isOfficial: boolean;
  profileRevision: number;
}

export interface ImUserDetailDto {
  userId: string;
  username: string;
  displayName: string;
  phone: string | null;
  email: string;
  avatarUrl: string;
}

export interface ImMuteInfo {
  muted: boolean;
  mutedUntil: number | null;
  forever: boolean;
  reason: string;
  updatedBy?: string;
  updatedAt?: number;
}

export interface ImLastMessageSummary {
  seq: number;
  type: ImMessageType;
  preview: string;
  createdAt: number;
}

export interface ImConversationDto {
  id: string | null;
  rowKey: string;
  type: string;
  conversationKey: string;
  authorEpoch: number;
  isVirtual: boolean;
  isPinned: boolean;
  archived: boolean;
  peerProfile: ImPeerProfile;
  lastSeq: number;
  lastReadSeq: number;
  peerLastReadSeq: number;
  unreadCount: number;
  unreadVersion: number;
  presence: { online: boolean };
  lastMessage: ImLastMessageSummary | null;
  muted?: ImMuteInfo | null;
  createdAt: number;
  updatedAt: number;
}

export interface ImMessagePayloadDto {
  kind?: "image" | "file" | string;
  fileId?: string;
  url?: string;
  fileName?: string;
  ext?: string;
  mimeType?: string;
  fileSize?: number;
  width?: number;
  height?: number;
  isOriginal?: boolean;
}

export interface ImMessageDto {
  id: string;
  conversationId: string;
  seq: number;
  senderUserId: string;
  clientMessageId: string;
  messageType: ImMessageType;
  content: string;
  payload?: ImMessagePayloadDto | null;
  visibility?: ImMessageVisibility;
  moderatedBy?: string | null;
  moderatedAt?: number | null;
  senderOrigin?: "pm" | "admin";
  adminOperatorUsername?: string | null;
  createdAt: number;
  /** 客户端本地发送态字段（不上传服务端） */
  localStatus?: ImMessageSendStatus;
  localUploadPercent?: number;
  localPreviewUrl?: string;
  localError?: string;
}

export interface ImUnreadSummaryDto {
  unreadCount: number;
  activeUnreadCount: number;
  archivedUnreadCount: number;
  unreadVersion: number;
}

export interface ImUserConfigDto {
  enabled: boolean;
  role: ImRole;
  author: ImPeerProfile | null;
  authorEpoch: number;
  configRevision: number;
  profileRevision?: number;
  autoReleaseEnabled: boolean;
  releaseDelaySeconds: number;
  maxTextLength: number;
  persistentWsEnabled?: boolean;
  systemNotificationEnabled?: boolean;
  systemNotificationStyle?: ImSystemNotificationStyle;
  systemNotificationBadgeEnabled?: boolean;
  systemNotificationHideContent?: boolean;
  attachmentPolicy?: ImAttachmentPolicyDto;
  mute?: ImMuteInfo | null;
}

export interface ImEnsureAuthorConversationResult {
  conversation: ImConversationDto;
  created: boolean;
}

export interface ImPaginatedConversations {
  list: ImConversationDto[];
  total: number;
  hasMore: boolean;
}

export interface ImMessagesPageDto {
  conversationId: string;
  list: ImMessageDto[];
  total: number;
  hasMore: boolean;
  snapshotSeq: number;
  peerLastReadSeq: number;
  lastReadSeq: number;
}

export interface ImSendMessageResultDto {
  message: ImMessageDto;
  deduplicated: boolean;
}

export interface ImModerateMessageResultDto {
  conversationId: string;
  messageId: string;
  seq: number;
  action: ImMessageModerationAction;
  visibility: ImMessageVisibility;
  lastMessage: ImLastMessageSummary | null;
  changed: boolean;
}

export interface ImMarkReadResultDto {
  conversationId: string;
  readSeq: number;
  unreadCount: number;
  version: number;
  totalUnread: ImUnreadSummaryDto;
}

export interface ImSyncAckData {
  config: ImUserConfigDto;
  unread: ImUnreadSummaryDto;
  conversations: ImConversationDto[];
  total: number;
  hasMore: boolean;
}

export interface ImSocketAck<T = unknown> {
  success: boolean;
  code: number;
  msg: string;
  data: T | null;
  errorCode?: string;
}

export interface ImAttachmentUploadResult {
  fileId: string;
  url: string;
  fileName: string;
  ext: string;
  mimeType: string;
  fileSize: number;
  width?: number;
  height?: number;
  isOriginal?: boolean;
}

export interface ImUploadProgressEvent {
  uploadId: string;
  conversationId: string;
  percent: number;
}

export interface ImInAppNotifyPayload {
  conversationId: string;
  messageId: string;
  senderName: string;
  senderAvatar: string;
  isOfficial: boolean;
  preview: string;
  createdAt: number;
}

export type ImConnectionEvent =
  | { type: "connecting" }
  | { type: "connected" }
  | { type: "reconnecting" }
  | { type: "disconnected"; reason: string }
  | { type: "connect-error"; errorCode: string | null; message: string; fatal: boolean };

export type ImServerPushEvent =
  | { event: "im:message"; data: { conversationId: string; authorEpoch: number; message: ImMessageDto } }
  | {
      event: "im:message_updated";
      data: {
        conversationId: string;
        authorEpoch: number;
        messageId: string;
        seq: number;
        action: ImMessageModerationAction;
        visibility: ImMessageVisibility;
        removeForViewer: boolean;
        message?: ImMessageDto | null;
        lastMessage: ImLastMessageSummary | null;
      };
    }
  | {
      event: "im:conversation_updated";
      data: {
        conversationId: string;
        authorEpoch: number;
        lastSeq: number;
        lastMessage: ImLastMessageSummary | null;
        updatedAt: number;
      };
    }
  | {
      event: "im:read_updated";
      data: {
        conversationId: string;
        userId: string;
        readSeq: number;
        unreadCount: number;
        unreadVersion: number;
      };
    }
  | { event: "im:unread_updated"; data: ImUnreadSummaryDto & { userId: string } }
  | { event: "im:presence"; data: { userId: string; online: boolean } }
  | { event: "im:config_changed"; data: Record<string, unknown> }
  | { event: "im:profile_updated"; data: { authorEpoch: number; profileRevision: number; author: ImPeerProfile | null } }
  | { event: "im:mute_updated"; data: { userId: string; mute: ImMuteInfo } };

// ===== 纯附件校验与压缩规则（主进程 & 渲染进程共用） =====

const EXT_RE = /^[a-z0-9]{1,16}$/;
const KNOWN_IMAGE_EXTS = new Set(["jpg", "jpeg", "png", "webp", "gif", "bmp", "avif", "heic", "heif", "svg"]);
const SKIP_COMPRESS_EXTS = new Set(["gif", "svg"]);

const MIME_TO_EXT: Record<string, string> = {
  "image/jpeg": "jpg",
  "image/jpg": "jpg",
  "image/png": "png",
  "image/webp": "webp",
  "image/gif": "gif",
  "image/bmp": "bmp",
  "image/avif": "avif",
  "image/heic": "heic",
  "image/heif": "heif",
  "image/svg+xml": "svg",
  "application/pdf": "pdf",
  "application/zip": "zip",
  "application/x-zip-compressed": "zip",
  "application/x-rar-compressed": "rar",
  "application/vnd.rar": "rar",
  "application/x-7z-compressed": "7z",
  "application/gzip": "gz",
  "application/x-tar": "tar",
  "text/plain": "txt",
  "text/markdown": "md",
  "text/csv": "csv",
  "application/json": "json",
  "application/msword": "doc",
  "application/vnd.openxmlformats-officedocument.wordprocessingml.document": "docx",
  "application/vnd.ms-excel": "xls",
  "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet": "xlsx",
  "application/vnd.ms-powerpoint": "ppt",
  "application/vnd.openxmlformats-officedocument.presentationml.presentation": "pptx",
  "audio/mpeg": "mp3",
  "audio/flac": "flac",
  "audio/wav": "wav",
  "audio/mp4": "m4a",
  "audio/ogg": "ogg",
  "video/mp4": "mp4",
  "video/quicktime": "mov",
  "video/x-matroska": "mkv",
  "application/vnd.android.package-archive": "apk",
};

export function sanitizeImAttachmentPolicy(policy?: Partial<ImAttachmentPolicyDto> | null): ImAttachmentPolicyDto {
  const imageMaxSizeBytes =
    typeof policy?.imageMaxSizeBytes === "number" && policy.imageMaxSizeBytes > 0
      ? policy.imageMaxSizeBytes
      : IM_DEFAULT_IMAGE_MAX_SIZE_BYTES;
  const fileMaxSizeBytes =
    typeof policy?.fileMaxSizeBytes === "number" && policy.fileMaxSizeBytes > 0
      ? policy.fileMaxSizeBytes
      : IM_DEFAULT_FILE_MAX_SIZE_BYTES;
  const filterMode: ImAttachmentFilterMode = policy?.filterMode === "whitelist" ? "whitelist" : "blacklist";
  const seen = new Set<string>();
  const filterTypes: string[] = [];
  for (const item of policy?.filterTypes ?? []) {
    const ext = normalizeImExtension(item);
    if (ext && !seen.has(ext)) {
      seen.add(ext);
      filterTypes.push(ext);
    }
  }
  return { imageMaxSizeBytes, fileMaxSizeBytes, filterMode, filterTypes };
}

export function normalizeImExtension(raw?: string | null): string {
  const cleaned = (raw ?? "").trim().replace(/^\.+/, "").toLowerCase();
  return cleaned && EXT_RE.test(cleaned) ? cleaned : "";
}

export function extractImExtension(fileName?: string | null, mimeType?: string | null): string {
  const base = (fileName ?? "").trim().split(/[\\/]/).pop() ?? "";
  const dot = base.lastIndexOf(".");
  if (dot > 0 && dot < base.length - 1) {
    const fromName = normalizeImExtension(base.slice(dot + 1));
    if (fromName) return fromName;
  }
  const normMime = (mimeType ?? "").trim().toLowerCase().split(";")[0]?.trim() ?? "";
  return MIME_TO_EXT[normMime] ?? "";
}

function extAliases(ext: string): string[] {
  if (ext === "jpg" || ext === "jpeg") return ["jpg", "jpeg"];
  if (ext === "tif" || ext === "tiff") return ["tif", "tiff"];
  return ext ? [ext] : [];
}

export function isImExtensionAllowed(
  ext: string,
  filterMode: ImAttachmentFilterMode,
  filterTypes: readonly string[],
): boolean {
  const normalized = new Set<string>();
  for (const raw of filterTypes) {
    const n = normalizeImExtension(raw);
    if (n) {
      for (const a of extAliases(n)) normalized.add(a);
    }
  }
  const candidate = normalizeImExtension(ext);
  const matched = Boolean(candidate && extAliases(candidate).some((a) => normalized.has(a)));
  if (filterMode === "whitelist") {
    return normalized.size > 0 && matched;
  }
  return normalized.size === 0 || !matched;
}

export function formatImFileSize(bytes: number): string {
  if (!Number.isFinite(bytes) || bytes <= 0) return "0 B";
  if (bytes >= 1024 * 1024 * 1024) return `${(bytes / (1024 * 1024 * 1024)).toFixed(2)} GB`;
  if (bytes >= 1024 * 1024) return `${(bytes / (1024 * 1024)).toFixed(bytes >= 10 * 1024 * 1024 ? 1 : 2)} MB`;
  if (bytes >= 1024) return `${Math.round(bytes / 1024)} KB`;
  return `${Math.round(bytes)} B`;
}

export function validateImAttachment(params: {
  kind: "image" | "file";
  fileName?: string | null;
  mimeType?: string | null;
  fileSize: number;
  policy?: Partial<ImAttachmentPolicyDto> | null;
}): string | null {
  const policy = sanitizeImAttachmentPolicy(params.policy);
  if (!Number.isFinite(params.fileSize) || params.fileSize <= 0) {
    return "文件为空，无法发送";
  }
  const limit = params.kind === "image" ? policy.imageMaxSizeBytes : policy.fileMaxSizeBytes;
  if (params.fileSize > limit) {
    return `${params.kind === "image" ? "图片" : "文件"}大小不能超过 ${formatImFileSize(limit)}`;
  }
  const ext = extractImExtension(params.fileName, params.mimeType);
  if (params.kind === "image" && (!ext || !KNOWN_IMAGE_EXTS.has(ext))) {
    return "仅支持发送常见图片格式";
  }
  if (!isImExtensionAllowed(ext, policy.filterMode, policy.filterTypes)) {
    return policy.filterMode === "whitelist"
      ? `当前仅允许发送白名单类型文件${ext ? `（.${ext} 不在允许列表）` : ""}`
      : `不支持发送 .${ext || "unknown"} 类型文件`;
  }
  return null;
}

export function shouldSkipImImageCompression(params: {
  ext: string;
  mimeType?: string | null;
  fileSize: number;
  sendOriginal: boolean;
  policy?: Partial<ImAttachmentPolicyDto> | null;
}): boolean {
  if (params.sendOriginal) return true;
  const normExt = normalizeImExtension(params.ext);
  if (SKIP_COMPRESS_EXTS.has(normExt)) return true;
  const mime = (params.mimeType ?? "").trim().toLowerCase();
  if (mime === "image/gif" || mime === "image/svg+xml") return true;
  if (params.fileSize > 0 && params.fileSize < IM_IMAGE_COMPRESS_SKIP_BYTES) return true;
  const policy = sanitizeImAttachmentPolicy(params.policy);
  if (!isImExtensionAllowed("webp", policy.filterMode, policy.filterTypes)) return true;
  return false;
}
