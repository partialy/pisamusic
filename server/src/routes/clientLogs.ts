import { Router } from "express";
import { getClientLoggingPolicy } from "../config/clientLoggingPolicy";
import {
  ClientLogValidationError,
  ingestClientLogBatch,
  normalizeClientLogBatchInput,
} from "../db/clientLogStore";
import { getUserAuth, requireUserJwt } from "../middleware/requireUserJwt";
import { fail, ok } from "../types/response";

export const clientLogsRouter = Router();

/**
 * 通用客户端日志批量上报：强制 requireUserJwt，拒绝未登录访客（Q3），
 * 并校验当前服务端全局/自动/手动上报策略。
 */
clientLogsRouter.post("/batches", requireUserJwt, async (req, res) => {
  try {
    const auth = getUserAuth(req);
    const headerDeviceId =
      typeof req.headers["x-pm-device-id"] === "string"
        ? req.headers["x-pm-device-id"]
        : null;
    const { input, payloadBytes } = normalizeClientLogBatchInput(req.body, headerDeviceId);

    const policy = getClientLoggingPolicy();
    if (!policy.enabled) {
      return res.status(403).json(fail("客户端日志功能已停用（POLICY_DISABLED）", 403));
    }
    if (input.triggerMode === "auto" && !policy.autoUploadEnabled) {
      return res.status(403).json(fail("自动上报策略未开启（AUTO_UPLOAD_DISABLED）", 403));
    }
    if (input.triggerMode === "manual" && !policy.manualUploadEnabled) {
      return res.status(403).json(fail("手动上报策略未开启（MANUAL_UPLOAD_DISABLED）", 403));
    }

    const result = await ingestClientLogBatch(input, payloadBytes, auth.userId, policy);
    return res.json(ok(result, "客户端日志上报成功"));
  } catch (error) {
    if (error instanceof ClientLogValidationError) {
      return res.status(400).json(fail(error.message, 400));
    }
    const message = error instanceof Error ? error.message : "客户端日志上报失败";
    return res.status(500).json(fail(message, 500));
  }
});
