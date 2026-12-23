import { randomBytes, randomUUID } from "node:crypto";
import { getAppDb } from "../../db/appDb";
import type { DbTransaction } from "../../db/core/types";
import {
  addFileReference,
  createFileRecord,
  readFileRecordById,
  updateFileReferences,
} from "../../db/files/fileRecordStore";
import { insertStorageUpload, readStorageUpload, registerStorageUpload, type StorageUploadRow } from "../../db/storageUploadStore";
import * as store from "../../db/lyricFontStore";
import type { LyricFontRow } from "../../db/lyricFontStore";
import { createStorageUpload, r2UploadChecksum, r2UploadContext, uploadMimeType, verifyStorageUpload } from "../storage/storageUploads";
import { headR2ObjectWithChecksum, readR2ObjectPrefix } from "../storage/r2Storage";
import {
  isPublicStorageObject,
  putStorageBuffer,
  storageProvider,
  storageReadUrl,
  storageTarget,
} from "../storage/objectStorage";
import type { StorageObject, StorageStat } from "../storage/types";
import {
  MAX_LYRIC_FONT_BYTES,
  mimeTypeForFontFormat,
  safeFontId,
  validateFontBuffer,
  validateFontHeader,
  type LyricFontFormat,
  type LyricFontVariant,
} from "./fontFileValidation";

import { LyricFontServiceError } from "./lyricFontServiceError";
import { saveFontSubmission, type FontSaveCommit } from "./lyricFontSubmissions";

const FONT_HEADER_BYTES = 4;
const R2_FONT_CHECK_TIMEOUT_MS = 12_000;
const fontUploadContext = (variant: LyricFontVariant) => `lyric-font-r2-${variant}`;

function assert(ok: unknown, message: string, status = 400): asserts ok {
  if (!ok) throw new LyricFontServiceError(message, status);
}

function asObject(raw: unknown): Record<string, unknown> {
  assert(raw && typeof raw === "object" && !Array.isArray(raw), "请求格式非法");
  return raw as Record<string, unknown>;
}

function int(raw: unknown, fallback: number, min = 0, max = 1000000): number {
  if (raw === undefined || raw === null || raw === "") return fallback;
  assert(typeof raw === "number" && Number.isSafeInteger(raw) && raw >= min && raw <= max, "排序值非法");
  return raw;
}

function optText(raw: unknown, maxLen: number, label: string, fallback = ""): string {
  if (raw === undefined || raw === null) return fallback;
  assert(typeof raw === "string", `${label}格式非法`);
  const trimmed = raw.trim();
  assert(trimmed.length <= maxLen, `${label}长度不能超过 ${maxLen} 字`);
  return trimmed;
}

function reqText(raw: unknown, maxLen: number, label: string): string {
  const val = optText(raw, maxLen, label);
  assert(val.length > 0, `请填写${label}`);
  return val;
}

function parseVariant(raw: unknown): LyricFontVariant {
  assert(raw === "regular" || raw === "bold", "字重类型仅支持 regular 或 bold");
  return raw;
}

function formatPreviewUrl(prefix: string, row: LyricFontRow, variant: LyricFontVariant): string | null {
  const fileId = variant === "bold" ? row.bold_file_id : row.regular_file_id;
  const sha = variant === "bold" ? row.bold_sha256 : row.regular_sha256;
  if (!fileId) return null;
  const version = sha ? sha.slice(0, 12) : String(row.updated_at);
  return `${prefix}/${encodeURIComponent(row.id)}/files/${variant}?v=${version}`;
}

export async function prepareFontUpload(raw: unknown, owner: string) {
  const b = asObject(raw);
  const variant = parseVariant(b.variant ?? "regular");
  const fileName = reqText(b.fileName, 255, "文件名");
  const lower = fileName.toLowerCase();
  const ext: LyricFontFormat | null = lower.endsWith(".otf") ? "otf" : lower.endsWith(".ttf") ? "ttf" : null;
  assert(ext !== null, "仅支持上传 .ttf 或 .otf 字体文件");
  assert(
    typeof b.fileSize === "number" && Number.isSafeInteger(b.fileSize) && b.fileSize >= FONT_HEADER_BYTES && b.fileSize <= MAX_LYRIC_FONT_BYTES,
    "字体文件大小须在 4 字节至 25 MiB 之间"
  );
  const provider = storageProvider("small");
  const sha256 = provider === "r2" ? b.sha256 : undefined;
  if (provider === "r2") assert(typeof sha256 === "string" && /^[a-f0-9]{64}$/.test(sha256), "缺少有效字体摘要，请刷新后台后重新选择文件");
  const keyDir = provider === "r2" ? "objects" : "staging";
  return createStorageUpload({
    owner,
    context: provider === "r2" ? fontUploadContext(variant) : "lyric-font-staging",
    object: {
      ...storageTarget(provider, "private"),
      objectKey: `pisamusic/lyric-fonts/${keyDir}/${variant}-${randomUUID()}.${ext}`,
    },
    fileSize: b.fileSize,
    mimeType: mimeTypeForFontFormat(ext),
    multipart: false,
    sha256: typeof sha256 === "string" ? sha256 : undefined,
  });
}

async function readExact(object: StorageObject, expected: number): Promise<Buffer> {
  assert(expected > 0 && expected <= MAX_LYRIC_FONT_BYTES, "字体文件大小超限");
  const url = await storageReadUrl(object, 120, true);
  const response = await fetch(url, {
    redirect: "error",
    signal: AbortSignal.timeout(45000),
    headers: { "Accept-Encoding": "identity" },
  });
  assert(response.ok && response.body, "无法读取已上传的字体文件", 502);
  const result = Buffer.alloc(expected);
  let n = 0;
  const reader = response.body.getReader();
  try {
    for (;;) {
      const { done, value } = await reader.read();
      if (done) break;
      assert(n + value.length <= expected, "字体对象实际大小不一致");
      result.set(value, n);
      n += value.length;
    }
  } finally {
    await reader.cancel().catch(() => undefined);
  }
  assert(n === expected, "字体对象实际大小不一致");
  return result;
}

type PersistedFontAsset = {
  object: StorageObject;
  stat: StorageStat;
  format: LyricFontFormat;
  mimeType: string;
  sha256: string;
  sizeBytes: number;
  upload?: Pick<StorageUploadRow, "id" | "owner" | "context_key">;
};

async function verifyDirectR2Font(row: StorageUploadRow, variant: LyricFontVariant): Promise<PersistedFontAsset> {
  const sha256 = r2UploadChecksum(row.context_key);
  assert(sha256 && row.context_key === r2UploadContext(fontUploadContext(variant), sha256), "字体上传会话与字重不匹配或需要重新选择文件");
  assert(row.state === "open" && !row.upload_id, "字体上传会话已使用或不可用", 409);
  const object: StorageObject = { provider: "r2", bucket: row.bucket, objectKey: row.object_key };
  assert(!isPublicStorageObject(object), "字体文件必须上传到私有桶");
  const sizeBytes = Number(row.file_size);
  assert(Number.isSafeInteger(sizeBytes) && sizeBytes >= FONT_HEADER_BYTES && sizeBytes <= MAX_LYRIC_FONT_BYTES, "字体文件大小超限");
  const signal = AbortSignal.timeout(R2_FONT_CHECK_TIMEOUT_MS);
  const head = await headR2ObjectWithChecksum(object, signal);
  assert(head.ContentLength === sizeBytes, "字体对象实际大小与声明不一致");
  assert(uploadMimeType(head.ContentType ?? "") === row.mime_type, "字体对象类型与声明不一致");
  assert(head.ChecksumSHA256 === Buffer.from(sha256, "hex").toString("base64"), "R2 字体摘要与上传声明不一致");
  assert(head.ETag, "R2 对象元信息不完整", 502);
  const bytes = await readR2ObjectPrefix(object, head.ETag, sizeBytes, FONT_HEADER_BYTES, signal);
  const format = validateFontHeader(bytes, object.objectKey);
  return {
    object, format, sha256, sizeBytes, mimeType: mimeTypeForFontFormat(format), upload: row,
    stat: { bucket: row.bucket, key: row.object_key, hash: head.ETag.replace(/^"|"$/g, ""), mimeType: row.mime_type, fileSize: sizeBytes },
  };
}

async function persistFontFromSession(
  sessionId: string,
  owner: string,
  fontId: string,
  variant: LyricFontVariant
): Promise<PersistedFontAsset> {
  const row = await readStorageUpload(sessionId);
  assert(row && row.owner === owner && Number(row.expires_at) > Date.now(), "字体上传会话不存在或已过期");
  if (row.provider === "r2") return verifyDirectR2Font(row, variant);
  const { object, stat } = await verifyStorageUpload(sessionId, owner, "lyric-font-staging");
  assert(!isPublicStorageObject(object), "字体文件必须上传到私有桶");
  const bytes = await readExact(object, stat.fileSize);
  const validated = validateFontBuffer(bytes, object.objectKey.split("/").pop());
  const finalObject: StorageObject = {
    ...storageTarget(object.provider, "private"),
    objectKey: `pisamusic/lyric-fonts/final/${fontId}/${variant}/${randomUUID()}.${validated.format}`,
  };
  const now = Date.now();
  await insertStorageUpload({
    id: randomUUID(),
    owner: "server:" + owner,
    context_key: "lyric-font-final",
    provider: finalObject.provider,
    bucket: finalObject.bucket,
    object_key: finalObject.objectKey,
    mime_type: validated.mimeType,
    file_size: bytes.length,
    upload_id: null,
    part_size: 0,
    state: "open",
    expires_at: now + 86400000,
    ticket_expires_at: 0,
    lease_until: 0,
    hash: null,
    object_mime: null,
  });
  const storedStat = await putStorageBuffer(finalObject, validated.mimeType, bytes);
  assert(storedStat.fileSize === bytes.length, "最终字体对象大小不一致", 502);
  return {
    object: finalObject,
    stat: storedStat,
    format: validated.format,
    mimeType: validated.mimeType,
    sha256: validated.sha256,
    sizeBytes: validated.sizeBytes,
  };
}

async function registerFontFile(
  tx: DbTransaction,
  asset: PersistedFontAsset,
  fontId: string,
  variant: LyricFontVariant
): Promise<string> {
  const upload = asset.upload;
  if (upload) {
    const claimed = await registerStorageUpload(tx, upload.id, upload.owner, upload.context_key, Date.now());
    assert(claimed.affectedRows === 1, "字体上传会话已使用或不可用", 409);
  }
  const file = await createFileRecord(
    {
      id: randomUUID(),
      usageType: "lyric-font",
      platform: "all",
      version: asset.sha256.slice(0, 12),
      assetType: `lyric-font-${variant}`,
      ...asset.object,
      hash: asset.stat.hash,
      fileName: `${fontId}-${variant}.${asset.format}`,
      mimeType: asset.mimeType,
      fileSize: asset.stat.fileSize,
    },
    tx
  );
  await addFileReference(tx, file.id, { type: "lyric-font", id: fontId });
  return file.id;
}

function detachFontRef(tx: DbTransaction, fileId: string, fontId: string) {
  if (!fileId) return Promise.resolve();
  return updateFileReferences(tx, fileId, (refs) => refs.filter((ref) => !(ref.type === "lyric-font" && ref.id === fontId)));
}

export function createFont(raw: unknown, owner: string) {
  const b = asObject(raw);
  return saveFontSubmission(b, owner, "create", commit => createFontRecord(b, owner, commit));
}

async function createFontRecord(b: Record<string, unknown>, owner: string, commit: FontSaveCommit) {
  const id = b.id === undefined || b.id === null || b.id === ""
    ? `font-${randomBytes(4).toString("hex")}`
    : b.id;
  assert(safeFontId(id), "字体 ID 仅支持 2-48 位小写字母、数字、下划线或连字符，且须以字母或数字开头");
  const name = reqText(b.name, 100, "字体名称");
  const author = optText(b.author, 100, "作者");
  const license = optText(b.license, 100, "授权协议");
  const description = optText(b.description, 300, "简介");
  const previewText = optText(b.previewText, 200, "预览歌词文案");
  const sortOrder = int(b.sortOrder, 0);
  const enabled = b.enabled === undefined ? true : Boolean(b.enabled);
  const regularSessionId = reqText(b.regularSessionId, 64, "常规体上传会话");
  const boldSessionId = optText(b.boldSessionId, 64, "粗体上传会话");

  assert(!(await store.fontRow(id)), "字体 ID 已存在", 409);

  const regularAsset = await persistFontFromSession(regularSessionId, owner, id, "regular");
  const boldAsset = boldSessionId ? await persistFontFromSession(boldSessionId, owner, id, "bold") : null;

  return commit(async tx => {
    assert(!(await store.fontRow(id, tx, true)), "字体 ID 已存在", 409);
    const regularFileId = await registerFontFile(tx, regularAsset, id, "regular");
    const boldFileId = boldAsset ? await registerFontFile(tx, boldAsset, id, "bold") : "";
    const result = await store.insertFont(tx, {
      id,
      name,
      author,
      license,
      description,
      preview_text: previewText,
      regular_file_id: regularFileId,
      regular_sha256: regularAsset.sha256,
      regular_size_bytes: regularAsset.sizeBytes,
      regular_format: regularAsset.format,
      bold_file_id: boldFileId,
      bold_sha256: boldAsset?.sha256 ?? "",
      bold_size_bytes: boldAsset?.sizeBytes ?? 0,
      bold_format: boldAsset?.format ?? "",
      enabled: enabled ? 1 : 0,
      sort_order: sortOrder,
    });
    assert(result, "字体记录保存失败", 500);
    return result;
  });
}

export function updateFont(rawId: unknown, raw: unknown, owner: string) {
  assert(safeFontId(rawId), "字体 ID 非法");
  const b = asObject(raw);
  return saveFontSubmission(b, owner, "update:" + rawId, commit => updateFontRecord(rawId, b, owner, commit));
}

async function updateFontRecord(rawId: string, b: Record<string, unknown>, owner: string, commit: FontSaveCommit) {
  const current = await store.fontRow(rawId);
  assert(current, "字体不存在", 404);

  const regularSessionId = optText(b.regularSessionId, 64, "常规体上传会话");
  const boldSessionId = optText(b.boldSessionId, 64, "粗体上传会话");
  const clearBold = b.clearBold === true;

  const newRegular = regularSessionId ? await persistFontFromSession(regularSessionId, owner, rawId, "regular") : null;
  const newBold = boldSessionId ? await persistFontFromSession(boldSessionId, owner, rawId, "bold") : null;

  return commit(async tx => {
    const locked = await store.fontRow(rawId, tx, true);
    assert(locked, "字体不存在", 404);

    let regularFileId = locked.regular_file_id;
    let regularSha = locked.regular_sha256;
    let regularSize = Number(locked.regular_size_bytes);
    let regularFormat = locked.regular_format;
    if (newRegular) {
      await detachFontRef(tx, locked.regular_file_id, rawId);
      regularFileId = await registerFontFile(tx, newRegular, rawId, "regular");
      regularSha = newRegular.sha256;
      regularSize = newRegular.sizeBytes;
      regularFormat = newRegular.format;
    }

    let boldFileId = locked.bold_file_id;
    let boldSha = locked.bold_sha256;
    let boldSize = Number(locked.bold_size_bytes);
    let boldFormat = locked.bold_format;
    if (newBold) {
      await detachFontRef(tx, locked.bold_file_id, rawId);
      boldFileId = await registerFontFile(tx, newBold, rawId, "bold");
      boldSha = newBold.sha256;
      boldSize = newBold.sizeBytes;
      boldFormat = newBold.format;
    } else if (clearBold && locked.bold_file_id) {
      await detachFontRef(tx, locked.bold_file_id, rawId);
      boldFileId = "";
      boldSha = "";
      boldSize = 0;
      boldFormat = "";
    }

    const result = await store.updateFont(tx, {
      id: rawId,
      name: b.name !== undefined ? reqText(b.name, 100, "字体名称") : locked.name,
      author: b.author !== undefined ? optText(b.author, 100, "作者") : locked.author,
      license: b.license !== undefined ? optText(b.license, 100, "授权协议") : locked.license,
      description: b.description !== undefined ? optText(b.description, 300, "简介") : locked.description,
      preview_text: b.previewText !== undefined ? optText(b.previewText, 200, "预览歌词文案") : locked.preview_text,
      regular_file_id: regularFileId,
      regular_sha256: regularSha,
      regular_size_bytes: regularSize,
      regular_format: regularFormat,
      bold_file_id: boldFileId,
      bold_sha256: boldSha,
      bold_size_bytes: boldSize,
      bold_format: boldFormat,
      enabled: b.enabled !== undefined ? (Boolean(b.enabled) ? 1 : 0) : Number(locked.enabled),
      sort_order: b.sortOrder !== undefined ? int(b.sortOrder, Number(locked.sort_order)) : Number(locked.sort_order),
    });
    assert(result, "字体记录保存失败", 500);
    return result;
  });
}

export async function publishFont(rawId: unknown, raw: unknown) {
  assert(safeFontId(rawId), "字体 ID 非法");
  const b = asObject(raw);
  assert(typeof b.enabled === "boolean", "启用状态非法");
  const enabled = b.enabled;
  return getAppDb().transaction(async (tx) => {
    assert(await store.fontRow(rawId, tx, true), "字体不存在", 404);
    return store.setFontEnabled(tx, rawId, enabled);
  });
}

export async function deleteFont(rawId: unknown) {
  assert(safeFontId(rawId), "字体 ID 非法");
  return getAppDb().transaction(async (tx) => {
    const row = await store.fontRow(rawId, tx, true);
    assert(row, "字体不存在", 404);
    await detachFontRef(tx, row.regular_file_id, rawId);
    await detachFontRef(tx, row.bold_file_id, rawId);
    await store.deleteFontRow(tx, rawId);
    return { deleted: true };
  });
}

export async function listAdminFonts(query: Record<string, unknown>) {
  const page = await store.adminFonts(query);
  return {
    ...page,
    list: page.list.map((row) => ({
      ...row,
      regular_size_bytes: Number(row.regular_size_bytes),
      bold_size_bytes: Number(row.bold_size_bytes),
      enabled: Number(row.enabled),
      sort_order: Number(row.sort_order),
      created_at: Number(row.created_at),
      updated_at: Number(row.updated_at),
      regularPreviewUrl: formatPreviewUrl("/api/admin/lyric-fonts", row, "regular"),
      boldPreviewUrl: formatPreviewUrl("/api/admin/lyric-fonts", row, "bold"),
    })),
  };
}

export async function publicCatalog(query: Record<string, unknown>) {
  const page = await store.publishedFonts(query);
  const list = page.list.map((row) => ({
    id: row.id,
    name: row.name,
    author: row.author,
    license: row.license,
    description: row.description,
    previewText: row.preview_text,
    sortOrder: Number(row.sort_order),
    updatedAt: Number(row.updated_at),
    regular: {
      url: formatPreviewUrl("/api/client/lyric-fonts", row, "regular"),
      sha256: row.regular_sha256,
      sizeBytes: Number(row.regular_size_bytes),
      format: row.regular_format,
    },
    bold: row.bold_file_id
      ? {
          url: formatPreviewUrl("/api/client/lyric-fonts", row, "bold"),
          sha256: row.bold_sha256,
          sizeBytes: Number(row.bold_size_bytes),
          format: row.bold_format,
        }
      : null,
  }));
  return { ...page, list };
}

export async function fontDownloadUrl(rawId: unknown, rawVariant: unknown, requireEnabled: boolean): Promise<string> {
  assert(safeFontId(rawId), "字体 ID 非法", 404);
  const variant = parseVariant(rawVariant);
  const row = await store.fontRow(rawId);
  assert(row, "字体不存在或已删除", 404);
  if (requireEnabled) {
    assert(Number(row.enabled) === 1, "字体已下架", 404);
  }
  const fileId = variant === "bold" ? row.bold_file_id : row.regular_file_id;
  assert(fileId, "该字重文件不存在", 404);
  const file = await readFileRecordById(fileId);
  assert(file && file.status === "uploaded" && !isPublicStorageObject(file), "字体文件不可用", 404);
  const url = await storageReadUrl(file, 60);
  const parsed = new URL(url);
  assert(parsed.protocol === "https:" || parsed.protocol === "http:", "字体下载地址配置非法", 502);
  return url;
}

/** 供管理后台同源带 JWT 预览字体，避免跨域与 302 丢头问题。 */
export async function adminFontStream(rawId: unknown, rawVariant: unknown) {
  assert(safeFontId(rawId), "字体 ID 非法", 404);
  const variant = parseVariant(rawVariant);
  const row = await store.fontRow(rawId);
  assert(row, "字体不存在或已删除", 404);
  const fileId = variant === "bold" ? row.bold_file_id : row.regular_file_id;
  assert(fileId, "该字重文件不存在", 404);
  const file = await readFileRecordById(fileId);
  assert(file && file.status === "uploaded" && !isPublicStorageObject(file), "字体文件不可用", 404);
  const url = await storageReadUrl(file, 60);
  const response = await fetch(url, {
    redirect: "error",
    signal: AbortSignal.timeout(45000),
    headers: { "Accept-Encoding": "identity" },
  });
  assert(response.ok, "无法读取字体预览文件", 502);
  const arrayBuffer = await response.arrayBuffer();
  return {
    mimeType: file.mimeType || "font/ttf",
    fileName: file.fileName || `${rawId}-${variant}.ttf`,
    buffer: Buffer.from(arrayBuffer),
  };
}
