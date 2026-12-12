import { preparePendingKgDevice } from "./kgContributionDevice";
import { getAppDb } from "../../db/appDb";
import { readAppConfig } from "../../db/configStore";
import type { SubmissionRow } from "../../db/musicContributionStore";
import { evaluateContributionDiagnostic } from "./contributionValidation";
import { readContributionPolicy } from "../../db/system/credentialContributionPolicyStore";
import { CredentialContributeError, readPendingSubmission, decideContributionSubmission } from "./contributeService";
import { diagnoseCredential, isDiagnosticSource } from "./diagnosticUpstream";
import type { CredentialDiagnosticStep } from "./diagnosticTypes";

const groups = new Set(["data", "identity", "account", "profile", "associator", "musicPackage", "redplus"]);
const values = new Set(["code", "status", "error_code", "errcode", "expired", "svip", "vip", "huge_vip",
  "huge_vip_end", "is_vip", "vip_type", "vip_end_time", "vip_expire_time", "expireTime", "now",
  "anonymousUser", "anonimousUser"]);
const messages = new Set(["msg", "message", "errmsg", "error_msg"]);
const allowedMessages = new Set(["ok", "success", "params invalid", "操作失败", "未登录", "登录已过期"]);

function safeBody(value: unknown, depth = 0): Record<string, unknown> | null {
  if (!value || typeof value !== "object" || Array.isArray(value) || depth > 5) return null;
  const result: Record<string, unknown> = {};
  for (const [key, item] of Object.entries(value)) {
    if (groups.has(key)) {
      if (item === null) result[key] = null;
      else {
        const nested = safeBody(item, depth + 1);
        if (nested && Object.keys(nested).length) result[key] = nested;
      }
    } else if (values.has(key) && (item === null || typeof item === "boolean" ||
        (typeof item === "number" && Number.isFinite(item)) ||
        (typeof item === "string" && /^(?:-?\d{1,16}|true|false|\d{4}-\d{2}-\d{2}(?:[ T]\d{2}:\d{2}:\d{2})?)$/.test(item)))) {
      result[key] = item;
    } else if (messages.has(key) && typeof item === "string") {
      result[key] = allowedMessages.has(item.toLowerCase()) ? item : "[已隐藏]";
    }
  }
  return result;
}

/** 待审回包只保留协议判定字段，不传输响应头、Cookie 或任意文本。 */
export function publicSubmissionDiagnosticStep(step: CredentialDiagnosticStep) {
  let body: Record<string, unknown> | null = null;
  if (step.response && !step.response.truncated) {
    try { body = safeBody(JSON.parse(step.response.body)); }
    catch { /* 非 JSON 响应只显示状态码。 */ }
  }
  return { path: step.path, httpStatus: step.response?.status ?? null, body,
    truncated: step.response?.truncated ?? false, error: step.error };
}

export async function runSubmissionDiagnostic(id: string) {
  const db = getAppDb();
  const { row, cookie } = await readPendingSubmission(db, id);
  if (!isDiagnosticSource(row.source)) throw new CredentialContributeError("该音源暂不支持手动检查", 422);
  const { bootstrap } = await readAppConfig();
  const startedAt = Date.now();
  const steps: CredentialDiagnosticStep[] = [];
  let deviceCookie:string;
  try { deviceCookie=await preparePendingKgDevice(row,cookie); }
  catch { return {loginStatus:"unavailable",loginMessage:"账号设备注册暂不可用",membershipStatus:"unknown",membershipReason:"账号设备注册暂不可用",accountId:null,vipExpiresAt:null,durationMs:Date.now()-startedAt,checkedAt:Date.now(),steps:[]}; }
  const login = await diagnoseCredential(row.source, "membership", deviceCookie, bootstrap, { onStep: step => steps.push(step) });
  const checkedAt = Date.now();
  const current = await db.queryOne<Pick<SubmissionRow, "decision" | "candidate_encrypted">>(
    "SELECT decision,candidate_encrypted FROM music_credential_submissions WHERE id=?", [id]);
  if (current?.decision !== "pending" || current.candidate_encrypted !== row.candidate_encrypted) {
    throw new CredentialContributeError("投稿已处理或已更新，请刷新列表", 409);
  }
  const durationMs = checkedAt - startedAt;
  const check = evaluateContributionDiagnostic(login, durationMs);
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
    durationMs,
    checkedAt,
    steps: steps.map(publicSubmissionDiagnosticStep),
  };
}
