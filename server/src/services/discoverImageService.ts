import { randomUUID } from "node:crypto";
import path from "node:path";
import {
  createFileRecord,
  deleteFileRecordAndCleanupReferences,
  readFileRecordById,
} from "../db/configStore";
import {
  completeDiscoverImageUpload,
  DISCOVER_IMAGE_SLOTS,
  readDiscoverImageUpload,
  rememberDiscoverImageUpload,
  type DiscoverImageSlot,
} from "../db/discoverNativeStore";
import { deleteStorageObject, publicStorageUrl } from "./storage/objectStorage";
import {
  preparePublicImageUpload,
  readPublicImageInfo,
  verifyPublicImageUpload,
} from "./storage/publicImages";

export const deletingDiscoverImages = new Set<string>();

const MIME_BY_EXT: Record<string, string> = {
  ".jpg": "image/jpeg",
  ".jpeg": "image/jpeg",
  ".png": "image/png",
  ".webp": "image/webp",
};

const MAX_DISCOVER_IMAGE_BYTES = 10 * 1024 * 1024;
const MAX_IMAGE_SIDE = 8192;
const MAX_IMAGE_PIXELS = 32_000_000;

export class DiscoverImageError extends Error {
  readonly status: number;

  constructor(message: string, status = 400) {
    super(message);
    this.status = status;
  }
}

function cleanText(value: unknown, label: string, max: number, required = false): string {
  if (value !== undefined && value !== null && typeof value !== "string") {
    throw new DiscoverImageError(`${label}必须是字符串`);
  }
  const trimmed = (value ?? "").trim();
  if (required && !trimmed) throw new DiscoverImageError(`${label}不能为空`);
  if (trimmed.length > max) throw new DiscoverImageError(`${label}长度不能超过 ${max} 字`);
  return trimmed;
}

function parseSlot(raw: unknown): DiscoverImageSlot {
  if (raw === undefined || raw === null || raw === "") return "banner-bg";
  if (typeof raw !== "string" || !DISCOVER_IMAGE_SLOTS.includes(raw.trim() as DiscoverImageSlot)) {
    throw new DiscoverImageError("不支持的发现页图片位置");
  }
  return raw.trim() as DiscoverImageSlot;
}

function isValidHttpsUrl(url: string): boolean {
  try {
    const parsed = new URL(url);
    return parsed.protocol === "https:" && !parsed.username && !parsed.password;
  } catch {
    return false;
  }
}

function imageDto(
  file: NonNullable<Awaited<ReturnType<typeof readFileRecordById>>>,
  slot: string,
) {
  const url = publicStorageUrl(file);
  if (!isValidHttpsUrl(url)) {
    throw new DiscoverImageError("请配置有效的 HTTPS 公共图片域名", 409);
  }
  return {
    fileId: file.id,
    url,
    slot: DISCOVER_IMAGE_SLOTS.includes(slot as DiscoverImageSlot) ? slot : "banner-bg",
    fileName: file.fileName,
    fileSize: file.fileSize,
    mimeType: file.mimeType,
  };
}

export async function createDiscoverImageToken(body: unknown, owner = "admin:system") {
  const b = (body && typeof body === "object" && !Array.isArray(body) ? body : null) as
    | Record<string, unknown>
    | null;
  const slot = parseSlot(b?.slot);
  const fileName = cleanText(b?.fileName, "文件名", 255, true);
  if (/[\x00-\x1f]/.test(fileName)) {
    throw new DiscoverImageError("文件名包含非法控制字符");
  }
  const mimeType = cleanText(b?.mimeType, "图片类型", 80, true).toLowerCase();
  const fileSize = b?.fileSize;
  if (
    typeof fileSize !== "number" ||
    !Number.isSafeInteger(fileSize) ||
    fileSize <= 0 ||
    fileSize > MAX_DISCOVER_IMAGE_BYTES
  ) {
    throw new DiscoverImageError("图片大小必须在 1B 至 10MB 之间");
  }
  const ext = path.extname(fileName).toLowerCase();
  if (MIME_BY_EXT[ext] !== mimeType) {
    throw new DiscoverImageError("图片仅支持 JPG、PNG、WebP，扩展名与 MIME 必须一致");
  }

  const key = `pisamusic/discover/${slot}/${randomUUID()}${ext}`;
  const token = await preparePublicImageUpload(owner, "discover-image", key, fileSize, mimeType);
  await rememberDiscoverImageUpload(
    token.key,
    { slot, fileName, fileSize, mimeType, bucket: token.bucket },
    token.expiresAt,
  );
  return { ...token, slot };
}

export async function completeDiscoverImage(body: unknown, owner = "admin:system") {
  const b = (body && typeof body === "object" && !Array.isArray(body) ? body : null) as
    | Record<string, unknown>
    | null;
  const key = cleanText(b?.key, "对象 Key", 500, true);
  const bucket = cleanText(b?.bucket, "空间", 255, true);
  const sessionId = b?.sessionId ? cleanText(b.sessionId, "上传会话 ID", 128, false) : undefined;
  const session = await readDiscoverImageUpload(key);
  if (!session) throw new DiscoverImageError("上传会话不存在", 404);

  const input = JSON.parse(session.input_json) as {
    slot?: string;
    fileName: string;
    fileSize: number;
    mimeType: string;
    bucket: string;
  };
  if (input.bucket !== bucket) throw new DiscoverImageError("上传空间不匹配");
  const slot = input.slot || "banner-bg";

  if (session.file_id) {
    const existing = await readFileRecordById(session.file_id);
    if (!existing || existing.status !== "uploaded") {
      throw new DiscoverImageError("图片已删除，请重新上传", 409);
    }
    return imageDto(existing, slot);
  }
  if (session.expires_at < Date.now()) {
    throw new DiscoverImageError("上传会话已过期，请重新上传", 409);
  }

  const { object, stat } = await verifyPublicImageUpload({
    owner,
    context: "discover-image",
    sessionId,
    bucket,
    key,
    fileSize: input.fileSize,
  });
  if (stat.fileSize !== input.fileSize || stat.mimeType !== input.mimeType) {
    throw new DiscoverImageError("图片实际大小或类型与声明不一致");
  }
  const info = await readPublicImageInfo(object, stat.fileSize);
  const format = String(info.format ?? "").toLowerCase();
  const width = Number(info.width);
  const height = Number(info.height);
  if (
    !["jpeg", "jpg", "png", "webp"].includes(format) ||
    !Number.isSafeInteger(width) ||
    !Number.isSafeInteger(height) ||
    width <= 0 ||
    height <= 0 ||
    width > MAX_IMAGE_SIDE ||
    height > MAX_IMAGE_SIDE ||
    width * height > MAX_IMAGE_PIXELS
  ) {
    throw new DiscoverImageError("图片真实格式或尺寸不合法（仅支持 JPG/PNG/WebP）");
  }
  const detectedMime = format === "jpg" || format === "jpeg" ? "image/jpeg" : `image/${format}`;
  if (detectedMime !== input.mimeType) {
    throw new DiscoverImageError("图片实际格式与声明不一致");
  }
  const publicUrl = publicStorageUrl(object);
  if (!isValidHttpsUrl(publicUrl)) {
    throw new DiscoverImageError("请配置有效的 HTTPS 公共图片域名", 409);
  }

  const completed = await readDiscoverImageUpload(key);
  if (completed?.file_id) {
    const existing = await readFileRecordById(completed.file_id);
    if (!existing || existing.status !== "uploaded" || deletingDiscoverImages.has(existing.id)) {
      throw new DiscoverImageError("图片已删除或正在删除，请重新上传", 409);
    }
    return imageDto(existing, slot);
  }

  const file = await createFileRecord({
    id: randomUUID(),
    usageType: "discover-image",
    platform: "",
    version: "",
    assetType: slot,
    provider: object.provider,
    bucket,
    objectKey: key,
    hash: stat.hash,
    fileName: input.fileName,
    mimeType: stat.mimeType,
    fileSize: stat.fileSize,
    downloadUrl: "",
  });
  await completeDiscoverImageUpload(key, file.id);
  return imageDto(file, slot);
}

/** 清理保存配置后失去引用的 discover-image（容错执行，不阻塞配置保存）。 */
export async function cleanupUnreferencedDiscoverImages(fileIds: string[]): Promise<void> {
  const uniqueIds = [...new Set(fileIds.filter(Boolean))];
  for (const id of uniqueIds) {
    if (deletingDiscoverImages.has(id)) continue;
    try {
      const file = await readFileRecordById(id);
      if (!file || file.usageType !== "discover-image" || file.status !== "uploaded") continue;
      if (file.referencedBy.length > 0) continue;
      deletingDiscoverImages.add(id);
      try {
        await deleteStorageObject(file);
        await deleteFileRecordAndCleanupReferences(id);
      } finally {
        deletingDiscoverImages.delete(id);
      }
    } catch (error) {
      // eslint-disable-next-line no-console
      console.warn("[discover-image] 清理未引用图片失败:", id, error);
    }
  }
}
