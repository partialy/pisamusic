import {recordInstanceAccount} from "./deviceInstanceStore";
import { authScopeKey, lockAuthScopes } from "./authGuardLockStore";
import { getAppDb } from "./appDb";
import type { DbTransaction } from "./core/types";
import type { DeviceMessageIdentity } from "../middleware/deviceMessageToken";

type RelationInput = {userId:string; identity:DeviceMessageIdentity; ip:string; registered?:boolean; login?:boolean};
export async function lockDeviceAccounts(tx:DbTransaction, identity:Pick<DeviceMessageIdentity,"kind"|"fingerprint">) {
  await lockAuthScopes(tx,[authScopeKey("device-accounts",identity.kind+":"+identity.fingerprint)]);
}
export async function rememberDeviceAccount(tx:DbTransaction,kind:string,fingerprint:string,userId:string,firstSeenAt=Date.now()) {
  const suffix=tx.dialect==="mysql"?" ON DUPLICATE KEY UPDATE first_seen_at=LEAST(first_seen_at,VALUES(first_seen_at))":" ON CONFLICT(device_kind,fingerprint,user_id) DO UPDATE SET first_seen_at=MIN(first_seen_at,excluded.first_seen_at)";
  await tx.execute("INSERT INTO device_account_history(device_kind,fingerprint,user_id,first_seen_at) VALUES(?,?,?,?)"+suffix,[kind,fingerprint,userId,firstSeenAt]);
}
/** 合并历史关联、注册历史和新账本；旧库无需推断或伪造登录事件。 */
export async function countDeviceAccounts(identity:Pick<DeviceMessageIdentity,"kind"|"fingerprint">, db:DbTransaction=getAppDb()):Promise<number> {
  const params=[identity.kind,identity.fingerprint];
  const row=await db.queryOne<{total:number}>("SELECT COUNT(*) AS total FROM (SELECT user_id FROM device_account_history WHERE device_kind=? AND fingerprint=? UNION SELECT user_id FROM user_device_relations WHERE device_kind=? AND fingerprint=? UNION SELECT user_id FROM device_registration_history WHERE device_kind=? AND fingerprint=?) AS account_history",[...params,...params,...params]);
  return Number(row?.total??0);
}
export async function preserveDeletedUserDeviceHistory(tx:DbTransaction,userId:string) {
  const rows=await tx.query<{device_kind:string;fingerprint:string;first_seen_at:number}>("SELECT device_kind,fingerprint,first_seen_at FROM user_device_relations WHERE user_id=?",[userId]);
  for(const row of rows) await rememberDeviceAccount(tx,row.device_kind,row.fingerprint,userId,Number(row.first_seen_at));
}
export async function upsertUserDeviceRelation(input:RelationInput, db?:DbTransaction): Promise<void> {
  if(!db) return getAppDb().transaction(tx=>upsertUserDeviceRelation(input,tx));
  await lockDeviceAccounts(db,input.identity);
  await rememberDeviceAccount(db,input.identity.kind,input.identity.fingerprint,input.userId);
  await recordInstanceAccount(db,input.identity,input.userId);
  const {userId,identity,ip}=input;
  const now=Date.now();
  const base="INSERT INTO user_device_relations(user_id,device_kind,fingerprint,device_id,first_seen_at,last_seen_at,first_ip,last_ip,last_login_at,registered_here) VALUES(?,?,?,?,?,?,?,?,?,?)";
  const suffix=db.dialect==="mysql"
    ? " ON DUPLICATE KEY UPDATE device_id=VALUES(device_id),last_seen_at=GREATEST(last_seen_at,VALUES(last_seen_at)),last_ip=VALUES(last_ip),last_login_at=COALESCE(VALUES(last_login_at),last_login_at),registered_here=GREATEST(registered_here,VALUES(registered_here))"
    : " ON CONFLICT(user_id,device_kind,fingerprint) DO UPDATE SET device_id=excluded.device_id,last_seen_at=MAX(last_seen_at,excluded.last_seen_at),last_ip=excluded.last_ip,last_login_at=COALESCE(excluded.last_login_at,last_login_at),registered_here=MAX(registered_here,excluded.registered_here)";
  await db.execute(base+suffix,[userId,identity.kind,identity.fingerprint,identity.deviceId,now,now,ip,ip,input.login?now:null,input.registered?1:0]);
}
