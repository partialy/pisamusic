import { unlinkSync } from "node:fs";
import path from "node:path";
import { publicStorageUrl } from "../services/storage/objectStorage";
import { readStorageProvider } from "../services/storage/types";
import { addFileReference } from "./files/fileRecordStore";
import type { PaginatedListData } from "../types/response";
import { buildPaginatedList, normalizePagination } from "../utils/pagination";
import { getAppDb } from "./appDb";

export const FEEDBACK_STATUSES = ["pending", "replied", "processed"] as const;
/** 反馈类型由 `feedback_form` 配置下发，历史记录可能保留已移除的类型值 */
export type FeedbackType = string;
export type FeedbackStatus = (typeof FEEDBACK_STATUSES)[number];

/** 管理端一次性回复的图片上限，与上传凭证校验共用 */
export const FEEDBACK_REPLY_MAX_IMAGES = 9;

export type FeedbackCreateInput = {
  id: string;
  createdAt: string;
  feedbackType: FeedbackType;
  description: string;
  remark?: string | null;
  contact: string | null;
  device: Record<string, unknown>;
  imagePaths: string[];
  imageFileIds?: string[];
  userId: string;
  deviceKind?: "android" | "desktop" | null;
  deviceId?: string | null;
};

export type ClientFeedbackItem = {
  id: string;
  createdAt: string;
  feedbackType: FeedbackType;
  description: string;
  contact: string | null;
  status: FeedbackStatus;
  processedAt: string | null;
  remark: string | null;
  replyContent: string | null;
  replyImages: string[];
  repliedAt: string | null;
  replyRead: boolean;
  imageCount: number;
  firstImageUrl: string | null;
  images: string[];
};

export type ClientFeedbackListResult = PaginatedListData<ClientFeedbackItem>;

export type AdminFeedbackFilter = {
  status?: FeedbackStatus;
  type?: FeedbackType;
  hasReply?: boolean;
  keyword?: string;
  offset?: unknown;
  limit?: unknown;
};

export type AdminFeedbackListItem = {
  id: string;
  createdAt: string;
  feedbackType: FeedbackType;
  description: string;
  contact: string | null;
  status: FeedbackStatus;
  processedAt: string | null;
  remark: string | null;
  hasReply: boolean;
  replyRead: boolean;
  repliedAt: string | null;
  imageCount: number;
  firstImageUrl: string | null;
};

export type AdminFeedbackDetail = AdminFeedbackListItem & {
  device: Record<string, unknown>;
  images: string[];
  replyContent: string | null;
  replyImages: string[];
};

export type AdminFeedbackListResult = PaginatedListData<AdminFeedbackListItem>;

export type AdminFeedbackStatusUpdateResult =
  | { ok: true; detail: AdminFeedbackDetail }
  | { ok: false; reason: "not_found" | "conflict"; message: string };

export type FeedbackReplyErrorKind = "not_found" | "closed" | "already_replied" | "invalid_image";

export class FeedbackReplyError extends Error {
  constructor(readonly kind: FeedbackReplyErrorKind, message: string) {
    super(message);
  }
}

export type FeedbackReplyInput = {
  content: string;
  imageFileIds: string[];
};

export type UnreadFeedbackReplyItem = {
  id: string;
  feedbackType: FeedbackType;
  replyPreview: string;
  repliedAt: string;
};

export type UnreadFeedbackReplies = {
  total: number;
  limit: number;
  items: UnreadFeedbackReplyItem[];
};

const REPLY_PREVIEW_LENGTH = 80;
const MAX_MARK_READ_IDS = 200;

const BASE_COLUMNS = `
    f.id,
    f.created_at,
    f.feedback_type,
    f.description,
    f.contact,
    f.status,
    f.processed_at,
    f.remark,
    f.reply_content,
    f.reply_images,
    f.replied_at,
    f.reply_read
`;

type FeedbackBaseRow = {
  id: string;
  created_at: string;
  feedback_type: FeedbackType;
  description: string;
  contact: string | null;
  status: FeedbackStatus;
  processed_at: string | null;
  remark: string | null;
  reply_content: string | null;
  reply_images: string | null;
  replied_at: string | null;
  reply_read: number;
};

type FeedbackListRow = FeedbackBaseRow & {
  image_count: number;
  first_image_path: string | null;
};

type FeedbackDetailRow = FeedbackBaseRow & {
  device_json: string;
  image_count: number;
  first_image_path: string | null;
};

function normalizeImageUrl(imagePath: string | null): string | null {
  if (!imagePath) return null;
  return `/${imagePath.replace(/^\/+/, "").replace(/\\/g, "/")}`;
}

function parseDevice(raw: string): Record<string, unknown> {
  try {
    const value = JSON.parse(raw) as unknown;
    return value && typeof value === "object" && !Array.isArray(value)
      ? value as Record<string, unknown>
      : {};
  } catch {
    return {};
  }
}

function descriptionSummary(description: string): string {
  return description.length > 160 ? `${description.slice(0, 160)}...` : description;
}

function hasReplyContent(content: string | null): boolean {
  return Boolean(content && content.trim().length > 0);
}

/** 只有图片、没有文字的回复同样算已回复 */
function hasReplyRecord(content: string | null, images: string | null): boolean {
  return hasReplyContent(content) || parseReplyFileIds(images).length > 0;
}

function parseReplyFileIds(raw: string | null): string[] {
  if (!raw) return [];
  try {
    const value = JSON.parse(raw) as unknown;
    if (!Array.isArray(value)) return [];
    return [...new Set(value.filter((item): item is string => typeof item === "string" && item.length > 0))];
  } catch {
    return [];
  }
}

function replyPreview(content: string | null): string {
  const text = (content ?? "").trim();
  return text.length > REPLY_PREVIEW_LENGTH ? `${text.slice(0, REPLY_PREVIEW_LENGTH)}...` : text;
}

/** 批量把回复图片 fileId 还原为公网地址，已删除的记录自动跳过 */
async function hydrateReplyImageUrls(fileIdLists: string[][]): Promise<Map<string, string>> {
  const ids = [...new Set(fileIdLists.flat())];
  const result = new Map<string, string>();
  if (ids.length === 0) return result;
  const placeholders = ids.map(() => "?").join(", ");
  const rows = (await getAppDb().query(
    `SELECT id, provider, bucket, object_key FROM file_records
     WHERE id IN (${placeholders}) AND usage_type = 'feedback-reply-image' AND status = 'uploaded'`,
    ids,
  )) as Array<{ id: string; provider: string; bucket: string; object_key: string }>;
  for (const row of rows) {
    result.set(row.id, publicStorageUrl({ provider: readStorageProvider(row.provider), bucket: row.bucket, objectKey: row.object_key }));
  }
  return result;
}

function mapReplyImages(fileIds: string[], urlMap: Map<string, string>): string[] {
  return fileIds.flatMap((fileId) => {
    const url = urlMap.get(fileId);
    return url ? [url] : [];
  });
}

function mapClientItem(row: FeedbackBaseRow, images: string[], replyImages: string[]): ClientFeedbackItem {
  return {
    id: row.id,
    createdAt: row.created_at,
    feedbackType: row.feedback_type,
    description: row.description,
    contact: row.contact,
    status: row.status,
    processedAt: row.processed_at,
    remark: row.remark,
    replyContent: row.reply_content,
    replyImages,
    repliedAt: row.replied_at,
    replyRead: Number(row.reply_read) === 1,
    imageCount: images.length,
    firstImageUrl: images[0] ?? null,
    images,
  };
}

function mapAdminListRow(row: FeedbackListRow, summarizeDescription = true): AdminFeedbackListItem {
  return {
    id: row.id,
    createdAt: row.created_at,
    feedbackType: row.feedback_type,
    description: summarizeDescription ? descriptionSummary(row.description) : row.description,
    contact: row.contact,
    status: row.status,
    processedAt: row.processed_at,
    remark: row.remark,
    hasReply: hasReplyRecord(row.reply_content, row.reply_images),
    replyRead: Number(row.reply_read) === 1,
    repliedAt: row.replied_at,
    imageCount: Number(row.image_count) || 0,
    firstImageUrl: normalizeImageUrl(row.first_image_path),
  };
}

export async function insertFeedback(item: FeedbackCreateInput): Promise<void> {
  const db = getAppDb();
  return (await db.transaction(async () => {
    (await db.execute(db.dialect === "mysql" ? "INSERT INTO feedback (\n        id, created_at, feedback_type, description, contact, device_json, status, processed_at, user_id, device_kind, device_id, remark\n      ) VALUES (?, ?, ?, ?, ?, ?, 'pending', NULL, ?, ?, ?, ?) ON DUPLICATE KEY UPDATE id=id" : `INSERT OR IGNORE INTO feedback (
        id, created_at, feedback_type, description, contact, device_json, status, processed_at, user_id, device_kind, device_id, remark
      ) VALUES (?, ?, ?, ?, ?, ?, 'pending', NULL, ?, ?, ?, ?)`, [item.id, item.createdAt, item.feedbackType, item.description, item.contact, JSON.stringify(item.device ?? {}), item.userId, item.deviceKind ?? null, item.deviceId ?? null, item.remark ?? null]));

    for (const id of item.imageFileIds ?? []) {
      const result = await db.execute("UPDATE file_records SET status='uploaded' WHERE id=? AND owner_user_id=? AND usage_type='feedback-image' AND status='pending'", [id, item.userId]);
      if (!result.affectedRows) throw new Error("反馈图片已提交或不属于当前账号");
      await addFileReference(db, id, { type: "feedback", id: item.id });
    }
    for (const [index, imagePath] of item.imagePaths.entries()) {
      (await db.execute(`INSERT INTO feedback_images (feedback_id, image_path, sort_order)
       SELECT ?, ?, ?
       WHERE NOT EXISTS (
         SELECT 1 FROM feedback_images WHERE feedback_id = ? AND image_path = ?
       )`, [item.id, imagePath, index, item.id, imagePath]));
    }
  }));
}

async function readImageUrls(feedbackIds: string[]): Promise<Map<string, string[]>> {
  const map = new Map<string, string[]>();
  if (feedbackIds.length === 0) return map;
  const placeholders = feedbackIds.map(() => "?").join(", ");
  const rows = (await getAppDb().query(
    `SELECT feedback_id, image_path
     FROM feedback_images
     WHERE feedback_id IN (${placeholders})
     ORDER BY sort_order ASC, id ASC`,
    feedbackIds,
  )) as Array<{ feedback_id: string; image_path: string }>;
  for (const row of rows) {
    const url = normalizeImageUrl(row.image_path);
    if (!url) continue;
    const list = map.get(row.feedback_id);
    if (list) list.push(url);
    else map.set(row.feedback_id, [url]);
  }
  return map;
}

/** 客户端记录查询：只按当前账号归属，设备不再参与 */
export async function listClientFeedback(
  userId: string,
  offsetInput: unknown,
  limitInput: unknown,
): Promise<ClientFeedbackListResult> {
  const db = getAppDb();
  const { offset, limit } = normalizePagination(offsetInput, limitInput);
  const totalRow = (await db.queryOne(
    "SELECT COUNT(*) AS total FROM feedback f WHERE f.user_id = ?",
    [userId],
  )) as { total: number };
  const rows = (await db.query(
    `SELECT ${BASE_COLUMNS}
     FROM feedback f
     WHERE f.user_id = ?
     ORDER BY f.created_at DESC, f.id DESC
     LIMIT ? OFFSET ?`,
    [userId, limit, offset],
  )) as FeedbackBaseRow[];

  const [imageMap, replyUrlMap] = await Promise.all([
    readImageUrls(rows.map((row) => row.id)),
    hydrateReplyImageUrls(rows.map((row) => parseReplyFileIds(row.reply_images))),
  ]);

  return buildPaginatedList(
    rows.map((row) => mapClientItem(row, imageMap.get(row.id) ?? [], mapReplyImages(parseReplyFileIds(row.reply_images), replyUrlMap))),
    totalRow.total,
    offset,
    limit,
  );
}

export async function readClientFeedbackDetail(userId: string, id: string): Promise<ClientFeedbackItem | null> {
  const db = getAppDb();
  const row = (await db.queryOne(
    `SELECT ${BASE_COLUMNS} FROM feedback f WHERE f.id = ? AND f.user_id = ? LIMIT 1`,
    [id, userId],
  )) as FeedbackBaseRow | undefined;
  if (!row) return null;
  const imageRows = (await db.query(
    `SELECT image_path
     FROM feedback_images
     WHERE feedback_id = ?
     ORDER BY sort_order ASC, id ASC`,
    [id],
  )) as Array<{ image_path: string }>;
  const images = imageRows
    .map((img) => normalizeImageUrl(img.image_path))
    .filter((url): url is string => Boolean(url));
  const fileIds = parseReplyFileIds(row.reply_images);
  const urlMap = await hydrateReplyImageUrls([fileIds]);
  return mapClientItem(row, images, mapReplyImages(fileIds, urlMap));
}

function buildAdminWhere(filter: AdminFeedbackFilter): { sql: string; params: string[] } {
  const clauses: string[] = [];
  const params: string[] = [];
  if (filter.status) {
    clauses.push("f.status = ?");
    params.push(filter.status);
  }
  if (filter.type) {
    clauses.push("f.feedback_type = ?");
    params.push(filter.type);
  }
  if (filter.hasReply === true) {
    clauses.push("((f.reply_content IS NOT NULL AND f.reply_content <> '') OR (f.reply_images IS NOT NULL AND f.reply_images <> '' AND f.reply_images <> '[]'))");
  } else if (filter.hasReply === false) {
    clauses.push("((f.reply_content IS NULL OR f.reply_content = '') AND (f.reply_images IS NULL OR f.reply_images = '' OR f.reply_images = '[]'))");
  }
  const keyword = filter.keyword?.trim();
  if (keyword) {
    const term = `%${keyword}%`;
    clauses.push(
      "(f.id LIKE ? OR f.description LIKE ? OR COALESCE(f.contact, '') LIKE ? OR COALESCE(f.remark, '') LIKE ?)",
    );
    params.push(term, term, term, term);
  }
  return {
    sql: clauses.length > 0 ? `WHERE ${clauses.join(" AND ")}` : "",
    params,
  };
}

const LIST_SELECT = `
  SELECT
    ${BASE_COLUMNS},
    COUNT(fi.id) AS image_count,
    (
      SELECT first_image.image_path
      FROM feedback_images first_image
      WHERE first_image.feedback_id = f.id
      ORDER BY first_image.sort_order ASC, first_image.id ASC
      LIMIT 1
    ) AS first_image_path
  FROM feedback f
  LEFT JOIN feedback_images fi ON fi.feedback_id = f.id
`;

export async function listAdminFeedback(filter: AdminFeedbackFilter): Promise<AdminFeedbackListResult> {
  const db = getAppDb();
  const { offset, limit } = normalizePagination(filter.offset, filter.limit);
  const where = buildAdminWhere(filter);
  const totalRow = (await db.queryOne(
    `SELECT COUNT(*) AS total FROM feedback f ${where.sql}`,
    [...where.params],
  )) as { total: number };
  const rows = (await db.query(`${LIST_SELECT}
       ${where.sql}
       GROUP BY f.id
       ORDER BY f.created_at DESC, f.id DESC
       LIMIT ? OFFSET ?`, [...where.params, limit, offset])) as FeedbackListRow[];
  return buildPaginatedList(
    rows.map((row) => mapAdminListRow(row)),
    totalRow.total,
    offset,
    limit,
  );
}

export async function readAdminFeedbackDetail(id: string): Promise<AdminFeedbackDetail | null> {
  const db = getAppDb();
  const row = (await db.queryOne(`SELECT
        ${BASE_COLUMNS},
        f.device_json,
        COUNT(fi.id) AS image_count,
        (
          SELECT first_image.image_path
          FROM feedback_images first_image
          WHERE first_image.feedback_id = f.id
          ORDER BY first_image.sort_order ASC, first_image.id ASC
          LIMIT 1
        ) AS first_image_path
       FROM feedback f
       LEFT JOIN feedback_images fi ON fi.feedback_id = f.id
       WHERE f.id = ?
       GROUP BY f.id
       LIMIT 1`, [id])) as FeedbackDetailRow | undefined;
  if (!row) return null;
  const imageRows = (await db.query(`SELECT image_path
       FROM feedback_images
       WHERE feedback_id = ?
       ORDER BY sort_order ASC, id ASC`, [id])) as Array<{ image_path: string }>;
  const fileIds = parseReplyFileIds(row.reply_images);
  const urlMap = await hydrateReplyImageUrls([fileIds]);
  return {
    ...mapAdminListRow(row, false),
    device: parseDevice(row.device_json),
    images: imageRows
      .map((image) => normalizeImageUrl(image.image_path))
      .filter((url): url is string => Boolean(url)),
    replyContent: row.reply_content,
    replyImages: mapReplyImages(fileIds, urlMap),
  };
}

type FeedbackStatusRow = {
  status: FeedbackStatus;
  reply_content: string | null;
  replied_at: string | null;
};

/**
 * 管理端状态流转：`pending → processed`、`replied → processed` 允许；
 * `processed → pending` 仅在没有回复时允许，其余转换由调用方拒绝。
 */
export async function updateAdminFeedbackStatus(
  id: string,
  status: FeedbackStatus,
): Promise<AdminFeedbackStatusUpdateResult> {
  const db = getAppDb();
  const current = (await db.queryOne(
    "SELECT status, reply_content, replied_at FROM feedback WHERE id = ?",
    [id],
  )) as FeedbackStatusRow | undefined;
  if (!current) return { ok: false, reason: "not_found", message: "反馈不存在" };

  if (status === "processed") {
    if (current.status === "processed") {
      return { ok: true, detail: (await readAdminFeedbackDetail(id))! };
    }
    await db.execute("UPDATE feedback SET status = 'processed', processed_at = ? WHERE id = ?", [
      new Date().toISOString(),
      id,
    ]);
  } else {
    if (current.status !== "processed") {
      return { ok: false, reason: "conflict", message: "只有已关闭的反馈才能恢复为待处理" };
    }
    if (hasReplyContent(current.reply_content)) {
      return { ok: false, reason: "conflict", message: "该反馈已有回复，不能恢复为待处理" };
    }
    await db.execute("UPDATE feedback SET status = 'pending', processed_at = NULL WHERE id = ?", [id]);
  }

  const detail = (await readAdminFeedbackDetail(id));
  if (!detail) return { ok: false, reason: "not_found", message: "反馈不存在" };
  return { ok: true, detail };
}

/** 校验回复图片归属，避免把其他用途或他人反馈的文件挂到本条记录上 */
async function assertReplyImagesOwned(feedbackId: string, fileIds: string[]): Promise<void> {
  if (fileIds.length === 0) return;
  const placeholders = fileIds.map(() => "?").join(", ");
  const rows = (await getAppDb().query(
    `SELECT id, owner_snapshot_json FROM file_records
     WHERE id IN (${placeholders}) AND usage_type = 'feedback-reply-image' AND status = 'uploaded'`,
    fileIds,
  )) as Array<{ id: string; owner_snapshot_json: string }>;
  const owned = new Set(
    rows
      .filter((row) => {
        try {
          const snapshot = JSON.parse(row.owner_snapshot_json) as Record<string, unknown> | null;
          return snapshot?.feedbackId === feedbackId;
        } catch {
          return false;
        }
      })
      .map((row) => row.id),
  );
  if (fileIds.some((fileId) => !owned.has(fileId))) {
    throw new FeedbackReplyError("invalid_image", "回复图片无效或不属于该反馈");
  }
}

export async function replyToFeedback(
  id: string,
  input: FeedbackReplyInput,
): Promise<AdminFeedbackDetail> {
  const db = getAppDb();
  const fileIds = [...new Set(input.imageFileIds)];
  await assertReplyImagesOwned(id, fileIds);
  const repliedAt = new Date().toISOString();
  const result = (await db.execute(
    `UPDATE feedback
     SET reply_content = ?, reply_images = ?, replied_at = ?, status = 'replied', reply_read = 0
     WHERE id = ? AND status = 'pending' AND (reply_content IS NULL OR reply_content = '')`,
    [input.content, JSON.stringify(fileIds), repliedAt, id],
  ));
  if (result.affectedRows === 0) {
    const current = (await db.queryOne(
      "SELECT status, reply_content FROM feedback WHERE id = ?",
      [id],
    )) as { status: FeedbackStatus; reply_content: string | null } | undefined;
    if (!current) throw new FeedbackReplyError("not_found", "反馈不存在");
    if (current.status === "processed") throw new FeedbackReplyError("closed", "该反馈已关闭，无法回复");
    throw new FeedbackReplyError("already_replied", "该反馈已回复，不能重复回复");
  }
  const detail = (await readAdminFeedbackDetail(id));
  if (!detail) throw new FeedbackReplyError("not_found", "反馈不存在");
  const ownerRow = await db.queryOne<{ user_id: string | null }>("SELECT user_id FROM feedback WHERE id = ?", [id]);
  if (ownerRow?.user_id) {
    const { sendTemplatedNotification } = await import("../services/notificationService.js");
    await sendTemplatedNotification({
      userId: ownerRow.user_id,
      templateCode: "feedback_replied",
      dedupeKey: `feedback-reply:${id}`,
      variables: {
        feedbackType: detail.feedbackType || "意见反馈",
        replyExcerpt: input.content.trim().slice(0, 120) || "管理员已回复你的反馈",
      },
    }).catch(() => undefined);
  }
  return detail;
}

export async function readAdminFeedbackState(
  id: string,
): Promise<{ status: FeedbackStatus; hasReply: boolean } | null> {
  const row = (await getAppDb().queryOne(
    "SELECT status, reply_content, reply_images FROM feedback WHERE id = ?",
    [id],
  )) as { status: FeedbackStatus; reply_content: string | null; reply_images: string | null } | undefined;
  return row ? { status: row.status, hasReply: hasReplyRecord(row.reply_content, row.reply_images) } : null;
}

export async function readFeedbackReplyFileIds(id: string): Promise<string[]> {
  const row = await getAppDb().queryOne<{ reply_images: string | null }>("SELECT reply_images FROM feedback WHERE id=?", [id]);
  return parseReplyFileIds(row?.reply_images ?? null);
}

export async function readFeedbackAttachmentPaths(id: string): Promise<string[]> {
  const rows = await getAppDb().query<{ image_path: string }>("SELECT image_path FROM feedback_images WHERE feedback_id=?", [id]);
  return rows.map(row => row.image_path);
}

/** 删除反馈，清除历史本地附件。远端附件由业务层先删除。 */
export async function deleteAdminFeedback(id: string): Promise<{ deleted: boolean; replyFileIds: string[] }> {
  const db = getAppDb();
  const row = (await db.queryOne("SELECT reply_images FROM feedback WHERE id = ?", [id])) as
    | { reply_images: string | null }
    | undefined;
  const replyFileIds = parseReplyFileIds(row?.reply_images ?? null);
  const imageRows = (await db.query("SELECT image_path FROM feedback_images WHERE feedback_id = ?", [id])) as Array<{ image_path: string }>;

  const result = (await db.execute("DELETE FROM feedback WHERE id = ?", [id]));
  if (result.affectedRows === 0) return { deleted: false, replyFileIds: [] };

  for (const img of imageRows) {
    if (!/^\/?uploads[\\/]feedback[\\/][a-z0-9_.-]+$/i.test(img.image_path) || /[\\/]\.\.?$/.test(img.image_path)) continue;
    try {
      unlinkSync(path.resolve(process.cwd(), img.image_path.replace(/^[/\\]+/, "")));
    } catch {
      /* ignore missing files */
    }
  }

  return { deleted: true, replyFileIds };
}

export type MarkFeedbackRepliesReadInput = { all?: boolean; ids?: string[] };

/** 标记本人反馈回复为已读；越权 id 不会命中任何记录 */
export async function markFeedbackRepliesRead(
  userId: string,
  input: MarkFeedbackRepliesReadInput,
): Promise<number> {
  const db = getAppDb();
  if (input.all) {
    const result = (await db.execute(
      "UPDATE feedback SET reply_read = 1 WHERE user_id = ? AND status = 'replied' AND reply_read = 0",
      [userId],
    ));
    return result.affectedRows;
  }
  const ids = [...new Set((input.ids ?? []).filter((id) => typeof id === "string" && id.length > 0))]
    .slice(0, MAX_MARK_READ_IDS);
  if (ids.length === 0) return 0;
  const placeholders = ids.map(() => "?").join(", ");
  const result = (await db.execute(
    `UPDATE feedback SET reply_read = 1
     WHERE user_id = ? AND status = 'replied' AND reply_read = 0 AND id IN (${placeholders})`,
    [userId, ...ids],
  ));
  return result.affectedRows;
}

/** 冷启动下发：只统计当前登录用户已回复未读的记录 */
export async function listUnreadFeedbackReplies(
  userId: string | null,
  limit: number,
): Promise<UnreadFeedbackReplies> {
  if (!userId) return { total: 0, limit, items: [] };
  const db = getAppDb();
  const totalRow = (await db.queryOne(
    "SELECT COUNT(*) AS total FROM feedback WHERE user_id = ? AND status = 'replied' AND reply_read = 0",
    [userId],
  )) as { total: number };
  const total = Number(totalRow.total) || 0;
  if (total === 0) return { total: 0, limit, items: [] };
  const rows = (await db.query(
    `SELECT id, feedback_type, reply_content, replied_at
     FROM feedback
     WHERE user_id = ? AND status = 'replied' AND reply_read = 0
     ORDER BY replied_at DESC, id DESC
     LIMIT ?`,
    [userId, limit],
  )) as Array<{ id: string; feedback_type: FeedbackType; reply_content: string | null; replied_at: string | null }>;
  return {
    total,
    limit,
    items: rows.map((row) => ({
      id: row.id,
      feedbackType: row.feedback_type,
      replyPreview: replyPreview(row.reply_content),
      repliedAt: row.replied_at ?? "",
    })),
  };
}
