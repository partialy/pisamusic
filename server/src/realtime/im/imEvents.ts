import type {
  ImAttachmentPolicyDto,
  ImConversationDto,
  ImErrorCode,
  ImLastMessageSummary,
  ImMessageDto,
  ImMessageType,
  ImMessageVisibility,
  ImMuteInfo,
  ImPeerProfile,
  ImSystemNotificationStyle,
  ImUnreadSummaryDto,
} from "../../services/im/imTypes";
import type { ImMessageModerationAction } from "../../services/im/imMessageService";

export const IM_NAMESPACE = "/im";
export const IM_ADMIN_NAMESPACE = "/im-admin";

export const imClientEvents = {
  sync: "im:sync",
  send: "im:send",
  read: "im:read",
} as const;

export const imServerEvents = {
  message: "im:message",
  messageUpdated: "im:message_updated",
  conversationUpdated: "im:conversation_updated",
  readUpdated: "im:read_updated",
  unreadUpdated: "im:unread_updated",
  presence: "im:presence",
  configChanged: "im:config_changed",
  profileUpdated: "im:profile_updated",
  muteUpdated: "im:mute_updated",
} as const;

export interface ImAck<T = unknown> {
  success: boolean;
  code: number;
  msg: string;
  data: T | null;
  errorCode?: ImErrorCode | "SERVICE_UNAVAILABLE" | "INTERNAL_ERROR";
}

export interface ImMessageEventPayload {
  conversationId: string;
  authorEpoch: number;
  message: ImMessageDto;
}

export interface ImMessageUpdatedEventPayload {
  conversationId: string;
  authorEpoch: number;
  messageId: string;
  seq: number;
  action: ImMessageModerationAction;
  visibility: ImMessageVisibility;
  /** true 时表示接收方应立即从本地时间线移除该消息（普通用户收到 hide/delete，或作者/Admin 收到 delete） */
  removeForViewer: boolean;
  /** 非移除场景（作者/Admin 收到 hide/unhide，或普通用户收到 unhide）附带最新消息 DTO */
  message?: ImMessageDto | null;
  lastMessage: ImLastMessageSummary | null;
}

export interface ImConversationUpdatedPayload {
  conversationId: string;
  authorEpoch: number;
  lastSeq: number;
  lastMessage: {
    seq: number;
    type: ImMessageType;
    preview: string;
    createdAt: number;
  } | null;
  updatedAt: number;
}

export interface ImReadUpdatedPayload {
  conversationId: string;
  userId: string;
  readSeq: number;
  unreadCount: number;
  unreadVersion: number;
}

export interface ImUnreadUpdatedPayload extends ImUnreadSummaryDto {
  userId: string;
}

/** 单向在线态事件：仅向当前作者（PM 作者端及 Admin 收件箱）推送普通用户的在线/离线变化。 */
export interface ImPresenceEventPayload {
  userId: string;
  online: boolean;
}

export interface ImConfigChangedPayload {
  enabled: boolean;
  authorEpoch: number;
  configRevision: number;
  profileRevision: number;
  autoReleaseEnabled: boolean;
  releaseDelaySeconds: number;
  maxTextLength: number;
  persistentWsEnabled: boolean;
  systemNotificationEnabled: boolean;
  systemNotificationStyle: ImSystemNotificationStyle;
  systemNotificationBadgeEnabled: boolean;
  systemNotificationHideContent: boolean;
  attachmentPolicy: ImAttachmentPolicyDto;
  author: ImPeerProfile | null;
}

export interface ImProfileUpdatedPayload {
  authorEpoch: number;
  profileRevision: number;
  author: ImPeerProfile | null;
}

export interface ImMuteUpdatedPayload {
  userId: string;
  mute: ImMuteInfo;
}

export interface ImSyncSnapshotPayload {
  conversations: ImConversationDto[];
  unread?: ImUnreadSummaryDto;
  onlineUserIds?: string[];
}
