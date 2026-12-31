import { Router, type NextFunction, type Request, type Response } from "express";
import { randomUUID } from "node:crypto";
import multer from "multer";
import {
  insertFeedback,
  listClientFeedback,
  markFeedbackRepliesRead,
  readClientFeedbackDetail,
} from "../db/feedbackStore";
import { deviceMessageIdentityFromRequest } from "../middleware/deviceMessageToken";
import { getUserAuth, requireUserJwt, type UserAuthedRequest } from "../middleware/requireUserJwt";
import {
  FEEDBACK_REMARK_MAX_LENGTH,
  readFeedbackFormConfig,
  type FeedbackFormConfig,
} from "../services/feedbackFormConfigService";
import { deleteFeedbackImage, FEEDBACK_IMAGE_PATH, finishFeedbackImage, prepareFeedbackImage, relayFeedbackImage } from "../services/feedbackImageService";
import { requireModulePermission } from "../middleware/requireModulePermission";
import { fail, ok } from "../types/response";

export const feedbackRouter = Router();

const ALLOWED_MIMES = new Set(["image/jpeg", "image/png", "image/webp"]);
const FEEDBACK_ID_RE = /^[A-Za-z0-9_-]{1,128}$/;
const MAX_MARK_READ_IDS = 200;

/** 表单字段问题统一走 400，其余异常仍按 500 处理 */
class FeedbackSubmitValidationError extends Error {}

function formatMegabytes(bytes: number): string {
  const mb = bytes / (1024 * 1024);
  return Number.isInteger(mb) ? `${mb}MB` : `${mb.toFixed(1)}MB`;
}

type FeedbackFile = Express.Multer.File;

function buildUpload(config: FeedbackFormConfig, userId: string) {
  const storage: multer.StorageEngine = {
    _handleFile(_req, file, callback) {
      void relayFeedbackImage(userId, file.stream, file.mimetype, config.maxImageBytes).then(
        image => callback(null, { filename: image.id, size: image.size }), error => callback(error),
      );
    },
    _removeFile(_req, file, callback) {
      void deleteFeedbackImage(file.filename, userId).then(() => callback(null), error => callback(error));
    },
  };
  return multer({
    storage,
    limits: { fileSize: config.maxImageBytes, files: config.maxImages },
    fileFilter: (_req, file, cb) => {
      if (ALLOWED_MIMES.has(file.mimetype)) cb(null, true);
      else cb(new Error("INVALID_IMAGE_TYPE"));
    },
  });
}

function handleMulterErr(err: unknown, res: Response, next: NextFunction, config: FeedbackFormConfig) {
  if (!err) {
    next();
    return;
  }
  if (err instanceof Error && err.message === "INVALID_IMAGE_TYPE") {
    res.status(400).json(fail("仅支持 JPEG、PNG、WebP 图片", 400));
    return;
  }
  const me = err as { code?: string };
  if (me.code === "LIMIT_FILE_SIZE") {
    res.status(400).json(fail(`单张图片不能超过 ${formatMegabytes(config.maxImageBytes)}`, 400));
    return;
  }
  if (me.code === "LIMIT_FILE_COUNT" || me.code === "LIMIT_UNEXPECTED_FILE") {
    res.status(400).json(fail(`最多上传 ${config.maxImages} 张图片`, 400));
    return;
  }
  next(err);
}

function parseDeviceJson(raw: unknown): Record<string, unknown> {
  if (typeof raw !== "string" || raw.length === 0) return {};
  try {
    const parsed = JSON.parse(raw) as unknown;
    return parsed && typeof parsed === "object" && !Array.isArray(parsed)
      ? parsed as Record<string, unknown>
      : {};
  } catch {
    return {};
  }
}

/** 设备信息仅用于后台排查，不参与反馈归属 */
async function resolveSubmitDevice(req: Request): Promise<{
  device: Record<string, unknown>;
  deviceKind: "android" | "desktop" | null;
  deviceId: string | null;
}> {
  const device = parseDeviceJson(req.body?.device);
  const deviceToken = await deviceMessageIdentityFromRequest(req);
  if (deviceToken) {
    return { device, deviceKind: deviceToken.kind, deviceId: deviceToken.deviceId };
  }
  const serverDeviceId = typeof device.serverDeviceId === "string" ? device.serverDeviceId.trim() : "";
  if (serverDeviceId && serverDeviceId.length <= 191) {
    return { device, deviceKind: "android", deviceId: serverDeviceId };
  }
  return { device, deviceKind: null, deviceId: null };
}

type SubmitFields = { feedbackType: string; description: string; remark: string | null };

function validateSubmitFields(req: Request, config: FeedbackFormConfig): SubmitFields {
  const feedbackType = String(req.body?.feedback_type ?? "").trim();
  const description = String(req.body?.description ?? "").trim();
  const remarkRaw = String(req.body?.remark ?? "").trim();

  if (!feedbackType) throw new FeedbackSubmitValidationError("请选择反馈类型");
  if (!config.types.some((item) => item.value === feedbackType)) {
    throw new FeedbackSubmitValidationError("无效的反馈类型");
  }
  if (description.length < 1 || description.length > config.maxDescriptionLength) {
    throw new FeedbackSubmitValidationError(`问题描述长度应为 1-${config.maxDescriptionLength} 字`);
  }
  if (remarkRaw.length > FEEDBACK_REMARK_MAX_LENGTH) {
    throw new FeedbackSubmitValidationError(`备注长度不能超过 ${FEEDBACK_REMARK_MAX_LENGTH} 字`);
  }
  return { feedbackType, description, remark: remarkRaw.length > 0 ? remarkRaw : null };
}

function validateUploadedFiles(files: FeedbackFile[], config: FeedbackFormConfig): void {
  if (files.length > config.maxImages) {
    throw new FeedbackSubmitValidationError(`最多上传 ${config.maxImages} 张图片`);
  }
  for (const file of files) {
    if (!ALLOWED_MIMES.has(file.mimetype)) throw new FeedbackSubmitValidationError("不支持的图片格式");
    if (file.size > config.maxImageBytes) {
      throw new FeedbackSubmitValidationError(`单张图片不能超过 ${formatMegabytes(config.maxImageBytes)}`);
    }
  }
}

async function saveFeedbackFromRequest(
  req: UserAuthedRequest,
  config: FeedbackFormConfig,
  directUpload = false,
): Promise<{ id: string; createdAt: string }> {
  const fields = validateSubmitFields(req, config);
  const files = (req.files as FeedbackFile[] | undefined) ?? [];
  validateUploadedFiles(files, config);

  const { userId } = getUserAuth(req);
  const imageFileIds: string[] = files.map(file => file.filename);
  if (directUpload) {
    const values: unknown = req.body?.imageSessionIds ?? [];
    if (!Array.isArray(values) || values.length > config.maxImages || new Set(values).size !== values.length ||
        values.some(id => typeof id !== "string" || !/^[a-f0-9-]{36}$/.test(id))) {
      throw new FeedbackSubmitValidationError("反馈图片上传编号不合法");
    }
    for (const session of values) imageFileIds.push(await finishFeedbackImage(session, userId, config.maxImageBytes));
  }
  const { device, deviceKind, deviceId } = await resolveSubmitDevice(req);
  const id = randomUUID();
  const createdAt = new Date().toISOString();
  await insertFeedback({
    id,
    createdAt,
    feedbackType: fields.feedbackType,
    description: fields.description,
    remark: fields.remark,
    contact: null,
    device,
    imagePaths: imageFileIds.map(id => FEEDBACK_IMAGE_PATH + id),
    imageFileIds,
    userId,
    deviceKind,
    deviceId,
  });
  return { id, createdAt };
}

/** 旧客户端继续提交 multipart，由流式存储转发至对象存储。 */
function createSubmitHandlers() {
  const readConfigAndUpload = async (req: UserAuthedRequest, res: Response, next: NextFunction) => {
    const config = await readFeedbackFormConfig();
    buildUpload(config, getUserAuth(req).userId).array("images", config.maxImages)(req, res, (err) =>
      handleMulterErr(err, res, next, config),
    );
  };

  const submit = async (req: UserAuthedRequest, res: Response) => {
    const config = await readFeedbackFormConfig();
    const files = (req.files as FeedbackFile[] | undefined) ?? [];
    try {
      return res.json(ok(await saveFeedbackFromRequest(req, config), "提交成功"));
    } catch (e) {
      await Promise.allSettled(files.map(file => deleteFeedbackImage(file.filename, getUserAuth(req).userId)));
      if (e instanceof FeedbackSubmitValidationError) {
        return res.status(400).json(fail(e.message, 400));
      }
      const msg = e instanceof Error ? e.message : "提交失败";
      return res.status(500).json(fail(msg, 500));
    }
  };

  return [requireUserJwt, readConfigAndUpload, submit] as const;
}

function readMarkReadInput(body: unknown): { all: true } | { ids: string[] } | null {
  const input = body && typeof body === "object" && !Array.isArray(body) ? body as Record<string, unknown> : {};
  if (input.all === true) return { all: true };
  if (!Array.isArray(input.ids)) return null;
  const ids = [...new Set(input.ids.filter((id): id is string => typeof id === "string" && FEEDBACK_ID_RE.test(id)))];
  if (ids.length === 0 || ids.length > MAX_MARK_READ_IDS) return null;
  return { ids };
}

feedbackRouter.get("/", requireUserJwt, async (req: UserAuthedRequest, res) => {
  try {
    const { userId } = getUserAuth(req);
    return res.json(ok(await listClientFeedback(userId, req.query.offset, req.query.limit)));
  } catch (e) {
    const msg = e instanceof Error ? e.message : "查询反馈记录失败";
    return res.status(500).json(fail(msg, 500));
  }
});

feedbackRouter.post("/replies/mark-read", requireUserJwt, async (req: UserAuthedRequest, res) => {
  const input = readMarkReadInput(req.body);
  if (!input) return res.status(400).json(fail(`请提供 all=true 或 1-${MAX_MARK_READ_IDS} 个有效反馈 ID`, 400));
  try {
    const { userId } = getUserAuth(req);
    return res.json(ok({ marked: await markFeedbackRepliesRead(userId, input) }));
  } catch (e) {
    const msg = e instanceof Error ? e.message : "标记已读失败";
    return res.status(500).json(fail(msg, 500));
  }
});

feedbackRouter.get("/:id", requireUserJwt, async (req: UserAuthedRequest, res) => {
  const id = String(req.params.id ?? "").trim();
  if (!FEEDBACK_ID_RE.test(id)) {
    return res.status(400).json(fail("无效的反馈 ID", 400));
  }
  try {
    const { userId } = getUserAuth(req);
    const item = await readClientFeedbackDetail(userId, id);
    if (!item) return res.status(404).json(fail("反馈记录不存在", 404));
    return res.json(ok(item));
  } catch (e) {
    const msg = e instanceof Error ? e.message : "查询反馈详情失败";
    return res.status(500).json(fail(msg, 500));
  }
});

feedbackRouter.post("/uploads", requireUserJwt, requireModulePermission("feedback"), async (req, res) => {
  try {
    const config = await readFeedbackFormConfig();
    const ticket = await prepareFeedbackImage(getUserAuth(req).userId, Number(req.body?.fileSize), String(req.body?.mimeType ?? ""), config.maxImageBytes);
    return res.json(ok(ticket));
  } catch (error) {
    return res.status(400).json(fail(error instanceof Error ? error.message : "生成反馈图片上传凭证失败", 400));
  }
});

feedbackRouter.post("/v3", requireUserJwt, requireModulePermission("feedback"), async (req, res) => {
  try {
    return res.json(ok(await saveFeedbackFromRequest(req, await readFeedbackFormConfig(), true), "提交成功"));
  } catch (error) {
    return res.status(400).json(fail(error instanceof Error ? error.message : "提交反馈失败", 400));
  }
});

feedbackRouter.post("/v2", requireUserJwt, requireModulePermission("feedback"), ...createSubmitHandlers().slice(1));
/** 旧路径保留：强制登录、忽略 contact，字段按当前配置校验 */
feedbackRouter.post("/", requireUserJwt, requireModulePermission("feedback"), ...createSubmitHandlers().slice(1));
