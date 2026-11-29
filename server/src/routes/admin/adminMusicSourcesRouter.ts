import { Router } from "express";
import { MusicSourcesValidationError } from "../../config/musicSources";
import { MusicSourcesConflictError } from "../../db/system/musicSourcesStore";
import { getAdminMusicSources, updateAdminMusicSources } from "../../services/musicSourcesService";
import { clearMusicCache, deleteMusicCacheEntries, listMusicCacheEntries, MusicCacheRequestError } from "../../services/musicLinks/cacheAdmin";
import { getMusicLinkOverview } from "../../services/musicLinks/stats";
import { fail, ok } from "../../types/response";

export const adminMusicSourcesRouter = Router();

adminMusicSourcesRouter.get("/cache-overview", async (req, res, next) => {
  res.set("Cache-Control", "private, no-store");
  try {
    res.json(ok(await getMusicLinkOverview(req.query.days)));
  } catch (error) {
    next(error);
  }
});

/** 兼容旧后台构建：保留累计口径的简化响应。 */
adminMusicSourcesRouter.get("/cache-stats", async (_req, res, next) => {
  res.set("Cache-Control", "private, no-store");
  try {
    const overview = await getMusicLinkOverview(7);
    res.json(ok({ ...overview.cumulative, top: overview.top }));
  } catch (error) {
    next(error);
  }
});

adminMusicSourcesRouter.get("/cache-entries", async (_req, res, next) => {
  res.set("Cache-Control", "private, no-store");
  try {
    res.json(ok(await listMusicCacheEntries()));
  } catch (error) {
    next(error);
  }
});

adminMusicSourcesRouter.post("/cache-entries/delete", async (req, res, next) => {
  try {
    res.json(ok(await deleteMusicCacheEntries(req.body?.keys), "缓存已删除"));
  } catch (error) {
    if (error instanceof MusicCacheRequestError) return res.status(400).json(fail(error.message, 400));
    next(error);
  }
});

adminMusicSourcesRouter.post("/cache-entries/clear", async (_req, res, next) => {
  try {
    res.json(ok(await clearMusicCache(), "取链缓存已清空"));
  } catch (error) {
    next(error);
  }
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
