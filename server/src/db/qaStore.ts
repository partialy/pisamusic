
import type { DbTransaction, SqlValue } from "./core/types";
import { findPattern, writeLock, type FaqRow } from "./faqStore";
import { buildPaginatedList } from "../utils/pagination";

export type QuestionStatus = "pending" | "replied" | "published" | "unpublished";
export type CommentStatus = "visible" | "hidden";
export type PageQuery = { offset: number; limit: number };
export type QuestionRow = {
  id: string; user_id: string; request_id: string; title: string; description: string;
  status: QuestionStatus; private_reply: string; replied_by: string | null; public_faq_id: string | null;
  asked_at: number; answered_at: number | null; created_at: number; updated_at: number; public_status?: FaqRow["status"] | null;
};
export type CommentRow = {
  id: string; faq_id: string; root_comment_id: string | null; reply_to_comment_id: string | null;
  reply_to_user_id: string | null; reply_to_nickname: string; user_id: string; author_nickname: string;
  is_official: number; content: string; status: CommentStatus; request_id: string; created_at: number; updated_at: number;
};

export function readQuestion(db: DbTransaction, id: string, lock = false) {
  return db.queryOne<QuestionRow>("SELECT * FROM qa_user_questions WHERE id=?" + writeLock(db, lock), [id]);
}

export function findQuestionRequest(db: DbTransaction, userId: string, requestId: string) {
  return db.queryOne<QuestionRow>("SELECT * FROM qa_user_questions WHERE user_id=? AND request_id=?", [userId, requestId]);
}

export async function insertQuestion(db: DbTransaction, row: QuestionRow) {
  await db.execute(
    "INSERT INTO qa_user_questions(id,user_id,request_id,title,description,status,private_reply,replied_by,public_faq_id,asked_at,answered_at,created_at,updated_at) VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?)",
    [row.id, row.user_id, row.request_id, row.title, row.description, row.status, row.private_reply,
      row.replied_by, row.public_faq_id, row.asked_at, row.answered_at, row.created_at, row.updated_at]);
}

export function myQuestion(db: DbTransaction, userId: string, id: string) {
  return db.queryOne<QuestionRow>("SELECT q.*,f.status AS public_status FROM qa_user_questions q" +
    " LEFT JOIN faq_items f ON f.id=q.public_faq_id WHERE q.id=? AND q.user_id=?", [id, userId]);
}

export async function listQuestions(db: DbTransaction, page: PageQuery & { userId?: string; status?: QuestionStatus; keyword?: string }) {
  const clauses: string[] = [];
  const args: SqlValue[] = [];
  if (page.userId !== undefined) { clauses.push("q.user_id=?"); args.push(page.userId); }
  if (page.status) { clauses.push("q.status=?"); args.push(page.status); }
  if (page.keyword) {
    const pattern = findPattern(page.keyword);
    clauses.push("(LOWER(q.title) LIKE ? ESCAPE '!' OR LOWER(q.description) LIKE ? ESCAPE '!')");
    args.push(pattern, pattern);
  }
  const where = clauses.length ? " WHERE " + clauses.join(" AND ") : "";
  const count = await db.queryOne<{ total: number }>("SELECT COUNT(*) AS total FROM qa_user_questions q" + where, args);
  const rows = await db.query<QuestionRow>("SELECT q.*,f.status AS public_status FROM qa_user_questions q" +
    " LEFT JOIN faq_items f ON f.id=q.public_faq_id" + where + " ORDER BY q.asked_at DESC,q.id DESC LIMIT ? OFFSET ?",
  [...args, page.limit, page.offset]);
  return buildPaginatedList(rows, Number(count?.total ?? 0), page.offset, page.limit);
}

export function readComment(db: DbTransaction, id: string) {
  return db.queryOne<CommentRow>("SELECT * FROM qa_comments WHERE id=?", [id]);
}

export function findCommentRequest(db: DbTransaction, userId: string, requestId: string) {
  return db.queryOne<CommentRow>("SELECT * FROM qa_comments WHERE user_id=? AND request_id=?", [userId, requestId]);
}

export async function insertComment(db: DbTransaction, row: CommentRow) {
  await db.execute(
    "INSERT INTO qa_comments(id,faq_id,root_comment_id,reply_to_comment_id,reply_to_user_id,reply_to_nickname,user_id,author_nickname,is_official,content,status,request_id,created_at,updated_at) VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?,?)",
    [row.id, row.faq_id, row.root_comment_id, row.reply_to_comment_id, row.reply_to_user_id, row.reply_to_nickname,
      row.user_id, row.author_nickname, row.is_official, row.content, row.status, row.request_id, row.created_at, row.updated_at]);
}

export async function commentCounts(db: DbTransaction, faqIds: string[]) {
  if (!faqIds.length) return new Map<string, number>();
  const rows = await db.query<{ faq_id: string; total: number }>(
    "SELECT faq_id,COUNT(*) AS total FROM qa_comments WHERE status='visible' AND faq_id IN (" +
    faqIds.map(() => "?").join(",") + ") GROUP BY faq_id", faqIds);
  return new Map(rows.map(row => [row.faq_id, Number(row.total)]));
}

export async function listComments(db: DbTransaction, faqId: string, rootId: string | null, page: PageQuery) {
  const condition = " WHERE faq_id=? AND " + (rootId ? "root_comment_id=?" : "root_comment_id IS NULL");
  const args = rootId ? [faqId, rootId] : [faqId];
  const count = await db.queryOne<{ total: number }>("SELECT COUNT(*) AS total FROM qa_comments" + condition, args);
  const order = rootId ? "created_at ASC,id ASC" : "created_at DESC,id DESC";
  const rows = await db.query<CommentRow>(
    "SELECT * FROM qa_comments" + condition + " ORDER BY " + order + " LIMIT ? OFFSET ?", [...args, page.limit, page.offset]);
  return buildPaginatedList(rows, Number(count?.total ?? 0), page.offset, page.limit);
}

export async function commentPreviews(db: DbTransaction, ids: string[]) {
  if (!ids.length) return { counts: new Map<string, number>(), replies: new Map<string, CommentRow[]>() };
  const totals = await db.query<{ root_comment_id: string; total: number }>(
    "SELECT root_comment_id,COUNT(*) AS total FROM qa_comments WHERE root_comment_id IN (" +
    ids.map(() => "?").join(",") + ") GROUP BY root_comment_id", ids);
  const statements = ids.map((_, i) =>
    "SELECT * FROM (SELECT * FROM qa_comments WHERE root_comment_id=? ORDER BY created_at ASC,id ASC LIMIT 2) AS preview" + i);
  const rows = await db.query<CommentRow>(statements.join(" UNION ALL ") + " ORDER BY created_at ASC,id ASC", ids);
  const replies = new Map<string, CommentRow[]>();
  for (const row of rows) {
    const rootId = row.root_comment_id!;
    const group = replies.get(rootId);
    if (group) group.push(row);
    else replies.set(rootId, [row]);
  }
  return { counts: new Map(totals.map(row => [row.root_comment_id, Number(row.total)])), replies };
}
