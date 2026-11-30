import { Router, type Request, type Response, type NextFunction } from "express";
import { CredentialKeyError } from "../../services/musicCredentials/secret";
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
      if (error instanceof CredentialKeyError) return res.status(503).json(fail(error.message, 503));
      // 只记录经过白名单筛选的数据库错误标识，不记录原始异常、SQL、参数或 Cookie。
      const code = error && typeof error === "object" && "code" in error && typeof error.code === "string" ? error.code : "";
      const known = /^(?:DB_[A-Z_]+|ER_[A-Z_]+|SQLITE_[A-Z_]+|ERR_SQLITE_ERROR|ECONNREFUSED|ETIMEDOUT)$/.test(code) ? code : "UNKNOWN";
      console.warn("[music-credentials] 管理操作失败", { code: known });
      if (known === "DB_SCHEMA_NOT_READY" || known === "ER_NO_SUCH_TABLE" || (known === "ERR_SQLITE_ERROR" && error instanceof Error && /no such table: (?:music_source_credentials|music_source_credential_logs|scheduled_tasks|runtime_configs)\b/.test(error.message))) {
        return res.status(503).json(fail("音源凭据数据库结构未就绪，请检查 Schema 迁移状态", 503));
      }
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
