import { randomUUID } from "node:crypto";
import { createFileRecord, readFileRecordById, type FileRecordInfo } from "../db/files/fileRecordStore";
import { FEEDBACK_REPLY_MAX_IMAGES, type FeedbackStatus } from "../db/feedbackStore";
import { deleteManagedFileRecord } from "./fileManagementService";
import {
  buildFeedbackReplyImageObjectKey,
  validateFeedbackReplyImageFile,
} from "./qiniuReleaseFiles";
import { publicStorageUrl } from "./storage/objectStorage";
import { preparePublicImageUpload, publicImageMimeType, readPublicImageInfo, verifyPublicImageUpload } from "./storage/publicImages";

export type FeedbackReplyImageUploadInput = {
  feedbackId: string;
  bucket: string;
  key: string;
  fileName: string;
  mimeType: string;
  fileSize: number;
};

export type FeedbackReplyImageRecord = {
  fileId: string;
  bucket: string;
  objectKey: string;
  fileName: string;
  mimeType: string;
  fileSize: number;
  url: string;
};

/** 仅 pending 且未回复的反馈才允许申请回复图片上传凭证 */
export function assertFeedbackReplyable(state: { status: FeedbackStatus; hasReply: boolean } | null): void {
  if (!state) throw new Error("反馈不存在");
  if (state.status === "processed") throw new Error("该反馈已关闭，无法回复");
  if (state.status === "replied" || state.hasReply) throw new Error("该反馈已回复，不能重复回复");
}

export function createFeedbackReplyImageToken(input: {
  feedbackId: string;
  fileName: string;
  fileSize: number;
  mimeType?: string;
}, owner = "admin:system") {
  validateFeedbackReplyImageFile(input.fileName, input.fileSize, input.mimeType);
  return preparePublicImageUpload(owner, "feedback-reply:" + input.feedbackId,
    buildFeedbackReplyImageObjectKey(input.feedbackId, input.fileName), input.fileSize, publicImageMimeType(input.fileName, input.mimeType));
}

function assertFeedbackReplyImageKey(feedbackId: string, key: string): void {
  const prefix = `pisamusic/feedback/${encodeURIComponent(feedbackId)}/reply/`;
  if (!key.startsWith(prefix)) throw new Error("七牛文件 key 与反馈 ID 不匹配");
}

export async function completeFeedbackReplyImageUpload(
  input: FeedbackReplyImageUploadInput, owner = "admin:system",
): Promise<FeedbackReplyImageRecord> {
  validateFeedbackReplyImageFile(input.fileName, input.fileSize, input.mimeType);
  assertFeedbackReplyImageKey(input.feedbackId, input.key);
  const { object, stat } = await verifyPublicImageUpload({ ...input, owner, context: "feedback-reply:" + input.feedbackId });
  if ((await readPublicImageInfo(object, stat.fileSize)).mimeType !== publicImageMimeType(input.fileName, input.mimeType)) {
    throw new Error("回复图片实际格式不匹配");
  }
  if (stat.fileSize !== input.fileSize) throw new Error("反馈回复图片实际大小与声明不一致");
  const record = (await createFileRecord({
    id: randomUUID(),
    usageType: "feedback-reply-image",
    ownerType: "system",
    ownerSnapshot: { feedbackId: input.feedbackId },
    platform: "",
    version: "",
    assetType: "image",
    provider: object.provider,
    bucket: input.bucket,
    objectKey: input.key,
    hash: stat.hash,
    fileName: input.fileName,
    mimeType: stat.mimeType || input.mimeType,
    fileSize: stat.fileSize,
    downloadUrl: "",
  }));
  return {
    fileId: record.id,
    bucket: record.bucket,
    objectKey: record.objectKey,
    fileName: record.fileName,
    mimeType: record.mimeType,
    fileSize: record.fileSize,
    url: publicStorageUrl(record),
  };
}

function assertReplyImageFile(record: FileRecordInfo | null, feedbackId: string): FileRecordInfo {
  if (!record || record.usageType !== "feedback-reply-image" || record.status !== "uploaded") {
    throw new Error("回复图片文件无效");
  }
  if (record.ownerSnapshot.feedbackId !== feedbackId) throw new Error("回复图片不属于该反馈");
  return record;
}

/** 删除反馈后清理其回复图片：七牛对象 + file_records 标记 deleted，失败只记录日志不阻断 */
export async function deleteFeedbackReplyImages(feedbackId: string, fileIds: string[], strict = false): Promise<void> {
  for (const fileId of [...new Set(fileIds)].slice(0, FEEDBACK_REPLY_MAX_IMAGES * 2)) {
    try {
      const file = await readFileRecordById(fileId);
      if (file?.status === "deleted") continue;
      const record = assertReplyImageFile(file, feedbackId);
      await deleteManagedFileRecord(record.id);
    } catch (error) {
      if (strict) throw error;
      const message = error instanceof Error ? error.message : String(error);
      console.warn(`[feedback] 清理回复图片失败 fileId=${fileId} feedbackId=${feedbackId}: ${message}`);
    }
  }
}
