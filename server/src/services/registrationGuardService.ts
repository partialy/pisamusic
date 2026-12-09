import { configManager } from "../config/configManager";
import { getAppDb } from "../db/appDb";
import { createUser, type CreateUserInput } from "../db/userStore";
import { countDeviceRegistrations, insertRegistrationHistoryInTx, lockDeviceRegistrationInTx } from "../db/deviceRegistrationStore";
import { upsertUserDeviceRelation } from "../db/userDeviceStore";
import { adjustExtraQuotaInTx, getRegisterGiftExtraCount } from "../db/songDownloadStore";
import type { DeviceMessageIdentity } from "../middleware/deviceMessageToken";
import type { DbTransaction } from "../db/core/types";
import { AuthGuardError } from "./authGuardError";
import { associateConsumedVerificationCode } from "../db/verificationCodeStore";

export function registrationPolicy() {
  return { enabled: configManager.get("auth.deviceRegistrationLimitEnabled",true), maxAccounts: configManager.get("auth.deviceRegistrationMaxAccounts",2) };
}
export async function assertCanRegister(identity: DeviceMessageIdentity, db: DbTransaction = getAppDb()) {
  const policy=registrationPolicy();
  if (policy.enabled && await countDeviceRegistrations(identity,db)>=policy.maxAccounts) {
    throw new AuthGuardError(403,"DEVICE_REGISTER_LIMIT_REACHED","当前设备注册达到上限，请登录已注册的账号。");
  }
}

export async function registerUserWithDevice(identity: DeviceMessageIdentity, ip: string, input: CreateUserInput, consumeCode: () => Promise<string | null>) {
  return getAppDb().transaction(async tx => {
    await lockDeviceRegistrationInTx(tx,identity);
    await assertCanRegister(identity,tx);
    const recordId=await consumeCode();
    if (!recordId) return null;
    const user=await createUser(input);
    await associateConsumedVerificationCode(recordId,user.id,identity.deviceId,tx);
    await insertRegistrationHistoryInTx(tx,identity,user.id,ip);
    await upsertUserDeviceRelation({userId:user.id,identity,ip,registered:true,login:true},tx);
    const giftCount=getRegisterGiftExtraCount();
    if (giftCount>0) await adjustExtraQuotaInTx(tx,{subjectType:"user",subjectKey:user.id,delta:giftCount,sourceType:"register_gift",refId:user.id,remark:"新用户注册赠送"});
    return user;
  });
}
