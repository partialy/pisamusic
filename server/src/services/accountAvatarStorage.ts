import { getAppDb } from "../db/appDb";
import { createFileRecord, deleteFileRecordAndCleanupReferences, readFileRecordById } from "../db/files/fileRecordStore";
import {
  buildAccountAvatarObjectKey, deleteAccountAvatarObject, getAccountAvatarMaxBytes,
  isAccountAvatarObjectKey, validateAccountAvatarFile, type AccountAvatarUploadTokenInput,
} from "./qiniuReleaseFiles";
import { deleteStorageObject, publicStorageUrl } from "./storage/objectStorage";
import { preparePublicImageUpload, publicImageMimeType, readPublicImageInfo } from "./storage/publicImages";
import { verifyStorageUpload } from "./storage/storageUploads";

const AVATAR_CONTEXT = "account-avatar";
export function prepareAccountAvatar(input: AccountAvatarUploadTokenInput) {
  validateAccountAvatarFile(input.fileName, input.fileSize, input.mimeType);
  return preparePublicImageUpload("user:" + input.userId, AVATAR_CONTEXT, buildAccountAvatarObjectKey(input),
    input.fileSize, publicImageMimeType(input.fileName, input.mimeType));
}

export async function verifyAccountAvatar(userId: string, sessionId: string, key: string): Promise<string> {
  const existing = await readFileRecordById(sessionId);
  if (existing && existing.usageType === "account-avatar" && existing.ownerUserId === userId &&
      existing.objectKey === key && existing.status !== "deleted") return existing.id;
  const { object, stat } = await verifyStorageUpload(sessionId, "user:" + userId, AVATAR_CONTEXT);
  if (object.objectKey !== key || !isAccountAvatarObjectKey(userId, key) || stat.fileSize > getAccountAvatarMaxBytes()) {
    throw new Error("头像文件不属于当前上传会话");
  }
  const info = await readPublicImageInfo(object, stat.fileSize);
  if (info.mimeType !== stat.mimeType || !["jpeg", "png", "webp"].includes(info.format)) throw new Error("头像实际格式不合法");
  const file = await createFileRecord({
    ...object, id: sessionId, usageType: "account-avatar", ownerType: "user", ownerUserId: userId,
    platform: "", version: "", assetType: "image", hash: stat.hash, mimeType: stat.mimeType,
    fileSize: stat.fileSize, fileName: key.split("/").at(-1) ?? "", status: "pending",
  });
  return file.id;
}

export async function removeAccountAvatar(userId: string, key: string, avatarUrl: string) {
  if (!isAccountAvatarObjectKey(userId, key)) return;
  const id = /^\/uploads\/account-avatars\/managed\/([a-f0-9-]{36})$/.exec(avatarUrl)?.[1];
  if (!id) return deleteAccountAvatarObject(key);
  const file = await readFileRecordById(id);
  if (!file || file.usageType !== "account-avatar" || file.objectKey !== key || file.status === "deleted") return;
  const current = await getAppDb().queryOne<{ avatar_key: string }>("SELECT avatar_key FROM users WHERE id=?", [userId]);
  if (current?.avatar_key === key) return;
  await deleteStorageObject(file);
  await deleteFileRecordAndCleanupReferences(file.id);
}

export async function accountAvatarRedirect(id: string): Promise<string | null> {
  if (!/^[a-f0-9-]{36}$/.test(id)) return null;
  const file = await readFileRecordById(id);
  return file?.usageType === "account-avatar" && file.status === "uploaded" ? publicStorageUrl(file) : null;
}
