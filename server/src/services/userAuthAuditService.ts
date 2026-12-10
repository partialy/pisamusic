import type {Request} from "express";
import {getAppDb} from "../db/appDb";
import {appendUserDeviceAudit} from "../db/userDeviceAuditStore";
import {authScopeKey,lockAuthScopes} from "../db/authGuardLockStore";
import {deviceMessageIdentityFromRequest} from "../middleware/deviceMessageToken";
export async function recordFailedLogin(req:Request,ip:string,userId:string|undefined,method:string,errorCode:string){
 try{
  const identity=await deviceMessageIdentityFromRequest(req);
  if(!identity)return;
  await getAppDb().transaction(async tx=>{
   await lockAuthScopes(tx,[authScopeKey("login-failed",identity.kind+":"+identity.fingerprint)]);
   const prior=await tx.queryOne("SELECT id FROM user_device_audit_logs WHERE device_kind=? AND device_id=? AND event_type='login_failed' AND auth_method=? AND error_code=? AND "+(userId?"user_id=?":"user_id IS NULL")+" AND created_at>=? LIMIT 1",[identity.kind,identity.deviceId,method,errorCode,...(userId?[userId]:[]),Date.now()-30000]);
   if(!prior)await appendUserDeviceAudit({identity,userId,ip,event:"login_failed",method,errorCode},tx);
  });
 }catch{/* Audit failures must not change the authentication result. */}
}
