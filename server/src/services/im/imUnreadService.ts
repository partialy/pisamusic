import type { DbClient, DbTransaction } from "../../db/core/types";
import { getAppDb } from "../../db/appDb";
import {
  lockConversationByIdTx,
  markMemberReadThroughTx,
  readConversationMembers,
  readUserUnreadTotals,
} from "../../db/imStore";
import { AuthorConversationPolicy } from "./imAccessService";
import { readImSettings, readValidAuthorUser } from "./imConfigService";
import { ImError, type ImUnreadSummaryDto } from "./imTypes";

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
  const settings = await readImSettings(db);
  const validAuthor = await readValidAuthorUser(settings.authorUserId, db);
  const effectiveEnabled = settings.enabled && Boolean(validAuthor) && settings.authorEpoch > 0;
  return readUserUnreadTotals(
    {
      userId,
      currentAuthorEpoch: effectiveEnabled ? settings.authorEpoch : -1,
      currentAuthorUserId: effectiveEnabled ? settings.authorUserId : null,
    },
    db,
  );
}
