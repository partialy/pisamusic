import { appendUserDeviceAudit } from "../db/userDeviceAuditStore";
import { configManager } from "../config/configManager";
import { getAppDb } from "../db/appDb";
import { authScopeKey, lockAuthScopes } from "../db/authGuardLockStore";
import { createUser, type CreateUserInput } from "../db/userStore";
import {
  countDeviceRegistrations,
  countIpRegisterGiftsSince,
  countPlaceholderIpRegistrations,
  insertRegistrationHistoryInTx,
  readAndroidDeviceIdentityExtra,
  registrationLockKey,
} from "../db/deviceRegistrationStore";
import { upsertUserDeviceRelation } from "../db/userDeviceStore";
import { adjustExtraQuotaInTx, getRegisterGiftExtraCount } from "../db/songDownloadStore";
import type { DeviceMessageIdentity } from "../middleware/deviceMessageToken";
import type { DbTransaction } from "../db/core/types";
import { AuthGuardError } from "./authGuardError";
import { associateConsumedVerificationCode } from "../db/verificationCodeStore";
import { recordUserDailyActivity } from "../db/analyticsStore";

const REGISTER_WINDOW_MS = 30 * 86_400_000;

export function registrationPolicy() {
  return {
    enabled: configManager.get("auth.deviceRegistrationLimitEnabled", true),
    maxAccounts: configManager.get("auth.deviceRegistrationMaxAccounts", 2),
    placeholderIpMaxAccounts: configManager.get("auth.placeholderDeviceIpMaxAccounts", 2),
    giftFirstAccountOnly: configManager.get("auth.registerGiftFirstAccountOnly", true),
    giftIpMaxAccounts: configManager.get("auth.registerGiftIpMaxAccounts", 2),
    giftPhoneOnly: configManager.get("auth.registerGiftPhoneOnly", false),
  };
}
export async function assertCanRegister(
  identity: DeviceMessageIdentity,
  db: DbTransaction = getAppDb(),
  audit?: {ip:string;method:string},
  clientIp?: string,
) {
  const extra = await readAndroidDeviceIdentityExtra(identity, db);
  if (extra.androidIdPlaceholder && !identity.instanceId) {
    if (audit) await appendUserDeviceAudit({identity,ip:audit.ip,method:audit.method,event:"registration_denied",errorCode:"DEVICE_IDENTITY_UPGRADE_REQUIRED"},db);
    throw new AuthGuardError(403,"DEVICE_IDENTITY_UPGRADE_REQUIRED","当前系统隐藏了设备标识，请升级至最新版客户端后再注册账号。");
  }
  const policy = registrationPolicy();
  if (!policy.enabled) return;

  const effectiveMax = extra.identityMode === "keystore_fallback" ? 1 : policy.maxAccounts;
  if (await countDeviceRegistrations(identity, db) >= effectiveMax) {
    if (audit) await appendUserDeviceAudit({identity,ip:audit.ip,method:audit.method,event:"registration_denied",errorCode:"DEVICE_REGISTER_LIMIT_REACHED"},db);
    throw new AuthGuardError(403,"DEVICE_REGISTER_LIMIT_REACHED","当前设备注册达到上限，请登录已注册的账号。");
  }

  const effectiveIp = (clientIp ?? audit?.ip ?? "").trim();
  if (extra.identityMode === "keystore_fallback" && effectiveIp) {
    const ipCount = await countPlaceholderIpRegistrations(effectiveIp, Date.now() - REGISTER_WINDOW_MS, db);
    if (ipCount >= policy.placeholderIpMaxAccounts) {
      if (audit) await appendUserDeviceAudit({identity,ip:audit.ip,method:audit.method,event:"registration_denied",errorCode:"DEVICE_REGISTER_LIMIT_REACHED"},db);
      throw new AuthGuardError(403,"DEVICE_REGISTER_LIMIT_REACHED","当前设备注册达到上限，请登录已注册的账号。");
    }
  }
}

export async function registerUserWithDevice(identity: DeviceMessageIdentity, ip: string, input: CreateUserInput, consumeCode: () => Promise<string | null>, method="code") {
  try {
    const cleanIp = ip.trim();
    const created = await getAppDb().transaction(async tx => {
      const lockKeys = [registrationLockKey(identity)];
      if (cleanIp) lockKeys.push(authScopeKey("register-ip", cleanIp));
      await lockAuthScopes(tx, lockKeys);
      await assertCanRegister(identity, tx, undefined, ip);
      const priorDeviceRegistrations = await countDeviceRegistrations(identity, tx);
      const recordId = await consumeCode();
      if (!recordId) { await appendUserDeviceAudit({identity,ip,event:"registration_denied",method,errorCode:"VERIFICATION_CODE_INVALID"},tx); return null; }
      const user = await createUser(input);
      await associateConsumedVerificationCode(recordId,user.id,identity.deviceId,tx);
      await insertRegistrationHistoryInTx(tx,identity,user.id,ip);
      await upsertUserDeviceRelation({userId:user.id,identity,ip,registered:true,login:true},tx);
      await appendUserDeviceAudit({userId:user.id,identity,ip,event:"register",method},tx);

      const policy = registrationPolicy();
      const giftCount = getRegisterGiftExtraCount();
      const eligible =
        giftCount > 0 &&
        (!policy.giftPhoneOnly || Boolean(input.phone)) &&
        (!policy.giftFirstAccountOnly || priorDeviceRegistrations === 0) &&
        (policy.giftIpMaxAccounts <= 0 || !cleanIp || (await countIpRegisterGiftsSince(cleanIp, Date.now() - REGISTER_WINDOW_MS, tx)) < policy.giftIpMaxAccounts);
      if (eligible) {
        await adjustExtraQuotaInTx(tx,{subjectType:"user",subjectKey:user.id,delta:giftCount,sourceType:"register_gift",refId:user.id,remark:"新用户注册赠送"});
      }
      return user;
    });
    if (created) {
      try {
        await recordUserDailyActivity(created.id, created.createdAt);
      } catch (err) {
        console.warn("[analytics] recordUserDailyActivity (register) failed:", err);
      }
    }
    return created;
  } catch (error) {
    if (error instanceof AuthGuardError && (error.errorKey==="DEVICE_REGISTER_LIMIT_REACHED" || error.errorKey==="DEVICE_IDENTITY_UPGRADE_REQUIRED")) {
      await appendUserDeviceAudit({identity,ip,event:"registration_denied",method,errorCode:error.errorKey});
    }
    throw error;
  }
}
