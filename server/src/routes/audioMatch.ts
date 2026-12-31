import { Router } from "express";
import { requireModulePermission } from "../middleware/requireModulePermission";
import { AudioMatchError, matchAudioPcm, type AudioMatchMode } from "../services/audioMatch/audioMatchService";
import { fail, ok } from "../types/response";

export const audioMatchRouter = Router();
audioMatchRouter.use(requireModulePermission("song_recognition"));

audioMatchRouter.post("/match", async (req, res) => {
  try {
    const body = req.body && typeof req.body === "object" ? (req.body as Record<string, unknown>) : {};
    const pcmBase64 = typeof body.pcmBase64 === "string" ? body.pcmBase64 : "";
    const rawMode = typeof body.mode === "string" ? body.mode.trim().toLowerCase() : "dual";
    const mode: AudioMatchMode = rawMode === "wy" || rawMode === "kg" ? rawMode : "dual";

    const result = await matchAudioPcm({ pcmBase64, mode });
    res.json(ok(result));
  } catch (err) {
    if (err instanceof AudioMatchError) {
      res.status(err.statusCode).json(fail(err.message, err.statusCode));
      return;
    }
    const message = err instanceof Error ? err.message : "听歌识曲服务暂时不可用";
    res.status(500).json(fail(message, 500));
  }
});
