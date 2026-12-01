import type { Request } from "express";
import { getDeviceDb } from "../db/deviceInfoDb";
import { deviceMessageIdentityFromRequest, type DeviceMessageIdentity } from "./deviceMessageToken";
import { AuthGuardError } from "../services/authGuardError";

export async function requireAuthDevice(req: Request): Promise<DeviceMessageIdentity> {
  const identity = await deviceMessageIdentityFromRequest(req);
  if (!identity) throw new AuthGuardError(401,"DEVICE_IDENTITY_INVALID","设备身份已失效，请重试");
  const table = identity.kind === "android" ? "device_info" : "desktop_device_info";
  const row = await getDeviceDb().queryOne<{locked:number;lock_end_time:number|null}>(`SELECT locked,lock_end_time FROM ${table} WHERE id=? AND fingerprint=?`,[identity.deviceId,identity.fingerprint]);
  if (!row) throw new AuthGuardError(401,"DEVICE_IDENTITY_INVALID","设备身份已失效，请重试");
  if (Number(row.locked)!==0 && (row.lock_end_time===null || Number(row.lock_end_time)>Date.now())) throw new AuthGuardError(403,"DEVICE_LOCKED","当前设备不可用");
  return identity;
}
