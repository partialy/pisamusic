import { Router, type Response } from "express";
import { getUserAuth, requireUserJwt, type UserAuthedRequest } from "../middleware/requireUserJwt";
import { CredentialContributeError, contributeUserCredential } from "../services/musicCredentials/contributeService";
import { CredentialKeyError } from "../services/musicCredentials/secret";
import { fail, ok } from "../types/response";

export const musicCredentialsRouter = Router();

musicCredentialsRouter.use((_req, res, next) => {
  res.set("Cache-Control", "private, no-store");
  next();
});

musicCredentialsRouter.post("/contribute", requireUserJwt, async (req: UserAuthedRequest, res: Response) => {
  try {
    const data = await contributeUserCredential(getUserAuth(req).user, req.body);
    return res.json(ok(data, "投稿成功，感谢您的贡献，奖励会审核通过后下发。"));
  } catch (error) {
    if (error instanceof CredentialContributeError) {
      return res.status(error.status).json(fail(error.message, error.code));
    }
    if (error instanceof CredentialKeyError) {
      return res.status(503).json(fail(error.message, 503));
    }
    const code = error && typeof error === "object" && "code" in error && typeof error.code === "string" ? error.code : "";
    const known = /^(?:DB_[A-Z_]+|ER_[A-Z_]+|SQLITE_[A-Z_]+|ERR_SQLITE_ERROR|ECONNREFUSED|ETIMEDOUT)$/.test(code) ? code : "UNKNOWN";
    console.warn("[music-credentials] 用户投稿失败", { code: known });
    if (known === "DB_SCHEMA_NOT_READY" || known === "ER_NO_SUCH_TABLE" || (known === "ERR_SQLITE_ERROR" && error instanceof Error && /no such table: (?:music_source_credentials|music_source_credential_logs)\b/.test(error.message))) {
      return res.status(503).json(fail("音源凭据服务暂未就绪，请稍后再试", 503));
    }
    return res.status(500).json(fail("投稿失败，请稍后重试", 500));
  }
});
