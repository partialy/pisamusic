export type ImErrorCode =
  | "IM_DISABLED"
  | "IM_AUTHOR_UNAVAILABLE"
  | "IM_ARCHIVED"
  | "IM_FORBIDDEN"
  | "IM_MUTED"
  | "IM_RATE_LIMITED"
  | "IM_MESSAGE_TOO_LONG"
  | "IM_IDEMPOTENCY_CONFLICT"
  | "IM_CONFIG_CONFLICT"
  | "IM_UNAUTHORIZED"
  | "IM_INVALID_PARAM"
  | "IM_NOT_FOUND";

export class ImError extends Error {
  constructor(
    public readonly code: ImErrorCode,
    message: string,
    public readonly httpStatus: number = 400,
    public readonly details?: Record<string, unknown>,
  ) {
    super(message);
    this.name = "ImError";
  }
}

export const IM_DEFAULT_AUTO_RELEASE_ENABLED = true;
export const IM_DEFAULT_RELEASE_DELAY_SECONDS = 120;
export const IM_MIN_RELEASE_DELAY_SECONDS = 0;
export const IM_MAX_RELEASE_DELAY_SECONDS = 86400;

export const IM_DEFAULT_MAX_TEXT_LENGTH = 2000;
export const IM_MIN_MAX_TEXT_LENGTH = 1;
export const IM_MAX_MAX_TEXT_LENGTH = 10000;
export const IM_MAX_UTF8_BYTES = 40000;

export const IM_DEFAULT_SEND_PER_MINUTE = 20;
export const IM_MIN_SEND_PER_MINUTE = 1;
export const IM_MAX_SEND_PER_MINUTE = 1000;

export const IM_MAX_OFFICIAL_NICKNAME_LENGTH = 32;
export const IM_DEFAULT_OFFICIAL_NICKNAME = "作者";
export const IM_PREVIEW_MAX_CHARS = 120;

export type ImSystemNotificationStyle = "heads_up" | "status_bar";
export const IM_DEFAULT_AUTHOR_PERSISTENT_WS_ENABLED = false;
export const IM_DEFAULT_SYSTEM_NOTIFICATION_ENABLED = true;
export const IM_DEFAULT_SYSTEM_NOTIFICATION_STYLE: ImSystemNotificationStyle = "heads_up";
export const IM_DEFAULT_SYSTEM_NOTIFICATION_BADGE_ENABLED = true;
export const IM_DEFAULT_SYSTEM_NOTIFICATION_HIDE_CONTENT = false;

export type ImAttachmentFilterMode = "blacklist" | "whitelist";
export const IM_DEFAULT_IMAGE_MAX_SIZE_BYTES = 10 * 1024 * 1024; // 10MB
export const IM_MIN_IMAGE_MAX_SIZE_BYTES = 1024; // 1KB
export const IM_MAX_IMAGE_MAX_SIZE_BYTES = 200 * 1024 * 1024; // 200MB
export const IM_DEFAULT_FILE_MAX_SIZE_BYTES = 1024 * 1024 * 1024; // 1GB
export const IM_MIN_FILE_MAX_SIZE_BYTES = 1024; // 1KB
export const IM_MAX_FILE_MAX_SIZE_BYTES = 5 * 1024 * 1024 * 1024; // 5GB
export const IM_DEFAULT_ATTACHMENT_FILTER_MODE: ImAttachmentFilterMode = "blacklist";
export const IM_DEFAULT_ATTACHMENT_FILTER_TYPES: readonly string[] = [];

export type ImRole = "user" | "author" | "guest";
export type ImConversationType = "author" | "direct_friend" | "system" | "ai";
export type ImMessageType = "text" | "image" | "file" | (string & {});
export type ImMessageVisibility = "visible" | "hidden" | "deleted";
export type ImSenderOrigin = "pm" | "admin";

export interface ImImageMessagePayload {
  kind: "image";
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

export interface ImFileMessagePayload {
  kind: "file";
  fileId: string;
  url: string;
  fileName: string;
  ext: string;
  mimeType: string;
  fileSize: number;
}

export type ImMessagePayload =
  | ImImageMessagePayload
  | ImFileMessagePayload
  | Record<string, unknown>;

export interface ImAttachmentPolicyDto {
  imageMaxSizeBytes: number;
  fileMaxSizeBytes: number;
  filterMode: ImAttachmentFilterMode;
  filterTypes: string[];
}

export interface ImSettingsRecord {
  enabled: boolean;
  authorUserId: string | null;
  configRevision: number;
  authorEpoch: number;
  profileRevision: number;
  officialNicknameOverride: string | null;
  officialAvatarFileId: string | null;
  autoReleaseEnabled: boolean;
  releaseDelaySeconds: number;
  maxTextLength: number;
  sendPerMinute: number;
  authorPersistentWsEnabled: boolean;
  systemNotificationEnabled: boolean;
  systemNotificationStyle: ImSystemNotificationStyle;
  systemNotificationBadgeEnabled: boolean;
  systemNotificationHideContent: boolean;
  imageMaxSizeBytes: number;
  fileMaxSizeBytes: number;
  attachmentFilterMode: ImAttachmentFilterMode;
  attachmentFilterTypes: string[];
  updatedBy: string;
  updatedAt: number;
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
  type: ImConversationType;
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
  /** 单向在线态：普通用户看当前官方作者恒为 true；仅作者/Admin 查看普通用户返回真实在线态。 */
  presence: { online: boolean };
  lastMessage: ImLastMessageSummary | null;
  muted?: ImMuteInfo | null;
  createdAt: number;
  updatedAt: number;
}

export interface ImMessageDto {
  id: string;
  conversationId: string;
  seq: number;
  senderUserId: string;
  clientMessageId: string;
  messageType: ImMessageType;
  content: string;
  payload?: ImMessagePayload | null;
  visibility?: ImMessageVisibility;
  moderatedBy?: string | null;
  moderatedAt?: number | null;
  senderOrigin?: ImSenderOrigin;
  adminOperatorUsername?: string | null;
  createdAt: number;
}

export interface ImUnreadSummaryDto {
  unreadCount: number;
  activeUnreadCount: number;
  archivedUnreadCount: number;
  unreadVersion: number;
}

export function unicodeLength(text: string): number {
  return [...text].length;
}

export function truncateUnicode(text: string, maxChars: number): string {
  const chars = [...text];
  return chars.length <= maxChars ? text : chars.slice(0, maxChars).join("");
}

export function authorConversationKey(authorEpoch: number, ownerUserId: string): string {
  return `author:${authorEpoch}:${ownerUserId}`;
}
