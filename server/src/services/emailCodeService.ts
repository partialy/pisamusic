import { randomInt } from "node:crypto";
import { configManager } from "../config/configManager";
import { sendVerifyCodeEmail } from "./emailDeliveryService";
import { sendVerifyCodeSms } from "./smsDeliveryService";
import { insertVerificationCodeRecord } from "../db/verificationCodeStore";
import { saveChallenge, consumeChallenge } from "../db/authVerificationChallengeStore";
import { reserveVerificationSend } from "./verificationRateLimitService";

export type ContactChannel = "email" | "phone";
export type ContactCodePurpose = "register" | "login" | "profile_email" | "profile_phone" | "reset_password";
export type EmailCodePurpose = Exclude<ContactCodePurpose, "profile_phone">;
export type SendContactCodeMeta = { deviceId?: string; deviceKey?: string; clientIp?: string; userAgent?: string; userId?: string | null; bindDevice?: boolean };

export function getVerificationCodeTtlMs(): number { return configManager.get("auth.verificationCodeTtlMs",300_000); }
export function getVerificationSendCooldownMs(): number { return Math.max(60_000,configManager.get("auth.verificationSendCooldownMs",60_000)); }

export async function sendContactCode(channel:ContactChannel,contact:string,purpose:ContactCodePurpose,meta:SendContactCodeMeta = {}) {
  contact=channel==="email"?contact.toLowerCase():contact;
  const now=Date.now(), cooldown=getVerificationSendCooldownMs();
  const nextSendAt=await reserveVerificationSend(channel,contact,meta,cooldown,now);
  const code=String(randomInt(0,1_000_000)).padStart(6,"0"), expiresAt=now+getVerificationCodeTtlMs();
  const record={channel,target:contact,purpose,code:"",userId:meta.userId,deviceId:meta.deviceId,clientIp:meta.clientIp,userAgent:meta.userAgent,createdAt:now,expiresAt};
  try {
    if (channel==="email") await sendVerifyCodeEmail(contact,code);
    else await sendVerifyCodeSms(contact,code);
  } catch (error) {
    await insertVerificationCodeRecord({...record,status:"failed",errorMessage:error instanceof Error?error.message:"验证码发送失败"});
    throw error;
  }
  const recordId=await insertVerificationCodeRecord({...record,status:"sent"});
  await saveChallenge({channel,contact,purpose,code,recordId,expiresAt,deviceKey:meta.bindDevice?meta.deviceKey??"":""});
  return {expiresAt,nextSendAt};
}
export async function verifyContactCode(channel:ContactChannel,contact:string,purpose:ContactCodePurpose,code:string,deviceKey?:string) {
  return consumeChallenge(channel,channel==="email"?contact.toLowerCase():contact,purpose,code,deviceKey);
}
export async function sendEmailCode(email:string,purpose:EmailCodePurpose,meta?:SendContactCodeMeta) { return sendContactCode("email",email,purpose,meta); }
export async function verifyEmailCode(email:string,purpose:EmailCodePurpose,code:string,deviceKey?:string) { return verifyContactCode("email",email,purpose,code,deviceKey); }
