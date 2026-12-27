import { preparePendingKgDevice } from "./kgContributionDevice";
import { getAppDb } from "../../db/appDb";
import { readAppConfig } from "../../db/configStore";
import { addContributionValidationLog, type SubmissionRow } from "../../db/musicContributionStore";
import { evaluateContributionDiagnostic } from "./contributionValidation";
import { readContributionPolicy } from "../../db/system/credentialContributionPolicyStore";
import { CredentialContributeError, readPendingSubmission, decideContributionSubmission } from "./contributeService";
import { diagnoseCredential, isDiagnosticSource } from "./diagnosticUpstream";
import type { CredentialDiagnosticStep } from "./diagnosticTypes";

/** 完整返回上游诊断回包供管理员排查。 */
export function publicSubmissionDiagnosticStep(step: CredentialDiagnosticStep) {
  let body: unknown = null;
  if (step.response?.body) {
    try { body = JSON.parse(step.response.body); }
    catch { body = step.response.body; }
  }
  return { path: step.path, httpStatus: step.response?.status ?? null, headers: step.response?.headers ?? {}, setCookies: step.response?.setCookies ?? [], body, truncated: step.response?.truncated ?? false, error: step.error };
}

export async function runSubmissionDiagnostic(id: string, actor?: string) {
  const db = getAppDb();
  const { row, cookie } = await readPendingSubmission(db, id);
  if (!isDiagnosticSource(row.source)) throw new CredentialContributeError("该音源暂不支持手动检查", 422);
  const { bootstrap } = await readAppConfig();
  const startedAt = Date.now();
  const steps: CredentialDiagnosticStep[] = [];
  let deviceCookie:string;
  try { deviceCookie=await preparePendingKgDevice(row,cookie); }
  catch { await addContributionValidationLog(db, {credentialId:row.credential_id,userId:row.user_id,source:row.source,trigger:"manual_recheck",result:"unknown",reason:"账号设备注册暂不可用",actor,detail:{submissionId:id,upstreamSteps:steps},now:Date.now()}); return {loginStatus:"unavailable",loginMessage:"账号设备注册暂不可用",membershipStatus:"unknown",membershipReason:"账号设备注册暂不可用",accountId:null,vipExpiresAt:null,vipDetails:[],durationMs:Date.now()-startedAt,checkedAt:Date.now(),steps:[]}; }
  const login = await diagnoseCredential(row.source, "membership", deviceCookie, bootstrap, { onStep: step => steps.push(step) });
  const checkedAt = Date.now();
  const durationMs = checkedAt - startedAt;
  const check = evaluateContributionDiagnostic(login, durationMs, steps);
  await addContributionValidationLog(db, {credentialId:row.credential_id,userId:row.user_id,source:row.source,trigger:"manual_recheck",result:check.status,reason:check.reason,actor,detail:{...check.detail,submissionId:id},now:checkedAt});
  const current = await db.queryOne<Pick<SubmissionRow, "decision" | "candidate_encrypted">>(
    "SELECT decision,candidate_encrypted FROM music_credential_submissions WHERE id=?", [id]);
  if (current?.decision !== "pending" || current.candidate_encrypted !== row.candidate_encrypted) {
    throw new CredentialContributeError("投稿已处理或已更新，请刷新列表", 409);
  }
  const policy=await readContributionPolicy(db);
  let autoApproved=false;
  if(check.status==="passed"&&policy.autoApprove&&policy.autoSources.includes(row.source)){
    const reviewed=await decideContributionSubmission(id,{decision:"approved",reason:"复检通过，按当前策略自动审核"},"system",{candidateEncrypted:row.candidate_encrypted,cookie:deviceCookie,check});
    autoApproved=reviewed.decision==="approved";
  }
  return {
    autoApproved,
    loginStatus: login.status === "partial" ? "valid" : login.status,
    loginMessage: login.status === "partial" ? "账号登录有效" : login.message,
    membershipStatus: check.status,
    membershipReason: check.reason,
    accountId: login.profile?.accountId ?? null,
    vipExpiresAt: login.profile?.vipExpiresAt ?? null,
    vipDetails: login.profile?.vipDetails ?? [],
    durationMs,
    checkedAt,
    steps: steps.map(publicSubmissionDiagnosticStep),
  };
}
