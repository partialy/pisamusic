import { Router } from "express";
import { getAdminAuth } from "../middleware/requireAdminJwt";
import {
  completeDiscoverImage,
  createDiscoverImageToken,
  DiscoverImageError,
} from "../services/discoverImageService";
import {
  DiscoverNativeValidationError,
  readAdminDiscoverNativeLayout,
  saveManagedDiscoverNativeLayout,
} from "../services/discoverNativeService";
import { fail, ok } from "../types/response";

export const adminDiscoverNativeRouter = Router();

adminDiscoverNativeRouter.get("/", async (_req, res) => {
  try {
    return res.json(ok(await readAdminDiscoverNativeLayout()));
  } catch (e) {
    return res.status(500).json(fail(e instanceof Error ? e.message : "读取发现页配置失败", 500));
  }
});

adminDiscoverNativeRouter.put("/", async (req, res) => {
  try {
    return res.json(ok(await saveManagedDiscoverNativeLayout(req.body), "发现页原生配置已保存"));
  } catch (e) {
    const status = e instanceof DiscoverNativeValidationError ? 400 : 500;
    return res.status(status).json(fail(e instanceof Error ? e.message : "保存发现页配置失败", status));
  }
});

adminDiscoverNativeRouter.post("/image/upload-token", async (req, res) => {
  try {
    return res.json(ok(await createDiscoverImageToken(req.body, "admin:" + getAdminAuth(req).username)));
  } catch (e) {
    const status = e instanceof DiscoverImageError ? e.status : 400;
    return res.status(status).json(fail(e instanceof Error ? e.message : "创建图片上传凭证失败", status));
  }
});

adminDiscoverNativeRouter.post("/image/complete", async (req, res) => {
  try {
    return res.json(ok(await completeDiscoverImage(req.body, "admin:" + getAdminAuth(req).username)));
  } catch (e) {
    const status = e instanceof DiscoverImageError ? e.status : 400;
    return res.status(status).json(fail(e instanceof Error ? e.message : "核验图片失败", status));
  }
});
