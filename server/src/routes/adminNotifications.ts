import { Router, type Response } from "express";
import { getAdminAuth } from "../middleware/requireAdminJwt";
import {
  deleteAdminNotificationCampaign,
  deleteAdminNotificationRecord,
  listAdminNotificationCampaigns,
  listAdminNotificationRecords,
  listAdminNotificationTemplates,
  NotificationError,
  resetAdminNotificationTemplate,
  saveAdminNotificationTemplate,
  sendAdminNotificationCampaign,
  setAdminNotificationTemplateEnabled,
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

adminNotificationsRouter.patch("/templates/:code/enabled", async (req, res) => {
  try {
    const body = (req.body && typeof req.body === "object" ? req.body : {}) as Record<string, unknown>;
    if (typeof body.enabled !== "boolean") {
      return res.status(400).json(fail("enabled 必须为布尔值", 400));
    }
    const updated = await setAdminNotificationTemplateEnabled(
      String(req.params.code ?? ""),
      body.enabled,
      getAdminAuth(req).username,
    );
    return res.json(ok(updated, body.enabled ? "已开启该事件通知" : "已关闭该事件通知"));
  } catch (error) {
    return handleError(res, error, "切换通知开关失败");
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

adminNotificationsRouter.delete("/campaigns/:id", async (req, res) => {
  try {
    const result = await deleteAdminNotificationCampaign(String(req.params.id ?? ""));
    return res.json(ok(result, "发送记录及对应站内通知已删除"));
  } catch (error) {
    return handleError(res, error, "删除发送记录失败");
  }
});

adminNotificationsRouter.get("/records", async (req, res) => {
  try {
    return res.json(ok(await listAdminNotificationRecords(req.query as Record<string, unknown>)));
  } catch (error) {
    return handleError(res, error, "读取用户通知明细失败");
  }
});

adminNotificationsRouter.delete("/records/:id", async (req, res) => {
  try {
    const result = await deleteAdminNotificationRecord(String(req.params.id ?? ""));
    return res.json(ok(result, "站内通知已删除"));
  } catch (error) {
    return handleError(res, error, "删除站内通知失败");
  }
});
