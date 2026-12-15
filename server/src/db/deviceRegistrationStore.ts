import { randomUUID } from "node:crypto";
import { getAppDb } from "./appDb";
import type { DbTransaction } from "./core/types";
import type { DeviceMessageIdentity } from "../middleware/deviceMessageToken";
import { authScopeKey, lockAuthScopes } from "./authGuardLockStore";
import { parseAndroidIdentityExtra, type AndroidIdentityExtraMeta } from "../services/androidDeviceIdentityPolicy";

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
export async function readAndroidDeviceIdentityExtra(
  identity: DeviceMessageIdentity,
  db: DbTransaction = getAppDb(),
): Promise<AndroidIdentityExtraMeta> {
  if (identity.kind !== "android") return {};
  const row = await db.queryOne<{ extra_info: string }>(
    "SELECT extra_info FROM device_info WHERE id = ? AND fingerprint = ?",
    [identity.deviceId, identity.fingerprint],
  );
  return parseAndroidIdentityExtra(row?.extra_info);
}
export async function countPlaceholderIpRegistrations(
  ip: string,
  sinceMs: number,
  db: DbTransaction = getAppDb(),
): Promise<number> {
  const cleanIp = ip.trim();
  if (!cleanIp) return 0;
  const row = await db.queryOne<{ total: number }>(
    `SELECT COUNT(*) AS total
     FROM device_registration_history h
     LEFT JOIN device_info d ON h.device_kind = 'android' AND d.fingerprint = h.fingerprint
     WHERE h.device_kind = 'android' AND h.client_ip = ? AND h.created_at >= ?
       AND (d.extra_info LIKE '%"keystore_fallback"%' OR d.extra_info LIKE '%"androidIdPlaceholder":true%')`,
    [cleanIp, sinceMs],
  );
  return Number(row?.total ?? 0);
}
export async function countIpRegisterGiftsSince(
  ip: string,
  sinceMs: number,
  db: DbTransaction = getAppDb(),
): Promise<number> {
  const cleanIp = ip.trim();
  if (!cleanIp) return 0;
  const row = await db.queryOne<{ total: number }>(
    `SELECT COUNT(DISTINCT h.user_id) AS total
     FROM device_registration_history h
     INNER JOIN song_download_extra_logs l
       ON l.subject_type = 'user' AND l.subject_key = h.user_id AND l.source_type = 'register_gift'
     WHERE h.client_ip = ? AND h.created_at >= ?`,
    [cleanIp, sinceMs],
  );
  return Number(row?.total ?? 0);
}
