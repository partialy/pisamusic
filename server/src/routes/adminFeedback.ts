import { getAdminAuth } from "../middleware/requireAdminJwt";
import { deleteFeedbackImage, feedbackImageId } from "../services/feedbackImageService";
import { Router } from "express";
import {
  deleteAdminFeedback,
  readFeedbackAttachmentPaths,
  readFeedbackReplyFileIds,
  FEEDBACK_REPLY_MAX_IMAGES,
  FEEDBACK_STATUSES,
  FeedbackReplyError,
  readAdminFeedbackState,
  replyToFeedback,
  updateAdminFeedbackStatus,
  listAdminFeedback,
  readAdminFeedbackDetail,
  type FeedbackStatus,
} from "../db/feedbackStore";
import {
  assertFeedbackReplyable,
  completeFeedbackReplyImageUpload,
  createFeedbackReplyImageToken,
  deleteFeedbackReplyImages,
} from "../services/feedbackReplyImageService";
import { FEEDBACK_REPLY_MAX_LENGTH } from "../services/feedbackFormConfigService";
import { fail, ok } from "../types/response";

export const adminFeedbackRouter = Router();

const FEEDBACK_ID_RE = /^[A-Za-z0-9_-]{1,128}$/;
/** 历史记录可能保留已从配置中移除的类型值，这里只做格式校验 */
const FEEDBACK_TYPE_RE = /^[a-z][a-z0-9_-]{0,31}$/;
/** PATCH 只接受人工可设置的两态，`replied` 由回复动作产生 */
const PATCHABLE_STATUSES = ["pending", "processed"] as const;

function normalizeId(value: unknown): string | null {
  const id = typeof value === "string" ? value.trim() : "";
  return id && FEEDBACK_ID_RE.test(id) ? id : null;
}

function normalizeStatus(value: unknown): FeedbackStatus | undefined {
  return typeof value === "string" && FEEDBACK_STATUSES.includes(value as FeedbackStatus)
    ? value as FeedbackStatus
    : undefined;
}

function normalizeType(value: unknown): string | undefined {
  return typeof value === "string" && FEEDBACK_TYPE_RE.test(value) ? value : undefined;
}

function normalizeHasReply(value: unknown): boolean | undefined {
  if (value === "true" || value === true) return true;
  if (value === "false" || value === false) return false;
  return undefined;
}

function parseReplyInput(body: unknown): { content: string; imageFileIds: string[] } | { error: string } {
  const input = body && typeof body === "object" && !Array.isArray(body) ? body as Record<string, unknown> : {};
  const content = typeof input.content === "string" ? input.content.trim() : "";
  const rawIds = Array.isArray(input.imageFileIds) ? input.imageFileIds : [];
  const imageFileIds = [...new Set(rawIds.filter((id): id is string => typeof id === "string" && id.length > 0))];
  if (content.length > FEEDBACK_REPLY_MAX_LENGTH) return { error: `回复内容不能超过 ${FEEDBACK_REPLY_MAX_LENGTH} 字` };
  if (imageFileIds.length > FEEDBACK_REPLY_MAX_IMAGES) return { error: `回复图片最多 ${FEEDBACK_REPLY_MAX_IMAGES} 张` };
  if (!content && imageFileIds.length === 0) return { error: "回复内容不能为空" };
  return { content, imageFileIds };
}

adminFeedbackRouter.get("/", async (req, res) => {
  try {
    const statusValue = typeof req.query.status === "string" ? req.query.status.trim() : "";
    const typeValue = typeof req.query.type === "string" ? req.query.type.trim() : "";
    const status = normalizeStatus(statusValue);
    const type = normalizeType(typeValue);
    if (statusValue && !status) return res.status(400).json(fail("无效的反馈状态", 400));
    if (typeValue && !type) return res.status(400).json(fail("无效的反馈类型", 400));
    return res.json(ok(await listAdminFeedback({
      status,
      type,
      hasReply: normalizeHasReply(req.query.hasReply),
      keyword: typeof req.query.keyword === "string" ? req.query.keyword : undefined,
      offset: req.query.offset,
      limit: req.query.limit,
    })));
  } catch (error) {
    const message = error instanceof Error ? error.message : "读取反馈列表失败";
    return res.status(500).json(fail(message, 500));
  }
});

adminFeedbackRouter.get("/:id", async (req, res) => {
  try {
    const id = normalizeId(req.params.id);
    if (!id) return res.status(400).json(fail("无效的反馈 ID", 400));
    const feedback = (await readAdminFeedbackDetail(id));
    if (!feedback) return res.status(404).json(fail("反馈不存在", 404));
    return res.json(ok(feedback));
  } catch (error) {
    const message = error instanceof Error ? error.message : "读取反馈详情失败";
    return res.status(500).json(fail(message, 500));
  }
});

adminFeedbackRouter.patch("/:id/status", async (req, res) => {
  const id = normalizeId(req.params.id);
  if (!id) return res.status(400).json(fail("无效的反馈 ID", 400));
  const status = normalizeStatus(req.body?.status);
  if (!status) return res.status(400).json(fail("状态必须为 pending 或 processed", 400));
  if (!PATCHABLE_STATUSES.includes(status as (typeof PATCHABLE_STATUSES)[number])) {
    return res.status(400).json(fail("已回复状态只能通过回复操作产生", 400));
  }
  try {
    const result = (await updateAdminFeedbackStatus(id, status));
    if (!result.ok) {
      return res.status(result.reason === "not_found" ? 404 : 409).json(fail(result.message, result.reason === "not_found" ? 404 : 409));
    }
    return res.json(ok(result.detail, status === "processed" ? "反馈已关闭" : "反馈已恢复为待处理"));
  } catch (error) {
    const message = error instanceof Error ? error.message : "更新反馈状态失败";
    return res.status(500).json(fail(message, 500));
  }
});

adminFeedbackRouter.post("/:id/reply", async (req, res) => {
  const id = normalizeId(req.params.id);
  if (!id) return res.status(400).json(fail("无效的反馈 ID", 400));
  const parsed = parseReplyInput(req.body);
  if ("error" in parsed) return res.status(400).json(fail(parsed.error, 400));
  try {
    return res.json(ok(await replyToFeedback(id, parsed), "回复已发送"));
  } catch (error) {
    if (error instanceof FeedbackReplyError) {
      if (error.kind === "not_found") return res.status(404).json(fail(error.message, 404));
      if (error.kind === "invalid_image") return res.status(400).json(fail(error.message, 400));
      return res.status(409).json(fail(error.message, 409));
    }
    const message = error instanceof Error ? error.message : "回复反馈失败";
    return res.status(500).json(fail(message, 500));
  }
});

adminFeedbackRouter.post("/:id/reply-images/upload-token", async (req, res) => {
  const id = normalizeId(req.params.id);
  if (!id) return res.status(400).json(fail("无效的反馈 ID", 400));
  const body = req.body as Record<string, unknown>;
  const fileName = String(body?.fileName ?? "").trim();
  const fileSize = Number(body?.fileSize);
  const mimeType = String(body?.mimeType ?? "").trim();
  if (!fileName || !Number.isFinite(fileSize)) {
    return res.status(400).json(fail("fileName、fileSize 不能为空", 400));
  }
  try {
    assertFeedbackReplyable(await readAdminFeedbackState(id));
    return res.json(ok(await createFeedbackReplyImageToken({ feedbackId: id, fileName, fileSize, mimeType }, "admin:" + getAdminAuth(req).username), "上传凭证已生成"));
  } catch (error) {
    const message = error instanceof Error ? error.message : "生成回复图片上传凭证失败";
    return res.status(400).json(fail(message, 400));
  }
});

adminFeedbackRouter.post("/:id/reply-images/complete", async (req, res) => {
  const id = normalizeId(req.params.id);
  if (!id) return res.status(400).json(fail("无效的反馈 ID", 400));
  const body = req.body as Record<string, unknown>;
  const bucket = String(body?.bucket ?? "").trim();
  const key = String(body?.key ?? "").trim();
  const fileName = String(body?.fileName ?? "").trim();
  const mimeType = String(body?.mimeType ?? "").trim();
  const fileSize = Number(body?.fileSize);
  if (!bucket || !key || !fileName || !Number.isFinite(fileSize)) {
    return res.status(400).json(fail("回复图片登记参数不完整", 400));
  }
  try {
    assertFeedbackReplyable(await readAdminFeedbackState(id));
    const record = await completeFeedbackReplyImageUpload({
      feedbackId: id,
      bucket,
      key,
      fileName,
      mimeType,
      fileSize,
    }, "admin:" + getAdminAuth(req).username);
    return res.json(ok(record, "回复图片已登记"));
  } catch (error) {
    const message = error instanceof Error ? error.message : "登记回复图片失败";
    return res.status(400).json(fail(message, 400));
  }
});

adminFeedbackRouter.delete("/:id", async (req, res) => {
  const id = normalizeId(req.params.id);
  if (!id) return res.status(400).json(fail("无效的反馈 ID", 400));
  try {
    for (const path of await readFeedbackAttachmentPaths(id)) {
      const fileId = feedbackImageId(path);
      if (fileId) await deleteFeedbackImage(fileId);
    }
    await deleteFeedbackReplyImages(id, await readFeedbackReplyFileIds(id), true);
    const result = (await deleteAdminFeedback(id));
    if (!result.deleted) return res.status(404).json(fail("反馈不存在", 404));
    return res.json(ok(null, "反馈已删除"));
  } catch (error) {
    const message = error instanceof Error ? error.message : "删除反馈失败";
    return res.status(500).json(fail(message, 500));
  }
});
