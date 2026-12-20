import { getFireflyActivitySettings, saveFireflyActivitySettings } from "../../services/musicCredentials/fireflyActivityService";
import { getGrowthSettings, saveGrowthSettings, getGrowthOverview, getGrowthLogs, getGrowthAudit } from "../../services/musicCredentials/contributorGrowthAdminService";
import { previewRewardBatch, grantHistoricalRewards } from "../../services/musicCredentials/contributionRewardOperations";
import { getAppDb } from "../../db/appDb";
import { MusicCredentialStore } from "../../db/musicCredentialStore";
import { RefreshHistoryStore } from "../../services/musicCredentials/refreshHistory";
import { Router, type Request, type Response, type NextFunction } from "express";
import { CredentialKeyError } from "../../services/musicCredentials/secret";
import { exportAdminCredentials, importAdminCredentials, previewAdminCredentialImport } from "../../services/musicCredentials/transferService";
import { fail, ok } from "../../types/response";
import { getAdminAuth } from "../../middleware/requireAdminJwt";
import { adminKgLiteLoginRouter } from "./adminKgLiteLoginRouter";
import { CredentialContributeError, decideContributionSubmission } from "../../services/musicCredentials/contributeService";
import { runSubmissionDiagnostic } from "../../services/musicCredentials/submissionDiagnostic";
import { getContributionPolicy, getPoolTasks, getValidationLogDetail, pageContributionAdmin, recheckContributionByAdmin,
  retryContributionReward, runPoolTask, saveContributionPolicy } from "../../services/musicCredentials/contributionAdminService";
import { CredentialAdminError, checkAdminCredential20028, createAdminCredential, deleteAdminCredential, disableAdminCredential20028, getAdminCredentialDiagnostic, getAdminCredentialDiagnosticResponse, getAdminCredentialSettings, getContributionLoginMode, listAdminCredentials,
  replaceAdminCredentialCookie, restoreAdminCredential20028, runAdminCredentialDiagnostic, saveAdminCredentialSettings, saveContributionLoginMode, updateAdminCredential } from "../../services/musicCredentials/adminService";

import { backfillCredentialRefreshTasks, getCredentialRefreshTask, queueCredentialRefresh, saveCredentialRefreshTask, TaskAdminError } from "../../services/scheduledTasks/taskService";


import { loginCapabilities, getLoginConfig, saveLoginConfig, loginOwner, startLogin, getLogin, requestLoginSms, confirmLoginSms, commitLogin, cancelLogin } from "../../services/musicCredentials/loginSession";
export const adminMusicCredentialsRouter = Router();
adminMusicCredentialsRouter.use((_req, res, next) => { res.set("Cache-Control", "private, no-store"); next(); });
adminMusicCredentialsRouter.use("/kg-lite/login", adminKgLiteLoginRouter);
function route(action: (req: Request) => Promise<unknown>) {
  return async (req: Request, res: Response, _next: NextFunction) => {
    try { return res.json(ok(await action(req))); }
    catch (error) {
      if (error instanceof CredentialAdminError || error instanceof CredentialContributeError || error instanceof TaskAdminError) return res.status(error.status).json(fail(error.message, error.status));
      if (error instanceof CredentialKeyError) return res.status(503).json(fail(error.message, 503));
      // 只记录经过白名单筛选的数据库错误标识，不记录原始异常、SQL、参数或 Cookie。
      const code = error && typeof error === "object" && "code" in error && typeof error.code === "string" ? error.code : "";
      const known = /^(?:DB_[A-Z_]+|ER_[A-Z_]+|SQLITE_[A-Z_]+|ERR_SQLITE_ERROR|ECONNREFUSED|ETIMEDOUT)$/.test(code) ? code : "UNKNOWN";
      console.warn("[music-credentials] 管理操作失败", { code: known, error: error instanceof Error ? { message: error.message, stack: error.stack } : error });
      if (known === "DB_SCHEMA_NOT_READY" || known === "ER_NO_SUCH_TABLE" || (known === "ERR_SQLITE_ERROR" && error instanceof Error && /no such table: (?:music_source_credentials|music_source_credential_logs|music_contributors|music_credential_contributions|music_credential_identities|music_credential_submissions|music_credential_validation_logs|music_credential_usage_events|music_credential_daily_stats|music_credential_reward_logs|music_credential_reward_policies|music_contributor_growth|music_credential_growth_daily_stats|music_contributor_growth_policies|music_contributor_growth_audit|scheduled_tasks|runtime_configs)\b/.test(error.message))) {
        return res.status(503).json(fail("音源凭据数据库结构未就绪，请检查 Schema 迁移状态", 503));
      }
      return res.status(500).json(fail("音源凭据操作失败，请检查服务端配置", 500));
    }
  };
}
const owner = (req: Request) => loginOwner(getAdminAuth(req).username, req.headers.authorization || "");
adminMusicCredentialsRouter.get("/login/capabilities", route(() => loginCapabilities()));
adminMusicCredentialsRouter.get("/contribution/login-mode", route(() => getContributionLoginMode()));
adminMusicCredentialsRouter.put("/contribution/login-mode", route(req => saveContributionLoginMode(req.body)));
adminMusicCredentialsRouter.get("/login/settings/:source", route(req => getLoginConfig(req.params.source)));
adminMusicCredentialsRouter.put("/login/settings/:source", route(req => saveLoginConfig(req.params.source, req.body)));
adminMusicCredentialsRouter.post("/login/sessions", route(req => startLogin(owner(req),req.body)));
adminMusicCredentialsRouter.get("/login/sessions/:id", route(req => getLogin(owner(req),String(req.params.id))));
adminMusicCredentialsRouter.post("/login/sessions/:id/sms/send", route(req => requestLoginSms(owner(req),String(req.params.id),req.body)));
adminMusicCredentialsRouter.post("/login/sessions/:id/sms/verify", route(req => confirmLoginSms(owner(req),String(req.params.id),req.body)));
adminMusicCredentialsRouter.post("/login/sessions/:id/commit", route(req => commitLogin(owner(req),String(req.params.id),req.body)));
adminMusicCredentialsRouter.delete("/login/sessions/:id", route(async req => cancelLogin(owner(req),String(req.params.id))));
adminMusicCredentialsRouter.get("/settings", route(() => getAdminCredentialSettings()));
adminMusicCredentialsRouter.put("/settings", route(req => saveAdminCredentialSettings(req.body)));
adminMusicCredentialsRouter.get("/growth-settings", route(() => getGrowthSettings()));
adminMusicCredentialsRouter.put("/growth-settings", route(req => saveGrowthSettings(req.body,getAdminAuth(req).username)));
adminMusicCredentialsRouter.get("/growth-overview", route(() => getGrowthOverview()));
adminMusicCredentialsRouter.get("/growth-logs", route(req => getGrowthLogs(req.query)));
adminMusicCredentialsRouter.get("/growth-audit", route(req => getGrowthAudit(req.query)));
adminMusicCredentialsRouter.get("/activity-settings", route(() => getFireflyActivitySettings()));
adminMusicCredentialsRouter.put("/activity-settings", route(req => saveFireflyActivitySettings(req.body)));
adminMusicCredentialsRouter.get("/pool-settings", route(() => getContributionPolicy()));
adminMusicCredentialsRouter.put("/pool-settings", route(req => saveContributionPolicy(req.body)));
adminMusicCredentialsRouter.get("/submissions", route(req => pageContributionAdmin("submissions", req.query)));
adminMusicCredentialsRouter.get("/validation-logs", route(req => pageContributionAdmin("validation", req.query)));
adminMusicCredentialsRouter.get("/validation-logs/:id", route(req => getValidationLogDetail(String(req.params.id))));
adminMusicCredentialsRouter.post("/reward-logs/preview", route(req => previewRewardBatch(req.body)));
adminMusicCredentialsRouter.post("/reward-logs/backfill", route(req => grantHistoricalRewards(req.body)));
adminMusicCredentialsRouter.get("/reward-logs", route(req => pageContributionAdmin("rewards", req.query)));
adminMusicCredentialsRouter.get("/contributors", route(req => pageContributionAdmin("people", req.query)));
adminMusicCredentialsRouter.get("/pool-tasks", route(() => getPoolTasks()));
adminMusicCredentialsRouter.post("/pool-tasks/:kind/run", route(req => runPoolTask(String(req.params.kind))));
adminMusicCredentialsRouter.post("/submissions/:id/diagnostic", route(req => runSubmissionDiagnostic(String(req.params.id), getAdminAuth(req).username)));
adminMusicCredentialsRouter.post("/submissions/:id/review", route(req =>
  decideContributionSubmission(String(req.params.id), req.body, getAdminAuth(req).username)));
adminMusicCredentialsRouter.post("/reward-logs/:id/:day/retry", route(req =>
  retryContributionReward(String(req.params.id), String(req.params.day))));
adminMusicCredentialsRouter.post("/:id/validate", route(req =>
  recheckContributionByAdmin(String(req.params.id), req.body, getAdminAuth(req).username)));
adminMusicCredentialsRouter.post("/transfer/export", route(req =>
  exportAdminCredentials(req.body, getAdminAuth(req).username)));
adminMusicCredentialsRouter.post("/transfer/preview", route(req => previewAdminCredentialImport(req.body)));
adminMusicCredentialsRouter.post("/transfer/import", route(req =>
  importAdminCredentials(req.body, getAdminAuth(req).username)));
adminMusicCredentialsRouter.get("/", route(req => listAdminCredentials(req.query)));
adminMusicCredentialsRouter.post("/", route(req => createAdminCredential(req.body)));
adminMusicCredentialsRouter.patch("/:id", route(req => updateAdminCredential(String(req.params.id), req.body)));
adminMusicCredentialsRouter.put("/:id/cookie", route(req => replaceAdminCredentialCookie(String(req.params.id), req.body)));
adminMusicCredentialsRouter.delete("/:id", route(req => deleteAdminCredential(String(req.params.id))));
adminMusicCredentialsRouter.get("/:id/diagnostic", route(req => getAdminCredentialDiagnostic(String(req.params.id))));
adminMusicCredentialsRouter.get("/:id/diagnostic/response", route(req => getAdminCredentialDiagnosticResponse(String(req.params.id), req.query.checkedAt)));
adminMusicCredentialsRouter.post("/:id/diagnostic", route(req => runAdminCredentialDiagnostic(String(req.params.id), req.body)));
adminMusicCredentialsRouter.post("/:id/check-20028", route(req => checkAdminCredential20028(String(req.params.id), req.body)));
adminMusicCredentialsRouter.post("/:id/disable-20028", route(req => disableAdminCredential20028(String(req.params.id), req.body, getAdminAuth(req).username)));
adminMusicCredentialsRouter.post("/:id/restore-20028", route(req => restoreAdminCredential20028(String(req.params.id), req.body, getAdminAuth(req).username)));
adminMusicCredentialsRouter.post("/:id/refresh", route(req => queueCredentialRefresh(String(req.params.id))));
adminMusicCredentialsRouter.post("/refresh-tasks/backfill", route(req => backfillCredentialRefreshTasks(req.query.after)));
adminMusicCredentialsRouter.get("/:id/refresh-task", route(req => getCredentialRefreshTask(String(req.params.id))));
adminMusicCredentialsRouter.put("/:id/refresh-task", route(req => saveCredentialRefreshTask(String(req.params.id), req.body)));
adminMusicCredentialsRouter.get("/:id/refresh-history", route(async req => {
  const offset = Math.max(0, Math.min(10000000, Math.floor(Number(req.query.offset) || 0)));
  const limit = Math.max(1, Math.min(100, Math.floor(Number(req.query.limit) || 20)));
  const id = String(req.params.id), db = getAppDb();
  if (!await new MusicCredentialStore(db).read(id)) throw new CredentialAdminError("账号不存在", 404);
  const result = await new RefreshHistoryStore(db).page(id, offset, limit);
  return { ...result, offset, limit, hasMore: offset + limit < result.total };
}));
adminMusicCredentialsRouter.get("/:id/refresh-history/:runId/response", route(async req => {
  const response = await new RefreshHistoryStore(getAppDb()).response(String(req.params.id), String(req.params.runId));
  if (!response) throw new CredentialAdminError("该记录未保存原始响应", 404);
  return response;
}));
adminMusicCredentialsRouter.get("/:id/refresh-status", route(async req => {
  const taskId = String(req.query.taskId ?? ""), revision = Number(req.query.taskRevision), runId = typeof req.query.runId === "string" ? req.query.runId : undefined;
  if (!taskId || !Number.isSafeInteger(revision) || revision < 1) throw new CredentialAdminError("刷新任务参数无效");
  const result = await new RefreshHistoryStore(getAppDb()).status(String(req.params.id), taskId, revision, runId);
  if (!result) throw new CredentialAdminError("刷新任务不存在", 404);
  return result;
}));

/** 管理员主动查看自己维护的凭据；继承 adminRouter 的 JWT 校验和 no-store。 */
adminMusicCredentialsRouter.get("/:id/cookie", route(async req => {
  const result = await new MusicCredentialStore(getAppDb()).readSecret(String(req.params.id));
  if (!result) throw new CredentialAdminError("账号不存在", 404);
  return { cookie: result.cookie };
}));
