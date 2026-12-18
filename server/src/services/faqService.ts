import { getAppDb } from "../db/appDb";
import {
  changeFaqStatus,
  faqDoc,
  faqHasComments,
  legacyPublicFaq,
  listFaqs,
  readFaq,
  type FaqRow,
} from "../db/faqStore";
import type { DbClient, DbTransaction } from "../db/core/types";
import { reconcileFaqImages } from "../db/files/faqImageStore";
import { FaqError, faqId, faqObject, qaText, sizeOf } from "./faqCommon";
import { parseFaqQuery } from "./faqQuery";
import { ok } from "../types/response";
import { checkFaqVersion, hydrateFaqDoc, normalizeStatus, parseFaqPmDoc, persistFaqV2 } from "./qaContentService";
import { extractPmDocFileIds, serializeStoredPmDoc, type PmDoc } from "./pmDocService";

function publicListItem(row: FaqRow) {
  return {
    id: row.id,
    title: row.title,
    summary: row.answer_summary,
    sortOrder: Number(row.sort_order),
    updatedAt: Number(row.updated_at),
  };
}

function requireBudget(value: unknown, limit = 1024 * 1024) {
  if (sizeOf(ok(value)) > limit) throw new FaqError("常见问题内容超过允许的响应大小", 413);
}

async function publicDetail(row: FaqRow, tx: DbTransaction) {
  const result = {
    id: row.id,
    title: row.title,
    summary: row.answer_summary,
    content: await hydrateFaqDoc(tx, row.id, faqDoc(row)),
    updatedAt: Number(row.updated_at),
  };
  requireBudget(result, 768 * 1024);
  return result;
}

export async function publicFaqList(raw: unknown, db: DbClient = getAppDb()) {
  const query = parseFaqQuery(raw);
  const result = await db.transaction(async (tx) => {
    const page = await listFaqs(query, tx);
    return { ...page, list: page.list.map(publicListItem) };
  });
  requireBudget(result);
  return result;
}

export async function adminFaqList(raw: unknown) {
  const q = parseFaqQuery(raw, true);
  return getAppDb().transaction(async (tx) => {
    const page = await listFaqs({ ...q, summaryOnly: true }, tx);
    return {
      ...page,
      list: page.list.map((row) => ({
        id: row.id,
        title: row.title,
        type: row.type,
        summary: row.answer_summary,
        visible: Number(row.visible) === 1,
        sortOrder: Number(row.sort_order),
        createdAt: Number(row.created_at),
        updatedAt: Number(row.updated_at),
        status: row.status,
        permission: row.permission,
        askerName: row.asker_name,
        isOfficial: row.asker_user_id === null,
        scope: row.scope,
        sourceQuestionId: row.source_question_id,
        askedAt: row.asked_at === null ? null : Number(row.asked_at),
        answeredAt: Number(row.answered_at),
      })),
    };
  });
}

export async function getPublicFaq(raw: unknown, db: DbClient = getAppDb()) {
  const q = faqObject(raw);
  if (Object.keys(q).length !== 1 || !Object.hasOwn(q, "id")) throw new FaqError("详情参数不合法");
  const id = faqId(q.id);
  return db.transaction(async (tx) => {
    const row = await readFaq(id, tx);
    if (!row || !legacyPublicFaq(row)) throw new FaqError("常见问题不存在或已隐藏", 404);
    return publicDetail(row, tx);
  });
}

export function setFaqStatus(rawId: unknown, raw: unknown, db: DbClient = getAppDb()) {
  const id = faqId(rawId);
  const body = faqObject(raw);
  const status = normalizeStatus(body.status);
  return db.transaction(async (tx) => {
    const row = checkFaqVersion(await readFaq(id, tx, true), body.expectedUpdatedAt);
    const updatedAt = await changeFaqStatus(tx, row, status);
    return { id, visible: status === "published", status, updatedAt };
  });
}

export function setFaqVisible(rawId: unknown, raw: unknown) {
  const body = faqObject(raw);
  if (typeof body.visible !== "boolean") throw new FaqError("显示状态不合法");
  return setFaqStatus(rawId, { ...body, status: body.visible ? "published" : "hidden" });
}

export async function removeFaq(rawId: unknown, raw: unknown, db: DbClient = getAppDb()) {
  const id = faqId(rawId);
  const body = faqObject(raw);
  return db.transaction(async (tx) => {
    const row = checkFaqVersion(await readFaq(id, tx, true), body.expectedUpdatedAt);
    if (row.source_question_id || (await faqHasComments(tx, id))) {
      throw new FaqError("该问题关联用户提问或评论，请改用撤下", 409);
    }
    await reconcileFaqImages(tx, id, extractPmDocFileIds(faqDoc(row)), []);
    await tx.execute("DELETE FROM faq_items WHERE id=?", [id]);
    return { id };
  });
}

export const FAQ_BATCH_MAX_ITEMS = 5;
export const FAQ_BATCH_MAX_BYTES = 512 * 1024;
type BatchSuccess = { id: string; index: number; status: "created" | "already_saved"; updatedAt: number };
type BatchFailure = { id: string; index: number; status: "failed"; code: number; message: string };
type BatchResult = BatchSuccess | BatchFailure;

type BatchItemInput = {
  id: string;
  title: string;
  content: PmDoc;
  status: "published" | "hidden";
  sortOrder: number;
};

function parseBatchItem(id: string, raw: Record<string, unknown>): BatchItemInput {
  if (Object.hasOwn(raw, "expectedUpdatedAt")) {
    throw new FaqError("批量添加仅支持新建常见问题");
  }
  const title = qaText(raw.title, "问题标题", 200);
  const content = parseFaqPmDoc(raw.content);
  if (extractPmDocFileIds(content).length > 0) {
    throw new FaqError("批量添加不支持包含图片");
  }
  const sortOrder = raw.sortOrder ?? 0;
  if (!Number.isSafeInteger(sortOrder)) throw new FaqError("排序不合法");
  const status =
    raw.status !== undefined
      ? normalizeStatus(raw.status)
      : typeof raw.visible === "boolean"
        ? raw.visible
          ? "published"
          : "hidden"
        : "published";
  return { id, title, content, status, sortOrder: Number(sortOrder) };
}

function existingBatchFaq(row: FaqRow, input: BatchItemInput, index: number): BatchSuccess {
  if (
    row.title !== input.title ||
    row.content_json !== serializeStoredPmDoc(input.content) ||
    row.status !== input.status ||
    Number(row.sort_order) !== input.sortOrder
  ) {
    throw new FaqError("问题标识已存在，内容不一致，请核对已保存记录", 409);
  }
  return { id: input.id, index, status: "already_saved", updatedAt: Number(row.updated_at) };
}

async function createBatchFaq(input: BatchItemInput, index: number, db: DbClient, verifyOnly: boolean): Promise<BatchSuccess> {
  try {
    return await db.transaction(async (tx) => {
      const current = await readFaq(input.id, tx, true);
      if (current) return existingBatchFaq(current, input, index);
      if (verifyOnly) throw new FaqError("未查到此前保存的记录，请确认需要新建后再次保存", 404);
      const saved = await persistFaqV2(tx, input.id, input, null);
      return { id: input.id, index, status: "created", updatedAt: saved.updatedAt };
    });
  } catch (error) {
    if (error instanceof FaqError) throw error;
    const current = await readFaq(input.id, db);
    if (current) return existingBatchFaq(current, input, index);
    throw error;
  }
}

export async function createFaqBatch(raw: unknown, db: DbClient = getAppDb()) {
  const body = faqObject(raw);
  if (!Array.isArray(body.items) || body.items.length < 1 || body.items.length > FAQ_BATCH_MAX_ITEMS) {
    throw new FaqError("每批须包含1至5条问题");
  }
  if (sizeOf(body) > FAQ_BATCH_MAX_BYTES) throw new FaqError("批量请求超过512 KiB", 413);
  const items = body.items.map(faqObject);
  const ids = items.map((item) => faqId(item.id));
  if (new Set(ids).size !== ids.length) throw new FaqError("批量问题标识重复");
  const verifyOnlyIds = body.verifyOnlyIds ?? [];
  if (
    !Array.isArray(verifyOnlyIds) ||
    verifyOnlyIds.length > ids.length ||
    verifyOnlyIds.some((id) => typeof id !== "string" || !ids.includes(id)) ||
    new Set(verifyOnlyIds).size !== verifyOnlyIds.length
  ) {
    throw new FaqError("待确认问题标识不合法");
  }
  const verifyOnly = new Set(verifyOnlyIds);
  const results: BatchResult[] = [];
  for (let index = 0; index < items.length; index++) {
    const item = items[index]!;
    const id = ids[index]!;
    try {
      const input = parseBatchItem(id, item);
      results.push(await createBatchFaq(input, index, db, verifyOnly.has(id)));
    } catch (error) {
      if (error instanceof FaqError) {
        results.push({ id, index, status: "failed", code: error.status, message: error.message });
      } else {
        console.error("[faq-batch] 创建问题失败", id, error);
        results.push({ id, index, status: "failed", code: 500, message: "保存结果待确认，请使用原问题标识重试" });
      }
    }
  }
  const succeeded = results.filter((item) => item.status !== "failed").length;
  return { total: results.length, succeeded, failed: results.length - succeeded, results };
}
