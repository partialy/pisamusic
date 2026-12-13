import { Router } from "express";
import { configManager } from "../config/configManager";
import { INTERFACE_MANAGEMENT_URL_KEY, normalizeInterfaceManagementUrl } from "../config/interfaceManagement";
import { fail, ok } from "../types/response";

export const adminInterfaceManagementRouter = Router();
adminInterfaceManagementRouter.use((_req, res, next) => {
  res.setHeader("Cache-Control", "no-store");
  next();
});
adminInterfaceManagementRouter.get("/config", (_req, res) => {
  return res.json(ok({ url: configManager.get(INTERFACE_MANAGEMENT_URL_KEY, "") }));
});
adminInterfaceManagementRouter.put("/config", async (req, res) => {
  let url: string;
  try { url = normalizeInterfaceManagementUrl(req.body?.url); }
  catch { return res.status(400).json(fail("请输入不含账号密码、查询参数或锚点的完整 HTTP/HTTPS 地址", 400)); }
  try {
    await configManager.setMany([{ key: INTERFACE_MANAGEMENT_URL_KEY, value: url }]);
    return res.json(ok({ url }, "面板地址已保存"));
  } catch { return res.status(500).json(fail("面板地址保存失败", 500)); }
});
