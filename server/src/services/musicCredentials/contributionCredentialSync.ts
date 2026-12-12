import { createHash } from "node:crypto";
import { getAppDb } from "../../db/appDb";
import type { DbTransaction } from "../../db/core/types";
import { addContributionValidationLog, credentialCipherContext, forUpdate, readContribution } from "../../db/musicContributionStore";
import { lockContributionUser } from "../../db/musicContributorStore";
import { MusicCredentialStore } from "../../db/musicCredentialStore";
import { readCredentialAuthorization, publicAuthorization, noteAuthorizationRefresh, noteAuthorizationValidation } from "../../db/musicCredentialAuthorizationStore";
import { fireflyPublicConfig } from "../../db/system/fireflyActivitySettingsStore";
import { readLoginSettings, supportsClientContribution } from "../../db/system/musicCredentialLoginSettingsStore";
import { encryptCredential } from "./secret";
import { bodyRecord, CredentialContributeError } from "./contributeService";
import { validateKgLiteCookie, resolveCredentialFingerprint } from "./fingerprint";
import { normalizeKgDeviceCookie, suppliedKgDfid, readKgDeviceForCookie, withKgDfid } from "./kgCredentialDevice";
import { validateContribution } from "./contributionValidation";
import { mergeCookie, parseCookie } from "./cookie";
import { boundRefreshTask, pauseBoundRefreshTask } from "./credentialRefreshSchedule";

const hash=(s:string)=>createHash("sha256").update(s).digest("hex");
const fail=(msg:string,status=400)=>new CredentialContributeError(msg,status);
function revision(value:unknown){
  if(typeof value!=="number"||!Number.isSafeInteger(value)||value<1)throw fail("凭据版本无效");
  return value;
}
function credentialId(value:string){
  if(!/^[a-zA-Z0-9_-]{1,64}$/.test(value))throw fail("凭据编号无效");
  return value;
}
type OwnedRow={id:string;source:"kg-lite";name:string;revision:number;enabled:number;status:string;account_fingerprint:string|null;submitted_by_user_id:string};
async function owned(tx:DbTransaction,userId:string,id:string,lock=false){
  const row=await tx.queryOne<OwnedRow>("SELECT id,source,name,revision,enabled,status,account_fingerprint,submitted_by_user_id FROM music_source_credentials WHERE id=? AND submitted_by_user_id=? AND source='kg-lite'"+(lock?forUpdate(tx):""),[id,userId]);
  if(!row)throw fail("投稿凭据不存在",404);
  const contribution=await readContribution(tx,id);
  if(!contribution||contribution.user_id!==userId)throw fail("投稿凭据不存在",404);
  const authorization=await readCredentialAuthorization(tx,id,lock);
  return {row,contribution,authorization};
}
function active(state:Awaited<ReturnType<typeof owned>>){
  if(!state.row.enabled||state.row.status==="invalid"||state.contribution.withdrawn_at!==null||state.contribution.manual_disabled||state.contribution.review_status!=="approved")
    throw fail("投稿凭据已停用或撤回，请勿自动更新",409);
}
function view(state:Awaited<ReturnType<typeof owned>>){
  const enabled=Boolean(state.row.enabled&&state.row.status!=="invalid"&&!state.contribution.withdrawn_at&&!state.contribution.manual_disabled&&state.contribution.review_status==="approved");
  return {credentialId:state.row.id,source:state.row.source,revision:Number(state.row.revision),enabled,
    autoSync:enabled&&Boolean(state.authorization?.auto_sync),refreshOwner:state.authorization?.auto_sync?"client":"server",authorization:publicAuthorization(state.authorization)};
}
export async function getContributionSyncState(userId:string,id:string){
  return view(await owned(getAppDb(),userId,credentialId(id)));
}
export async function setContributionSyncConsent(userId:string,id:string,raw:unknown){
  id=credentialId(id);
  const b=bodyRecord(raw),expected=revision(b.expectedRevision);
  if(typeof b.enabled!=="boolean")throw fail("自动同步授权开关无效");
  const db=getAppDb(),enabled=b.enabled;
  if(enabled){
    const settings=await readLoginSettings(db,"kg-lite");
    if(!supportsClientContribution(settings,"kg-lite"))throw fail("KL 客户端投稿暂未开放",403);
    const consent=await fireflyPublicConfig(db);
    if(b.consentAccepted!==true||b.consentVersion!==consent.consentVersion)throw fail("请阅读并同意最新授权说明",422);
  }
  return db.transaction(async tx=>{
    if(!await lockContributionUser(tx,userId))throw fail("账号登录已失效",401);
    const state=await owned(tx,userId,id,true);
    if(Number(state.row.revision)!==expected)throw fail("凭据版本已更新",409);
    if(state.authorization?.login_mode!=="client_login")throw fail("请先通过客户端授权投稿",409);
    if(enabled)active(state);
    const task=await boundRefreshTask(tx,id,true);
    if(task?.lease_owner)throw fail("服务端刷新正在执行，请稍后重试",409);
    if(Boolean(state.authorization.auto_sync)===enabled)return view(state);
    await tx.execute("UPDATE music_credential_authorizations SET auto_sync=?,consent_version=COALESCE(?,consent_version) WHERE id=?",[enabled?1:0,enabled?String(b.consentVersion):null,id]);
    const changed=await tx.execute("UPDATE music_source_credentials SET revision=revision+1,updated_at=? WHERE id=? AND revision=?",[Date.now(),id,expected]);
    if(changed.affectedRows!==1)throw fail("凭据版本已更新",409);
    if(enabled)await pauseBoundRefreshTask(tx,id);
    // 关闭授权仅停止同步，不擅自恢复可能由管理员暂停的刷新任务。
    await addContributionValidationLog(tx,{credentialId:id,userId,source:"kg-lite",trigger:"sync_consent",result:enabled?"enabled":"disabled",now:Date.now()});
    return view(await owned(tx,userId,id));
  });
}
type Receipt={base_revision:number;result_revision:number;request_hash:string};
export async function syncContributionCredential(userId:string,id:string,raw:unknown){
  id=credentialId(id);
  const b=bodyRecord(raw),expected=revision(b.expectedRevision);
  if(typeof b.idempotencyKey!=="string"||!/^[a-zA-Z0-9_-]{1,64}$/.test(b.idempotencyKey))throw fail("同步幂等键无效");
  if(typeof b.cookie!=="string"||Buffer.byteLength(b.cookie)>16384)throw fail("Cookie 格式无效");
  let incoming:string;
  try{incoming=validateKgLiteCookie(normalizeKgDeviceCookie(b.cookie));}catch{throw fail("Cookie 或设备字段格式无效");}
  const requestHash=hash(String(expected)+":"+incoming),receiptId=hash(userId+":"+id+":"+b.idempotencyKey);
  const db=getAppDb();
  const receipt=async(tx:DbTransaction)=>{
    const prior=await tx.queryOne<Receipt>("SELECT base_revision,result_revision,request_hash FROM music_credential_sync_receipts WHERE id=? AND credential_id=? AND user_id=?",[receiptId,id,userId]);
    if(prior&&prior.request_hash!==requestHash)throw fail("幂等键已用于其他同步请求",409);
    return prior;
  };
  const initial=await db.transaction(async tx=>{
    if(!await lockContributionUser(tx,userId))throw fail("账号登录已失效",401);
    const state=await owned(tx,userId,id,true);
    const prior=await receipt(tx);
    if(prior)return {prior,state};
    active(state);
    if(!supportsClientContribution(await readLoginSettings(tx,"kg-lite"),"kg-lite"))throw fail("KL 客户端投稿暂未开放",403);
    if(!state.authorization?.auto_sync||state.authorization.login_mode!=="client_login")throw fail("自动同步未授权",403);
    if(Number(state.row.revision)!==expected)throw fail("凭据版本已更新",409);
    const task=await boundRefreshTask(tx,id,true);
    if(task?.enabled||task?.lease_owner)throw fail("服务端刷新仍在运行",409);
    const cutoff=Date.now()-86400000;
    const rate=await tx.queryOne<{total:number;latest:number|null}>("SELECT COUNT(*) total,MAX(created_at) latest FROM music_credential_validation_logs WHERE user_id=? AND credential_id=? AND trigger_type='client_sync' AND result='started' AND created_at>=?",[userId,id,cutoff]);
    if(Number(rate?.total??0)>=24||Number(rate?.latest??0)>Date.now()-30000)throw fail("凭据同步过于频繁",429);
    await addContributionValidationLog(tx,{credentialId:id,userId,source:"kg-lite",trigger:"client_sync",result:"started",now:Date.now()});
    return {prior:null,state};
  });
  if(initial.prior)return {...view(initial.state),appliedRevision:Number(initial.prior.result_revision),replayed:true};
  const secret=await new MusicCredentialStore(db).readSecret(id);
  if(!secret||Number(secret.row.revision)!==expected)throw fail("凭据版本已更新",409);
  if(resolveCredentialFingerprint("kg-lite",incoming)!==secret.row.account_fingerprint)throw fail("当前三方账号与原投稿不一致",409);
  const bound=await readKgDeviceForCookie(db,id,"kg-lite",secret.cookie);
  if(!bound)throw fail("原凭据尚未绑定设备，请重新授权投稿",409);
  const submitted=suppliedKgDfid(incoming);
  if(submitted&&submitted!==bound)throw fail("设备绑定已变更，请重新授权投稿",409);
  // 客户端提供完整 Cookie；合并保留未返回的设备字段，不能改变已登记 DFID。
  const cookie=withKgDfid(normalizeKgDeviceCookie(mergeCookie(secret.cookie,parseCookie(incoming))),bound);
  const checked=await validateContribution("kg-lite",cookie);
  if(checked.status!=="passed"||!checked.accountId||resolveCredentialFingerprint("kg-lite",cookie,checked.accountId)!==secret.row.account_fingerprint){
    await db.transaction(async tx=>{
      const state=await owned(tx,userId,id,true);
      if(Number(state.row.revision)===expected&&state.authorization?.auto_sync){
        await noteAuthorizationRefresh(tx,id,false,Date.now(),"client_sync");
        await addContributionValidationLog(tx,{credentialId:id,userId,source:"kg-lite",trigger:"client_sync",result:checked.status,reason:"客户端新凭据未通过校验",now:Date.now()});
      }
    });
    throw fail("新凭据未通过登录及会员校验，原凭据已保留",checked.status==="unknown"?503:422);
  }
  return db.transaction(async tx=>{
    if(!await lockContributionUser(tx,userId))throw fail("账号登录已失效",401);
    const state=await owned(tx,userId,id,true),prior=await receipt(tx);
    if(prior)return {...view(state),appliedRevision:Number(prior.result_revision),replayed:true};
    active(state);
    if(!supportsClientContribution(await readLoginSettings(tx,"kg-lite"),"kg-lite")||!state.authorization?.auto_sync)throw fail("自动同步授权已关闭",403);
    if(Number(state.row.revision)!==expected)throw fail("凭据版本已更新",409);
    const task=await boundRefreshTask(tx,id,true);
    if(task?.enabled||task?.lease_owner)throw fail("服务端刷新仍在运行",409);
    const now=Date.now();
    const updated=await tx.execute("UPDATE music_source_credentials SET cookie_encrypted=?,revision=revision+1,last_refresh_at=?,updated_at=? WHERE id=? AND revision=? AND enabled=1",
      [encryptCredential(cookie,credentialCipherContext("kg-lite",id)),now,now,id,expected]);
    if(updated.affectedRows!==1)throw fail("凭据版本已更新",409);
    await tx.execute("UPDATE music_credential_contributions SET check_status='passed',valid_until=COALESCE(?,valid_until),checked_at=?,check_failures=0,updated_at=? WHERE credential_id=?",[checked.expiresAt??null,now,now,id]);
    await noteAuthorizationRefresh(tx,id,true,now,"client_sync");
    await noteAuthorizationValidation(tx,id,"passed",now);
    await tx.execute("INSERT INTO music_credential_sync_receipts(id,credential_id,user_id,base_revision,result_revision,request_hash,created_at) VALUES(?,?,?,?,?,?,?)",[receiptId,id,userId,expected,expected+1,requestHash,now]);
    await addContributionValidationLog(tx,{credentialId:id,userId,source:"kg-lite",trigger:"client_sync",result:"passed",now});
    return {...view(await owned(tx,userId,id)),appliedRevision:expected+1,replayed:false};
  });
}
