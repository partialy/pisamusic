import { Router, type Response } from "express";
import { getUserAuth, requireUserJwt } from "../middleware/requireUserJwt";
import {
  deleteClientNotification,
  getClientNotificationDetail,
  getClientNotificationSummary,
  listClientNotifications,
  markAllClientNotificationsRead,
  markClientNotificationRead,
  NotificationError,
} from "../services/notificationService";
import { fail, ok } from "../types/response";

export const notificationsRouter = Router();

notificationsRouter.use(requireUserJwt);

function handleError(res: Response, error: unknown, fallback: string) {
  if (error instanceof NotificationError) {
    return res.status(error.status).json(fail(error.message, error.status));
  }
  console.error("[notifications]", fallback, error);
  return res.status(500).json(fail(fallback, 500));
}

notificationsRouter.get("/summary", async (req, res) => {
  try {
    return res.json(ok(await getClientNotificationSummary(getUserAuth(req).userId)));
  } catch (error) {
    return handleError(res, error, "读取通知未读数失败");
  }
});

notificationsRouter.get("/", async (req, res) => {
  try {
    return res.json(ok(await listClientNotifications(getUserAuth(req).userId, req.query as Record<string, unknown>)));
  } catch (error) {
    return handleError(res, error, "读取站内通知列表失败");
  }
});

notificationsRouter.post("/read-all", async (req, res) => {
  try {
    const body = (req.body && typeof req.body === "object" ? req.body : {}) as Record<string, unknown>;
    return res.json(ok(await markAllClientNotificationsRead(getUserAuth(req).userId, body.category)));
  } catch (error) {
    return handleError(res, error, "全部标记已读失败");
  }
});

notificationsRouter.get("/:id", async (req, res) => {
  try {
    const markRead = req.query.markRead !== "0" && req.query.markRead !== "false";
    return res.json(ok(await getClientNotificationDetail(getUserAuth(req).userId, String(req.params.id ?? ""), markRead)));
  } catch (error) {
    return handleError(res, error, "读取通知详情失败");
  }
});

notificationsRouter.post("/:id/read", async (req, res) => {
  try {
    return res.json(ok(await markClientNotificationRead(getUserAuth(req).userId, String(req.params.id ?? ""))));
  } catch (error) {
    return handleError(res, error, "标记通知已读失败");
  }
});

notificationsRouter.delete("/:id", async (req, res) => {
  try {
    return res.json(ok(await deleteClientNotification(getUserAuth(req).userId, String(req.params.id ?? ""))));
  } catch (error) {
    return handleError(res, error, "删除通知失败");
  }
});
