
import { randomUUID } from "node:crypto";
import { getAppDb } from "../db/appDb";
import type { DbClient, DbTransaction } from "../db/core/types";
import { nextVersion, readFaq } from "../db/faqStore";
import {
  commentPreviews, findCommentRequest, insertComment, listComments, readComment, type CommentRow, type PageQuery,
} from "../db/qaStore";
import { buildPaginatedList } from "../utils/pagination";
import { FaqError, faqId, faqObject, qaText } from "./faqCommon";
import { qaQuery, requirePublicFaq } from "./qaContentService";
import { sendTemplatedNotification } from "./notificationService";

function commentView(row: CommentRow, admin = false) {
  const hidden = row.status === "hidden";
  return {
    id: row.id, faqId: row.faq_id, rootCommentId: row.root_comment_id, replyToCommentId: row.reply_to_comment_id,
    replyToNickname: row.reply_to_nickname, authorNickname: row.author_nickname,
    isOfficial: Number(row.is_official) === 1, hidden,
    content: hidden && !admin ? "该评论已隐藏" : row.content,
    createdAt: Number(row.created_at), updatedAt: Number(row.updated_at),
  };
}

async function readCommentPage(tx: DbTransaction, faqId: string, rootId: string | null, page: PageQuery, admin = false) {
  const result = await listComments(tx, faqId, rootId, page);
  if (rootId) return { ...result, list: result.list.map(row => commentView(row, admin)) };
  const { counts, replies } = await commentPreviews(tx, result.list.map(row => row.id));
  return { ...result, list: result.list.map(row => {
    const childRows = replies.get(row.id) ?? [];
    const replyCount = counts.get(row.id) ?? 0;
    return { ...commentView(row, admin), replies: childRows.map(child => commentView(child, admin)),
      replyCount, hasMoreReplies: replyCount > childRows.length };
  }) };
}

export function listPublicComments(rawId: unknown, raw: unknown, db: DbClient = getAppDb()) {
  const id = faqId(rawId);
  const { offset, limit } = qaQuery(raw);
  return db.transaction(async tx => {
    const row = await requirePublicFaq(tx, id);
    if (row.permission === "readonly") return buildPaginatedList([], 0, offset, limit);
    return readCommentPage(tx, id, null, { offset, limit });
  });
}

async function requireRoot(tx: DbTransaction, rootId: string, faqId?: string) {
  const root = await readComment(tx, rootId);
  if (!root || root.root_comment_id !== null || (faqId && root.faq_id !== faqId)) {
    throw new FaqError("评论主楼不存在", 404);
  }
  return root;
}

export function listPublicReplies(rawId: unknown, raw: unknown, db: DbClient = getAppDb()) {
  const rootId = faqId(rawId);
  const { offset, limit } = qaQuery(raw);
  return db.transaction(async tx => {
    const root = await requireRoot(tx, rootId);
    const row = await requirePublicFaq(tx, root.faq_id);
    if (row.permission === "readonly") return buildPaginatedList([], 0, offset, limit);
    return readCommentPage(tx, root.faq_id, rootId, { offset, limit });
  });
}

async function resolveReply(tx: DbTransaction, id: string, rootId: string | null, targetId: string | null) {
  if (!rootId && !targetId) return { root: null, target: null };
  const target = targetId ? await readComment(tx, targetId) : null;
  if (targetId && (!target || target.faq_id !== id || target.status === "hidden")) {
    throw new FaqError("回复目标不存在或已隐藏", 404);
  }
  const resolvedRootId = target ? (target.root_comment_id ?? target.id) : rootId!;
  if (rootId && rootId !== resolvedRootId) throw new FaqError("回复目标与主楼不一致");
  const root = await requireRoot(tx, resolvedRootId, id);
  if (root.status === "hidden") throw new FaqError("评论主楼已隐藏", 404);
  return { root, target: target ?? root };
}

function requireCommentable(row: Awaited<ReturnType<typeof requirePublicFaq>>) {
  if (row.permission !== "commentable") throw new FaqError("该问题仅供阅读", 403);
}

function existingComment(row: CommentRow, faqId: string) {
  if (row.faq_id !== faqId) throw new FaqError("请求标识已用于其他问答", 409);
  return commentView(row);
}

export async function submitComment(rawId: unknown, raw: unknown, author: { id: string; nickname: string }, db: DbClient = getAppDb()) {
  const id = faqId(rawId);
  const body = faqObject(raw);
  const requestId = qaText(body.requestId, "请求标识", 64);
  const content = qaText(body.content, "评论", 500);
  const rootId = body.rootCommentId == null ? null : faqId(body.rootCommentId);
  const targetId = body.replyToCommentId == null ? null : faqId(body.replyToCommentId);
  let attempted = false;
  try {
    return await db.transaction(async tx => {
      const faq = await requirePublicFaq(tx, id, true);
      requireCommentable(faq);
      const prior = await findCommentRequest(tx, author.id, requestId);
      if (prior) return existingComment(prior, id);
      const { root, target } = await resolveReply(tx, id, rootId, targetId);
      const now = Date.now();
      const row: CommentRow = {
        id: randomUUID(), faq_id: id, root_comment_id: root?.id ?? null,
        reply_to_comment_id: target?.id ?? null, reply_to_user_id: target?.user_id ?? null,
        reply_to_nickname: target?.author_nickname ?? "", user_id: author.id, author_nickname: author.nickname,
        is_official: 0, content, status: "visible", request_id: requestId, created_at: now, updated_at: now,
      };
      attempted = true;
      await insertComment(tx, row);
      if (target && target.user_id && target.user_id !== author.id) {
        await sendTemplatedNotification({
          userId: target.user_id,
          templateCode: "qa_comment_replied",
          dedupeKey: `qa-comment-reply:${row.id}`,
          variables: {
            replierName: author.nickname || "用户",
            faqTitle: faq.title || "常见问题",
            replyExcerpt: content.slice(0, 120),
          },
          db: tx,
        }).catch(() => undefined);
      }
      return commentView(row);
    });
  } catch (error) {
    if (!attempted || error instanceof FaqError) throw error;
    return db.transaction(async tx => {
      requireCommentable(await requirePublicFaq(tx, id));
      const prior = await findCommentRequest(tx, author.id, requestId);
      if (prior) return existingComment(prior, id);
      throw error;
    });
  }
}

export function listAdminComments(rawId: unknown, raw: unknown, db: DbClient = getAppDb()) {
  const id = faqId(rawId);
  const { query, offset, limit } = qaQuery(raw, ["rootCommentId"]);
  const rootId = query.rootCommentId === undefined ? null : faqId(query.rootCommentId);
  return db.transaction(async tx => {
    if (!await readFaq(id, tx)) throw new FaqError("问题不存在", 404);
    if (rootId) await requireRoot(tx, rootId, id);
    return readCommentPage(tx, id, rootId, { offset, limit }, true);
  });
}

export function moderateComment(rawId: unknown, raw: unknown, db: DbClient = getAppDb()) {
  const id = faqId(rawId);
  const { status } = faqObject(raw);
  if (status !== "visible" && status !== "hidden") throw new FaqError("评论状态不合法");
  return db.transaction(async tx => {
    const snapshot = await readComment(tx, id);
    if (!snapshot || !await readFaq(snapshot.faq_id, tx, true)) throw new FaqError("评论不存在", 404);
    const row = await tx.queryOne<CommentRow>("SELECT * FROM qa_comments WHERE id=?" +
      (tx.dialect === "mysql" ? " FOR UPDATE" : ""), [id]);
    if (!row) throw new FaqError("评论不存在", 404);
    if (row.status === status) return commentView(row, true);
    const updatedAt = nextVersion(row.updated_at);
    await tx.execute("UPDATE qa_comments SET status=?,updated_at=? WHERE id=?", [status, updatedAt, id]);
    return commentView({ ...row, status, updated_at: updatedAt }, true);
  });
}
