import { getAppDb } from "../db/appDb";
import type { DbClient, DbTransaction } from "../db/core/types";
import {
  faqDoc,
  listFaqs,
  publicFaqV2,
  readFaq,
  syncQuestionStatus,
  writeFaqRecord,
  type FaqRow,
} from "../db/faqStore";
import { readFaqImageForDisplay, reconcileFaqImages } from "../db/files/faqImageStore";
import { commentCounts } from "../db/qaStore";
import { normalizePagination } from "../utils/pagination";
import { readStorageProvider } from "./storage/types";
import { faqImageUrl } from "./faqImageService";
import {
  expectedVersion,
  FaqError,
  faqId,
  faqObject,
  qaText,
  safeHttps,
  sizeOf,
  type QaPermission,
  type QaStatus,
} from "./faqCommon";
import {
  extractPmDocFileIds,
  extractPmDocPlainText,
  extractPmDocSummary,
  hydratePmDocImages,
  PmDocValidationError,
  validatePmDocForPreset,
  type PmDoc,
} from "./pmDocService";

export function qaQuery(raw: unknown, extras: string[] = [], maxLimit = 50) {
  const query = faqObject(raw);
  const keys = new Set(["offset", "limit", ...extras]);
  for (const [key, value] of Object.entries(query)) {
    if (!keys.has(key) || typeof value !== "string") throw new FaqError("查询参数不合法");
    if (
      (key === "offset" || key === "limit") &&
      (!/^\d+$/.test(value) || !Number.isSafeInteger(Number(value)) || (key === "limit" && Number(value) === 0))
    ) {
      throw new FaqError("分页参数不合法");
    }
  }
  return { query, ...normalizePagination(query.offset, query.limit, { maxLimit }) };
}

export function normalizeStatus(value: unknown): QaStatus {
  if (value === "published" || value === "hidden") return value;
  throw new FaqError("公开状态不合法");
}

export function normalizePermission(value: unknown): QaPermission {
  if (value === "commentable" || value === "readonly") return value;
  throw new FaqError("评论权限不合法");
}

export function checkFaqVersion(row: FaqRow | null, version: unknown): FaqRow {
  if (!row) throw new FaqError("问题不存在", 404);
  if (Number(row.updated_at) !== expectedVersion(version)) throw new FaqError("问题已被更新，请重新加载后操作", 409);
  return row;
}

export async function requirePublicFaq(tx: DbTransaction, id: string, lock = false) {
  const row = await readFaq(id, tx, lock);
  if (!row || !publicFaqV2(row)) throw new FaqError("问题不存在或已撤下", 404);
  return row;
}

function faqListItem(row: FaqRow, commentCount: number) {
  return {
    id: row.id,
    title: row.title,
    isOfficial: row.asker_user_id === null,
    askerName: row.asker_name,
    commentCount,
    permission: row.permission,
    sortOrder: Number(row.sort_order),
    askedAt: row.asked_at === null ? null : Number(row.asked_at),
    answeredAt: Number(row.answered_at),
    updatedAt: Number(row.updated_at),
  };
}

export async function hydrateFaqDoc(tx: DbTransaction, id: string, doc: PmDoc): Promise<PmDoc> {
  return hydratePmDocImages(doc, async (fileId) => {
    const file = await readFaqImageForDisplay(fileId, id, tx);
    const url = faqImageUrl({
      provider: readStorageProvider(file.provider),
      bucket: file.bucket,
      objectKey: file.object_key,
    });
    if (!safeHttps(url)) throw new FaqError("图片公开地址不可用", 409);
    return url;
  });
}

async function detail(tx: DbTransaction, row: FaqRow) {
  const counts = await commentCounts(tx, [row.id]);
  const result = {
    ...faqListItem(row, counts.get(row.id) ?? 0),
    status: row.status,
    answer: row.answer_summary,
    content: await hydrateFaqDoc(tx, row.id, faqDoc(row)),
  };
  if (sizeOf(result) > 768 * 1024) throw new FaqError("答案详情超过允许的响应大小", 413);
  return result;
}

export async function listNativeFaq(raw: unknown, db: DbClient = getAppDb()) {
  const { query, offset, limit } = qaQuery(raw, ["keyword"]);
  const keyword = qaText(query.keyword, "搜索关键词", 100, true);
  return db.transaction(async (tx) => {
    const page = await listFaqs({ offset, limit, keyword, status: "published", summaryOnly: true }, tx);
    const counts = await commentCounts(tx, page.list.map((row) => row.id));
    return { ...page, list: page.list.map((row) => faqListItem(row, counts.get(row.id) ?? 0)) };
  });
}

export function getNativeFaq(rawId: unknown, db: DbClient = getAppDb()) {
  const id = faqId(rawId);
  return db.transaction(async (tx) => detail(tx, await requirePublicFaq(tx, id)));
}

export async function adminFaqV2Detail(tx: DbTransaction, row: FaqRow) {
  return {
    ...(await detail(tx, row)),
    scope: row.scope,
    sourceQuestionId: row.source_question_id,
    createdAt: Number(row.created_at),
  };
}

export function getAdminFaqV2(rawId: unknown, db: DbClient = getAppDb()) {
  const id = faqId(rawId);
  return db.transaction(async (tx) => {
    const row = await readFaq(id, tx);
    if (!row) throw new FaqError("问题不存在", 404);
    return adminFaqV2Detail(tx, row);
  });
}

type FaqOrigin = {
  scope: FaqRow["scope"];
  askerId: string | null;
  sourceQuestionId: string | null;
  askedAt: number | null;
  defaultAskerName: string;
};

export function parseFaqPmDoc(rawContent: unknown): PmDoc {
  try {
    return validatePmDocForPreset(rawContent, "faq");
  } catch (err) {
    if (err instanceof PmDocValidationError) {
      throw new FaqError(err.message, err.status);
    }
    throw err;
  }
}

export async function persistFaqV2(
  tx: DbTransaction,
  id: string,
  input: Record<string, unknown>,
  current: FaqRow | null,
  origin?: FaqOrigin,
) {
  const title = qaText(input.title, "问题标题", 200);
  const askerName =
    input.askerName === undefined
      ? (current?.asker_name ?? origin?.defaultAskerName ?? "")
      : qaText(input.askerName, "提问人名称", 100, true);
  const content = parseFaqPmDoc(input.content);
  const status = normalizeStatus(input.status ?? current?.status ?? "published");
  const permission = normalizePermission(input.permission ?? current?.permission ?? "commentable");
  const sortOrder = input.sortOrder ?? current?.sort_order ?? 0;
  if (!Number.isSafeInteger(sortOrder)) throw new FaqError("排序不合法");
  const plainText = extractPmDocPlainText(content);
  const answerSummary = qaText(input.answerSummary, "答案摘要", 200, true) || extractPmDocSummary(content, 200);
  const scope = origin?.scope ?? current?.scope ?? "all";
  await reconcileFaqImages(tx, id, current ? extractPmDocFileIds(faqDoc(current)) : [], extractPmDocFileIds(content));
  const updatedAt = await writeFaqRecord(
    tx,
    {
      id,
      title,
      content,
      status,
      permission,
      sortOrder: Number(sortOrder),
      plainText,
      answerSummary,
      scope,
      askerId: origin?.askerId ?? current?.asker_user_id ?? null,
      askerName,
      sourceQuestionId: origin?.sourceQuestionId ?? current?.source_question_id ?? null,
      askedAt: origin?.askedAt ?? current?.asked_at ?? null,
      answeredAt: Number(current?.answered_at ?? Date.now()),
    },
    current,
  );
  const saved = await readFaq(id, tx);
  if (!saved) throw new FaqError("问题保存失败", 500);
  return { ...(await adminFaqV2Detail(tx, saved)), updatedAt };
}

export function saveAdminFaqV2(raw: unknown, rawId?: unknown, db: DbClient = getAppDb()) {
  const body = faqObject(raw);
  const creating = rawId === undefined;
  const id = faqId(creating ? body.id : rawId);
  return db.transaction(async (tx) => {
    const row = await readFaq(id, tx, true);
    if (creating && row) throw new FaqError("问题标识已存在", 409);
    const current = creating ? null : checkFaqVersion(row, body.expectedUpdatedAt);
    const saved = await persistFaqV2(tx, id, body, current);
    await syncQuestionStatus(tx, current?.source_question_id ?? null, saved.status);
    return saved;
  });
}
