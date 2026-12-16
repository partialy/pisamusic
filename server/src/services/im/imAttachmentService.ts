import { randomUUID } from "node:crypto";
import { imageSize } from "image-size";
import type { DbClient, DbTransaction } from "../../db/core/types";
import { getAppDb } from "../../db/appDb";
import { createFileRecord, readFileRecordById } from "../../db/files/fileRecordStore";
import { readConversationById, readConversationMembers } from "../../db/imStore";
import { readStorageUpload } from "../../db/storageUploadStore";
import { isAccountBanned } from "../userAccountPolicy";
import { publicStorageUrl, storageProvider, storageTarget } from "../storage/objectStorage";
import { R2_MULTIPART_THRESHOLD } from "../storage/r2Storage";
import { createStorageUpload, uploadMimeType, verifyStorageUpload, type StorageUploadTicket } from "../storage/storageUploads";
import type { StorageObject } from "../storage/types";
import {
  AuthorConversationPolicy,
  assertImEnabledAndAuthorAvailable,
} from "./imAccessService";
import {
  readImSettings,
  readUserActiveMute,
} from "./imConfigService";
import { assertAdminConversationScope } from "./imConversationService";
import { readImUserById } from "./imProfileService";
import {
  ImError,
  type ImAttachmentFilterMode,
  type ImFileMessagePayload,
  type ImImageMessagePayload,
  type ImSettingsRecord,
} from "./imTypes";

const UUID_RE = /^[a-f0-9-]{36}$/i;
const EXT_RE = /^[a-z0-9]{1,16}$/;
const MAX_FILTER_TYPES = 200;
const IMAGE_PREFIX = "pisamusic/im-attachments/images/";
const FILE_PREFIX = "pisamusic/im-attachments/files/";

const MIME_TO_EXT: Record<string, string> = {
  "image/jpeg": "jpg",
  "image/jpg": "jpg",
  "image/png": "png",
  "image/webp": "webp",
  "image/gif": "gif",
  "image/bmp": "bmp",
  "image/avif": "avif",
  "image/heic": "heic",
  "image/heif": "heif",
  "image/svg+xml": "svg",
  "application/pdf": "pdf",
  "application/zip": "zip",
  "application/x-zip-compressed": "zip",
  "application/x-rar-compressed": "rar",
  "application/vnd.rar": "rar",
  "application/x-7z-compressed": "7z",
  "application/gzip": "gz",
  "application/x-tar": "tar",
  "text/plain": "txt",
  "text/markdown": "md",
  "text/csv": "csv",
  "application/json": "json",
  "application/msword": "doc",
  "application/vnd.openxmlformats-officedocument.wordprocessingml.document": "docx",
  "application/vnd.ms-excel": "xls",
  "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet": "xlsx",
  "application/vnd.ms-powerpoint": "ppt",
  "application/vnd.openxmlformats-officedocument.presentationml.presentation": "pptx",
  "audio/mpeg": "mp3",
  "audio/flac": "flac",
  "audio/wav": "wav",
  "audio/mp4": "m4a",
  "audio/ogg": "ogg",
  "video/mp4": "mp4",
  "video/quicktime": "mov",
  "video/x-matroska": "mkv",
  "application/vnd.android.package-archive": "apk",
};

const EXT_TO_IMAGE_MIME: Record<string, string> = {
  jpg: "image/jpeg",
  jpeg: "image/jpeg",
  png: "image/png",
  webp: "image/webp",
  gif: "image/gif",
  bmp: "image/bmp",
  avif: "image/avif",
  heic: "image/heic",
  heif: "image/heif",
  svg: "image/svg+xml",
};

const KNOWN_IMAGE_EXTS = new Set(Object.keys(EXT_TO_IMAGE_MIME));

export type ImAttachmentKind = "image" | "file";

export function normalizeAttachmentExtension(raw: string): string {
  const cleaned = raw.trim().replace(/^\.+/, "").toLowerCase();
  if (!cleaned || !EXT_RE.test(cleaned)) return "";
  return cleaned;
}

export function normalizeAttachmentFilterTypes(raw: unknown): string[] {
  if (raw === undefined || raw === null) return [];
  if (!Array.isArray(raw)) {
    throw new ImError("IM_INVALID_PARAM", "文件类型名单必须为字符串数组", 400);
  }
  const seen = new Set<string>();
  const list: string[] = [];
  for (const item of raw) {
    if (typeof item !== "string") {
      throw new ImError("IM_INVALID_PARAM", "文件类型项必须为字符串", 400);
    }
    const trimmed = item.trim();
    if (!trimmed) continue;
    const ext = normalizeAttachmentExtension(trimmed);
    if (!ext) {
      throw new ImError("IM_INVALID_PARAM", `文件扩展名格式无效：${trimmed}`, 400);
    }
    if (!seen.has(ext)) {
      seen.add(ext);
      list.push(ext);
      if (list.length > MAX_FILTER_TYPES) {
        throw new ImError("IM_INVALID_PARAM", `文件类型数量不能超过 ${MAX_FILTER_TYPES} 项`, 400);
      }
    }
  }
  return list;
}

export function parseAttachmentFilterTypesJson(raw: string | null | undefined): string[] {
  if (!raw || !raw.trim()) return [];
  try {
    const parsed = JSON.parse(raw);
    if (!Array.isArray(parsed)) return [];
    const seen = new Set<string>();
    const result: string[] = [];
    for (const item of parsed) {
      if (typeof item !== "string") continue;
      const ext = normalizeAttachmentExtension(item);
      if (ext && !seen.has(ext)) {
        seen.add(ext);
        result.push(ext);
      }
    }
    return result;
  } catch {
    return [];
  }
}

export function extractAttachmentExtension(fileName: string, mimeType?: string): string {
  const base = fileName.trim().split(/[\\/]/).pop() ?? "";
  const dot = base.lastIndexOf(".");
  if (dot > 0 && dot < base.length - 1) {
    const fromName = normalizeAttachmentExtension(base.slice(dot + 1));
    if (fromName) return fromName;
  }
  const normalizedMime = (mimeType ?? "").trim().toLowerCase().split(";")[0]?.trim() ?? "";
  if (normalizedMime && MIME_TO_EXT[normalizedMime]) {
    return MIME_TO_EXT[normalizedMime];
  }
  return "";
}

function extensionAliases(ext: string): string[] {
  if (ext === "jpg" || ext === "jpeg") return ["jpg", "jpeg"];
  if (ext === "tif" || ext === "tiff") return ["tif", "tiff"];
  return ext ? [ext] : [];
}

/**
 * 判断扩展名在当前黑白名单模式下是否允许发送：
 * - whitelist：为空时全部禁止；非空时仅命中白名单允许
 * - blacklist：为空时全部允许；非空时命中黑名单禁止
 */
export function isAttachmentExtensionAllowed(
  ext: string,
  mode: ImAttachmentFilterMode,
  filterTypes: readonly string[],
): boolean {
  const normalizedSet = new Set<string>();
  for (const item of filterTypes) {
    const n = normalizeAttachmentExtension(item);
    if (n) {
      for (const alias of extensionAliases(n)) normalizedSet.add(alias);
    }
  }
  const candidate = normalizeAttachmentExtension(ext);
  const matched = candidate ? extensionAliases(candidate).some((a) => normalizedSet.has(a)) : false;

  if (mode === "whitelist") {
    if (normalizedSet.size === 0) return false;
    return matched;
  }
  // blacklist
  if (normalizedSet.size === 0) return true;
  return !matched;
}

export function formatBytesReadable(bytes: number): string {
  if (bytes >= 1024 * 1024 * 1024) {
    const gb = bytes / (1024 * 1024 * 1024);
    return Number.isInteger(gb) ? `${gb}GB` : `${gb.toFixed(1)}GB`;
  }
  if (bytes >= 1024 * 1024) {
    const mb = bytes / (1024 * 1024);
    return Number.isInteger(mb) ? `${mb}MB` : `${mb.toFixed(1)}MB`;
  }
  if (bytes >= 1024) {
    return `${Math.round(bytes / 1024)}KB`;
  }
  return `${bytes}B`;
}

export function assertAttachmentPolicyAllowed(
  kind: ImAttachmentKind,
  ext: string,
  fileSize: number,
  settings: Pick<
    ImSettingsRecord,
    "imageMaxSizeBytes" | "fileMaxSizeBytes" | "attachmentFilterMode" | "attachmentFilterTypes"
  >,
): void {
  if (!Number.isSafeInteger(fileSize) || fileSize <= 0) {
    throw new ImError("IM_INVALID_PARAM", "文件大小无效", 400);
  }
  const limit = kind === "image" ? settings.imageMaxSizeBytes : settings.fileMaxSizeBytes;
  if (fileSize > limit) {
    const label = kind === "image" ? "图片" : "文件";
    throw new ImError("IM_INVALID_PARAM", `${label}大小不能超过 ${formatBytesReadable(limit)}`, 400);
  }
  if (kind === "image" && (!ext || !KNOWN_IMAGE_EXTS.has(ext))) {
    throw new ImError("IM_INVALID_PARAM", "仅支持发送常见图片格式（JPG/PNG/WebP/GIF 等）", 400);
  }
  if (!isAttachmentExtensionAllowed(ext, settings.attachmentFilterMode, settings.attachmentFilterTypes)) {
    if (settings.attachmentFilterMode === "whitelist" && settings.attachmentFilterTypes.length === 0) {
      throw new ImError("IM_FORBIDDEN", "管理员当前启用了白名单且未配置允许的类型，暂不可发送图片或文件", 403);
    }
    const extLabel = ext ? `.${ext}` : "无扩展名文件";
    throw new ImError("IM_FORBIDDEN", `当前配置不允许发送 ${extLabel} 类型`, 403);
  }
}

function sanitizeFileName(raw: unknown, fallback: string): string {
  const s = typeof raw === "string" ? raw.trim().split(/[\\/]/).pop() ?? "" : "";
  const cleaned = s.replace(/[\u0000-\u001f\u007f]/g, "").trim();
  return (cleaned || fallback).slice(0, 180);
}

function currentYearMonth(): string {
  const d = new Date();
  const y = d.getFullYear();
  const m = String(d.getMonth() + 1).padStart(2, "0");
  return `${y}${m}`;
}

function attachmentContext(conversationId: string, kind: ImAttachmentKind): string {
  return `im-attachment:${conversationId}:${kind}`;
}

function normalizePositiveInt(raw: unknown): number | undefined {
  const n = Number(raw);
  if (Number.isFinite(n) && n > 0 && n <= 32768) return Math.round(n);
  return undefined;
}

async function assertCanUploadToConversation(
  params: {
    actorUserId: string;
    conversationId: string;
    isAdmin: boolean;
  },
  db: DbTransaction,
): Promise<ImSettingsRecord> {
  if (params.isAdmin) {
    const scoped = await assertAdminConversationScope(params.conversationId, db);
    await assertImEnabledAndAuthorAvailable(scoped.settings, db);
    return scoped.settings;
  }

  const settings = await readImSettings(db);
  await assertImEnabledAndAuthorAvailable(settings, db);
  const conv = await readConversationById(params.conversationId, db);
  if (!conv) {
    throw new ImError("IM_NOT_FOUND", "会话不存在", 404);
  }
  const members = await readConversationMembers(conv.id, db);
  const isMember = members.some((m) => m.user_id === params.actorUserId);
  AuthorConversationPolicy.assertCanSend(
    params.actorUserId,
    {
      id: conv.id,
      type: conv.type,
      authorEpoch: conv.author_epoch,
      ownerUserId: conv.owner_user_id,
      authorUserId: conv.author_user_id,
    },
    isMember,
    settings,
  );
  const user = await readImUserById(params.actorUserId, db);
  if (!user || isAccountBanned(user)) {
    throw new ImError("IM_UNAUTHORIZED", "当前账号不可用或已被封禁", 403);
  }
  if (conv.owner_user_id === params.actorUserId) {
    const mute = await readUserActiveMute(params.actorUserId, Date.now(), db);
    if (mute.muted) {
      const reasonSuffix = mute.reason ? `（原因：${mute.reason}）` : "";
      throw new ImError("IM_MUTED", `您当前已被限制发送消息${reasonSuffix}`, 403, {
        mutedUntil: mute.mutedUntil,
        forever: mute.forever,
        reason: mute.reason,
      });
    }
  }
  return settings;
}

export interface CreateImAttachmentTokenInput {
  owner: string;
  actorUserId: string;
  conversationId: string;
  kind: unknown;
  fileName: unknown;
  fileSize: unknown;
  mimeType?: unknown;
  isAdmin?: boolean;
}

export interface ImAttachmentTokenResult {
  ticket: StorageUploadTicket;
  kind: ImAttachmentKind;
  fileName: string;
  ext: string;
  mimeType: string;
}

export async function createImAttachmentUploadToken(
  input: CreateImAttachmentTokenInput,
  db: DbClient = getAppDb(),
): Promise<ImAttachmentTokenResult> {
  const kind: ImAttachmentKind = input.kind === "image" ? "image" : input.kind === "file" ? "file" : (() => {
    throw new ImError("IM_INVALID_PARAM", "附件类型必须为 image 或 file", 400);
  })();
  const conversationId = String(input.conversationId ?? "").trim();
  if (!conversationId) {
    throw new ImError("IM_INVALID_PARAM", "缺少会话 ID", 400);
  }

  const settings = await assertCanUploadToConversation(
    { actorUserId: input.actorUserId, conversationId, isAdmin: Boolean(input.isAdmin) },
    db,
  );

  const fileName = sanitizeFileName(input.fileName, kind === "image" ? "image.webp" : "file");
  const fileSize = Number(input.fileSize);
  const rawMime = typeof input.mimeType === "string" ? input.mimeType : "";
  const ext = extractAttachmentExtension(fileName, rawMime);
  assertAttachmentPolicyAllowed(kind, ext, fileSize, settings);

  const mimeType = kind === "image"
    ? (EXT_TO_IMAGE_MIME[ext] ?? uploadMimeType(rawMime || "image/webp"))
    : uploadMimeType(rawMime || "application/octet-stream");

  const prefix = kind === "image" ? IMAGE_PREFIX : FILE_PREFIX;
  const suffix = ext ? `.${ext}` : "";
  const objectKey = `${prefix}${currentYearMonth()}/${randomUUID()}${suffix}`;
  const sizeClass = kind === "image" && fileSize < R2_MULTIPART_THRESHOLD ? "small" : "large";
  const target = storageTarget(storageProvider(sizeClass), "public");

  const ticket = await createStorageUpload({
    owner: input.owner,
    context: attachmentContext(conversationId, kind),
    object: { ...target, objectKey },
    fileSize,
    mimeType,
    multipart: true,
  });

  return { ticket, kind, fileName, ext, mimeType };
}

export interface CompleteImAttachmentInput {
  owner: string;
  actorUserId: string;
  conversationId: string;
  kind: unknown;
  sessionId: unknown;
  fileName?: unknown;
  width?: unknown;
  height?: unknown;
  isOriginal?: unknown;
  isAdmin?: boolean;
}

export interface CompletedImAttachmentDto {
  fileId: string;
  kind: ImAttachmentKind;
  url: string;
  fileName: string;
  ext: string;
  mimeType: string;
  fileSize: number;
  width?: number;
  height?: number;
  isOriginal?: boolean;
}

async function probePublicImageDimensions(object: StorageObject): Promise<{ width: number; height: number } | null> {
  try {
    const url = publicStorageUrl(object);
    if (!url.startsWith("https://")) return null;
    const res = await fetch(url, {
      headers: { Range: "bytes=0-131071" },
      redirect: "error",
      signal: AbortSignal.timeout(10_000),
    });
    if (!res.ok && res.status !== 206) return null;
    const buf = Buffer.from(await res.arrayBuffer());
    if (!buf.length) return null;
    const info = imageSize(buf);
    if (info.width && info.height) {
      return { width: info.width, height: info.height };
    }
    return null;
  } catch {
    return null;
  }
}

export async function completeImAttachmentUpload(
  input: CompleteImAttachmentInput,
  db: DbClient = getAppDb(),
): Promise<CompletedImAttachmentDto> {
  const kind: ImAttachmentKind = input.kind === "image" ? "image" : input.kind === "file" ? "file" : (() => {
    throw new ImError("IM_INVALID_PARAM", "附件类型必须为 image 或 file", 400);
  })();
  const conversationId = String(input.conversationId ?? "").trim();
  const sessionId = typeof input.sessionId === "string" ? input.sessionId.trim() : "";
  if (!conversationId || !UUID_RE.test(sessionId)) {
    throw new ImError("IM_INVALID_PARAM", "上传会话参数无效", 400);
  }

  const settings = await assertCanUploadToConversation(
    { actorUserId: input.actorUserId, conversationId, isAdmin: Boolean(input.isAdmin) },
    db,
  );

  const expectedAssetType = kind === "image" ? "im-image" : "im-file";
  const expectedPrefix = kind === "image" ? IMAGE_PREFIX : FILE_PREFIX;

  // 幂等支持：若已确认并登记过相同会话，直接返回
  const existing = await readFileRecordById(sessionId);
  if (
    existing &&
    existing.status === "uploaded" &&
    existing.usageType === "im-attachment" &&
    existing.assetType === expectedAssetType &&
    existing.objectKey.startsWith(expectedPrefix)
  ) {
    const snap = existing.ownerSnapshot ?? {};
    const ownerMatches = Boolean(input.isAdmin) || existing.ownerUserId === input.actorUserId;
    const convMatches = snap.conversationId === conversationId || existing.referencedBy.includes(conversationId);
    if (!ownerMatches || !convMatches) {
      throw new ImError("IM_FORBIDDEN", "上传文件不属于当前会话", 403);
    }
    const ext = typeof snap.ext === "string" ? snap.ext : extractAttachmentExtension(existing.fileName, existing.mimeType);
    const url = existing.downloadUrl || publicStorageUrl(existing);
    return {
      fileId: existing.id,
      kind,
      url,
      fileName: existing.fileName,
      ext,
      mimeType: existing.mimeType,
      fileSize: existing.fileSize,
      ...(typeof snap.width === "number" ? { width: snap.width } : {}),
      ...(typeof snap.height === "number" ? { height: snap.height } : {}),
      ...(typeof snap.isOriginal === "boolean" ? { isOriginal: snap.isOriginal } : {}),
    };
  }

  const context = attachmentContext(conversationId, kind);
  const session = await readStorageUpload(sessionId);
  if (!session || session.owner !== input.owner || session.context_key !== context || !session.object_key.startsWith(expectedPrefix)) {
    throw new ImError("IM_INVALID_PARAM", "上传会话不存在或不属于当前会话", 400);
  }

  const { object, stat } = await verifyStorageUpload(sessionId, input.owner, context);
  const fileName = sanitizeFileName(input.fileName, object.objectKey.split("/").at(-1) ?? (kind === "image" ? "image.webp" : "file"));
  const ext = extractAttachmentExtension(fileName, stat.mimeType) || extractAttachmentExtension(object.objectKey, stat.mimeType);
  assertAttachmentPolicyAllowed(kind, ext, stat.fileSize, settings);

  const publicUrl = publicStorageUrl(object);
  const parsedUrl = new URL(publicUrl);
  if (parsedUrl.protocol !== "https:" || parsedUrl.username || parsedUrl.password) {
    throw new ImError("IM_INVALID_PARAM", "请配置有效的 HTTPS 公共存储域名", 400);
  }

  let width = normalizePositiveInt(input.width);
  let height = normalizePositiveInt(input.height);
  const isOriginal = kind === "image" ? Boolean(input.isOriginal) : undefined;
  if (kind === "image" && (!width || !height)) {
    const probed = await probePublicImageDimensions(object);
    if (probed) {
      width = probed.width;
      height = probed.height;
    }
  }

  const file = await createFileRecord({
    ...object,
    id: sessionId,
    usageType: "im-attachment",
    ownerType: input.isAdmin ? "system" : "user",
    ownerUserId: input.actorUserId,
    ownerSnapshot: {
      conversationId,
      kind,
      ext,
      url: publicUrl,
      ...(width ? { width } : {}),
      ...(height ? { height } : {}),
      ...(isOriginal !== undefined ? { isOriginal } : {}),
    },
    platform: "",
    version: "",
    assetType: expectedAssetType,
    hash: stat.hash,
    fileName,
    mimeType: stat.mimeType,
    fileSize: stat.fileSize,
    downloadUrl: publicUrl,
  });

  return {
    fileId: file.id,
    kind,
    url: publicUrl,
    fileName: file.fileName,
    ext,
    mimeType: file.mimeType,
    fileSize: file.fileSize,
    ...(width ? { width } : {}),
    ...(height ? { height } : {}),
    ...(isOriginal !== undefined ? { isOriginal } : {}),
  };
}

/**
 * 在 sendImMessage 事务内将客户端传入的 fileId 解析并校验为权威结构化消息载荷（payload_json），
 * 同时生成兜底展示文案与会话列表摘要。
 */
export async function resolveAttachmentPayloadForMessageTx(
  tx: DbTransaction,
  params: {
    fileId: unknown;
    kind: ImAttachmentKind;
    actorUserId: string;
    conversationId: string;
    isAdmin: boolean;
    settings: ImSettingsRecord;
    overrideIsOriginal?: unknown;
  },
): Promise<{
  payload: ImImageMessagePayload | ImFileMessagePayload;
  content: string;
  preview: string;
}> {
  const fileId = typeof params.fileId === "string" ? params.fileId.trim() : "";
  if (!UUID_RE.test(fileId)) {
    throw new ImError("IM_INVALID_PARAM", "附件文件标识无效", 400);
  }
  const expectedAssetType = params.kind === "image" ? "im-image" : "im-file";
  const expectedPrefix = params.kind === "image" ? IMAGE_PREFIX : FILE_PREFIX;

  const row = await tx.queryOne<{
    id: string;
    usage_type: string;
    owner_type: string;
    owner_user_id: string | null;
    owner_snapshot_json: string;
    asset_type: string;
    provider: string;
    bucket: string;
    object_key: string;
    file_name: string;
    mime_type: string;
    file_size: number;
    download_url: string;
    status: string;
    referenced_by: string;
  }>(
    `SELECT id, usage_type, owner_type, owner_user_id, owner_snapshot_json, asset_type,
            provider, bucket, object_key, file_name, mime_type, file_size, download_url, status, referenced_by
     FROM file_records WHERE id = ?`,
    [fileId],
  );

  if (
    !row ||
    row.status !== "uploaded" ||
    row.usage_type !== "im-attachment" ||
    row.asset_type !== expectedAssetType ||
    !row.object_key.startsWith(expectedPrefix)
  ) {
    throw new ImError("IM_INVALID_PARAM", "附件不存在或尚未完成上传确认", 400);
  }

  let snapshot: Record<string, unknown> = {};
  try {
    snapshot = JSON.parse(row.owner_snapshot_json || "{}") as Record<string, unknown>;
  } catch {
    snapshot = {};
  }

  const ownerMatches = params.isAdmin || row.owner_user_id === params.actorUserId;
  const convMatches =
    snapshot.conversationId === params.conversationId ||
    String(row.referenced_by || "").includes(params.conversationId);
  if (!ownerMatches || !convMatches) {
    throw new ImError("IM_FORBIDDEN", "无权使用该附件发送消息", 403);
  }

  const fileSize = Number(row.file_size) || 0;
  const fileName = String(row.file_name || (params.kind === "image" ? "image.webp" : "file"));
  const mimeType = String(row.mime_type || "application/octet-stream");
  const ext = typeof snapshot.ext === "string" && snapshot.ext
    ? snapshot.ext
    : extractAttachmentExtension(fileName, mimeType);
  assertAttachmentPolicyAllowed(params.kind, ext, fileSize, params.settings);

  let url = String(row.download_url || "").trim();
  if (!url && typeof snapshot.url === "string") {
    url = snapshot.url.trim();
  }
  if (!url && row.object_key) {
    try {
      url = publicStorageUrl({
        provider: row.provider === "r2" ? "r2" : "qiniu",
        bucket: row.bucket,
        objectKey: row.object_key,
      });
    } catch {
      url = "";
    }
  }
  if (!url) {
    throw new ImError("IM_INVALID_PARAM", "附件访问地址缺失", 400);
  }

  if (params.kind === "image") {
    const width = normalizePositiveInt(snapshot.width);
    const height = normalizePositiveInt(snapshot.height);
    const isOriginal =
      params.overrideIsOriginal !== undefined
        ? Boolean(params.overrideIsOriginal)
        : Boolean(snapshot.isOriginal);
    const payload: ImImageMessagePayload = {
      kind: "image",
      fileId: row.id,
      url,
      fileName,
      ext,
      mimeType,
      fileSize,
      ...(width ? { width } : {}),
      ...(height ? { height } : {}),
      isOriginal,
    };
    return { payload, content: "[图片]", preview: "[图片]" };
  }

  const payload: ImFileMessagePayload = {
    kind: "file",
    fileId: row.id,
    url,
    fileName,
    ext,
    mimeType,
    fileSize,
  };
  const label = `[文件] ${fileName}`.slice(0, 120);
  return { payload, content: label, preview: label };
}
