import type { DbTransaction } from "./core/types";
import type { CredentialSource } from "../services/musicCredentials/pool";
export type LoginMode="server_login"|"client_login"|"unknown";
export type DfidOrigin="client_provided"|"server_session"|"server_registered"|"existing"|"unknown";
export type AuthorizationRow={
  id:string;user_id:string;source:CredentialSource;login_mode:LoginMode;submission_source:string;dfid_origin:DfidOrigin;
  consent_version:string|null;authorized_at:number;first_valid_at:number|null;last_valid_at:number|null;
  first_invalid_at:number|null;invalid_reason:string|null;refresh_success_count:number;refresh_failure_count:number;
  last_refresh_at:number|null;dfid_change_count:number;auto_sync:number;last_update_source:string;
};
export const readCredentialAuthorization=(tx:DbTransaction,id:string,lock=false)=>tx.queryOne<AuthorizationRow>(
  "SELECT * FROM music_credential_authorizations WHERE id=?"+(lock&&tx.dialect==="mysql"?" FOR UPDATE":""),[id]);
export async function saveAuthorization(tx:DbTransaction,id:string,input:{
  userId:string;source:CredentialSource;mode:LoginMode;submissionSource:string;dfidOrigin:DfidOrigin;
  consentVersion:string|null;autoSync:boolean;passed:boolean;now:number;dfidChanged?:boolean;updateSource?:"admin_import"
}){
  const old=await readCredentialAuthorization(tx,id);
  // 明确重新授权开始新一轮观察。换票维护不进入此函数。
  if(old)await tx.execute("DELETE FROM music_credential_authorizations WHERE id=?",[id]);
  await tx.execute("INSERT INTO music_credential_authorizations(id,user_id,source,login_mode,submission_source,dfid_origin,consent_version,authorized_at,first_valid_at,last_valid_at,first_invalid_at,invalid_reason,refresh_success_count,refresh_failure_count,last_refresh_at,dfid_change_count,auto_sync,last_update_source) VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)",
    [id,input.userId,input.source,input.mode,input.submissionSource,input.dfidOrigin,input.consentVersion,input.now,input.passed?input.now:null,input.passed?input.now:null,null,null,0,0,null,Number(old?.dfid_change_count??0)+(input.dfidChanged?1:0),0,input.updateSource??input.mode]);
}
export async function activateAuthorization(tx:DbTransaction,submissionId:string,credentialId:string,passed:boolean,now:number){
  const candidate=await readCredentialAuthorization(tx,submissionId);
  if(!candidate)return;
  const old=await readCredentialAuthorization(tx,credentialId);
  if(old)await tx.execute("DELETE FROM music_credential_authorizations WHERE id=?",[credentialId]);
  await tx.execute("UPDATE music_credential_authorizations SET id=?,dfid_change_count=dfid_change_count+?,first_valid_at=CASE WHEN ?=1 THEN COALESCE(first_valid_at,?) ELSE first_valid_at END,last_valid_at=CASE WHEN ?=1 THEN ? ELSE last_valid_at END WHERE id=?",
    [credentialId,Number(old?.dfid_change_count??0),passed?1:0,now,passed?1:0,now,submissionId]);
}
export async function noteAuthorizationValidation(tx:DbTransaction,id:string,outcome:"passed"|"invalid"|"unknown",now:number,reason?:string){
  if(outcome==="passed")await tx.execute("UPDATE music_credential_authorizations SET first_valid_at=COALESCE(first_valid_at,?),last_valid_at=? WHERE id=?",[now,now,id]);
  else if(outcome==="invalid")await tx.execute("UPDATE music_credential_authorizations SET first_invalid_at=COALESCE(first_invalid_at,?),invalid_reason=COALESCE(invalid_reason,?) WHERE id=?",[now,reason??"credential_invalid",id]);
}
export async function noteAuthorizationRefresh(tx:DbTransaction,id:string,success:boolean,now:number,source:"server_refresh"|"client_sync"="server_refresh"){
  await tx.execute("UPDATE music_credential_authorizations SET refresh_success_count=refresh_success_count+?,refresh_failure_count=refresh_failure_count+?,last_refresh_at=?,last_update_source=? WHERE id=?",
    [success?1:0,success?0:1,now,source,id]);
}
export async function removeAuthorization(tx:DbTransaction,id:string){
  await tx.execute("DELETE FROM music_credential_sync_receipts WHERE credential_id=?",[id]);
  await tx.execute("DELETE FROM music_credential_authorizations WHERE id=?",[id]);
}
export function publicAuthorization(row:AuthorizationRow|null){
  if(!row)return null;
  return {loginMode:row.login_mode,submissionSource:row.submission_source,dfidOrigin:row.dfid_origin,authorizedAt:Number(row.authorized_at),
    firstValidAt:row.first_valid_at===null?null:Number(row.first_valid_at),lastValidAt:row.last_valid_at===null?null:Number(row.last_valid_at),
    firstInvalidAt:row.first_invalid_at===null?null:Number(row.first_invalid_at),invalidReason:row.invalid_reason,refreshSuccessCount:Number(row.refresh_success_count),
    refreshFailureCount:Number(row.refresh_failure_count),lastRefreshAt:row.last_refresh_at===null?null:Number(row.last_refresh_at),
    dfidChangeCount:Number(row.dfid_change_count),autoSync:Boolean(row.auto_sync),lastUpdateSource:row.last_update_source,
    observedValidMs:row.first_valid_at===null||row.last_valid_at===null?null:Math.max(0,Number(row.last_valid_at)-Number(row.first_valid_at))};
}
