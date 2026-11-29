import { Router } from "express";
import {
  normalizeFeedbackFormConfig,
  readFeedbackFormConfig,
  saveFeedbackFormConfig,
} from "../../services/feedbackFormConfigService";
import { fail, ok } from "../../types/response";

export const adminFeedbackConfigRouter = Router();

adminFeedbackConfigRouter.get("/", async (_req, res) => {
  try {
    return res.json(ok(await readFeedbackFormConfig()));
  } catch (error) {
    const message = error instanceof Error ? error.message : "读取反馈表单配置失败";
    return res.status(500).json(fail(message, 500));
  }
});

adminFeedbackConfigRouter.put("/", async (req, res) => {
  const normalized = normalizeFeedbackFormConfig(req.body);
  if (!normalized.ok) return res.status(400).json(fail(normalized.message, 400));
  try {
    return res.json(ok(await saveFeedbackFormConfig(normalized.value), "反馈表单配置已保存"));
  } catch (error) {
    const message = error instanceof Error ? error.message : "保存反馈表单配置失败";
    return res.status(500).json(fail(message, 500));
  }
});
