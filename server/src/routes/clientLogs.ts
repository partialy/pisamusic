import { Router } from "express";
import {
  ClientLogValidationError,
  ingestClientLogBatch,
  normalizeClientLogBatchInput,
} from "../db/clientLogStore";
import { getUserAuth, requireUserJwt } from "../middleware/requireUserJwt";
import { fail, ok } from "../types/response";

export const clientLogsRouter = Router();

/**
 * 通用客户端日志批量上报：强制 requireUserJwt，拒绝未登录访客（Q3）。
 */
clientLogsRouter.post("/batches", requireUserJwt, async (req, res) => {
  try {
    const auth = getUserAuth(req);
    const headerDeviceId =
      typeof req.headers["x-pm-device-id"] === "string"
        ? req.headers["x-pm-device-id"]
        : null;
    const { input, payloadBytes } = normalizeClientLogBatchInput(req.body, headerDeviceId);
    const result = await ingestClientLogBatch(input, payloadBytes, auth.userId);
    return res.json(ok(result, "客户端日志上报成功"));
  } catch (error) {
    if (error instanceof ClientLogValidationError) {
      return res.status(400).json(fail(error.message, 400));
    }
    const message = error instanceof Error ? error.message : "客户端日志上报失败";
    return res.status(500).json(fail(message, 500));
  }
});
