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

export interface ImMuteInfo {
  muted: boolean;
  mutedUntil: number | null;
  forever: boolean;
  reason: string;
  updatedBy?: string;
  updatedAt?: number;
}

export type ImSystemNotificationStyle = "heads_up" | "status_bar";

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
}

export interface ImLastMessageSummary {
  seq: number;
  type: "text";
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
  messageType: "text";
  content: string;
  senderOrigin?: "pm" | "admin";
  adminOperatorUsername?: string | null;
  createdAt: number;
  /** 本地发送中 / 失败态辅助字段，仅前端展示使用 */
  localStatus?: "sending" | "failed";
  localError?: string;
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
