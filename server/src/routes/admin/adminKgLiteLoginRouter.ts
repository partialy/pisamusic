import { Router, type Request, type Response } from "express";
import { getAdminAuth } from "../../middleware/requireAdminJwt";
import { CredentialAdminError } from "../../services/musicCredentials/adminService";
import {
  cancelKgLiteLogin,
  checkKgLiteLogin,
  commitKgLiteLogin,
  getKgLiteLoginSettings,
  saveKgLiteLoginSettings,
  startKgLiteLogin,
  verifyKgLiteLogin,
} from "../../services/musicCredentials/kgLiteLoginDiagnostic";
import { loginOwner } from "../../services/musicCredentials/loginSession";
import { CredentialKeyError } from "../../services/musicCredentials/secret";
import { fail, ok } from "../../types/response";

export const adminKgLiteLoginRouter = Router();
const owner = (req: Request) => loginOwner(getAdminAuth(req).username, req.headers.authorization ?? "");

function route(action: (req: Request) => unknown) {
  return async (req: Request, res: Response) => {
    try { return res.json(ok(await action(req))); }
    catch (error) {
      if (error instanceof CredentialAdminError) return res.status(error.status).json(fail(error.message, error.status));
      if (error instanceof CredentialKeyError) return res.status(503).json(fail(error.message, 503));
      return res.status(500).json(fail("概念版登录联调失败，请检查服务配置", 500));
    }
  };
}

adminKgLiteLoginRouter.get("/settings", route(getKgLiteLoginSettings));
adminKgLiteLoginRouter.put("/settings", route(req => saveKgLiteLoginSettings(req.body)));
adminKgLiteLoginRouter.post("/sessions", route(req => startKgLiteLogin(owner(req), req.body)));
adminKgLiteLoginRouter.post("/sessions/:id/qr/check", route(req => checkKgLiteLogin(owner(req), String(req.params.id))));
adminKgLiteLoginRouter.post("/sessions/:id/sms/verify", route(req => verifyKgLiteLogin(owner(req), String(req.params.id), req.body)));
adminKgLiteLoginRouter.post("/sessions/:id/commit", route(req => commitKgLiteLogin(owner(req), String(req.params.id), req.body)));
adminKgLiteLoginRouter.delete("/sessions/:id", route(req => cancelKgLiteLogin(owner(req), String(req.params.id))));
