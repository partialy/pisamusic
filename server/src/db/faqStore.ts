
import { getAppDb } from "./appDb";
import type { DbTransaction, SqlParams, SqlValue } from "./core/types";
import type { FaqContent, FaqInput } from "../services/faqContent";
import {
  convertLegacyFaq, faqV2Text, summaryOf, type FaqV2Block, type QaPermission, type QaStatus,
} from "../services/faqV2Content";
import { buildPaginatedList } from "../utils/pagination";

export type FaqRow = {
  id: string; title: string; type: "text" | "article"; answer_html: string; blocks_json: string;
  plain_text: string; visible: number; sort_order: number; created_at: number; updated_at: number;
  answer_summary: string; content_json: string; asker_user_id: string | null; asker_name: string;
  source_question_id: string | null; scope: "all" | "native"; status: QaStatus; permission: QaPermission;
  asked_at: number | null; answered_at: number;
};

export function mapFaq(row: FaqRow) {
  return {
    id: row.id, title: row.title, type: row.type, answerHtml: row.answer_html,
    content: row.type === "article" ? JSON.parse(row.blocks_json) as FaqContent : null,
    plainText: row.plain_text, visible: Number(row.visible) === 1, sortOrder: Number(row.sort_order),
    createdAt: Number(row.created_at), updatedAt: Number(row.updated_at),
  };
}

export const publicFaqV2 = (row: FaqRow) => row.status === "published";
export const legacyPublicFaq = (row: FaqRow) => publicFaqV2(row) && row.scope === "all";
export const faqBlocks = (row: FaqRow) => JSON.parse(row.content_json) as FaqV2Block[];
export const writeLock = (db: DbTransaction, lock: boolean) => lock && db.dialect === "mysql" ? " FOR UPDATE" : "";
export const findPattern = (value: string) => "%" + value.toLowerCase().replace(/[!%_]/g, char => "!" + char) + "%";
export const nextVersion = (previous?: number) => Math.max(Date.now(), Number(previous ?? 0) + 1);

export function readFaq(id: string, db: DbTransaction = getAppDb(), lock = false) {
  return db.queryOne<FaqRow>("SELECT * FROM faq_items WHERE id=?" + writeLock(db, lock), [id]);
}

export type FaqQuery = {
  offset: number; limit: number; keyword: string; type?: "text" | "article"; visible?: boolean;
  legacy?: boolean; status?: QaStatus; permission?: QaPermission; summaryOnly?: boolean;
};

export async function listFaqs(q: FaqQuery, db: DbTransaction = getAppDb()) {
  const where: string[] = [];
  const args: SqlValue[] = [];
  if (q.legacy) where.push("scope='all'");
  if (q.visible !== undefined) { where.push("visible=?"); args.push(q.visible ? 1 : 0); }
  if (q.status) { where.push("status=?"); args.push(q.status); }
  if (q.permission) { where.push("permission=?"); args.push(q.permission); }
  if (q.type) { where.push("type=?"); args.push(q.type); }
  if (q.keyword) {
    const pattern = findPattern(q.keyword);
    where.push("(LOWER(title) LIKE ? ESCAPE '!' OR LOWER(plain_text) LIKE ? ESCAPE '!')");
    args.push(pattern, pattern);
  }
  const filter = where.length ? " WHERE " + where.join(" AND ") : "";
  const total = await db.queryOne<{ total: number }>("SELECT COUNT(*) AS total FROM faq_items" + filter, args);
  const order = q.legacy ? "updated_at DESC" : "answered_at DESC";
  const select = "id,title,type," + (q.summaryOnly ? "'' AS answer_html," : "answer_html,") +
    "SUBSTR(plain_text,1,200) AS plain_text,visible,sort_order,created_at,updated_at," +
    "answer_summary,asker_user_id,asker_name,source_question_id,scope,status,permission,asked_at,answered_at";
  const rows = await db.query<FaqRow>("SELECT " + select + " FROM faq_items" + filter +
    " ORDER BY sort_order ASC," + order + ",id ASC LIMIT ? OFFSET ?", [...args, q.limit, q.offset]);
  return buildPaginatedList(rows, Number(total?.total ?? 0), q.offset, q.limit);
}

export type FaqWrite = {
  id: string; title: string; type: FaqRow["type"]; answerHtml: string; article: FaqContent | null;
  blocks: FaqV2Block[]; plainText: string; answerSummary: string; sortOrder: number;
  status: QaStatus; permission: QaPermission; scope: FaqRow["scope"];
  askerId: string | null; askerName: string; sourceQuestionId: string | null; askedAt: number | null;
  answeredAt: number;
};

export async function writeFaqRecord(tx: DbTransaction, item: FaqWrite, previous: FaqRow | null) {
  const now = nextVersion(previous?.updated_at);
  const values: SqlParams = [
    item.title, item.type, item.answerHtml, item.article ? JSON.stringify(item.article) : "", item.plainText,
    item.status === "published" ? 1 : 0, item.sortOrder, now, item.answerSummary, JSON.stringify(item.blocks),
    item.askerId, item.askerName, item.sourceQuestionId, item.scope, item.status,
    item.permission, item.askedAt, item.answeredAt,
  ];
  const columns = [
    "title", "type", "answer_html", "blocks_json", "plain_text", "visible", "sort_order", "updated_at",
    "answer_summary", "content_json", "asker_user_id", "asker_name", "source_question_id", "scope",
    "status", "permission", "asked_at", "answered_at",
  ];
  if (previous) {
    await tx.execute("UPDATE faq_items SET " + columns.map(col => col + "=?").join(",") + " WHERE id=?", [...values, item.id]);
  } else {
    await tx.execute("INSERT INTO faq_items(" + columns.join(",") + ",id,created_at) VALUES(" +
      [...columns, "id", "created_at"].map(() => "?").join(",") + ")", [...values, item.id, now]);
  }
  return now;
}

export function writeFaq(tx: DbTransaction, item: FaqInput, previous: FaqRow | null) {
  const blocks = convertLegacyFaq(item.answerHtml, item.content);
  return writeFaqRecord(tx, {
    ...item, article: item.content, blocks, answerSummary: summaryOf(faqV2Text(blocks)),
    status: item.visible ? "published" : "hidden", permission: previous?.permission ?? "commentable",
    scope: previous?.scope ?? "all", askerId: previous?.asker_user_id ?? null, askerName: previous?.asker_name ?? "",
    sourceQuestionId: previous?.source_question_id ?? null, askedAt: previous?.asked_at ?? null,
    answeredAt: previous?.answered_at ?? Date.now(),
  }, previous);
}

export async function changeFaqStatus(tx: DbTransaction, row: FaqRow, status: QaStatus) {
  const updatedAt = nextVersion(row.updated_at);
  await tx.execute("UPDATE faq_items SET status=?,visible=?,updated_at=? WHERE id=?",
    [status, status === "published" ? 1 : 0, updatedAt, row.id]);
  await syncQuestionStatus(tx, row.source_question_id, status);
  return updatedAt;
}

export async function syncQuestionStatus(tx: DbTransaction, id: string | null, status: QaStatus) {
  if (!id) return;
  const state = status === "published" ? "published" : "unpublished";
  const question = await tx.queryOne<{ updated_at: number; status: string }>(
    "SELECT updated_at,status FROM qa_user_questions WHERE id=?" + writeLock(tx, true), [id]);
  if (question && question.status !== state) {
    await tx.execute("UPDATE qa_user_questions SET status=?,updated_at=? WHERE id=?",
      [state, nextVersion(question.updated_at), id]);
  }
}

export async function faqHasComments(tx: DbTransaction, id: string) {
  return Boolean(await tx.queryOne("SELECT id FROM qa_comments WHERE faq_id=? LIMIT 1", [id]));
}
