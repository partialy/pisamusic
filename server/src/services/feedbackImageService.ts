import { createHash, randomUUID } from "node:crypto";
import path from "node:path";
import type { Readable } from "node:stream";
import { getAppDb } from "../db/appDb";
import { createFileRecord, deleteFileRecordAndCleanupReferences, readFileRecordById } from "../db/files/fileRecordStore";
import { deleteStorageObject, publicStorageUrl, putStorageBuffer, storageProvider, storageTarget } from "./storage/objectStorage";
import { preparePublicImageUpload, readImageInfo, readPublicImageInfo } from "./storage/publicImages";
import { verifyStorageUpload } from "./storage/storageUploads";
import type { StorageObject, StorageStat } from "./storage/types";

const CONTEXT = "feedback-image";
export const FEEDBACK_IMAGE_PATH = "uploads/feedback/managed/";
const IMAGE_ID = /^[a-f0-9-]{36}$/;
const formats: Readonly<Record<string, string>> = { "image/jpeg": ".jpg", "image/png": ".png", "image/webp": ".webp" };

function assertFeedbackImage(mimeType: string, fileSize: number, maximum: number) {
  if (!Object.hasOwn(formats, mimeType)) throw new Error("仅支持 JPEG、PNG、WebP 图片");
  if (!Number.isSafeInteger(fileSize) || fileSize <= 0 || fileSize > maximum) throw new Error("反馈图片大小不合法");
}

function buildFeedbackImageKey(id: string, mimeType: string) {
  return "pisamusic/feedback/incoming/" + id + formats[mimeType];
}

export function legacyFeedbackImageId(fileName: string): string | null {
  if (!/^[a-f0-9-]{36}\.(jpg|jpeg|png|webp)$/i.test(fileName)) return null;
  const hash = createHash("sha256").update("pisamusic-feedback-path:" + fileName).digest("hex");
  return [hash.slice(0, 8), hash.slice(8, 12), hash.slice(12, 16), hash.slice(16, 20), hash.slice(20, 32)].join("-");
}

export async function legacyFeedbackImageRedirect(fileName: string): Promise<string | null> {
  const id = legacyFeedbackImageId(fileName);
  const file = id ? await readFileRecordById(id) : null;
  return file?.usageType === "feedback-image" && file.status === "uploaded" && file.ownerSnapshot.legacyFileName === fileName
    ? publicStorageUrl(file) : null;
}

export function feedbackImageId(imagePath: string): string | null {
  if (!imagePath.startsWith(FEEDBACK_IMAGE_PATH)) return null;
  const id = imagePath.slice(FEEDBACK_IMAGE_PATH.length);
  return IMAGE_ID.test(id) ? id : null;
}

export function prepareFeedbackImage(userId: string, fileSize: number, mimeType: string, maximum: number) {
  assertFeedbackImage(mimeType, fileSize, maximum);
  return preparePublicImageUpload("user:" + userId, CONTEXT, buildFeedbackImageKey(randomUUID(), mimeType), fileSize, mimeType);
}

async function recordFeedbackImage(id: string, userId: string, object: StorageObject, stat: StorageStat) {
  const existing = await readFileRecordById(id);
  if (existing) {
    if (existing.ownerUserId !== userId || existing.usageType !== "feedback-image" || existing.status !== "pending") {
      throw new Error("反馈图片已提交或无法使用");
    }
    return id;
  }
  await createFileRecord({
    ...object, id, usageType: "feedback-image", ownerType: "user", ownerUserId: userId, ownerSnapshot: { userId },
    platform: "", version: "", assetType: "image", hash: stat.hash, mimeType: stat.mimeType, fileSize: stat.fileSize,
    fileName: path.posix.basename(object.objectKey), downloadUrl: "", status: "pending",
  });
  return id;
}

export async function finishFeedbackImage(sessionId: string, userId: string, maximum: number) {
  const { object, stat } = await verifyStorageUpload(sessionId, "user:" + userId, CONTEXT);
  assertFeedbackImage(stat.mimeType, stat.fileSize, maximum);
  const info = await readPublicImageInfo(object, stat.fileSize);
  if (info.mimeType !== stat.mimeType) throw new Error("反馈图片内容与声明格式不匹配");
  return recordFeedbackImage(sessionId, userId, object, stat);
}

let relayActive = 0;
const relayWaiting: Array<() => void> = [];

async function acquireRelaySlot() {
  if (relayActive >= 4) await new Promise<void>(resolve => relayWaiting.push(resolve));
  else relayActive++;
  return () => {
    const next = relayWaiting.shift();
    if (next) next();
    else relayActive--;
  };
}

export async function relayFeedbackImage(userId: string, stream: Readable, mimeType: string, maximum: number) {
  const release = await acquireRelaySlot();
  try {
    const chunks: Buffer[] = [];
    let size = 0;
    for await (const value of stream) {
      const chunk = Buffer.isBuffer(value) ? value : Buffer.from(value);
      size += chunk.byteLength;
      if (size > maximum) throw new Error("反馈图片超过大小限制");
      chunks.push(chunk);
    }
    assertFeedbackImage(mimeType, size, maximum);
    if ((stream as Readable & { truncated?: boolean }).truncated) throw new Error("反馈图片超过大小限制");
    const data = Buffer.concat(chunks, size);
    if (readImageInfo(data).mimeType !== mimeType) throw new Error("反馈图片内容与声明格式不匹配");
    const id = randomUUID();
    const object = { ...storageTarget(storageProvider("small"), "public"), objectKey: buildFeedbackImageKey(id, mimeType) };
    try {
      const stat = await putStorageBuffer(object, mimeType, data);
      return { id: await recordFeedbackImage(id, userId, object, stat), size };
    } catch (error) {
      await deleteStorageObject(object).catch(() => undefined);
      throw error;
    }
  } finally {
    release();
  }
}

export async function deleteFeedbackImage(id: string, userId?: string) {
  if (!IMAGE_ID.test(id)) return;
  const file = await readFileRecordById(id);
  if (!file || file.usageType !== "feedback-image" || file.status === "deleted") return;
  if (userId && (file.ownerUserId !== userId || file.status !== "pending")) return;
  await deleteStorageObject(file);
  await deleteFileRecordAndCleanupReferences(id);
}

export async function cleanupUnattachedFeedbackImages(): Promise<void> {
  const db = getAppDb();
  const now = Date.now();
  const expiry = now - 24 * 60 * 60_000;
  const rows = await db.query<{ id: string }>("SELECT id FROM file_records WHERE usage_type='feedback-image' AND ((status='pending' AND created_at<?) OR (status='deleting' AND deleted_at<?)) ORDER BY created_at LIMIT 30",
    [expiry, now - 5 * 60_000]);
  for (const row of rows) {
    const claim = await db.execute("UPDATE file_records SET status='deleting',deleted_at=? WHERE id=? AND ((status='pending' AND created_at<?) OR (status='deleting' AND deleted_at<?))",
      [now, row.id, expiry, now - 5 * 60_000]);
    if (!claim.affectedRows) continue;
    try { await deleteFeedbackImage(row.id); }
    catch { console.warn("[feedback] 待提交图片回收失败", row.id); }
  }
}

export async function feedbackImageRedirect(id: string): Promise<string | null> {
  if (!IMAGE_ID.test(id)) return null;
  const file = await readFileRecordById(id);
  return file?.usageType === "feedback-image" && file.status === "uploaded" ? publicStorageUrl(file) : null;
}
