import { createHash, randomUUID } from "node:crypto";
import { getAppDb } from "../db/appDb";
import type { DbTransaction } from "../db/core/types";
import { findImageReference, replaceImageReference, type ImageReference } from "../db/files/fileImageReferences";
import { hasActiveFileMigration, lockFileRecord } from "../db/files/fileMigrationStore";
import { createFileRecord, parseFileReferences, readFileRecordByIdWithDb, readFileRecordRowById,
  type FileRecordInfo } from "../db/files/fileRecordStore";
import { readStorageUpload } from "../db/storageUploadStore";
import { lockSyncUser } from "../db/syncStore";
import { buildAccountAvatarObjectKey, getAccountAvatarMaxBytes } from "./qiniuReleaseFiles";
import { publicStorageUrl } from "./storage/objectStorage";
import { preparePublicImageUpload, readImageInfo, readStoredImageBytes } from "./storage/publicImages";
import { verifyStorageUpload } from "./storage/storageUploads";

const supportedMime = new Set(["image/jpeg", "image/png", "image/webp"]);
const MAX_SOURCE_BYTES = 32 * 1024 * 1024;
const MAX_OUTPUT_EDGE = 1024;

export class FileImageCompressionError extends Error {
  constructor(message: string, public readonly status = 409) { super(message); }
}

async function sourceImage(tx: DbTransaction, id: string) {
  const file = await readFileRecordByIdWithDb(tx, id);
  if (!file || file.status !== "uploaded") throw new FileImageCompressionError("图片文件不存在或不可用", 404);
  if (!supportedMime.has(file.mimeType) || !Number.isSafeInteger(file.fileSize) || file.fileSize <= 0 || file.fileSize > MAX_SOURCE_BYTES) {
    throw new FileImageCompressionError("仅支持 32 MiB 内的 JPG、PNG、WebP 图片", 422);
  }
  const ref = await findImageReference(tx, file);
  if (!ref) throw new FileImageCompressionError("当前文件没有可替换的用户头像、歌单或网盘封面引用", 422);
  if (await hasActiveFileMigration(tx, file.id)) throw new FileImageCompressionError("图片正在迁移，请在迁移结束后重试");
  const version = createHash("sha256").update(JSON.stringify(
    [file.id, file.provider, file.bucket, file.objectKey, file.hash, file.fileSize, file.mimeType, ref],
  )).digest("hex");
  const mimeType = ref.kind === "playlist" ? "image/jpeg" : "image/webp";
  const maxBytes = ref.kind === "avatar" ? Math.min(300 * 1024, getAccountAvatarMaxBytes()) : 500 * 1024;
  return { file, ref, version, mimeType, maxBytes };
}

function validateStaticImage(bytes: Buffer, mimeType: string) {
  const info = readImageInfo(bytes);
  if (info.mimeType !== mimeType) throw new FileImageCompressionError("图片内容与文件类型不一致", 422);
  if (info.width > 16384 || info.height > 16384 || info.width * info.height > 32_000_000) {
    throw new FileImageCompressionError("图片尺寸超过处理上限", 422);
  }
  if (mimeType === "image/png" || mimeType === "image/webp") {
    const png = mimeType === "image/png";
    for (let offset = png ? 8 : 12; offset + 8 <= bytes.length;) {
      const type = bytes.toString("ascii", offset + (png ? 4 : 0), offset + (png ? 8 : 4));
      if (type === "acTL" || type === "ANIM" || type === "ANMF") throw new FileImageCompressionError("暂不支持压缩动图", 422);
      const length = png ? bytes.readUInt32BE(offset) : bytes.readUInt32LE(offset + 4);
      offset += length + (png ? 12 : 8 + length % 2);
    }
  }
  return info;
}

export async function readFileImageCompressionSource(id: string) {
  const source = await sourceImage(getAppDb(), id);
  const data = await readStoredImageBytes(source.file, source.file.fileSize);
  validateStaticImage(data, source.file.mimeType);
  return { ...source, data };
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
  if (typeof size !== "number" || !Number.isSafeInteger(size) || size <= 0 || size > source.maxBytes ||
      size >= source.file.fileSize || input?.mimeType !== source.mimeType) {
    throw new FileImageCompressionError("压缩结果的体积或格式不符合要求", 422);
  }
  const extension = source.mimeType === "image/jpeg" ? ".jpg" : ".webp";
  const key = source.ref.kind === "avatar"
    ? buildAccountAvatarObjectKey({ userId: source.ref.userId, fileName: "avatar" + extension, fileSize: size, mimeType: source.mimeType })
    : "pisamusic/compressed-images/" + randomUUID() + extension;
  return preparePublicImageUpload(owner, compressionContext(version), key, size, source.mimeType);
}

async function lockImageOwner(tx: DbTransaction, ref: ImageReference) {
  if (ref.kind === "cloud") {
    await tx.execute("UPDATE cloud_music_tracks SET uuid=uuid WHERE uuid=?", [ref.trackId]);
  } else {
    await lockSyncUser(tx, ref.userId);
  }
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
  const completed = await readFileRecordByIdWithDb(db, sessionId);
  if (completed?.ownerSnapshot.compressionFrom === id) return completed;
  const expected = await sourceImage(db, id);
  if (expected.version !== version) throw new FileImageCompressionError("原图或引用已更新，请重新压缩");
  const { object, stat } = await verifyStorageUpload(sessionId, owner, compressionContext(version));
  if (!Number.isSafeInteger(stat.fileSize) || stat.fileSize <= 0 ||
      stat.fileSize > expected.maxBytes || stat.fileSize >= expected.file.fileSize || stat.mimeType !== expected.mimeType) {
    throw new FileImageCompressionError("上传后的图片体积或格式不符合要求", 422);
  }
  const image = validateStaticImage(await readStoredImageBytes(object, stat.fileSize), expected.mimeType);
  if (image.width > MAX_OUTPUT_EDGE || image.height > MAX_OUTPUT_EDGE) {
    throw new FileImageCompressionError("压缩图片长边不能超过 1024 像素", 422);
  }

  return db.transaction(async tx => {
    await lockImageOwner(tx, expected.ref);
    await lockFileRecord(tx, id);
    const existing = await readFileRecordByIdWithDb(tx, sessionId);
    if (existing?.ownerSnapshot.compressionFrom === id) return existing;
    const current = await sourceImage(tx, id);
    if (current.version !== version) throw new FileImageCompressionError("原图或引用已更新，请重新压缩");
    const { file, ref } = current;
    const row = (await readFileRecordRowById(tx, id))!;
    const allowedReference = ref.kind === "cloud" ? "cloud-music" : ref.kind === "playlist" ? "playlist-cover" : null;
    if (parseFileReferences(row.referenced_by).some(reference => reference.type !== allowedReference)) {
      throw new FileImageCompressionError("图片还有其他用途的引用，无法替换");
    }
    const extension = expected.mimeType === "image/jpeg" ? ".jpg" : ".webp";
    const next = await createFileRecord({ ...object, id: sessionId, usageType: file.usageType,
      ownerType: ref.kind === "avatar" ? "user" : file.ownerType,
      ownerUserId: ref.kind === "avatar" ? ref.userId : file.ownerUserId,
      ownerSnapshot: { ...file.ownerSnapshot, compressionFrom: id },
      platform: file.platform, version: file.version, assetType: file.assetType, hash: stat.hash,
      fileName: (file.fileName.replace(/\.[^./]+$/, "") || "image") + extension,
      fileSize: stat.fileSize, mimeType: image.mimeType,
    }, tx);
    const now = Date.now();
    await replaceImageReference(tx, ref, file, next, publicStorageUrl(object), image, now);
    await tx.execute("UPDATE file_records SET referenced_by=? WHERE id=?", [row.referenced_by, next.id]);
    await tx.execute("UPDATE file_records SET referenced_by='[]',owner_type=?,owner_user_id=?,owner_snapshot_json=? WHERE id=?",
      [next.ownerType, next.ownerUserId, JSON.stringify({ ...file.ownerSnapshot, compressionReplacedBy: next.id, compressionReplacedAt: now }), id]);
    return (await readFileRecordByIdWithDb(tx, next.id)) ?? next;
  });
}
