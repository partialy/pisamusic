import { Router } from "express";
import { getAdminAuth, type AdminAuthedRequest } from "../middleware/requireAdminJwt";
import { runBusinessDomainReplace } from "../services/businessDomainReplaceService";
import {
  BusinessPagesValidationError,
  createAdminPreviewSessionToken,
  getBusinessPagesManifest,
  readBusinessDomain,
  saveBusinessDomain,
} from "../services/businessPagesService";
import { fail, ok } from "../types/response";

export const adminBusinessPagesRouter = Router();

adminBusinessPagesRouter.get("/config", (_req, res) => {
  try {
    return res.json(ok({ domain: readBusinessDomain() }));
  } catch (e) {
    const message = e instanceof Error ? e.message : "读取业务域名配置失败";
    return res.status(500).json(fail(message, 500));
  }
});

adminBusinessPagesRouter.put("/config", async (req, res) => {
  try {
    const domain = (req.body as Record<string, unknown> | null)?.domain;
    return res.json(ok(await saveBusinessDomain(domain), "业务域名已保存"));
  } catch (e) {
    if (e instanceof BusinessPagesValidationError) {
      return res.status(400).json(fail(e.message, 400));
    }
    const message = e instanceof Error ? e.message : "保存业务域名失败";
    return res.status(500).json(fail(message, 500));
  }
});

adminBusinessPagesRouter.get("/manifest", async (req, res) => {
  try {
    const host = req.get("host")?.trim();
    const fallbackOrigin = host ? `${req.protocol}://${host}` : undefined;
    const data = await getBusinessPagesManifest({
      domainOverride: req.query.domain,
      fallbackOrigin,
    });
    return res.json(ok(data));
  } catch (e) {
    if (e instanceof BusinessPagesValidationError) {
      return res.status(400).json(fail(e.message, 400));
    }
    const message = e instanceof Error ? e.message : "获取 H5 页面清单失败";
    return res.status(500).json(fail(message, 500));
  }
});

adminBusinessPagesRouter.post("/preview-token", async (req, res) => {
  try {
    const { username } = getAdminAuth(req as AdminAuthedRequest);
    const data = await createAdminPreviewSessionToken(username);
    return res.json(ok(data));
  } catch (e) {
    if (e instanceof BusinessPagesValidationError) {
      return res.status(400).json(fail(e.message, 400));
    }
    const message = e instanceof Error ? e.message : "签发预览令牌失败";
    return res.status(500).json(fail(message, 500));
  }
});

adminBusinessPagesRouter.post("/replace-domain/preview", async (req, res) => {
  try {
    return res.json(ok(await runBusinessDomainReplace(req.body, true)));
  } catch (e) {
    if (e instanceof BusinessPagesValidationError) {
      return res.status(400).json(fail(e.message, 400));
    }
    const message = e instanceof Error ? e.message : "预览域名替换失败";
    return res.status(500).json(fail(message, 500));
  }
});

adminBusinessPagesRouter.post("/replace-domain/apply", async (req, res) => {
  try {
    return res.json(ok(await runBusinessDomainReplace(req.body, false), "批量域名替换完成"));
  } catch (e) {
    if (e instanceof BusinessPagesValidationError) {
      return res.status(400).json(fail(e.message, 400));
    }
    const message = e instanceof Error ? e.message : "批量域名替换失败";
    return res.status(500).json(fail(message, 500));
  }
});
