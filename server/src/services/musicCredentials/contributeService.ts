import { randomUUID } from "node:crypto";
import { saveAuthorization, activateAuthorization, readCredentialAuthorization, publicAuthorization } from "../../db/musicCredentialAuthorizationStore";
import { readGlobalContributionLoginMode, supportsClientContribution } from "../../db/system/musicCredentialLoginSettingsStore";
import { fireflyPublicConfig } from "../../db/system/fireflyActivitySettingsStore";
import { getAppDb } from "../../db/appDb";
import type { DbTransaction } from "../../db/core/types";
import {
  activateContribution, addContributionValidationLog, candidateCipherContext, findSubmission, forUpdate,
  insertContributionSubmission, readContribution, resolveContributionTarget, withdrawContribution,
  type SubmissionRow,
} from "../../db/musicContributionStore";
import { readContributorGrowth } from "../../db/musicContributorGrowthStore";
import { lockContributionUser, readContributorSummary } from "../../db/musicContributorStore";
import { beijingDay, dayAt, nextContributionPatrolAt, readContributionPolicy } from "../../db/system/credentialContributionPolicyStore";
import { type PublicUser } from "../../db/userStore";
import { buildPaginatedList, normalizePagination } from "../../utils/pagination";
import { checkWindow, contributionFingerprint, validateContribution, type ContributionCheck } from "./contributionValidation";
import { buildSnapshotFromContributionCheck, saveDiagnosticSnapshotInTx } from "./diagnosticSnapshot";
import { resolveCredentialFingerprint, validateContributedCookie } from "./fingerprint";
import { decryptCredential, encryptCredential } from "./secret";
import { isCredentialSource, type CredentialSource } from "./pool";
import { prepareKgSubmissionDevice, preparePendingKgDevice } from "./kgContributionDevice";
import { isKgDeviceSource, persistKgCredentialDevice, moveKgDevice, assertKgDeviceIdentity, normalizeKgDeviceCookie } from "./kgCredentialDevice";
import { boundRefreshTask, refreshResource, pauseBoundRefreshTask, syncBoundRefreshTask } from "./credentialRefreshSchedule";
import { sendTemplatedNotification } from "../notificationService";

export class CredentialContributeError extends Error {
  constructor(message: string, public readonly status = 400, public readonly code = status) {
    super(message);
  }
}

export function bodyRecord(body: unknown): Record<string, unknown> {
  if (!body || typeof body !== "object" || Array.isArray(body)) throw new CredentialContributeError("请求参数无效");
  return body as Record<string, unknown>;
}

function optionalId(value: unknown) {
  if (value == null) return undefined;
  if (typeof value !== "string" || !/^[a-zA-Z0-9_-]{1,64}$/.test(value)) throw new CredentialContributeError("投稿编号无效");
  return value;
}

function payload(body: unknown, serverLogin = false) {
  const input = bodyRecord(body);
  if (!isCredentialSource(input.source) && input.source !== "kg-lite") throw new CredentialContributeError("暂不支持该音源投稿");
  if(input.expectedRevision!==undefined&&(typeof input.expectedRevision!=="number"||!Number.isSafeInteger(input.expectedRevision)||input.expectedRevision<1))throw new CredentialContributeError("凭据版本无效");
  if(input.loginMode!==undefined&&input.loginMode!==(serverLogin?"server_login":"client_login"))throw new CredentialContributeError("登录方式无效");
  if (typeof input.cookie !== "string" || !input.cookie.trim() || Buffer.byteLength(input.cookie) > 16384) {
    throw new CredentialContributeError("账号凭据为空或超过大小限制");
  }
  try {
    return { source: input.source as CredentialSource, cookie: validateContributedCookie(input.source as CredentialSource, isKgDeviceSource(String(input.source))?normalizeKgDeviceCookie(input.cookie):input.cookie),
      idempotencyKey: optionalId(input.idempotencyKey), updateId: optionalId(input.updateCredentialId),
      loginMode:serverLogin?"server_login" as const:"client_login" as const,
      submissionSource:input.submissionSource==="pm"||input.submissionSource==="yixi"?input.submissionSource:serverLogin?"server":"unknown",
      clientFlow:input.clientFlow==="local_v1"?"local_v1" as const:undefined,
      consentVersion:input.consentVersion,consentAccepted:input.consentAccepted,expectedRevision:input.expectedRevision as number|undefined };
  } catch (error) {
    throw new CredentialContributeError(error instanceof Error ? error.message : "Cookie 格式无效");
  }
}

function viewSubmission(row: SubmissionRow, enabled = false) {
  return { id: row.credential_id ?? row.id, credentialId: row.credential_id, submissionId: row.id, source: row.source,
    decision: row.decision, reason: row.reason, enabled, updatedAt: Number(row.updated_at) };
}

async function currentSubmissionView(tx: DbTransaction, row: SubmissionRow) {
  const enabled = row.decision === "approved" && !!row.credential_id && Boolean(await tx.queryOne(
    "SELECT m.id FROM music_source_credentials m JOIN music_credential_contributions c ON c.credential_id=m.id WHERE m.id=? AND m.enabled=1 AND m.status<>'invalid' AND c.review_status='approved' AND c.manual_disabled=0 AND c.withdrawn_at IS NULL", [row.credential_id]));
  const task = enabled && row.credential_id ? await boundRefreshTask(tx, row.credential_id) : null;
  const credential=row.credential_id&&await tx.queryOne<{revision:number}>("SELECT revision FROM music_source_credentials WHERE id=? AND submitted_by_user_id=?",[row.credential_id,row.user_id]);
  const auth=await readCredentialAuthorization(tx,row.decision==="approved"&&row.credential_id?row.credential_id:row.id);
  return { ...viewSubmission(row, enabled), revision:credential?Number(credential.revision):null, authorization:publicAuthorization(auth), refreshScheduled: Boolean(task?.enabled && task.next_run_at != null) };
}

function duplicate(): never {
  throw new CredentialContributeError("该三方账号已在号池中。如需处理请联系作者。", 409);
}

async function reserveValidation(userId: string, source: SubmissionRow["source"], trigger: "precheck" | "submit", now: number) {
  return getAppDb().transaction(async tx => {
    if (!await lockContributionUser(tx, userId)) throw new CredentialContributeError("账号登录已失效", 401);
    const policy = await readContributionPolicy(tx);
    const rate = await tx.queryOne<{ total: number; latest: number | null }>(
      "SELECT COUNT(*) total,MAX(created_at) latest FROM music_credential_validation_logs WHERE user_id=? AND source=? AND trigger_type=? AND result='started' AND created_at>=?",
      [userId, source, trigger, dayAt(beijingDay(now), 0)],
    );
    if (Number(rate?.total ?? 0) >= policy.precheckDailyLimit || (rate?.latest && now - Number(rate.latest) < policy.precheckCooldownSec * 1000)) {
      throw new CredentialContributeError("操作太频繁，请稍后重试", 429);
    }
    await addContributionValidationLog(tx, { userId, credentialId: null, source, trigger, result: "started", now });
    return policy;
  });
}

function isLocalV1Contribution(input: ReturnType<typeof payload>) {
  return input.loginMode === "client_login" &&
    (input.clientFlow === "local_v1" || input.submissionSource === "pm" || input.submissionSource === "yixi");
}

async function requireClientMode(input:ReturnType<typeof payload>,submit:boolean){
  if(!isLocalV1Contribution(input))return;
  const db=getAppDb();
  const {loginMode}=await readGlobalContributionLoginMode(db);
  if(!supportsClientContribution(loginMode,input.source))throw new CredentialContributeError("本地授权投稿暂未开放",403);
  if(submit){const consent=await fireflyPublicConfig(db);if(input.consentAccepted!==true||input.consentVersion!==consent.consentVersion)throw new CredentialContributeError("请阅读并同意最新授权说明",422);}
}

export async function precheckUserCredential(userId: string, raw: unknown) {
  const input = payload(raw);
  await requireClientMode(input,false);
  await reserveValidation(userId, input.source, "precheck", Date.now());
  const result = await validateContribution(input.source, input.cookie);
  await addContributionValidationLog(getAppDb(), { userId, credentialId: null, source: input.source,
    trigger: "precheck", result: result.status, reason: result.reason, detail: result.detail ?? null, now: Date.now() });
  return { status: result.status, reason: result.reason, checkedAt: Date.now() };
}

export async function contributeUserCredential(user: PublicUser, raw: unknown, authorization?: { consentVersion: string; channel: "server_login" }) {
  const input = payload(raw, authorization?.channel === "server_login");
  const localV1 = isLocalV1Contribution(input);
  await requireClientMode(input,true);
  const { source } = input;
  const db = getAppDb();
  const key = input.idempotencyKey ?? randomUUID();
  if (input.idempotencyKey) {
    const prior = await findSubmission(db, user.id, key);
    if (prior) return currentSubmissionView(db, prior);
  }
  const policy = await reserveValidation(user.id, source, "submit", Date.now());
  const device = await prepareKgSubmissionDevice(source,input.cookie,user.id,input.updateId,{requireClientDfid:localV1}).catch(error=>{
    if(error instanceof CredentialContributeError)throw error;
    throw new CredentialContributeError("账号设备注册暂不可用，请稍后重试",503);
  });
  const cookie=device.cookie;
  const check = await validateContribution(source, cookie);
  const now = Date.now();
  const fingerprint = contributionFingerprint(source, cookie, check.accountId);
  const legacy = resolveCredentialFingerprint(source, cookie);
  const aliases = [...new Set([fingerprint, contributionFingerprint(source, cookie), legacy].filter((value): value is string => Boolean(value)))];
  try {
    return await db.transaction(async tx => {
      if (!await lockContributionUser(tx, user.id)) throw new CredentialContributeError("账号登录已失效", 401);
      const prior = await findSubmission(tx, user.id, key);
      if (prior) return currentSubmissionView(tx, prior);
      const targets = await resolveContributionTarget(tx, source, aliases, input.updateId);
      if (targets.length > 1 || targets.some(row => row.submitted_by_user_id !== user.id)) duplicate();
      const target = targets[0];
      if(isKgDeviceSource(source)&&(target?.id!==device.existingId|| (target&&Number(target.revision)!==device.existingRevision)))throw new CredentialContributeError("投稿账号已更新，请重新提交",409);
      const state = target && await readContribution(tx, target.id);
      if(target){const task=await boundRefreshTask(tx,target.id,true);if(task?.lease_owner)throw new CredentialContributeError("凭据刷新正在执行，请稍后重试",409); }
      if (input.updateId && (!target || input.updateId !== target.id)) throw new CredentialContributeError("投稿账号不存在", 404);
      if(input.expectedRevision!==undefined&&(!target||Number(target.revision)!==input.expectedRevision))throw new CredentialContributeError("凭据版本已更新",409);
      if (target && !input.idempotencyKey) duplicate();
      if (target && check.accountId && target.account_fingerprint && !aliases.includes(target.account_fingerprint)) {
        throw new CredentialContributeError("当前三方账号与原投稿不一致", 409);
      }
      const currentPolicy=await readContributionPolicy(tx);
      const verdict = check.status === "no_vip" || check.status === "expired" ? check.status
        : check.status === "passed" && currentPolicy.autoApprove && currentPolicy.autoSources.includes(source) ? "approved" : "pending";
      const row: SubmissionRow = {
        id: randomUUID(), user_id: user.id, credential_id: target?.id ?? null, source, idempotency_key: key,
        fingerprint, base_revision: target?.revision == null ? null : Number(target.revision), decision: verdict,
        reason: check.reason ?? null, candidate_encrypted: null, created_at: now, updated_at: now,
      };
      if (verdict === "pending") {
        // 对已有账号保留上一次可用凭据，审核通过后才原子替换。
        row.candidate_encrypted = encryptCredential(cookie, candidateCipherContext(row.id));
        const competing = await tx.queryOne("SELECT id FROM music_credential_submissions WHERE source=? AND fingerprint=? AND decision='pending' AND user_id<>? LIMIT 1",
          [source, fingerprint, user.id]);
        if (competing) duplicate();
        await tx.execute("DELETE FROM music_credential_authorizations WHERE id IN (SELECT id FROM music_credential_submissions WHERE user_id=? AND source=? AND fingerprint=? AND decision='pending')",[user.id,source,fingerprint]);
        await tx.execute("DELETE FROM music_credential_devices WHERE id IN (SELECT id FROM music_credential_submissions WHERE user_id=? AND source=? AND fingerprint=? AND decision='pending') AND id<>?",[user.id,source,fingerprint,device.priorPending??""]);
        await tx.execute("UPDATE music_credential_submissions SET decision='rejected',reason=?,candidate_encrypted=NULL,updated_at=? WHERE user_id=? AND source=? AND fingerprint=? AND decision='pending'",
          ["有更新的投稿申请", now, user.id, source, fingerprint]);
      }
      if (verdict === "approved") {
        await tx.execute("DELETE FROM music_credential_authorizations WHERE id IN (SELECT id FROM music_credential_submissions WHERE user_id=? AND source=? AND fingerprint=? AND decision='pending')",[user.id,source,fingerprint]);
        await tx.execute("DELETE FROM music_credential_devices WHERE id IN (SELECT id FROM music_credential_submissions WHERE user_id=? AND source=? AND fingerprint=? AND decision='pending') AND id<>?",[user.id,source,fingerprint,device.priorPending??""]);
        await tx.execute("UPDATE music_credential_submissions SET decision='rejected',reason=?,candidate_encrypted=NULL,updated_at=? WHERE user_id=? AND source=? AND fingerprint=? AND decision='pending'",["有更新的投稿申请",now,user.id,source,fingerprint]);
        row.credential_id = target?.id ?? randomUUID();
        const success = await activateContribution(tx, row, {
          cookie, fingerprint, name: user.email || user.phone || user.username || user.id,
          mode: "auto", check: check.status, ...checkWindow(policy, check, now), now,
        }, row.credential_id);
        if (!success) throw new CredentialContributeError("投稿账号已更新，请刷新后重试", 409);
        await saveDiagnosticSnapshotInTx(tx, row.credential_id, buildSnapshotFromContributionCheck(source, "submit", check, now));
        if (state?.manual_disabled) row.reason = "资料已校验，账号仍由管理员停用";
      }
      if(isKgDeviceSource(source)&&device.dfid){
        if(verdict==="pending"&&(!target||device.replaceBinding)){
          if(device.priorPending)await moveKgDevice(tx,device.priorPending,row.id,source,cookie);
          else await persistKgCredentialDevice(tx,row.id,source,cookie,device.dfid);
        }else if(verdict==="approved"&&row.credential_id){
          if(device.priorPending)await moveKgDevice(tx,device.priorPending,row.credential_id,source,cookie);
          else {
            if(device.replaceBinding){await assertKgDeviceIdentity(tx,row.credential_id,source,cookie);await tx.execute("DELETE FROM music_credential_devices WHERE id=?",[row.credential_id]);}
            await persistKgCredentialDevice(tx,row.credential_id,source,cookie,device.dfid);
          }
        }
      }
      if(verdict==="approved"||verdict==="pending"){
        const authId=verdict==="approved"?row.credential_id!:row.id;
        await saveAuthorization(tx,authId,{userId:user.id,source,mode:input.loginMode,submissionSource:input.submissionSource,dfidOrigin:device.dfidOrigin==="provided"?(input.loginMode==="server_login"?"server_session":"client_provided"):device.dfidOrigin,consentVersion:typeof input.consentVersion==="string"?input.consentVersion:authorization?.consentVersion??null,autoSync:false,passed:check.status==="passed",now,dfidChanged:device.replaceBinding});
        if(verdict==="approved"){const active=await tx.queryOne<{id:string;source:CredentialSource;name:string;enabled:number;revision:number}>("SELECT id,source,name,enabled,revision FROM music_source_credentials WHERE id=?",[authId]);if(active)await syncBoundRefreshTask(tx,active,cookie,{create:check.status==="passed",newCredential:true});}
      }
      await insertContributionSubmission(tx, row);
      await addContributionValidationLog(tx, { userId: user.id, credentialId: row.credential_id, source, trigger: "submit", result: check.status, reason: check.reason, detail: { ...(check.detail ?? {}), submissionId: row.id, authorization: {channel:input.loginMode,consentVersion:authorization?.consentVersion??input.consentVersion??null},submissionSource:input.submissionSource,dfidOrigin:device.dfidOrigin==="provided"?(input.loginMode==="server_login"?"server_session":"client_provided"):device.dfidOrigin }, now });
      return currentSubmissionView(tx, row);
    });
  } catch (error) {
    await addContributionValidationLog(db, {credentialId:device.existingId ?? null,userId:user.id,source,trigger:"submit",result:check.status,reason:check.reason,detail:{...check.detail,submissionFailed:true},now:Date.now()});
    if (error instanceof Error && (/Duplicate entry|UNIQUE constraint failed/.test(error.message))) duplicate();
    throw error;
  }
}

export async function readUserCredentialSubmission(userId: string, id: string) {
  const row = await getAppDb().queryOne<SubmissionRow>("SELECT * FROM music_credential_submissions WHERE user_id=? AND (id=? OR idempotency_key=?) ORDER BY created_at DESC LIMIT 1", [userId, id, id]);
  if (!row) throw new CredentialContributeError("投稿记录不存在", 404);
  return currentSubmissionView(getAppDb(), row);
}

export async function getUserContributions(userId: string, offsetValue: unknown, limitValue: unknown) {
  const db = getAppDb();
  const { offset, limit } = normalizePagination(offsetValue, limitValue);
  const [summary, accounts, submissions, count, rewards, growth, submissionCount, policy] = await Promise.all([
    readContributorSummary(db, userId),
    db.query("SELECT m.id,m.source,m.enabled,m.revision,m.last_error,c.review_status,c.check_status,c.valid_until,c.next_check_at,c.manual_disabled,c.withdrawn_at FROM music_source_credentials m LEFT JOIN music_credential_contributions c ON c.credential_id=m.id WHERE m.submitted_by_user_id=? ORDER BY m.created_at DESC,m.id LIMIT ? OFFSET ?", [userId, limit, offset]),
    db.query<SubmissionRow>("SELECT id,credential_id,source,decision,reason,updated_at FROM music_credential_submissions WHERE user_id=? ORDER BY created_at DESC,id LIMIT ? OFFSET ?", [userId, limit, offset]),
    db.queryOne<{ total: number }>("SELECT COUNT(*) total FROM music_source_credentials WHERE submitted_by_user_id=?", [userId]),
    db.query("SELECT credential_id,source,day_key,eligible_count,ratio_bps,amount,status FROM music_credential_reward_logs WHERE user_id=? ORDER BY day_key DESC,credential_id LIMIT ? OFFSET ?", [userId, limit, offset]),
    readContributorGrowth(db,userId),
    db.queryOne<{total:number}>("SELECT COUNT(*) total FROM music_credential_submissions WHERE user_id=?",[userId]),
    readContributionPolicy(db),
  ]);
  const today = await db.query<Record<string, unknown>>("SELECT credential_id,request_count FROM music_credential_growth_daily_stats WHERE user_id=? AND day_key=?", [userId, beijingDay()]);
  const countById = new Map(today.map(value => [value.credential_id, Number(value.request_count)]));
  const rows = accounts as Array<Record<string, unknown>>;
  const refreshKeys = rows.map(row => refreshResource(String(row.id)));
  const refreshTasks = refreshKeys.length
    ? await db.query<{ resource_key: string; next_run_at: number | null }>(
      "SELECT resource_key,next_run_at FROM scheduled_tasks WHERE enabled=1 AND resource_key IN (" + refreshKeys.map(() => "?").join(",") + ")", refreshKeys)
    : [];
  const taskByKey = new Map(refreshTasks.map(task => [task.resource_key, task.next_run_at]));
  const authRows=await Promise.all(rows.map(row=>readCredentialAuthorization(db,String(row.id))));
  const list = rows.map((row,index) => {
    const canAppeal20028 = (row.source === "kg" || row.source === "kg-lite")
      && !Number(row.enabled)
      && row.review_status === "approved"
      && !Number(row.manual_disabled ?? 0)
      && row.withdrawn_at == null
      && (row.last_error === "error_20028" || row.check_status === "error_20028");
    return { ...row, can_appeal_20028: canAppeal20028, authorization:publicAuthorization(authRows[index]??null), todayCount: countById.get(row.id) ?? 0, refresh_next_run_at: taskByKey.get(refreshResource(String(row.id))) ?? null };
  });
  return { ...buildPaginatedList(list, Number(count?.total ?? 0), offset, limit), submissionsHasMore: offset + submissions.length < Number(submissionCount?.total??0), summary:{...summary,contributorGrowth:growth,todayContributionCount:today.reduce((n,r)=>n+Number(r.request_count),0),recheckHour:policy.recheckHour}, submissions: submissions.map(row => viewSubmission(row)), rewards };
}

export async function withdrawUserCredential(userId: string, id: string) {
  const db = getAppDb();
  if (!await db.transaction(tx => withdrawContribution(tx, userId, id, Date.now()))) throw new CredentialContributeError("投稿记录不存在", 404);
  return { withdrawn: true, isContributor: (await readContributorSummary(db, userId)).isContributor };
}

export async function readPendingSubmission(tx: DbTransaction, id: string) {
  const row = await tx.queryOne<SubmissionRow>("SELECT * FROM music_credential_submissions WHERE id=?", [id]);
  if (!row?.candidate_encrypted || row.decision !== "pending") throw new CredentialContributeError("投稿已处理或不存在", 409);
  return { row, cookie: decryptCredential(row.candidate_encrypted, candidateCipherContext(id)) };
}

export async function decideContributionSubmission(id: string, raw: unknown, actor: string, automatic?:{candidateEncrypted:string|null;cookie:string;check:ContributionCheck}) {
  const input = bodyRecord(raw);
  const decision = input.decision;
  const reason = typeof input.reason === "string" ? input.reason.trim().slice(0, 255) : "";
  if ((decision !== "approved" && decision !== "rejected") || !reason) throw new CredentialContributeError("请选择审核结果并填写理由");
  const db = getAppDb();
  const candidate = await readPendingSubmission(db, id);
  if(automatic&&(decision!=="approved"||automatic.candidateEncrypted!==candidate.row.candidate_encrypted||automatic.check.status!=="passed"))throw new CredentialContributeError("投稿已更新或不满足自动审核条件",409);
  const candidateCookie=automatic?automatic.cookie:decision==="approved"?await preparePendingKgDevice(candidate.row,candidate.cookie).catch(error=>{
    if(error instanceof CredentialContributeError)throw error;
    throw new CredentialContributeError("账号设备注册暂不可用，请稍后重试",503);
  }):candidate.cookie;
  const check: ContributionCheck = automatic?.check??(decision === "approved" ? await validateContribution(candidate.row.source, candidateCookie) : { status: "unknown" });
  if (decision === "approved" && ((!check.accountId && isKgDeviceSource(candidate.row.source)) || check.status === "expired" || check.status === "no_vip")) {
    await addContributionValidationLog(db, {credentialId:candidate.row.credential_id,userId:candidate.row.user_id,source:candidate.row.source,trigger:"manual_review",result:check.status,reason:check.reason,actor,detail:{...check.detail,submissionId:id},now:Date.now()});
  }
  if(decision==="approved"&&isKgDeviceSource(candidate.row.source)&&!check.accountId)throw new CredentialContributeError("暂无法确认账号身份，请重新检查",422);
  if (decision === "approved" && (check.status === "expired" || check.status === "no_vip")) {
    throw new CredentialContributeError(check.reason ?? "当前凭据无法通过审核", 422);
  }
  const now = Date.now();
  const policy = await readContributionPolicy(db);
  try {
    return await db.transaction(async tx => {
      if (!await lockContributionUser(tx, candidate.row.user_id)) throw new CredentialContributeError("投稿用户已注销", 404);
      const row = await tx.queryOne<SubmissionRow>("SELECT * FROM music_credential_submissions WHERE id=?" + forUpdate(tx), [id]);
      if (!row || row.decision !== "pending" || row.candidate_encrypted !== candidate.row.candidate_encrypted) {
        throw new CredentialContributeError("投稿已处理或已更新", 409);
      }
      if(automatic){const latest=await readContributionPolicy(tx);if(!latest.autoApprove||!latest.autoSources.includes(row.source))throw new CredentialContributeError("当前策略不允许自动审核",409);}
      if (decision === "approved") {
        const canonical = contributionFingerprint(row.source, candidateCookie, check.accountId);
        const aliases = [...new Set([canonical, row.fingerprint])];
        const targets = await resolveContributionTarget(tx, row.source, aliases, row.credential_id ?? undefined);
        if (targets.length > 1 || targets.some(target => target.submitted_by_user_id !== row.user_id)) duplicate();
        const target = targets[0];
        if (row.credential_id && (!target || Number(target.revision) !== Number(row.base_revision) ||
            (check.accountId && target.account_fingerprint && !aliases.includes(target.account_fingerprint)))) {
          throw new CredentialContributeError("原投稿账号或版本已变更，请让用户重新投稿", 409);
        }
        if (target && row.credential_id !== target.id) duplicate();
        if(target&&(await boundRefreshTask(tx,target.id,true))?.lease_owner)throw new CredentialContributeError("凭据刷新正在执行，请稍后重试",409);
        const credentialId = row.credential_id ?? randomUUID();
        const user = await tx.queryOne<{ username: string; email: string; phone: string | null }>("SELECT username,email,phone FROM users WHERE id=?", [row.user_id]);
        const window = check.status === "passed" ? checkWindow(policy, check, now) : { validUntil: null, nextCheckAt: nextContributionPatrolAt(now, policy.recheckHour) };
        if (!await activateContribution(tx, row, {
          cookie: candidateCookie, fingerprint: canonical, name: user?.email && !user.email.endsWith("@phone.invalid") ? user.email : user?.phone || user?.username || row.user_id,
          mode: automatic?"auto":"manual", check: check.status === "passed" ? "passed" : "manual", ...window, now,
        }, credentialId)) throw new CredentialContributeError("投稿账号版本已变更", 409);
        await saveDiagnosticSnapshotInTx(
          tx,
          credentialId,
          buildSnapshotFromContributionCheck(row.source, automatic ? "auto_review" : "manual_review", check, now),
        );
        if(isKgDeviceSource(row.source)){
          await assertKgDeviceIdentity(tx,credentialId,row.source,candidateCookie);
          await moveKgDevice(tx,row.id,credentialId,row.source,candidateCookie);
        }
        await activateAuthorization(tx,row.id,credentialId,check.status==="passed",now);
        const active=await tx.queryOne<{id:string;source:CredentialSource;name:string;enabled:number;revision:number}>("SELECT id,source,name,enabled,revision FROM music_source_credentials WHERE id=?",[credentialId]);
        if(active&&check.status==="passed")await syncBoundRefreshTask(tx,active,candidateCookie,{create:true,newCredential:true});
        row.credential_id = credentialId;
        row.fingerprint = canonical;
      }
      await tx.execute("DELETE FROM music_credential_devices WHERE id=?",[row.id]);
      await tx.execute("DELETE FROM music_credential_authorizations WHERE id=?",[row.id]);
      await tx.execute("UPDATE music_credential_submissions SET credential_id=?,fingerprint=?,decision=?,reason=?,candidate_encrypted=NULL,updated_at=? WHERE id=?",
        [row.credential_id, row.fingerprint, decision, reason, now, id]);
      await addContributionValidationLog(tx, { credentialId: row.credential_id, userId: row.user_id, source: row.source,
        trigger: automatic?"auto_review":"manual_review", result: decision, reason, actor, detail: { ...check.detail, submissionId: id, checkStatus: check.status }, now });
      await sendTemplatedNotification({
        userId: row.user_id,
        templateCode: decision === "approved" ? "firefly_submission_approved" : "firefly_submission_rejected",
        dedupeKey: `firefly-review:${id}`,
        variables: {
          source: row.source.toUpperCase(),
          reason,
        },
        db: tx,
      }).catch(() => undefined);
      return currentSubmissionView(tx, { ...row, decision, reason, updated_at: now });
    });
  } catch (error) {
    if (decision === "approved") await addContributionValidationLog(db, {credentialId:candidate.row.credential_id,userId:candidate.row.user_id,source:candidate.row.source,trigger:"manual_review",result:check.status,reason:check.reason,actor,detail:{...check.detail,submissionId:id,reviewFailed:true},now:Date.now()});
    if (error instanceof Error && /Duplicate entry|UNIQUE constraint failed/.test(error.message)) duplicate();
    throw error;
  }
}
