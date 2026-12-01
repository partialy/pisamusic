import { getAppDb } from "./appDb";
import type { DbTransaction } from "./core/types";
import type { DeviceMessageIdentity } from "../middleware/deviceMessageToken";

export async function upsertUserDeviceRelation(input: { userId:string; identity:DeviceMessageIdentity; ip:string; registered?:boolean; login?:boolean }, db: DbTransaction = getAppDb()): Promise<void> {
  const {userId,identity,ip}=input;
  const now=Date.now();
  const base="INSERT INTO user_device_relations(user_id,device_kind,fingerprint,device_id,first_seen_at,last_seen_at,first_ip,last_ip,last_login_at,registered_here) VALUES(?,?,?,?,?,?,?,?,?,?)";
  const suffix=db.dialect==="mysql"
    ? " ON DUPLICATE KEY UPDATE device_id=VALUES(device_id),last_seen_at=GREATEST(last_seen_at,VALUES(last_seen_at)),last_ip=VALUES(last_ip),last_login_at=COALESCE(VALUES(last_login_at),last_login_at),registered_here=GREATEST(registered_here,VALUES(registered_here))"
    : " ON CONFLICT(user_id,device_kind,fingerprint) DO UPDATE SET device_id=excluded.device_id,last_seen_at=MAX(last_seen_at,excluded.last_seen_at),last_ip=excluded.last_ip,last_login_at=COALESCE(excluded.last_login_at,last_login_at),registered_here=MAX(registered_here,excluded.registered_here)";
  await db.execute(base+suffix,[userId,identity.kind,identity.fingerprint,identity.deviceId,now,now,ip,ip,input.login?now:null,input.registered?1:0]);
}
