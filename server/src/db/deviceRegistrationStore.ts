import { randomUUID } from "node:crypto";
import { getAppDb } from "./appDb";
import type { DbTransaction } from "./core/types";
import type { DeviceMessageIdentity } from "../middleware/deviceMessageToken";
import { authScopeKey, lockAuthScopes } from "./authGuardLockStore";

export function registrationLockKey(identity: DeviceMessageIdentity): string {
  return authScopeKey("register", identity.kind + ":" + identity.fingerprint);
}
export async function lockDeviceRegistrationInTx(tx: DbTransaction, identity: DeviceMessageIdentity) {
  await lockAuthScopes(tx,[registrationLockKey(identity)]);
}
export async function countDeviceRegistrations(identity: DeviceMessageIdentity, db: DbTransaction = getAppDb()): Promise<number> {
  const row = await db.queryOne<{total:number}>("SELECT COUNT(*) AS total FROM device_registration_history WHERE device_kind=? AND fingerprint=?", [identity.kind,identity.fingerprint]);
  return Number(row?.total ?? 0);
}
export async function insertRegistrationHistoryInTx(tx: DbTransaction, identity: DeviceMessageIdentity, userId: string, ip: string) {
  await tx.execute("INSERT INTO device_registration_history(id,device_kind,fingerprint,device_id,user_id,client_ip,created_at) VALUES(?,?,?,?,?,?,?)",
    [randomUUID(),identity.kind,identity.fingerprint,identity.deviceId,userId,ip,Date.now()]);
}
