import { Router } from "express";
import { MusicSourcesValidationError } from "../../config/musicSources";
import { MusicSourcesConflictError } from "../../db/system/musicSourcesStore";
import { getAdminMusicSources, updateAdminMusicSources } from "../../services/musicSourcesService";
import { getMusicLinkStats } from "../../services/musicLinks/stats";
import { fail, ok } from "../../types/response";

export const adminMusicSourcesRouter = Router();

adminMusicSourcesRouter.get("/cache-stats", async (_req, res) => {
  res.set("Cache-Control", "private, no-store");
  res.json(ok(await getMusicLinkStats()));
});

adminMusicSourcesRouter.get("/", async (_req, res, next) => {
  try {
    res.json(ok(await getAdminMusicSources()));
  } catch (error) {
    next(error);
  }
});

adminMusicSourcesRouter.put("/", async (req, res, next) => {
  try {
    res.json(ok(await updateAdminMusicSources(req.body?.config, req.body?.revision), "音源配置已保存"));
  } catch (error) {
    if (error instanceof MusicSourcesConflictError) return res.status(409).json(fail(error.message, 409));
    if (error instanceof MusicSourcesValidationError) return res.status(400).json(fail(error.message, 400));
    next(error);
  }
});
