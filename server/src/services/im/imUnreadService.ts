import type { DbClient, DbTransaction } from "../../db/core/types";
import { getAppDb } from "../../db/appDb";
import { resolveUserPermissions } from "../../db/userPermissionStore";
import {
  lockConversationByIdTx,
  markMemberReadThroughTx,
  readConversationMembers,
  readUserUnreadTotals,
} from "../../db/imStore";
import { AuthorConversationPolicy } from "./imAccessService";
import {
  readImSettings,
  readValidAuthorUser,
  resolvePersistentWsEnabledForUser,
  toAttachmentPolicyDto,
} from "./imConfigService";
import { resolveEffectiveOfficialProfile } from "./imProfileService";
import {
  IM_DEFAULT_ATTACHMENT_FILTER_MODE,
  IM_DEFAULT_AUTO_RELEASE_ENABLED,
  IM_DEFAULT_FILE_MAX_SIZE_BYTES,
  IM_DEFAULT_IMAGE_MAX_SIZE_BYTES,
  IM_DEFAULT_MAX_TEXT_LENGTH,
  IM_DEFAULT_RELEASE_DELAY_SECONDS,
  IM_DEFAULT_SYSTEM_NOTIFICATION_BADGE_ENABLED,
  IM_DEFAULT_SYSTEM_NOTIFICATION_ENABLED,
  IM_DEFAULT_SYSTEM_NOTIFICATION_HIDE_CONTENT,
  IM_DEFAULT_SYSTEM_NOTIFICATION_STYLE,
  ImError,
  type ImAttachmentPolicyDto,
  type ImRole,
  type ImSystemNotificationStyle,
  type ImUnreadSummaryDto,
} from "./imTypes";

export interface MarkConversationReadResult {
  conversationId: string;
  userId: string;
  peerUserId: string | null;
  readSeq: number;
  conversationUnreadCount: number;
  conversationUnreadVersion: number;
  totalUnread: ImUnreadSummaryDto;
  changed: boolean;
}

export async function markConversationRead(
  params: {
    actorUserId: string;
    conversationId: string;
    throughSeq: unknown;
  },
  db: DbClient = getAppDb(),
): Promise<MarkConversationReadResult> {
  const throughSeq = Number(params.throughSeq);
  if (!Number.isSafeInteger(throughSeq) || throughSeq < 0) {
    throw new ImError("IM_INVALID_PARAM", "throughSeq 必须为非负整数", 400);
  }
  const conversationId = String(params.conversationId ?? "").trim();
  if (!conversationId) {
    throw new ImError("IM_INVALID_PARAM", "缺少会话 ID", 400);
  }

  return db.transaction(async (tx) => {
    const conv = await lockConversationByIdTx(tx, conversationId);
    if (!conv) {
      throw new ImError("IM_NOT_FOUND", "会话不存在", 404);
    }

    const members = await readConversationMembers(conv.id, tx);
    const isMember = members.some((m) => m.user_id === params.actorUserId);
    const peerMember = members.find((m) => m.user_id !== params.actorUserId);

    // 历史只读归档会话仍允许成员标记已读，以便归档入口清理未读
    AuthorConversationPolicy.assertCanRead(
      params.actorUserId,
      {
        id: conv.id,
        type: conv.type,
        authorEpoch: conv.author_epoch,
        ownerUserId: conv.owner_user_id,
        authorUserId: conv.author_user_id,
      },
      isMember,
    );

    const updated = await markMemberReadThroughTx(tx, {
      conversationId: conv.id,
      userId: params.actorUserId,
      lastSeq: conv.last_seq,
      throughSeq,
      includeHidden: conv.author_user_id === params.actorUserId,
      now: Date.now(),
    });

    const totalUnread = await getUserUnreadSummary(params.actorUserId, tx);

    return {
      conversationId: conv.id,
      userId: params.actorUserId,
      peerUserId: peerMember?.user_id ?? null,
      readSeq: updated.lastReadSeq,
      conversationUnreadCount: updated.unreadCount,
      conversationUnreadVersion: updated.unreadVersion,
      totalUnread,
      changed: updated.changed,
    };
  });
}

export async function getUserUnreadSummary(
  userId: string,
  db: DbTransaction = getAppDb(),
): Promise<ImUnreadSummaryDto> {
  const [settings, permissions] = await Promise.all([
    readImSettings(db),
    resolveUserPermissions(userId, db),
  ]);
  const validAuthor = await readValidAuthorUser(settings.authorUserId, db);
  const isAuthor = Boolean(validAuthor && validAuthor.id === userId);
  const effectiveEnabled =
    Boolean(validAuthor) &&
    settings.authorEpoch > 0 &&
    (isAuthor || permissions.modules.contact_author);
  return readUserUnreadTotals(
    {
      userId,
      currentAuthorEpoch: effectiveEnabled ? settings.authorEpoch : -1,
      currentAuthorUserId: effectiveEnabled ? settings.authorUserId : null,
    },
    db,
  );
}

export interface StartupImAuthorSummary {
  id: string;
  nickname: string;
  avatar: string;
  profileRevision: number;
  official: true;
}

export interface StartupImSummary {
  available: boolean;
  enabled: boolean;
  role: ImRole;
  author: StartupImAuthorSummary | null;
  authorEpoch: number;
  configRevision: number;
  autoReleaseEnabled: boolean;
  releaseDelaySeconds: number;
  maxTextLength: number;
  persistentWsEnabled: boolean;
  systemNotificationEnabled: boolean;
  systemNotificationStyle: ImSystemNotificationStyle;
  systemNotificationBadgeEnabled: boolean;
  systemNotificationHideContent: boolean;
  attachmentPolicy: ImAttachmentPolicyDto;
  unreadCount: number | null;
  activeUnreadCount: number | null;
  archivedUnreadCount: number | null;
  unreadVersion: number | null;
}

function defaultAttachmentPolicy(): ImAttachmentPolicyDto {
  return {
    imageMaxSizeBytes: IM_DEFAULT_IMAGE_MAX_SIZE_BYTES,
    fileMaxSizeBytes: IM_DEFAULT_FILE_MAX_SIZE_BYTES,
    filterMode: IM_DEFAULT_ATTACHMENT_FILTER_MODE,
    filterTypes: [],
  };
}

export async function buildStartupImSummary(
  userId: string | null,
  absolutizeUrl: (url: string) => string = (u) => u,
  db: DbTransaction = getAppDb(),
  contactAuthorAllowed?: Promise<boolean>,
): Promise<StartupImSummary> {
  if (!userId) {
    return {
      available: contactAuthorAllowed ? await contactAuthorAllowed : true,
      enabled: false,
      role: "guest",
      author: null,
      authorEpoch: 0,
      configRevision: 0,
      autoReleaseEnabled: IM_DEFAULT_AUTO_RELEASE_ENABLED,
      releaseDelaySeconds: IM_DEFAULT_RELEASE_DELAY_SECONDS,
      maxTextLength: IM_DEFAULT_MAX_TEXT_LENGTH,
      persistentWsEnabled: false,
      systemNotificationEnabled: IM_DEFAULT_SYSTEM_NOTIFICATION_ENABLED,
      systemNotificationStyle: IM_DEFAULT_SYSTEM_NOTIFICATION_STYLE,
      systemNotificationBadgeEnabled: IM_DEFAULT_SYSTEM_NOTIFICATION_BADGE_ENABLED,
      systemNotificationHideContent: IM_DEFAULT_SYSTEM_NOTIFICATION_HIDE_CONTENT,
      attachmentPolicy: defaultAttachmentPolicy(),
      unreadCount: 0,
      activeUnreadCount: 0,
      archivedUnreadCount: 0,
      unreadVersion: 0,
    };
  }

  try {
    const [settings, allowed] = await Promise.all([
      readImSettings(db),
      contactAuthorAllowed ?? resolveUserPermissions(userId, db).then((permissions) => permissions.modules.contact_author),
    ]);
    const validAuthor = await readValidAuthorUser(settings.authorUserId, db);
    const role: ImRole = validAuthor && validAuthor.id === userId ? "author" : "user";
    const effectiveEnabled =
      Boolean(validAuthor) &&
      settings.authorEpoch > 0 &&
      (role === "author" || allowed);

    if (!effectiveEnabled || !validAuthor) {
      return {
        available: role === "author" || allowed,
        enabled: false,
        role,
        author: null,
        authorEpoch: settings.authorEpoch,
        configRevision: settings.configRevision,
        autoReleaseEnabled: settings.autoReleaseEnabled,
        releaseDelaySeconds: settings.releaseDelaySeconds,
        maxTextLength: settings.maxTextLength,
        persistentWsEnabled: false,
        systemNotificationEnabled: settings.systemNotificationEnabled,
        systemNotificationStyle: settings.systemNotificationStyle,
        systemNotificationBadgeEnabled: settings.systemNotificationBadgeEnabled,
        systemNotificationHideContent: settings.systemNotificationHideContent,
        attachmentPolicy: toAttachmentPolicyDto(settings),
        unreadCount: 0,
        activeUnreadCount: 0,
        archivedUnreadCount: 0,
        unreadVersion: 0,
      };
    }

    const effectiveProfile = resolveEffectiveOfficialProfile(settings, validAuthor);
    const unread = await readUserUnreadTotals(
      {
        userId,
        currentAuthorEpoch: settings.authorEpoch,
        currentAuthorUserId: validAuthor.id,
      },
      db,
    );

    return {
      available: true,
      enabled: true,
      role,
      author: {
        id: validAuthor.id,
        nickname: effectiveProfile.displayName,
        avatar: effectiveProfile.avatarUrl ? absolutizeUrl(effectiveProfile.avatarUrl) : "",
        profileRevision: effectiveProfile.profileRevision,
        official: true,
      },
      authorEpoch: settings.authorEpoch,
      configRevision: settings.configRevision,
      autoReleaseEnabled: settings.autoReleaseEnabled,
      releaseDelaySeconds: settings.releaseDelaySeconds,
      maxTextLength: settings.maxTextLength,
      persistentWsEnabled: resolvePersistentWsEnabledForUser(userId, role, settings, effectiveEnabled),
      systemNotificationEnabled: settings.systemNotificationEnabled,
      systemNotificationStyle: settings.systemNotificationStyle,
      systemNotificationBadgeEnabled: settings.systemNotificationBadgeEnabled,
      systemNotificationHideContent: settings.systemNotificationHideContent,
      attachmentPolicy: toAttachmentPolicyDto(settings),
      unreadCount: unread.unreadCount,
      activeUnreadCount: unread.activeUnreadCount,
      archivedUnreadCount: unread.archivedUnreadCount,
      unreadVersion: unread.unreadVersion,
    };
  } catch (err) {
    // 数据库异常绝不伪装成 0 条未读，明确标记 available=false 与 null 以便客户端后续补偿
    console.warn("[im] 启动摘要读取失败，返回不可用态待后续补偿", err);
    return {
      available: false,
      enabled: false,
      role: "user",
      author: null,
      authorEpoch: 0,
      configRevision: 0,
      autoReleaseEnabled: IM_DEFAULT_AUTO_RELEASE_ENABLED,
      releaseDelaySeconds: IM_DEFAULT_RELEASE_DELAY_SECONDS,
      maxTextLength: IM_DEFAULT_MAX_TEXT_LENGTH,
      persistentWsEnabled: false,
      systemNotificationEnabled: IM_DEFAULT_SYSTEM_NOTIFICATION_ENABLED,
      systemNotificationStyle: IM_DEFAULT_SYSTEM_NOTIFICATION_STYLE,
      systemNotificationBadgeEnabled: IM_DEFAULT_SYSTEM_NOTIFICATION_BADGE_ENABLED,
      systemNotificationHideContent: IM_DEFAULT_SYSTEM_NOTIFICATION_HIDE_CONTENT,
      attachmentPolicy: defaultAttachmentPolicy(),
      unreadCount: null,
      activeUnreadCount: null,
      archivedUnreadCount: null,
      unreadVersion: null,
    };
  }
}
