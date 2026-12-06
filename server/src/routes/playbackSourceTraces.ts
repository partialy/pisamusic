import { Router } from "express";
import {
  insertPlaybackSourceTraces,
  normalizePlaybackSourceTraceBatchInput,
  PlaybackSourceTraceValidationError,
} from "../db/playbackSourceTraceStore";
import { tokenFromRequest, verifyUserToken } from "../middleware/requireUserJwt";
import { fail, ok } from "../types/response";

export const playbackSourceTracesRouter = Router();

playbackSourceTracesRouter.post("/", async (req, res) => {
  try {
    const headerDeviceId =
      typeof req.headers["x-pm-device-id"] === "string"
        ? req.headers["x-pm-device-id"]
        : null;
    const input = normalizePlaybackSourceTraceBatchInput(req.body, headerDeviceId);
    const user = await verifyUserToken(tokenFromRequest(req));
    const result = await insertPlaybackSourceTraces(input, user?.id ?? null);
    return res.json(ok(result, "换源流程记录上报成功"));
  } catch (error) {
    if (error instanceof PlaybackSourceTraceValidationError) {
      return res.status(400).json(fail(error.message, 400));
    }
    const message = error instanceof Error ? error.message : "换源流程记录上报失败";
    return res.status(500).json(fail(message, 500));
  }
});
