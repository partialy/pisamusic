import type { DbClient, DbTransaction } from "../../db/core/types";
import { getAppDb } from "../../db/appDb";
import {
  findMessageByIdempotencyTx,
  insertMessageAndUpdateConversationTx,
  listMessagesAfterSeqPage,
  listMessagesSnapshotPage,
  lockConversationByIdTx,
  lockConversationMembersTx,
  readConversationById,
  readConversationMembers,
  readMessageByIdTx,
  updateMessageVisibilityAndSyncTx,
  type ImMessageRow,
} from "../../db/imStore";
import { buildPaginatedList, normalizePagination } from "../../utils/pagination";
import type { PaginatedListData } from "../../types/response";
import { isAccountBanned } from "../userAccountPolicy";
import {
  AuthorConversationPolicy,
  assertAdminImAuthorAvailable,
  assertImEnabledAndAuthorAvailable,
} from "./imAccessService";
import { resolveAttachmentPayloadForMessageTx } from "./imAttachmentService";
import {
  ensureImSettingsRowTx,
  readUserActiveMute,
} from "./imConfigService";
import { readImUserById } from "./imProfileService";
import {
  assertWithinSendRateLimitTx,
  normalizeAndValidateClientMessageId,
  normalizeAndValidateTextContent,
} from "./imRateLimitService";
import {
  ImError,
  type ImLastMessageSummary,
  type ImMessageDto,
  type ImMessagePayload,
  type ImMessageType,
  type ImMessageVisibility,
  type ImSenderOrigin,
} from "./imTypes";

const SUPPORTED_SEND_TYPES = new Set<string>(["text", "image", "file"]);

export function parseMessagePayload(raw: string | null | undefined): ImMessagePayload | null {
  if (!raw || !raw.trim()) return null;
  try {
    const parsed = JSON.parse(raw);
    if (parsed && typeof parsed === "object" && !Array.isArray(parsed)) {
      return parsed as ImMessagePayload;
    }
    return null;
  } catch {
    return null;
  }
}

export function toImMessageDto(
  row: ImMessageRow,
  includeAdminAudit: boolean,
  includeModerationMeta = includeAdminAudit,
): ImMessageDto {
  const payload = parseMessagePayload(row.payload_json);
  const base: ImMessageDto = {
    id: row.id,
    conversationId: row.conversation_id,
    seq: row.seq,
    senderUserId: row.sender_user_id,
    clientMessageId: row.client_message_id,
    messageType: row.message_type,
    content: row.content,
    ...(payload ? { payload } : {}),
    createdAt: row.created_at,
  };
  if (includeModerationMeta) {
    base.visibility = row.visibility;
    if (row.visibility !== "visible") {
      base.moderatedBy = row.moderated_by;
      base.moderatedAt = row.moderated_at || null;
    }
  }
  if (includeAdminAudit) {
    base.senderOrigin = row.sender_origin;
    base.adminOperatorUsername = row.admin_operator_username;
  }
  return base;
}

export interface SendImMessageInput {
  actorUserId: string;
  conversationId: string;
  clientMessageId: unknown;
  content?: unknown;
  messageType?: unknown;
  payload?: unknown;
  fileId?: unknown;
  isOriginal?: unknown;
  senderOrigin: ImSenderOrigin;
  adminOperatorId?: string | null;
  adminOperatorUsername?: string | null;
}

export interface SendImMessageResult {
  message: ImMessageDto;
  rawMessage: ImMessageRow;
  conversationId: string;
  authorEpoch: number;
  senderUserId: string;
  recipientUserId: string;
  recipientUnreadCount: number;
  recipientUnreadVersion: number;
  deduplicated: boolean;
}

function normalizeMessageType(raw: unknown): ImMessageType {
  if (raw === undefined || raw === null || raw === "") return "text";
  if (typeof raw !== "string") {
    throw new ImError("IM_INVALID_PARAM", "消息类型格式无效", 400);
  }
  const trimmed = raw.trim().toLowerCase();
  if (!SUPPORTED_SEND_TYPES.has(trimmed)) {
    throw new ImError("IM_INVALID_PARAM", `暂不支持的消息类型：${trimmed}`, 400);
  }
  return trimmed as ImMessageType;
}

export async function sendImMessage(
  input: SendImMessageInput,
  db: DbClient = getAppDb(),
): Promise<SendImMessageResult> {
  const messageType = normalizeMessageType(input.messageType);
  const clientMessageId = normalizeAndValidateClientMessageId(input.clientMessageId);
  const conversationId = String(input.conversationId ?? "").trim();
  if (!conversationId) {
    throw new ImError("IM_INVALID_PARAM", "缺少会话 ID", 400);
  }

  return db.transaction(async (tx) => {
    // 统一事务锁序：im_settings -> im_conversations -> im_conversation_members
    const settings = await ensureImSettingsRowTx(tx);
    await assertImEnabledAndAuthorAvailable(settings, tx);

    const conv = await lockConversationByIdTx(tx, conversationId);
    if (!conv) {
      throw new ImError("IM_NOT_FOUND", "会话不存在", 404);
    }

    const members = await lockConversationMembersTx(tx, conv.id);
    const selfMember = members.find((m) => m.user_id === input.actorUserId);
    const peerMember = members.find((m) => m.user_id !== input.actorUserId);

    AuthorConversationPolicy.assertCanSend(
      input.actorUserId,
      {
        id: conv.id,
        type: conv.type,
        authorEpoch: conv.author_epoch,
        ownerUserId: conv.owner_user_id,
        authorUserId: conv.author_user_id,
      },
      Boolean(selfMember),
      settings,
    );

    if (!peerMember) {
      throw new ImError("IM_FORBIDDEN", "会话成员不完整", 403);
    }

    const senderUser = await readImUserById(input.actorUserId, tx);
    if (!senderUser || isAccountBanned(senderUser)) {
      throw new ImError("IM_UNAUTHORIZED", "当前账号不可用或已被封禁", 403);
    }

    const now = Date.now();

    // 禁言仅限制普通用户发送，不限制接收、历史查询以及作者/Admin 回复
    if (conv.owner_user_id === input.actorUserId) {
      const mute = await readUserActiveMute(input.actorUserId, now, tx);
      if (mute.muted) {
        const reasonSuffix = mute.reason ? `（原因：${mute.reason}）` : "";
        throw new ImError(
          "IM_MUTED",
          `您当前已被限制发送消息${reasonSuffix}`,
          403,
          {
            mutedUntil: mute.mutedUntil,
            forever: mute.forever,
            reason: mute.reason,
          },
        );
      }
    }

    // 按消息类型分发校验与载荷组装（后续扩展 song/link 等仅新增分支即可）
    let content = "";
    let preview = "";
    let payloadJson: string | null = null;
    if (messageType === "text") {
      const normalized = normalizeAndValidateTextContent(input.content, settings.maxTextLength);
      content = normalized.content;
      preview = normalized.preview;
    } else if (messageType === "image" || messageType === "file") {
      const payloadObj = input.payload && typeof input.payload === "object"
        ? (input.payload as Record<string, unknown>)
        : null;
      const fileId = input.fileId ?? payloadObj?.fileId;
      const isOriginal = input.isOriginal !== undefined ? input.isOriginal : payloadObj?.isOriginal;
      const resolved = await resolveAttachmentPayloadForMessageTx(tx, {
        fileId,
        kind: messageType as "image" | "file",
        actorUserId: input.actorUserId,
        conversationId: conv.id,
        isAdmin: input.senderOrigin === "admin",
        settings,
        overrideIsOriginal: isOriginal,
      });
      content = resolved.content;
      preview = resolved.preview;
      payloadJson = JSON.stringify(resolved.payload);
    } else {
      throw new ImError("IM_INVALID_PARAM", `暂不支持的消息类型：${messageType}`, 400);
    }

    const viewerIsModerator = input.senderOrigin === "admin" || conv.author_user_id === input.actorUserId;

    // 先查幂等，再限流：重复相同载荷返回原 ACK 且不额外消耗频率额度；UUID 相同内容不同返回 409 冲突
    const existing = await findMessageByIdempotencyTx(tx, conv.id, input.actorUserId, clientMessageId);
    if (existing) {
      if (
        existing.message_type !== messageType ||
        existing.content !== content ||
        (existing.payload_json ?? null) !== payloadJson
      ) {
        throw new ImError(
          "IM_IDEMPOTENCY_CONFLICT",
          "重复的消息标识对应了不同的消息内容",
          409,
          { clientMessageId },
        );
      }
      return {
        message: toImMessageDto(existing, input.senderOrigin === "admin", viewerIsModerator),
        rawMessage: existing,
        conversationId: conv.id,
        authorEpoch: conv.author_epoch ?? settings.authorEpoch,
        senderUserId: existing.sender_user_id,
        recipientUserId: peerMember.user_id,
        recipientUnreadCount: peerMember.unread_count,
        recipientUnreadVersion: peerMember.unread_version,
        deduplicated: true,
      };
    }

    await assertWithinSendRateLimitTx(tx, input.actorUserId, settings.sendPerMinute, now);

    const nextSeq = conv.last_seq + 1;
    const inserted = await insertMessageAndUpdateConversationTx(tx, {
      conversationId: conv.id,
      nextSeq,
      senderUserId: input.actorUserId,
      recipientUserId: peerMember.user_id,
      clientMessageId,
      messageType,
      content,
      payloadJson,
      preview,
      senderOrigin: input.senderOrigin,
      adminOperatorId: input.senderOrigin === "admin" ? (input.adminOperatorId ?? input.adminOperatorUsername ?? null) : null,
      adminOperatorUsername: input.senderOrigin === "admin" ? (input.adminOperatorUsername ?? null) : null,
      now,
    });

    return {
      message: toImMessageDto(inserted.message, input.senderOrigin === "admin", viewerIsModerator),
      rawMessage: inserted.message,
      conversationId: conv.id,
      authorEpoch: conv.author_epoch ?? settings.authorEpoch,
      senderUserId: inserted.message.sender_user_id,
      recipientUserId: peerMember.user_id,
      recipientUnreadCount: inserted.recipientUnreadCount,
      recipientUnreadVersion: inserted.recipientUnreadVersion,
      deduplicated: false,
    };
  });
}

export type ImMessageModerationAction = "hide" | "unhide" | "delete";

export interface ModerateImMessageInput {
  conversationId: string;
  messageId: string;
  action: unknown;
  /** PM 作者端传当前登录作者 userId；Admin 后台传 null + adminUsername */
  actorUserId: string | null;
  isAdmin: boolean;
  operatorLabel: string;
}

export interface ModerateImMessageResult {
  conversationId: string;
  authorEpoch: number;
  authorUserId: string;
  ownerUserId: string;
  messageId: string;
  seq: number;
  action: ImMessageModerationAction;
  visibility: ImMessageVisibility;
  rawMessage: ImMessageRow;
  authorLastMessage: ImLastMessageSummary | null;
  ownerLastMessage: ImLastMessageSummary | null;
  unreadChangedUserIds: string[];
  changed: boolean;
}

function normalizeModerationAction(raw: unknown): ImMessageModerationAction {
  if (raw === "hide" || raw === "unhide" || raw === "delete") return raw;
  throw new ImError("IM_INVALID_PARAM", "消息操作必须为 hide、unhide 或 delete", 400);
}

/**
 * 隐藏、取消隐藏或逻辑删除指定消息：
 * - 仅当前作者账号（PM 端）或 Admin 后台有权操作；
 * - 隐藏（hidden）：普通用户不可见，作者与 Admin 可见并带标记，可再次取消隐藏恢复可见；
 * - 逻辑删除（deleted）：普通用户、作者与 Admin 全部不可见，数据库保留留底且不可在界面恢复；
 * - 操作完成后同步回退/更新会话最新可见摘要并重算未读数。
 */
export async function moderateImMessage(
  input: ModerateImMessageInput,
  db: DbClient = getAppDb(),
): Promise<ModerateImMessageResult> {
  const action = normalizeModerationAction(input.action);
  const conversationId = String(input.conversationId ?? "").trim();
  const messageId = String(input.messageId ?? "").trim();
  if (!conversationId || !messageId) {
    throw new ImError("IM_INVALID_PARAM", "缺少会话 ID 或消息 ID", 400);
  }

  return db.transaction(async (tx) => {
    const settings = await ensureImSettingsRowTx(tx);
    const author = await assertAdminImAuthorAvailable(settings, tx);

    const conv = await lockConversationByIdTx(tx, conversationId);
    if (!conv) {
      throw new ImError("IM_NOT_FOUND", "会话不存在", 404);
    }

    if (input.isAdmin) {
      if (
        conv.type !== "author" ||
        conv.author_user_id !== author.id ||
        conv.author_epoch !== settings.authorEpoch
      ) {
        throw new ImError("IM_FORBIDDEN", "无权操作前任作者或其他非当前活跃会话的消息", 403);
      }
    } else {
      // PM 端仅允许当前绑定作者操作自己作为作者方的当前会话，普通用户一律拒绝
      if (
        !input.actorUserId ||
        input.actorUserId !== author.id ||
        conv.author_user_id !== input.actorUserId ||
        conv.author_epoch !== settings.authorEpoch
      ) {
        throw new ImError("IM_FORBIDDEN", "仅作者和管理员可以隐藏或删除消息", 403);
      }
      const actor = await readImUserById(input.actorUserId, tx);
      if (!actor || isAccountBanned(actor)) {
        throw new ImError("IM_UNAUTHORIZED", "当前账号不可用或已被封禁", 403);
      }
    }

    const msg = await readMessageByIdTx(tx, conv.id, messageId);
    if (!msg) {
      throw new ImError("IM_NOT_FOUND", "消息不存在", 404);
    }
    if (msg.visibility === "deleted") {
      throw new ImError("IM_NOT_FOUND", "该消息已被删除", 404);
    }

    const nextVisibility: ImMessageVisibility =
      action === "hide" ? "hidden" : action === "unhide" ? "visible" : "deleted";

    if (msg.visibility === nextVisibility) {
      // 幂等：当前已是目标状态
      const synced = await updateMessageVisibilityAndSyncTx(tx, {
        conversation: conv,
        message: msg,
        nextVisibility,
        moderatedBy: msg.moderated_by ?? input.operatorLabel,
        now: msg.moderated_at || Date.now(),
      });
      return {
        conversationId: conv.id,
        authorEpoch: conv.author_epoch ?? settings.authorEpoch,
        authorUserId: conv.author_user_id ?? author.id,
        ownerUserId: conv.owner_user_id ?? "",
        messageId: msg.id,
        seq: msg.seq,
        action,
        visibility: nextVisibility,
        rawMessage: synced.updatedMessage,
        authorLastMessage: synced.authorLastMessage,
        ownerLastMessage: synced.ownerLastMessage,
        unreadChangedUserIds: synced.unreadChangedUserIds,
        changed: false,
      };
    }

    const synced = await updateMessageVisibilityAndSyncTx(tx, {
      conversation: conv,
      message: msg,
      nextVisibility,
      moderatedBy: input.operatorLabel,
      now: Date.now(),
    });

    return {
      conversationId: conv.id,
      authorEpoch: conv.author_epoch ?? settings.authorEpoch,
      authorUserId: conv.author_user_id ?? author.id,
      ownerUserId: conv.owner_user_id ?? "",
      messageId: msg.id,
      seq: msg.seq,
      action,
      visibility: nextVisibility,
      rawMessage: synced.updatedMessage,
      authorLastMessage: synced.authorLastMessage,
      ownerLastMessage: synced.ownerLastMessage,
      unreadChangedUserIds: synced.unreadChangedUserIds,
      changed: true,
    };
  });
}

export interface ListImMessagesResult extends PaginatedListData<ImMessageDto> {
  mode: "history" | "afterSeq";
  snapshotSeq: number;
  lastSeq: number;
  selfLastReadSeq: number;
  peerLastReadSeq: number;
}

export async function listConversationMessages(
  params: {
    actorUserId: string;
    conversationId: string;
    offset?: unknown;
    limit?: unknown;
    snapshotSeq?: unknown;
    afterSeq?: unknown;
    includeAdminAudit: boolean;
  },
  db: DbTransaction = getAppDb(),
): Promise<ListImMessagesResult> {
  const conv = await readConversationById(params.conversationId, db);
  if (!conv) throw new ImError("IM_NOT_FOUND", "会话不存在", 404);

  const members = await readConversationMembers(conv.id, db);
  const selfMember = members.find((m) => m.user_id === params.actorUserId);
  const peerMember = members.find((m) => m.user_id !== params.actorUserId);

  AuthorConversationPolicy.assertCanRead(
    params.actorUserId,
    {
      id: conv.id,
      type: conv.type,
      authorEpoch: conv.author_epoch,
      ownerUserId: conv.owner_user_id,
      authorUserId: conv.author_user_id,
    },
    Boolean(selfMember),
  );

  // 仅作者与 Admin 可以看到已隐藏消息（deleted 对三端均不可见）
  const includeHidden = params.includeAdminAudit || conv.author_user_id === params.actorUserId;

  const { offset, limit } = normalizePagination(params.offset, params.limit, {
    defaultLimit: 30,
    maxLimit: 100,
  });

  const hasAfterSeq =
    params.afterSeq !== undefined &&
    params.afterSeq !== null &&
    String(params.afterSeq).trim() !== "";

  const hasSnapshotSeq =
    params.snapshotSeq !== undefined &&
    params.snapshotSeq !== null &&
    String(params.snapshotSeq).trim() !== "";

  let snapshotSeq = conv.last_seq;
  if (hasSnapshotSeq) {
    const parsed = Number(params.snapshotSeq);
    if (!Number.isSafeInteger(parsed) || parsed < 0) {
      throw new ImError("IM_INVALID_PARAM", "snapshotSeq 参数无效", 400);
    }
    snapshotSeq = Math.min(conv.last_seq, parsed);
  }

  if (hasAfterSeq) {
    const afterSeq = Number(params.afterSeq);
    if (!Number.isSafeInteger(afterSeq) || afterSeq < 0) {
      throw new ImError("IM_INVALID_PARAM", "afterSeq 参数无效", 400);
    }
    const page = await listMessagesAfterSeqPage(
      {
        conversationId: conv.id,
        afterSeq,
        snapshotSeq,
        offset,
        limit,
        includeHidden,
      },
      db,
    );
    return {
      ...buildPaginatedList(
        page.rows.map((r) => toImMessageDto(r, params.includeAdminAudit, includeHidden)),
        page.total,
        offset,
        limit,
      ),
      mode: "afterSeq",
      snapshotSeq,
      lastSeq: conv.last_seq,
      selfLastReadSeq: selfMember?.last_read_seq ?? 0,
      peerLastReadSeq: peerMember?.last_read_seq ?? 0,
    };
  }

  const page = await listMessagesSnapshotPage(
    {
      conversationId: conv.id,
      snapshotSeq,
      offset,
      limit,
      includeHidden,
    },
    db,
  );

  return {
    ...buildPaginatedList(
      page.rows.map((r) => toImMessageDto(r, params.includeAdminAudit, includeHidden)),
      page.total,
      offset,
      limit,
    ),
    mode: "history",
    snapshotSeq,
    lastSeq: conv.last_seq,
    selfLastReadSeq: selfMember?.last_read_seq ?? 0,
    peerLastReadSeq: peerMember?.last_read_seq ?? 0,
  };
}
