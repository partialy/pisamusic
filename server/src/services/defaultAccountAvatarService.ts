import { randomUUID } from "node:crypto";
import { configManager } from "../config/configManager";
import { createFileRecord, readFileRecordById } from "../db/files/fileRecordStore";
import { readStorageUpload } from "../db/storageUploadStore";
import { preparePublicImageUpload, readPublicImageInfo } from "./storage/publicImages";
import { publicStorageUrl } from "./storage/objectStorage";
import { verifyStorageUpload } from "./storage/storageUploads";

const CONFIG_KEY = "auth.defaultAvatarFileId";
const DEFAULT_AVATAR_PATH = "/static/account-avatars/default.jpg";
const CONTEXT = "default-account-avatar";
const PREFIX = "pisamusic/default-account-avatars/";
const MAX_BYTES = 256 * 1024;
const ID = /^[a-f0-9-]{36}$/;
let publishingId: string | null = null;

export function isProtectedDefaultAvatar(id: string): boolean {
  return id === publishingId || id === currentDefaultAvatarFileId();
}

export function currentDefaultAvatarFileId(): string {
  return configManager.get(CONFIG_KEY, "");
}

export function defaultAccountAvatarUrl(): string {
  const id = currentDefaultAvatarFileId();
  return id ? DEFAULT_AVATAR_PATH + "?v=" + id : DEFAULT_AVATAR_PATH;
}

export async function defaultAccountAvatarRedirect(): Promise<string | null> {
  const id = currentDefaultAvatarFileId();
  if (!id) return null;
  const file = await readFileRecordById(id);
  if (!file || file.status !== "uploaded" || file.usageType !== "account-avatar" ||
      file.ownerType !== "system" || !file.objectKey.startsWith(PREFIX)) {
    throw new Error("默认头像资源不可用");
  }
  return publicStorageUrl(file);
}

export async function createDefaultAvatarToken(body: unknown, owner: string) {
  const b = body as Record<string, unknown> | null;
  const size = b?.fileSize;
  if (typeof size !== "number" || !Number.isSafeInteger(size) || size <= 0 || size > MAX_BYTES ||
      b?.mimeType !== "image/jpeg") throw new Error("默认头像必须为 256 KiB 以内的 JPEG 图片");
  return preparePublicImageUpload(owner, CONTEXT, PREFIX + randomUUID() + ".jpg", size, "image/jpeg");
}

export async function completeDefaultAvatar(body: unknown, owner: string): Promise<{ avatarUrl: string }> {
  const b = body as Record<string, unknown> | null;
  const id = b?.sessionId;
  if (typeof id !== "string" || !ID.test(id)) throw new Error("上传会话无效");
  if (publishingId) throw new Error("正在更换默认头像，请稍后重试");
  publishingId = id;
  try {
    const session = await readStorageUpload(id);
    if (!session || session.owner !== owner || session.context_key !== CONTEXT ||
        !session.object_key.startsWith(PREFIX)) throw new Error("上传会话不属于默认头像");
    if (currentDefaultAvatarFileId() === id) return { avatarUrl: defaultAccountAvatarUrl() };
    const existing = await readFileRecordById(id);
    if (existing) throw new Error("该上传已确认，请重新选择图片");
    const { object, stat } = await verifyStorageUpload(id, owner, CONTEXT);
    if (stat.fileSize <= 0 || stat.fileSize > MAX_BYTES || stat.mimeType !== "image/jpeg") {
      throw new Error("头像实际大小或类型不合法");
    }
    const info = await readPublicImageInfo(object, stat.fileSize);
    if (info.format !== "jpeg" || info.width !== info.height || info.width > 1024) {
      throw new Error("头像必须为长边不超过 1024px 的正方形 JPEG 图片");
    }
    const url = new URL(publicStorageUrl(object));
    if (url.protocol !== "https:" || url.username || url.password) throw new Error("请配置 HTTPS 公共图片域名");
    const file = await createFileRecord({
      ...object, id, usageType: "account-avatar", ownerType: "system",
      platform: "", version: "", assetType: "default-avatar", hash: stat.hash,
      fileName: "default.jpg", mimeType: stat.mimeType, fileSize: stat.fileSize,
    });
    await configManager.set(CONFIG_KEY, file.id);
    return { avatarUrl: defaultAccountAvatarUrl() };
  } finally {
    publishingId = null;
  }
}
