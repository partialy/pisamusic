import { Router, type Response } from "express";
import { getAdminAuth } from "../middleware/requireAdminJwt";
import {
  listAdminNotificationCampaigns,
  listAdminNotificationTemplates,
  NotificationError,
  resetAdminNotificationTemplate,
  saveAdminNotificationTemplate,
  sendAdminNotificationCampaign,
} from "../services/notificationService";
import { fail, ok } from "../types/response";

export const adminNotificationsRouter = Router();

function handleError(res: Response, error: unknown, fallback: string) {
  if (error instanceof NotificationError) {
    return res.status(error.status).json(fail(error.message, error.status));
  }
  console.error("[admin-notifications]", fallback, error);
  return res.status(500).json(fail(fallback, 500));
}

adminNotificationsRouter.get("/templates", async (_req, res) => {
  try {
    return res.json(ok(await listAdminNotificationTemplates()));
  } catch (error) {
    return handleError(res, error, "读取通知模板失败");
  }
});

adminNotificationsRouter.put("/templates/:code", async (req, res) => {
  try {
    const body = (req.body && typeof req.body === "object" ? req.body : {}) as Record<string, unknown>;
    const saved = await saveAdminNotificationTemplate(
      String(req.params.code ?? ""),
      body,
      getAdminAuth(req).username,
    );
    return res.json(ok(saved, "通知模板已保存"));
  } catch (error) {
    return handleError(res, error, "保存通知模板失败");
  }
});

adminNotificationsRouter.post("/templates/:code/reset", async (req, res) => {
  try {
    const reset = await resetAdminNotificationTemplate(String(req.params.code ?? ""));
    return res.json(ok(reset, "通知模板已恢复默认"));
  } catch (error) {
    return handleError(res, error, "恢复默认模板失败");
  }
});

adminNotificationsRouter.post("/send", async (req, res) => {
  try {
    const body = (req.body && typeof req.body === "object" ? req.body : {}) as Record<string, unknown>;
    const campaign = await sendAdminNotificationCampaign(body, getAdminAuth(req).username);
    return res.json(ok(campaign, "站内通知已发送"));
  } catch (error) {
    return handleError(res, error, "发送站内通知失败");
  }
});

adminNotificationsRouter.get("/campaigns", async (req, res) => {
  try {
    return res.json(ok(await listAdminNotificationCampaigns(req.query as Record<string, unknown>)));
  } catch (error) {
    return handleError(res, error, "读取发送记录失败");
  }
});
