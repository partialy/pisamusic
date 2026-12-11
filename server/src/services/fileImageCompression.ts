import { createHash, randomUUID } from "node:crypto";
import { getAppDb } from "../db/appDb";
import type { DbTransaction } from "../db/core/types";
import { findImageReference, isImageCompressionBackup, isStoredImage, replaceImageReference, switchCompressedImage, type ImageReference } from "../db/files/fileImageReferences";
import { hasActiveFileMigration, lockFileRecord } from "../db/files/fileMigrationStore";
import { readFileRecordByIdWithDb } from "../db/files/fileRecordStore";
import { readStorageUpload } from "../db/storageUploadStore";
import { lockSyncUser } from "../db/syncStore";
import { invalidateAppConfigCache } from "./appConfigCache";
import { getAccountAvatarMaxBytes } from "./qiniuReleaseFiles";
import { publicStorageUrl } from "./storage/objectStorage";
import { readImageInfo, readStoredImageBytes } from "./storage/publicImages";
import { createStorageUpload, verifyStorageUpload } from "./storage/storageUploads";

const outputMimeTypes = new Set(["image/jpeg", "image/webp"]);
const rasterMimeAliases = new Map([
  ["image/cur", "image/x-icon"], ["image/ico", "image/x-icon"], ["image/svg", "image/svg+xml"], ["image/j2c", "image/jp2"],
]);
const MAX_SOURCE_BYTES = 32 * 1024 * 1024;
const MAX_IMAGE_EDGE = 16384;

export class FileImageCompressionError extends Error {
  constructor(message: string, public readonly status = 409) { super(message); }
}

async function sourceImage(tx: DbTransaction, id: string) {
  const file = await readFileRecordByIdWithDb(tx, id);
  if (!file || file.status !== "uploaded") throw new FileImageCompressionError("图片文件不存在或不可用", 404);
  if (isImageCompressionBackup(file)) throw new FileImageCompressionError("原图是压缩备份，可直接删除", 422);
  if (!isStoredImage(file)) {
    throw new FileImageCompressionError("该文件不是可识别的图片", 422);
  }
  if (!Number.isSafeInteger(file.fileSize) || file.fileSize <= 0 || file.fileSize > MAX_SOURCE_BYTES) {
    throw new FileImageCompressionError("图片大小必须在 32 MiB 以内", 422);
  }
  const ref = await findImageReference(tx, file);
  if (await hasActiveFileMigration(tx, file.id)) throw new FileImageCompressionError("图片正在迁移，请在迁移结束后重试");
  const version = createHash("sha256").update(JSON.stringify(
    [file.id, file.provider, file.bucket, file.objectKey, file.hash, file.fileSize, file.mimeType, ref],
  )).digest("hex");
  const avatar = file.usageType === "account-avatar";
  const managedCover = file.usageType === "playlist-cover" || file.usageType === "cloud-music";
  const usageMaxBytes = avatar ? file.assetType === "default-avatar" ? 256 * 1024 : Math.min(300 * 1024, getAccountAvatarMaxBytes())
    : managedCover ? 500 * 1024 : MAX_SOURCE_BYTES;
  return { file, ref, version, maxBytes: Math.min(file.fileSize - 1, usageMaxBytes),
    maxEdge: avatar || managedCover ? 1024 : MAX_IMAGE_EDGE };
}

function inspectImage(bytes: Buffer) {
  let info: ReturnType<typeof readImageInfo>;
  try {
    info = readImageInfo(bytes);
  } catch {
    throw new FileImageCompressionError("无法识别图片内容", 422);
  }
  if (info.width > MAX_IMAGE_EDGE || info.height > MAX_IMAGE_EDGE || info.width * info.height > 32_000_000) {
    throw new FileImageCompressionError("图片尺寸超过处理上限", 422);
  }
  const mimeType = rasterMimeAliases.get(info.mimeType) ?? info.mimeType;
  return { ...info, mimeType };
}

function mayHaveMultipleFrames(bytes: Buffer, mimeType: string) {
  if (["image/gif", "image/avif", "image/tiff", "image/heic", "image/heif", "image/svg+xml", "image/jxl"].includes(mimeType)) return true;
  if (mimeType === "image/png" || mimeType === "image/webp") {
    const png = mimeType === "image/png";
    for (let offset = png ? 8 : 12; offset + 8 <= bytes.length;) {
      const type = bytes.toString("ascii", offset + (png ? 4 : 0), offset + (png ? 8 : 4));
      if (type === "acTL" || type === "ANIM" || type === "ANMF") return true;
      const length = png ? bytes.readUInt32BE(offset) : bytes.readUInt32LE(offset + 4);
      offset += length + (png ? 12 : 8 + length % 2);
    }
  }
  return false;
}

export async function readFileImageCompressionSource(id: string) {
  const source = await sourceImage(getAppDb(), id);
  const data = await readStoredImageBytes(source.file, source.file.fileSize);
  const image = inspectImage(data);
  return { ...source, data, image, mayHaveMultipleFrames: mayHaveMultipleFrames(data, image.mimeType) };
}

function inputVersion(input: { version?: unknown } | null) {
  if (typeof input?.version !== "string" || !/^[a-f0-9]{64}$/.test(input.version)) {
    throw new FileImageCompressionError("缺少有效的原图版本", 400);
  }
  return input.version;
}

const compressionContext = (version: string) => "file-image-compression:" + version;

export async function prepareFileImageReplacement(id: string, owner: string, raw: unknown) {
  const input = raw as { version?: unknown; fileSize?: unknown; mimeType?: unknown } | null;
  const version = inputVersion(input);
  const source = await sourceImage(getAppDb(), id);
  if (source.version !== version) throw new FileImageCompressionError("原图或引用已更新，请重新压缩");
  const size = input?.fileSize;
  const mimeType = input?.mimeType;
  if (typeof size !== "number" || !Number.isSafeInteger(size) || size <= 0 || size > source.maxBytes ||
      typeof mimeType !== "string" || !outputMimeTypes.has(mimeType)) {
    throw new FileImageCompressionError("压缩结果的体积或格式不符合要求", 422);
  }
  const extension = mimeType === "image/jpeg" ? ".jpg" : ".webp";
  const { provider, bucket, objectKey } = source.file;
  const dir = objectKey.slice(0, objectKey.lastIndexOf("/") + 1);
  return createStorageUpload({ owner, context: compressionContext(version), fileSize: size, mimeType, multipart: false,
    object: { provider, bucket, objectKey: dir + "compressed-" + randomUUID() + extension } });
}

async function lockImageOwner(tx: DbTransaction, ref: ImageReference | null) {
  if (!ref) return;
  if (ref.kind === "cloud") {
    await tx.execute("UPDATE cloud_music_tracks SET uuid=uuid WHERE uuid=?", [ref.trackId]);
  } else {
    await lockSyncUser(tx, ref.userId);
  }
}

async function completedReplacement(tx: DbTransaction, id: string, sessionId: string) {
  const record = await readFileRecordByIdWithDb(tx, sessionId);
  if (record?.ownerSnapshot.compressionReplacedBy === id) return readFileRecordByIdWithDb(tx, id);
  return record?.ownerSnapshot.compressionFrom === id ? record : null;
}

export async function completeFileImageReplacement(id: string, owner: string, raw: unknown) {
  const input = raw as { version?: unknown; sessionId?: unknown } | null;
  const version = inputVersion(input);
  if (typeof input?.sessionId !== "string" || !/^[a-f0-9-]{36}$/.test(input.sessionId)) {
    throw new FileImageCompressionError("上传会话无效", 400);
  }
  const sessionId = input.sessionId;
  const session = await readStorageUpload(sessionId);
  if (session?.owner !== owner || session.context_key !== compressionContext(version)) {
    throw new FileImageCompressionError("上传会话不属于本次图片替换", 404);
  }
  const db = getAppDb();
  const completed = await completedReplacement(db, id, sessionId);
  if (completed) return completed;
  const expected = await sourceImage(db, id);
  if (expected.version !== version) throw new FileImageCompressionError("原图或引用已更新，请重新压缩");
  const { object, stat } = await verifyStorageUpload(sessionId, owner, compressionContext(version));
  if (!Number.isSafeInteger(stat.fileSize) || stat.fileSize <= 0 ||
      stat.fileSize > expected.maxBytes || !outputMimeTypes.has(stat.mimeType) || stat.mimeType !== session.mime_type) {
    throw new FileImageCompressionError("上传后的图片体积或格式不符合要求", 422);
  }
  const bytes = await readStoredImageBytes(object, stat.fileSize);
  const image = inspectImage(bytes);
  if (image.mimeType !== stat.mimeType || mayHaveMultipleFrames(bytes, image.mimeType)) {
    throw new FileImageCompressionError("上传后的图片格式不符合要求", 422);
  }
  if (image.width > expected.maxEdge || image.height > expected.maxEdge) {
    throw new FileImageCompressionError(`压缩图片长边不能超过 ${expected.maxEdge} 像素`, 422);
  }

  const result = await db.transaction(async tx => {
    await lockImageOwner(tx, expected.ref);
    await lockFileRecord(tx, id);
    const existing = await completedReplacement(tx, id, sessionId);
    if (existing) return existing;
    const current = await sourceImage(tx, id);
    if (current.version !== version) throw new FileImageCompressionError("原图或引用已更新，请重新压缩");
    const { file, ref } = current;
    const extension = image.mimeType === "image/jpeg" ? ".jpg" : ".webp";
    const next = { ...file, ...object, hash: stat.hash,
      fileName: (file.fileName.replace(/\.[^./]+$/, "") || "image") + extension,
      fileSize: stat.fileSize, mimeType: image.mimeType,
    };
    const now = Date.now();
    await switchCompressedImage(tx, file, next, sessionId, now);
    if (ref) await replaceImageReference(tx, ref, file, next, ref.kind === "playlist" ? publicStorageUrl(object) : "", image, now);
    return next;
  });
  invalidateAppConfigCache();
  return result;
}
