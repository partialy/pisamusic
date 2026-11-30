import { Router, type Request, type Response, type NextFunction } from "express";
import { fail, ok } from "../../types/response";
import { CredentialAdminError, createAdminCredential, getAdminCredentialSettings, listAdminCredentials,
  replaceAdminCredentialCookie, saveAdminCredentialSettings, updateAdminCredential } from "../../services/musicCredentials/adminService";

import { queueCredentialRefresh, TaskAdminError } from "../../services/scheduledTasks/taskService";

export const adminMusicCredentialsRouter = Router();
adminMusicCredentialsRouter.use((_req, res, next) => { res.set("Cache-Control", "private, no-store"); next(); });
function route(action: (req: Request) => Promise<unknown>) {
  return async (req: Request, res: Response, _next: NextFunction) => {
    try { return res.json(ok(await action(req))); }
    catch (error) {
      if (error instanceof CredentialAdminError || error instanceof TaskAdminError) return res.status(error.status).json(fail(error.message, error.status));
      // 上游/数据库异常可能含敏感参数，不将原始异常传给通用日志。
      return res.status(500).json(fail("音源凭据操作失败，请检查服务端配置", 500));
    }
  };
}
adminMusicCredentialsRouter.get("/settings", route(() => getAdminCredentialSettings()));
adminMusicCredentialsRouter.put("/settings", route(req => saveAdminCredentialSettings(req.body)));
adminMusicCredentialsRouter.get("/", route(req => listAdminCredentials(req.query.source, req.query.offset, req.query.limit)));
adminMusicCredentialsRouter.post("/", route(req => createAdminCredential(req.body)));
adminMusicCredentialsRouter.patch("/:id", route(req => updateAdminCredential(String(req.params.id), req.body)));
adminMusicCredentialsRouter.put("/:id/cookie", route(req => replaceAdminCredentialCookie(String(req.params.id), req.body)));
adminMusicCredentialsRouter.post("/:id/refresh", route(req => queueCredentialRefresh(String(req.params.id))));
