import { Router } from "express";
import { allowsDevH5HttpOrigin, H5ApiProxyConflictError, H5ApiProxyValidationError } from "../config/h5ApiProxyPolicy";
import { getH5ApiProxyPolicy, saveH5ApiProxyPolicy } from "../services/h5ApiProxyService";
import { fail, ok } from "../types/response";
import { getBusinessApiManifest } from "./businessApi";

export const adminH5ApiProxyRouter = Router();
adminH5ApiProxyRouter.get("/manifest", (_req, res) => {
  res.set("Cache-Control", "no-store");
  res.json(ok(getBusinessApiManifest()));
});
adminH5ApiProxyRouter.get("/", async (_req, res, next) => {
  res.set("Cache-Control", "no-store");
  try { res.json(ok({ ...await getH5ApiProxyPolicy(), allowHttpOrigin: allowsDevH5HttpOrigin() })); } catch (error) { next(error); }
});
adminH5ApiProxyRouter.put("/", async (req, res, next) => {
  res.set("Cache-Control", "no-store");
  try {
    res.json(ok({ ...await saveH5ApiProxyPolicy(req.body, req.body?.version), allowHttpOrigin: allowsDevH5HttpOrigin() }, "H5 请求代理配置已保存"));
  } catch (error) {
    if (error instanceof H5ApiProxyValidationError) return res.status(400).json(fail(error.message, 400));
    if (error instanceof H5ApiProxyConflictError) return res.status(409).json(fail(error.message, 409));
    next(error);
  }
});
