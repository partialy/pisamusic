
import { randomUUID } from "node:crypto";
import { getAppDb } from "./appDb";
import type { DbTransaction } from "./core/types";
import { authScopeKey, lockAuthScopes } from "./authGuardLockStore";
import type { DeviceMessageIdentity } from "../middleware/deviceMessageToken";
import { buildPaginatedList, normalizePagination } from "../utils/pagination";

type Snapshot = Record<string,string|number|null>;
type AuditEvent = "register"|"login"|"registration_denied"|"device_first_report"|"installation_observed"|"device_report_changed";
type AuditInput = {identity:DeviceMessageIdentity;userId?:string;ip:string;event:AuditEvent;method?:string;errorCode?:string;snapshot?:Snapshot};
export async function appendUserDeviceAudit(input:AuditInput,db:DbTransaction=getAppDb()) {
  const {identity}=input;
  await db.execute("INSERT INTO user_device_audit_logs(id,user_id,device_kind,device_id,fingerprint,installation_id,event_type,auth_method,client_ip,error_code,snapshot_json,created_at) VALUES(?,?,?,?,?,?,?,?,?,?,?,?)",
    [randomUUID(),input.userId??null,identity.kind,identity.deviceId,identity.fingerprint,identity.installationId??null,input.event,input.method??null,input.ip.slice(0,64),input.errorCode??null,JSON.stringify(input.snapshot??{}),Date.now()]);
}
export async function recordDeviceReportAudit(identity:DeviceMessageIdentity,ip:string,snapshot:Snapshot) {
  await getAppDb().transaction(async tx=>{
    await lockAuthScopes(tx,[authScopeKey("device-audit",identity.kind+":"+identity.fingerprint)]);
    const previous=await tx.queryOne<{snapshot_json:string;client_ip:string;device_id:string}>("SELECT snapshot_json,client_ip,device_id FROM user_device_audit_logs WHERE device_kind=? AND fingerprint=? AND "+(identity.installationId?"installation_id=?":"installation_id IS NULL")+" AND event_type IN ('device_first_report','installation_observed','device_report_changed') ORDER BY created_at DESC,id DESC LIMIT 1",identity.installationId?[identity.kind,identity.fingerprint,identity.installationId]:[identity.kind,identity.fingerprint]);
    if(previous && previous.snapshot_json===JSON.stringify(snapshot) && previous.client_ip===ip && previous.device_id===identity.deviceId) return;
    const priorDevice=previous??await tx.queryOne("SELECT id FROM user_device_audit_logs WHERE device_kind=? AND fingerprint=? AND event_type IN ('device_first_report','installation_observed','device_report_changed') LIMIT 1",[identity.kind,identity.fingerprint]);
    await appendUserDeviceAudit({identity,ip,snapshot,event:previous?"device_report_changed":priorDevice?"installation_observed":"device_first_report"},tx);
  });
}
export async function listUserDeviceAudit(scope:{userId:string}|{kind:"android"|"desktop";deviceId:string},rawOffset:unknown,rawLimit:unknown) {
  const db=getAppDb(),{offset,limit}=normalizePagination(rawOffset,rawLimit);
  const where="userId" in scope?"user_id=?":"device_kind=? AND device_id=?";
  const params="userId" in scope?[scope.userId]:[scope.kind,scope.deviceId];
  const total=await db.queryOne<{total:number}>("SELECT COUNT(*) AS total FROM user_device_audit_logs WHERE "+where,params);
  const rows=await db.query<{snapshotJson:string;[key:string]:unknown}>("SELECT id,user_id AS userId,device_kind AS deviceKind,device_id AS deviceId,installation_id AS installationId,event_type AS eventType,auth_method AS authMethod,client_ip AS clientIp,error_code AS errorCode,snapshot_json AS snapshotJson,created_at AS createdAt FROM user_device_audit_logs WHERE "+where+" ORDER BY created_at DESC,id DESC LIMIT ? OFFSET ?",[...params,limit,offset]);
  return buildPaginatedList(rows.map(({snapshotJson,...row})=>({...row,snapshot:JSON.parse(snapshotJson)})),total?.total,offset,limit);
}
