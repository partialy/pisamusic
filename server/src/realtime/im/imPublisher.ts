import { getAccessPolicyDefaults, usesLegacyAccessPolicyDefaults } from "../../config/accessPolicy";
import type { Namespace } from "socket.io";
import { buildMessagePreview } from "../../db/imStore";
import { readImSettings, type UpdateAdminImConfigResult } from "../../services/im/imConfigService";
import {
  toImMessageDto,
  type ModerateImMessageResult,
  type SendImMessageResult,
} from "../../services/im/imMessageService";
import { getUserUnreadSummary, type MarkConversationReadResult } from "../../services/im/imUnreadService";
import type { ImMuteInfo, ImPeerProfile } from "../../services/im/imTypes";
import {
  imServerEvents,
  type ImConfigChangedPayload,
  type ImConversationUpdatedPayload,
  type ImMessageEventPayload,
  type ImMessageUpdatedEventPayload,
  type ImMuteUpdatedPayload,
  type ImPresenceEventPayload,
  type ImProfileUpdatedPayload,
  type ImReadUpdatedPayload,
  type ImUnreadUpdatedPayload,
} from "./imEvents";

let imNsp: Namespace | null = null;
let imAdminNsp: Namespace | null = null;

export const IM_ADMIN_INBOX_ROOM = "im:admin:inbox";

export function imUserRoom(userId: string): string {
  return `im:user:${userId}`;
}

export function initImPublisher(userNamespace: Namespace, adminNamespace: Namespace): void {
  imNsp = userNamespace;
  imAdminNsp = adminNamespace;
}

export function resetImPublisher(): void {
  imNsp = null;
  imAdminNsp = null;
}

export function disconnectImUserSockets(userId: string): void {
  imNsp?.in(imUserRoom(userId)).disconnectSockets(true);
}

export function disconnectAllImSockets(): void {
  imNsp?.disconnectSockets(true);
  imAdminNsp?.disconnectSockets(true);
}

export async function publishImMessage(result: SendImMessageResult): Promise<void> {
  if (!imNsp && !imAdminNsp) return;
  if (result.deduplicated) return;

  const userMessage = toImMessageDto(result.rawMessage, false, false);
  const authorMessage = toImMessageDto(result.rawMessage, false, true);
  const adminMessage = toImMessageDto(result.rawMessage, true, true);

  const convUpdate: ImConversationUpdatedPayload = {
    conversationId: result.conversationId,
    authorEpoch: result.authorEpoch,
    lastSeq: result.rawMessage.seq,
    lastMessage: {
      seq: result.rawMessage.seq,
      type: result.rawMessage.message_type,
      preview: buildMessagePreview(result.rawMessage.message_type, result.rawMessage.content),
      createdAt: result.rawMessage.created_at,
    },
    updatedAt: result.rawMessage.created_at,
  };

  try {
    const settings = await readImSettings();
    // 向双方合法设备推送消息与会话更新（普通用户端不含 Admin 内部审计与治理字段；作者端含治理字段）
    const targets = new Set([result.senderUserId, result.recipientUserId]);
    for (const uid of targets) {
      const isAuthorUser = Boolean(settings.authorUserId && uid === settings.authorUserId);
      const payload: ImMessageEventPayload = {
        conversationId: result.conversationId,
        authorEpoch: result.authorEpoch,
        message: isAuthorUser ? authorMessage : userMessage,
      };
      imNsp?.to(imUserRoom(uid)).emit(imServerEvents.message, payload);
      imNsp?.to(imUserRoom(uid)).emit(imServerEvents.conversationUpdated, convUpdate);
    }

    // Admin 收件箱仅接收当前作者当前 epoch 的事件，包含内部审计信息
    if (
      settings.authorUserId &&
      settings.authorEpoch === result.authorEpoch &&
      targets.has(settings.authorUserId)
    ) {
      const adminPayload: ImMessageEventPayload = {
        conversationId: result.conversationId,
        authorEpoch: result.authorEpoch,
        message: adminMessage,
      };
      imAdminNsp?.to(IM_ADMIN_INBOX_ROOM).emit(imServerEvents.message, adminPayload);
      imAdminNsp?.to(IM_ADMIN_INBOX_ROOM).emit(imServerEvents.conversationUpdated, convUpdate);
    }

    const recipientSummary = await getUserUnreadSummary(result.recipientUserId);
    const unreadPayload: ImUnreadUpdatedPayload = {
      userId: result.recipientUserId,
      ...recipientSummary,
    };
    imNsp?.to(imUserRoom(result.recipientUserId)).emit(imServerEvents.unreadUpdated, unreadPayload);
    if (settings.authorUserId && result.recipientUserId === settings.authorUserId) {
      imAdminNsp?.to(IM_ADMIN_INBOX_ROOM).emit(imServerEvents.unreadUpdated, unreadPayload);
    }
  } catch (err) {
    console.warn("[im] 广播消息未读更新失败（已持久化，后续可补偿）", err);
  }
}

export async function publishImMessageModeration(result: ModerateImMessageResult): Promise<void> {
  if (!imNsp && !imAdminNsp) return;
  if (!result.changed) return;

  const isDelete = result.action === "delete";
  const isHide = result.action === "hide";

  // 1. 普通用户视角：hide / delete 一律移除；unhide 恢复下发可见 DTO
  if (result.ownerUserId) {
    const ownerPayload: ImMessageUpdatedEventPayload = {
      conversationId: result.conversationId,
      authorEpoch: result.authorEpoch,
      messageId: result.messageId,
      seq: result.seq,
      action: result.action,
      visibility: result.visibility,
      removeForViewer: isHide || isDelete,
      message: result.action === "unhide" ? toImMessageDto(result.rawMessage, false, false) : null,
      lastMessage: result.ownerLastMessage,
    };
    imNsp?.to(imUserRoom(result.ownerUserId)).emit(imServerEvents.messageUpdated, ownerPayload);
  }

  // 2. 作者 PM 端视角：hide / unhide 保留消息并更新标记；delete 移除
  if (result.authorUserId) {
    const authorPayload: ImMessageUpdatedEventPayload = {
      conversationId: result.conversationId,
      authorEpoch: result.authorEpoch,
      messageId: result.messageId,
      seq: result.seq,
      action: result.action,
      visibility: result.visibility,
      removeForViewer: isDelete,
      message: isDelete ? null : toImMessageDto(result.rawMessage, false, true),
      lastMessage: result.authorLastMessage,
    };
    imNsp?.to(imUserRoom(result.authorUserId)).emit(imServerEvents.messageUpdated, authorPayload);
  }

  // 3. Admin 收件箱视角：hide / unhide 保留消息并更新标记（含审计）；delete 移除
  const adminPayload: ImMessageUpdatedEventPayload = {
    conversationId: result.conversationId,
    authorEpoch: result.authorEpoch,
    messageId: result.messageId,
    seq: result.seq,
    action: result.action,
    visibility: result.visibility,
    removeForViewer: isDelete,
    message: isDelete ? null : toImMessageDto(result.rawMessage, true, true),
    lastMessage: result.authorLastMessage,
  };
  imAdminNsp?.to(IM_ADMIN_INBOX_ROOM).emit(imServerEvents.messageUpdated, adminPayload);

  // 4. 同步推送受影响的未读汇总
  try {
    const settings = await readImSettings();
    for (const uid of result.unreadChangedUserIds) {
      const summary = await getUserUnreadSummary(uid);
      const unreadPayload: ImUnreadUpdatedPayload = { userId: uid, ...summary };
      imNsp?.to(imUserRoom(uid)).emit(imServerEvents.unreadUpdated, unreadPayload);
      if (settings.authorUserId && uid === settings.authorUserId) {
        imAdminNsp?.to(IM_ADMIN_INBOX_ROOM).emit(imServerEvents.unreadUpdated, unreadPayload);
      }
    }
  } catch (err) {
    console.warn("[im] 广播消息隐藏/删除未读更新失败", err);
  }
}

export async function publishImRead(result: MarkConversationReadResult): Promise<void> {
  if (!imNsp && !imAdminNsp) return;
  if (!result.changed) return;

  const readPayload: ImReadUpdatedPayload = {
    conversationId: result.conversationId,
    userId: result.userId,
    readSeq: result.readSeq,
    unreadCount: result.conversationUnreadCount,
    unreadVersion: result.conversationUnreadVersion,
  };

  const unreadPayload: ImUnreadUpdatedPayload = {
    userId: result.userId,
    ...result.totalUnread,
  };

  imNsp?.to(imUserRoom(result.userId)).emit(imServerEvents.readUpdated, readPayload);
  imNsp?.to(imUserRoom(result.userId)).emit(imServerEvents.unreadUpdated, unreadPayload);
  if (result.peerUserId) {
    imNsp?.to(imUserRoom(result.peerUserId)).emit(imServerEvents.readUpdated, readPayload);
  }

  try {
    const settings = await readImSettings();
    if (
      settings.authorUserId &&
      (result.userId === settings.authorUserId || result.peerUserId === settings.authorUserId)
    ) {
      imAdminNsp?.to(IM_ADMIN_INBOX_ROOM).emit(imServerEvents.readUpdated, readPayload);
      if (result.userId === settings.authorUserId) {
        imAdminNsp?.to(IM_ADMIN_INBOX_ROOM).emit(imServerEvents.unreadUpdated, unreadPayload);
      }
    }
  } catch (err) {
    console.warn("[im] 广播已读更新失败", err);
  }
}

/**
 * 单向在线态广播：
 * 仅对普通用户生效，仅推送给当前作者（PM 作者端及 Admin /im-admin 收件箱）；
 * 绝不向普通用户推送作者或他人的在线/离线态。
 */
export async function publishImUserPresence(userId: string, online: boolean): Promise<void> {
  if (!imNsp && !imAdminNsp) return;
  try {
    const settings = await readImSettings();
    if (!settings.authorUserId || settings.authorEpoch <= 0 ||
      (usesLegacyAccessPolicyDefaults(getAccessPolicyDefaults()) && !settings.enabled)) return;
    if (userId === settings.authorUserId) return;

    const payload: ImPresenceEventPayload = { userId, online };
    imNsp?.to(imUserRoom(settings.authorUserId)).emit(imServerEvents.presence, payload);
    imAdminNsp?.to(IM_ADMIN_INBOX_ROOM).emit(imServerEvents.presence, payload);
  } catch (err) {
    console.warn("[im] 广播用户在线状态失败", err);
  }
}

export function publishImConfigChanged(result: UpdateAdminImConfigResult): void {
  if (!imNsp && !imAdminNsp) return;
  const cfg = result.config;
  const legacy = usesLegacyAccessPolicyDefaults(getAccessPolicyDefaults());
  const authorAvailable = Boolean(cfg.authorAccount && !cfg.authorAccount.banned && cfg.authorEpoch > 0);
  const enabled = authorAvailable && (!legacy || cfg.enabled);
  const basePayload: Omit<ImConfigChangedPayload, "persistentWsEnabled"> = {
    enabled,
    authorEpoch: cfg.authorEpoch,
    configRevision: cfg.configRevision,
    profileRevision: cfg.profileRevision,
    autoReleaseEnabled: cfg.autoReleaseEnabled,
    releaseDelaySeconds: cfg.releaseDelaySeconds,
    maxTextLength: cfg.maxTextLength,
    systemNotificationEnabled: cfg.systemNotificationEnabled,
    systemNotificationStyle: cfg.systemNotificationStyle,
    systemNotificationBadgeEnabled: cfg.systemNotificationBadgeEnabled,
    systemNotificationHideContent: cfg.systemNotificationHideContent,
    attachmentPolicy: {
      imageMaxSizeBytes: cfg.imageMaxSizeBytes,
      fileMaxSizeBytes: cfg.fileMaxSizeBytes,
      filterMode: cfg.attachmentFilterMode,
      filterTypes: [...cfg.attachmentFilterTypes],
    },
    author: cfg.effectiveOfficialProfile,
  };

  // 按账号定向计算 persistentWsEnabled：当前仅绑定作者命中长连接资格，避免广播给普通用户
  const authorPersistent = enabled && cfg.authorPersistentWsEnabled;
  if (cfg.authorUserId) {
    const authorRoom = imUserRoom(cfg.authorUserId);
    imNsp?.to(authorRoom).emit(imServerEvents.configChanged, {
      ...basePayload,
      persistentWsEnabled: authorPersistent,
    } satisfies ImConfigChangedPayload);
    imNsp?.except(authorRoom).emit(imServerEvents.configChanged, {
      ...basePayload,
      persistentWsEnabled: false,
    } satisfies ImConfigChangedPayload);
  } else {
    imNsp?.emit(imServerEvents.configChanged, {
      ...basePayload,
      persistentWsEnabled: false,
    } satisfies ImConfigChangedPayload);
  }
  imAdminNsp?.to(IM_ADMIN_INBOX_ROOM).emit(imServerEvents.configChanged, {
    ...basePayload,
    persistentWsEnabled: authorPersistent,
  } satisfies ImConfigChangedPayload);

  if (result.changes.profileChanged) {
    const profilePayload: ImProfileUpdatedPayload = {
      authorEpoch: cfg.authorEpoch,
      profileRevision: cfg.profileRevision,
      author: cfg.effectiveOfficialProfile,
    };
    imNsp?.emit(imServerEvents.profileUpdated, profilePayload);
    imAdminNsp?.to(IM_ADMIN_INBOX_ROOM).emit(imServerEvents.profileUpdated, profilePayload);
  }

  // 功能关闭：立即断开所有 /im 用户连接；换绑作者：踢出前任与新任作者连接以强制重鉴权切换角色
  if (!enabled) {
    imNsp?.disconnectSockets(true);
    return;
  }
  if (result.changes.authorChanged) {
    if (result.changes.previousAuthorUserId) {
      disconnectImUserSockets(result.changes.previousAuthorUserId);
    }
    if (cfg.authorUserId) {
      disconnectImUserSockets(cfg.authorUserId);
    }
  }
}

export function publishImOfficialProfileUpdated(params: {
  authorEpoch: number;
  profileRevision: number;
  author: ImPeerProfile | null;
}): void {
  if (!imNsp && !imAdminNsp) return;
  const payload: ImProfileUpdatedPayload = {
    authorEpoch: params.authorEpoch,
    profileRevision: params.profileRevision,
    author: params.author,
  };
  imNsp?.emit(imServerEvents.profileUpdated, payload);
  imAdminNsp?.to(IM_ADMIN_INBOX_ROOM).emit(imServerEvents.profileUpdated, payload);
}

export function publishImMuteUpdated(userId: string, mute: ImMuteInfo): void {
  if (!imNsp && !imAdminNsp) return;
  const payload: ImMuteUpdatedPayload = { userId, mute };
  imNsp?.to(imUserRoom(userId)).emit(imServerEvents.muteUpdated, payload);
  imAdminNsp?.to(IM_ADMIN_INBOX_ROOM).emit(imServerEvents.muteUpdated, payload);
  if (imNsp) {
    void readImSettings()
      .then((settings) => {
        if (settings.authorUserId && settings.authorUserId !== userId) {
          imNsp?.to(imUserRoom(settings.authorUserId)).emit(imServerEvents.muteUpdated, payload);
        }
      })
      .catch(() => {});
  }
}
