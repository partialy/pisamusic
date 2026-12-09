import type { Request, Response } from "express";
import { getDeviceDb } from "../db/deviceInfoDb";
import { fail } from "../types/response";
import { deviceMessageIdentityFromRequest } from "./deviceMessageToken";
import { tokenFromRequest, verifyUserToken } from "./requireUserJwt";

export async function resolveDeviceCaller(req: Request, res: Response, onVerifiedDevice?: (deviceId: string, kind: string) => void) {
  const deviceIdentity = await deviceMessageIdentityFromRequest(req);
  if (!deviceIdentity) {
    res.status(401).json({...fail("缺少有效的设备身份", 401),errorKey:"DEVICE_IDENTITY_INVALID"});
    return null;
  }
  const table = deviceIdentity.kind === "android" ? "device_info" : "desktop_device_info";
  const device = await getDeviceDb().queryOne<{ locked: number; lock_end_time: number | null }>(
    `SELECT locked,lock_end_time FROM ${table} WHERE id=? AND fingerprint=?`, [deviceIdentity.deviceId, deviceIdentity.fingerprint],
  );
  if (device) onVerifiedDevice?.(deviceIdentity.deviceId, deviceIdentity.kind);
  if (!device || (Number(device.locked) !== 0 && (device.lock_end_time === null || Number(device.lock_end_time) > Date.now()))) {
    res.status(403).json(fail("当前设备不可用", 403));
    return null;
  }
  const authorization = req.header("authorization");
  const user = authorization === undefined ? null : await verifyUserToken(tokenFromRequest(req));
  if (authorization !== undefined && !user) {
    res.status(401).json(fail("账号登录已失效，请重新登录", 401));
    return null;
  }
  return { deviceIdentity, user };
}
