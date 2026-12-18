
import { randomUUID } from "node:crypto";
import { getAppDb } from "../db/appDb";
import type { DbClient, DbTransaction } from "../db/core/types";
import { changeFaqStatus, nextVersion, readFaq } from "../db/faqStore";
import { findQuestionRequest, insertQuestion, listQuestions, myQuestion, readQuestion, type QuestionRow, type QuestionStatus } from "../db/qaStore";
import { expectedVersion, FaqError, faqId, faqObject, qaText } from "./faqCommon";
import { adminFaqV2Detail, persistFaqV2, qaQuery } from "./qaContentService";
import { sendTemplatedNotification } from "./notificationService";

function toMyQuestion(row: QuestionRow) {
  return {
    id: row.id, title: row.title, description: row.description, status: row.status, privateReply: row.private_reply,
    publicFaqId: row.public_faq_id, publicAvailable: row.public_status === "published", askedAt: Number(row.asked_at),
    answeredAt: row.answered_at === null ? null : Number(row.answered_at), updatedAt: Number(row.updated_at),
  };
}

async function loadMine(db: DbTransaction, userId: string, id: string) {
  const row = await myQuestion(db, userId, id);
  if (!row) throw new FaqError("提问不存在", 404);
  return toMyQuestion(row);
}

export async function submitQuestion(userId: string, raw: unknown, db: DbClient = getAppDb()) {
  const body = faqObject(raw);
  const requestId = qaText(body.requestId, "请求标识", 64);
  const title = qaText(body.title, "问题标题", 200);
  const description = qaText(body.description, "问题描述", 2000, true);
  const prior = await findQuestionRequest(db, userId, requestId);
  if (prior) return loadMine(db, userId, prior.id);
  const now = Date.now();
  const row: QuestionRow = {
    id: randomUUID(), user_id: userId, request_id: requestId, title, description, status: "pending", private_reply: "",
    replied_by: null, public_faq_id: null, asked_at: now, answered_at: null, created_at: now, updated_at: now,
  };
  try { await insertQuestion(db, row); }
  catch (error) {
    const saved = await findQuestionRequest(db, userId, requestId);
    if (saved) return loadMine(db, userId, saved.id);
    throw error;
  }
  return toMyQuestion(row);
}

export function myQuestionDetail(userId: string, rawId: unknown, db: DbClient = getAppDb()) {
  return loadMine(db, userId, faqId(rawId));
}

export async function listMyQuestions(userId: string, raw: unknown, db: DbClient = getAppDb()) {
  const { offset, limit } = qaQuery(raw);
  const page = await db.transaction(tx => listQuestions(tx, { userId, offset, limit }));
  return { ...page, list: page.list.map(toMyQuestion) };
}

const adminQuestion = (row: QuestionRow) => ({ ...toMyQuestion(row), userId: row.user_id, repliedBy: row.replied_by });

export async function listAdminQuestions(raw: unknown, db: DbClient = getAppDb()) {
  const { query, offset, limit } = qaQuery(raw, ["keyword", "status"], 100);
  const status = query.status ?? "all";
  if (!["all", "pending", "replied", "published", "unpublished"].includes(String(status))) {
    throw new FaqError("提问状态不合法");
  }
  const keyword = qaText(query.keyword, "搜索关键词", 100, true);
  const page = await db.transaction(tx => listQuestions(tx, {
    offset, limit, keyword, status: status === "all" ? undefined : status as QuestionStatus,
  }));
  return { ...page, list: page.list.map(adminQuestion) };
}

async function requireQuestion(tx: DbTransaction, id: string, lock = false) {
  const row = await readQuestion(tx, id, lock);
  if (!row) throw new FaqError("提问不存在", 404);
  return row;
}

async function questionDetail(tx: DbTransaction, row: QuestionRow) {
  const faq = row.public_faq_id ? await readFaq(row.public_faq_id, tx) : null;
  const user = await tx.queryOne<{ display_name: string | null }>("SELECT display_name FROM users WHERE id=?", [row.user_id]);
  return {
    ...adminQuestion({ ...row, public_status: faq?.status ?? null }),
    draftFaqId: row.public_faq_id ?? row.id, askerName: user?.display_name ?? "",
    publicFaq: faq ? await adminFaqV2Detail(tx, faq) : null,
  };
}

export function getAdminQuestion(rawId: unknown, db: DbClient = getAppDb()) {
  const id = faqId(rawId);
  return db.transaction(async tx => questionDetail(tx, await requireQuestion(tx, id)));
}

function checkVersion(row: QuestionRow, version: unknown) {
  if (Number(row.updated_at) !== expectedVersion(version)) throw new FaqError("提问已被更新，请重新加载后操作", 409);
}

export function replyToQuestion(rawId: unknown, raw: unknown, admin: string, db: DbClient = getAppDb()) {
  const id = faqId(rawId);
  const body = faqObject(raw);
  const privateReply = qaText(body.privateReply, "私有答复", 10000);
  return db.transaction(async tx => {
    const row = await requireQuestion(tx, id, true);
    checkVersion(row, body.expectedUpdatedAt);
    if (row.status === "published") throw new FaqError("该提问已公开，请先撤下或更新公开稿", 409);
    const updatedAt = nextVersion(row.updated_at);
    await tx.execute("UPDATE qa_user_questions SET status='replied',private_reply=?,replied_by=?,answered_at=?,updated_at=? WHERE id=?",
      [privateReply, admin, updatedAt, updatedAt, id]);
    await sendTemplatedNotification({
      userId: row.user_id,
      templateCode: "qa_replied",
      dedupeKey: `qa-reply:${id}:${updatedAt}`,
      variables: {
        questionTitle: row.title,
        replyExcerpt: privateReply.slice(0, 120),
      },
      db: tx,
    }).catch(() => undefined);
    return questionDetail(tx, { ...row, status: "replied", private_reply: privateReply, replied_by: admin, answered_at: updatedAt, updated_at: updatedAt });
  });
}

export function publishQuestion(rawId: unknown, raw: unknown, admin: string, db: DbClient = getAppDb()) {
  const id = faqId(rawId);
  const body = faqObject(raw);
  const draft = faqObject(body.publicFaq);
  return db.transaction(async tx => {
    const snapshot = await requireQuestion(tx, id);
    const faqId = snapshot.public_faq_id ?? snapshot.id;
    const current = snapshot.public_faq_id ? await readFaq(faqId, tx, true) : null;
    const row = await requireQuestion(tx, id, true);
    checkVersion(row, body.expectedUpdatedAt);
    if (row.public_faq_id !== snapshot.public_faq_id ||
      (row.public_faq_id && current?.source_question_id !== id) || (!row.public_faq_id && await readFaq(faqId, tx))) {
      throw new FaqError("公开稿已变更，请重新加载后操作", 409);
    }
    if (current && Number(current.updated_at) !== expectedVersion(draft.expectedUpdatedAt)) {
      throw new FaqError("公开稿已被更新，请重新加载后操作", 409);
    }
    const editingPublic = row.status === "published";
    const privateReply = editingPublic || body.privateReply === undefined
      ? row.private_reply : qaText(body.privateReply, "私有答复", 10000);
    if (!privateReply) throw new FaqError("请填写给提问人的私有答复");
    const user = await tx.queryOne<{ display_name: string | null }>("SELECT display_name FROM users WHERE id=?", [row.user_id]);
    const publicFaq = await persistFaqV2(tx, faqId, { ...draft, status: "published" }, current, {
      scope: "native", askerId: row.user_id, sourceQuestionId: id,
      askedAt: Number(row.asked_at), defaultAskerName: user?.display_name ?? "",
    });
    const updatedAt = nextVersion(row.updated_at);
    const answeredAt = privateReply !== row.private_reply || row.answered_at === null ? updatedAt : row.answered_at;
    const repliedBy = answeredAt === updatedAt ? admin : row.replied_by;
    await tx.execute("UPDATE qa_user_questions SET status='published',private_reply=?,replied_by=?,public_faq_id=?,answered_at=?,updated_at=? WHERE id=?",
      [privateReply, repliedBy, faqId, answeredAt, updatedAt, id]);
    if (!editingPublic) {
      await sendTemplatedNotification({
        userId: row.user_id,
        templateCode: "qa_replied",
        dedupeKey: `qa-publish:${id}`,
        variables: {
          questionTitle: row.title,
          replyExcerpt: privateReply.slice(0, 120),
        },
        db: tx,
      }).catch(() => undefined);
    }
    return {
      ...adminQuestion({ ...row, status: "published", private_reply: privateReply, replied_by: repliedBy, public_faq_id: faqId,
        public_status: "published", answered_at: answeredAt, updated_at: updatedAt }),
      draftFaqId: faqId, askerName: user?.display_name ?? "", publicFaq,
    };
  });
}

export function unpublishQuestion(rawId: unknown, raw: unknown, db: DbClient = getAppDb()) {
  const id = faqId(rawId);
  const body = faqObject(raw);
  return db.transaction(async tx => {
    const snapshot = await requireQuestion(tx, id);
    const faq = snapshot.public_faq_id ? await readFaq(snapshot.public_faq_id, tx, true) : null;
    const row = await requireQuestion(tx, id, true);
    checkVersion(row, body.expectedUpdatedAt);
    if (!faq || faq.source_question_id !== id || row.public_faq_id !== faq.id) throw new FaqError("没有可撤下的公开稿", 404);
    if (body.expectedFaqUpdatedAt !== undefined && Number(faq.updated_at) !== expectedVersion(body.expectedFaqUpdatedAt)) {
      throw new FaqError("公开稿已被更新，请重新加载后操作", 409);
    }
    await changeFaqStatus(tx, faq, "hidden");
    return questionDetail(tx, await requireQuestion(tx, id, true));
  });
}
