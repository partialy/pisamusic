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
  type ImMessageRow,
} from "../../db/imStore";
import { buildPaginatedList, normalizePagination } from "../../utils/pagination";
import type { PaginatedListData } from "../../types/response";
import { isAccountBanned } from "../userAccountPolicy";
import {
  AuthorConversationPolicy,
  assertImEnabledAndAuthorAvailable,
} from "./imAccessService";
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
  type ImMessageDto,
  type ImMessageType,
  type ImSenderOrigin,
} from "./imTypes";

export function toImMessageDto(row: ImMessageRow, includeAdminAudit: boolean): ImMessageDto {
  const base: ImMessageDto = {
    id: row.id,
    conversationId: row.conversation_id,
    seq: row.seq,
    senderUserId: row.sender_user_id,
    clientMessageId: row.client_message_id,
    messageType: row.message_type,
    content: row.content,
    createdAt: row.created_at,
  };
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
  content: unknown;
  messageType?: unknown;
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

export async function sendImMessage(
  input: SendImMessageInput,
  db: DbClient = getAppDb(),
): Promise<SendImMessageResult> {
  if (input.messageType !== undefined && input.messageType !== null && input.messageType !== "" && input.messageType !== "text") {
    throw new ImError("IM_INVALID_PARAM", "当前版本仅支持纯文本消息", 400);
  }
  const messageType: ImMessageType = "text";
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

    const { content, preview } = normalizeAndValidateTextContent(input.content, settings.maxTextLength);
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

    // 先查幂等，再限流：重复相同载荷返回原 ACK 且不额外消耗频率额度；UUID 相同内容不同返回 409 冲突
    const existing = await findMessageByIdempotencyTx(tx, conv.id, input.actorUserId, clientMessageId);
    if (existing) {
      if (existing.content !== content || existing.message_type !== messageType) {
        throw new ImError(
          "IM_IDEMPOTENCY_CONFLICT",
          "重复的消息标识对应了不同的消息内容",
          409,
          { clientMessageId },
        );
      }
      return {
        message: toImMessageDto(existing, input.senderOrigin === "admin"),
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
      preview,
      senderOrigin: input.senderOrigin,
      adminOperatorId: input.senderOrigin === "admin" ? (input.adminOperatorId ?? input.adminOperatorUsername ?? null) : null,
      adminOperatorUsername: input.senderOrigin === "admin" ? (input.adminOperatorUsername ?? null) : null,
      now,
    });

    return {
      message: toImMessageDto(inserted.message, input.senderOrigin === "admin"),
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
      },
      db,
    );
    return {
      ...buildPaginatedList(
        page.rows.map((r) => toImMessageDto(r, params.includeAdminAudit)),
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
    },
    db,
  );

  return {
    ...buildPaginatedList(
      page.rows.map((r) => toImMessageDto(r, params.includeAdminAudit)),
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
