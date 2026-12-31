import { getUserRewardHistory } from "../services/musicCredentials/contributionRewardOperations";
import { getAppDb } from "../db/appDb";
import { readFireflyLeaderboard } from "../db/musicContributionLeaderboardStore";
import { Router, type Request, type Response } from "express";
import { getUserAuth, requireUserJwt, tokenFromRequest, verifyUserToken, type UserAuthedRequest } from "../middleware/requireUserJwt";
import { CredentialContributeError, contributeUserCredential, getUserContributions, precheckUserCredential,
  readUserCredentialSubmission, withdrawUserCredential } from "../services/musicCredentials/contributeService";
import { Appeal20028Error, appealCredential20028 } from "../services/musicCredentials/kg20028Service";
import { CredentialKeyError } from "../services/musicCredentials/secret";
import { contributionLogin, recoverContributionLogin } from "../services/musicCredentials/contributionLoginService";
import { requireModulePermission } from "../middleware/requireModulePermission";
import { fail, ok } from "../types/response";

export const musicCredentialsRouter = Router();
musicCredentialsRouter.use(requireModulePermission("firefly"));

musicCredentialsRouter.use((_req, res, next) => {
  res.set("Cache-Control", "private, no-store");
  next();
});

function route(handler: (req: UserAuthedRequest, res: Response) => Promise<unknown>) {
  return async (req: UserAuthedRequest, res: Response) => {
  try {
    await handler(req, res);
  } catch (error) {
    if (error instanceof CredentialContributeError) {
      return res.status(error.status).json(fail(error.message, error.code));
    }
    if (error instanceof Appeal20028Error) {
      return res.status(error.status).json({ ...fail(error.message, error.status), errorCode: error.code });
    }
    if (error instanceof CredentialKeyError) {
      return res.status(503).json(fail(error.message, 503));
    }
    const code = error && typeof error === "object" && "code" in error && typeof error.code === "string" ? error.code : "";
    const known = /^(?:DB_[A-Z_]+|ER_[A-Z_]+|SQLITE_[A-Z_]+|ERR_SQLITE_ERROR|ECONNREFUSED|ETIMEDOUT)$/.test(code) ? code : "UNKNOWN";
    console.warn("[music-credentials] 用户投稿失败", { code: known });
    if (known === "DB_SCHEMA_NOT_READY" || known === "ER_NO_SUCH_TABLE" || (known === "ERR_SQLITE_ERROR" && error instanceof Error && /no such table: (?:music_source_credentials|music_source_credential_logs|music_contributors|music_credential_contributions|music_credential_identities|music_credential_submissions|music_credential_validation_logs|music_credential_usage_events|music_credential_daily_stats|music_credential_reward_logs|music_credential_reward_policies|music_contributor_growth|music_credential_growth_daily_stats|music_contributor_growth_policies)\b/.test(error.message))) {
      return res.status(503).json(fail("音源凭据服务暂未就绪，请稍后再试", 503));
    }
    return res.status(500).json(fail("投稿操作失败，请稍后重试", 500));
  }
  };
}

function optionalAuthRoute(handler: (req: Request, res: Response) => Promise<unknown>) {
  return async (req: Request, res: Response) => {
    try {
      await handler(req, res);
    } catch (error) {
      if (error instanceof CredentialContributeError) {
        return res.status(error.status).json(fail(error.message, error.code));
      }
      if (error instanceof CredentialKeyError) {
        return res.status(503).json(fail(error.message, 503));
      }
      const code = error && typeof error === "object" && "code" in error && typeof error.code === "string" ? error.code : "";
      const known = /^(?:DB_[A-Z_]+|ER_[A-Z_]+|SQLITE_[A-Z_]+|ERR_SQLITE_ERROR|ECONNREFUSED|ETIMEDOUT)$/.test(code) ? code : "UNKNOWN";
      console.warn("[music-credentials] 查询贡献榜失败", { code: known });
      if (known === "DB_SCHEMA_NOT_READY" || known === "ER_NO_SUCH_TABLE" || (known === "ERR_SQLITE_ERROR" && error instanceof Error && /no such table:/.test(error.message))) {
        return res.status(503).json(fail("音源凭据服务暂未就绪，请稍后再试", 503));
      }
      return res.status(500).json(fail("查询贡献榜失败，请稍后重试", 500));
    }
  };
}

musicCredentialsRouter.get("/v2/leaderboard", optionalAuthRoute(async (req, res) => {
  const rawToken = tokenFromRequest(req);
  const user = rawToken ? await verifyUserToken(rawToken) : null;
  if (rawToken && !user) {
    return res.status(401).json(fail("账号登录已失效，请重新登录", 401));
  }
  return res.json(ok(await readFireflyLeaderboard(getAppDb(), user?.id ?? null, 2)));
}));

musicCredentialsRouter.use(requireUserJwt);
musicCredentialsRouter.get("/leaderboard", route(async (req, res) =>
  res.json(ok(await readFireflyLeaderboard(getAppDb(), getUserAuth(req).userId, 1)))));
musicCredentialsRouter.get("/login/capabilities", route(async (_req,res) => res.json(ok(await contributionLogin.capabilities()))));
musicCredentialsRouter.post("/login/sessions", route(async (req,res) => res.json(ok(await contributionLogin.start(getUserAuth(req).user,req.body)))));
musicCredentialsRouter.get("/login/sessions/:id", route(async (req,res) => res.json(ok(await recoverContributionLogin(getUserAuth(req).user,String(req.params.id))))));
musicCredentialsRouter.post("/login/sessions/:id/sms/send", route(async (req,res) => res.json(ok(await contributionLogin.sms(getUserAuth(req).user,String(req.params.id),req.body?.phone)))));
musicCredentialsRouter.post("/login/sessions/:id/sms/verify", route(async (req,res) => res.json(ok(await contributionLogin.verify(getUserAuth(req).user,String(req.params.id),req.body?.code,req.body?.selectedUserid)))));
musicCredentialsRouter.delete("/login/sessions/:id", route(async (req,res) => res.json(ok(contributionLogin.cancel(getUserAuth(req).userId,String(req.params.id))))));
musicCredentialsRouter.post("/contribute", route(async (req, res) => {
  const data = await contributeUserCredential(getUserAuth(req).user, req.body);
  if (data.decision === "no_vip" || data.decision === "expired") {
    return res.status(422).json({ ...fail(data.reason ?? "三方账号已失效，请重新登录后投稿", 422), data });
  }
  return res.json(ok(data, data.decision === "approved" ? (data.enabled ? "校验通过，投稿人身份已生效。" : data.reason ?? "校验通过，账号仍处于停用状态。") : "投稿成功，等待审核。"));
}));
musicCredentialsRouter.post("/precheck", route(async (req, res) =>
  res.json(ok(await precheckUserCredential(getUserAuth(req).user.id, req.body)))));
musicCredentialsRouter.get("/rewards/history", route(async (req,res) => res.json(ok(await getUserRewardHistory(getUserAuth(req).userId, req.query.offset, req.query.limit, req.query.source)))));
musicCredentialsRouter.get("/mine", route(async (req, res) =>
  res.json(ok(await getUserContributions(getUserAuth(req).user.id, req.query.offset, req.query.limit)))));
musicCredentialsRouter.get("/submissions/:id", route(async (req, res) =>
  res.json(ok(await readUserCredentialSubmission(getUserAuth(req).user.id, String(req.params.id))))));
musicCredentialsRouter.post("/:id/withdraw", route(async (req, res) =>
  res.json(ok(await withdrawUserCredential(getUserAuth(req).user.id, String(req.params.id))))));
musicCredentialsRouter.post("/:id/appeal-20028", route(async (req, res) => {
  const notificationId = typeof req.body?.notificationId === "string" ? req.body.notificationId.trim() : "";
  const result = await appealCredential20028(getUserAuth(req).user.id, String(req.params.id), {
    notificationId: notificationId || undefined,
  });
  return res.json(ok(result, result.message));
}));
