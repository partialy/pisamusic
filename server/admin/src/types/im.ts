import type { PaginatedListData } from "./config";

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

export class ImApiError extends Error {
  constructor(
    message: string,
    public readonly status: number,
    public readonly errorCode?: ImErrorCode | string,
    public readonly details?: Record<string, unknown>,
  ) {
    super(message);
    this.name = "ImApiError";
  }
}

export interface ImPeerProfile {
  userId: string;
  displayName: string;
  avatarUrl: string;
  isOfficial: boolean;
  profileRevision: number;
}

export interface ImUserDetail {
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

export type ImSystemNotificationStyle = "heads_up" | "status_bar";
export type ImAttachmentFilterMode = "blacklist" | "whitelist";
export type ImMessageType = "text" | "image" | "file" | (string & {});
export type ImMessageVisibility = "visible" | "hidden" | "deleted";
export type ImMessageModerationAction = "hide" | "unhide" | "delete";

export interface ImAttachmentPolicy {
  imageMaxSizeBytes: number;
  fileMaxSizeBytes: number;
  filterMode: ImAttachmentFilterMode;
  filterTypes: string[];
}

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

export type ImMessagePayload = ImImageMessagePayload | ImFileMessagePayload | Record<string, unknown>;

export interface AdminImConfig {
  enabled: boolean;
  authorUserId: string | null;
  authorAccount: {
    id: string;
    username: string;
    nickname: string;
    avatarUrl: string;
    banned: boolean;
  } | null;
  officialNicknameOverride: string | null;
  officialAvatarFileId: string | null;
  officialAvatarOverrideUrl: string | null;
  inheritedProfile: { displayName: string; avatarUrl: string };
  effectiveOfficialProfile: ImPeerProfile | null;
  configRevision: number;
  authorEpoch: number;
  profileRevision: number;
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

export interface UpdateAdminImConfigPayload {
  expectedRevision: number;
  enabled?: boolean;
  authorUserId?: string | null;
  confirmRebind?: boolean;
  clearProfileOverridesOnRebind?: boolean;
  officialNicknameOverride?: string | null;
  officialAvatarFileId?: string | null;
  autoReleaseEnabled?: boolean;
  releaseDelaySeconds?: number;
  maxTextLength?: number;
  sendPerMinute?: number;
  authorPersistentWsEnabled?: boolean;
  systemNotificationEnabled?: boolean;
  systemNotificationStyle?: ImSystemNotificationStyle;
  systemNotificationBadgeEnabled?: boolean;
  systemNotificationHideContent?: boolean;
  imageMaxSizeBytes?: number;
  fileMaxSizeBytes?: number;
  attachmentFilterMode?: ImAttachmentFilterMode;
  attachmentFilterTypes?: string[];
}

export interface ImLastMessageSummary {
  seq: number;
  type: ImMessageType;
  preview: string;
  createdAt: number;
}

export interface ImConversation {
  id: string | null;
  rowKey: string;
  type: "author" | "direct_friend" | "system" | "ai";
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

export interface AdminImConversationPage extends PaginatedListData<ImConversation> {
  authorEpoch: number;
  authorUserId: string | null;
}

export interface ImMessage {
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
  senderOrigin?: "pm" | "admin";
  adminOperatorUsername?: string | null;
  createdAt: number;
  /** 本地发送中 / 失败态辅助字段，仅前端展示使用 */
  localStatus?: "sending" | "failed";
  localError?: string;
  localUploadPercent?: number;
  /** 仅本地重发图片/文件失败时记录 fileId */
  localFileId?: string;
  localIsOriginal?: boolean;
}

export interface ImMessagesPage extends PaginatedListData<ImMessage> {
  mode: "history" | "afterSeq";
  snapshotSeq: number;
  lastSeq: number;
  selfLastReadSeq: number;
  peerLastReadSeq: number;
}

export interface AdminImMuteItem {
  userId: string;
  user: ImPeerProfile;
  muted: boolean;
  mutedUntil: number | null;
  forever: boolean;
  reason: string;
  updatedBy: string;
  updatedAt: number;
}

export interface ImUnreadSummary {
  unreadCount: number;
  activeUnreadCount: number;
  archivedUnreadCount: number;
  unreadVersion: number;
}

export type ImAdminInboxFilter = "all" | "unread" | "online" | "muted";
export type ImSocketConnectionState = "connecting" | "connected" | "reconnecting" | "disconnected";
