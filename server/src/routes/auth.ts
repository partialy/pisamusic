import {recordFailedLogin} from "../services/userAuthAuditService";
import { appendUserDeviceAudit } from "../db/userDeviceAuditStore";
import { Router } from "express";
import { getAppDb } from "../db/appDb";
import { readContributorGrowth } from "../db/musicContributorGrowthStore";
import type { Response } from "express";
import bcrypt from "bcryptjs";
import { randomUUID } from "node:crypto";
import {

  isValidAccountAvatarKey,
  readUserByEmail,
  readUserByPhone,
  readUserById,
  readUserByIdentifier,
  readUserByUsername,
  touchUserLastLoginAt,
  touchUserLogin,
  updateUserPassword,
  updateUserProfile,
  userExistsForRegister,
  type OwnAccountUser,
  type UpdateUserProfileInput,
  type UserRecord,
} from "../db/userStore";
import { getUserAuth, requireUserJwt, type UserAuthedRequest } from "../middleware/requireUserJwt";
import { sendContactCode, sendEmailCode, verifyContactCode, verifyEmailCode, type ContactChannel, type ContactCodePurpose, type EmailCodePurpose } from "../services/emailCodeService";
import { createAccountAvatarUploadToken } from "../services/qiniuReleaseFiles";
import { prepareAccountAvatar, removeAccountAvatar, verifyAccountAvatar } from "../services/accountAvatarStorage";
import { bumpOfficialProfileRevisionIfAuthor } from "../services/im/imConfigService";
import { publishImOfficialProfileUpdated } from "../realtime/im/imPublisher";
import { issueUserAuthToken, type UserAuthTokenResult } from "../services/userTokenService";
import { requireAuthDevice } from "../middleware/authDeviceIdentity";
import { getClientIp } from "../middleware/clientIp";
import { deviceMessageIdentityFromRequest, type DeviceMessageIdentity } from "../middleware/deviceMessageToken";
import { associateConsumedVerificationCode } from "../db/verificationCodeStore";
import { assertCanRegister, registerUserWithDevice } from "../services/registrationGuardService";
import { respondAuthGuardError, AuthGuardError } from "../services/authGuardError";
import { authScopeKey } from "../db/authGuardLockStore";
import { upsertUserDeviceRelation } from "../db/userDeviceStore";
import {
  AccountBannedError,
  UsernameChangeLimitError,
  accountBannedResponse,
  assertAccountActive,
  parseAccountBio,
  parseAccountBirthday,
  parseAccountGender,
  parseAccountNickname,
  validateLoginUsername,
} from "../services/userAccountPolicy";

import { fail, ok } from "../types/response";

export const authRouter = Router();

const EMAIL_RE = /^[^\s@]+@[^\s@]+\.[^\s@]+$/;
const PHONE_RE = /^1\d{10}$/;

type AuthTokenResponse = UserAuthTokenResult;

function isRecord(value: unknown): value is Record<string, unknown> {
  return typeof value === "object" && value !== null && !Array.isArray(value);
}

function normalizeEmail(value: unknown): string {
  return typeof value === "string" ? value.trim().toLowerCase() : "";
}

function normalizePhone(value: unknown): string {
  return typeof value === "string" ? value.trim().replace(/[\s-]/g, "") : "";
}

function normalizeText(value: unknown, max: number): string {
  const text = typeof value === "string" ? value.trim() : "";
  return text.length <= max ? text : text.slice(0, max);
}

function normalizePurpose(value: unknown): ContactCodePurpose | null {
  return value === "register" || value === "login" || value === "profile_email" || value === "profile_phone" || value === "reset_password" ? value : null;
}

function validateEmail(email: string): string | null {
  if (!email) return "邮箱不能为空";
  if (email.length > 254 || !EMAIL_RE.test(email)) return "邮箱格式不正确";
  return null;
}

function validatePhone(phone: string): string | null {
  if (!phone) return "手机号不能为空";
  if (!PHONE_RE.test(phone)) return "手机号格式不正确";
  return null;
}

type Contact = { channel: ContactChannel; value: string; email: string | null; phone: string | null };

function readContact(body: Record<string, unknown>): Contact | { error: string } {
  const email = normalizeEmail(body.email);
  const phone = normalizePhone(body.phone);
  if (email && phone) return { error: "邮箱和手机号只能填写一个" };
  if (email) {
    const error = validateEmail(email);
    return error ? { error } : { channel: "email", value: email, email, phone: null };
  }
  if (phone) {
    const error = validatePhone(phone);
    return error ? { error } : { channel: "phone", value: phone, email: null, phone };
  }
  return { error: "请输入邮箱或手机号" };
}

function storageEmail(contact: Contact): string {
  return contact.email ?? `${contact.phone}@phone.invalid`;
}

async function autoUsername(contact: Contact): Promise<string> {
  const raw = contact.email ? contact.email.split("@")[0] : `用户${contact.phone?.slice(-4) ?? ""}`;
  const cleaned = raw.replace(/[^A-Za-z0-9_\-\u4e00-\u9fa5]/g, "").slice(0, 24) || "用户";
  const prefixed = /^\d{11}$/.test(cleaned) ? `u_${cleaned.slice(0, 22)}` : cleaned;
  const base = prefixed.length >= 2 ? prefixed : `${prefixed}用户`;
  let candidate = base;
  for (let index = 0; (await readUserByUsername(candidate)); index += 1) {
    const suffix = index === 0 ? randomUUID().replace(/-/g, "").slice(0, 6) : String(index);
    candidate = `${base.slice(0, 32 - suffix.length)}${suffix}`;
  }
  return candidate;
}

function validatePassword(password: string): string | null {
  if (!password) return "密码不能为空";
  if (password.length < 6) return "密码至少 6 位";
  if (password.length > 128) return "密码过长";
  return null;
}

async function issueToken(user: UserRecord | OwnAccountUser): Promise<AuthTokenResponse> {
  return issueUserAuthToken(user);
}

async function loginResult(user: UserRecord, identity: DeviceMessageIdentity, ip: string, method="password"): Promise<AuthTokenResponse> {
  assertAccountActive(user);
  await getAppDb().transaction(async tx=>{
    await upsertUserDeviceRelation({userId:user.id,identity,ip,login:true},tx);
    await touchUserLogin(user.id);
    await appendUserDeviceAudit({userId:user.id,identity,ip,event:"login",method},tx);
  });
  const updated = await readUserById(user.id);
  if (!updated) throw new Error("用户不存在");
  return issueToken(updated);
}

function handleError(res: Response, error: unknown, fallback: string): void {
  if (error instanceof AccountBannedError) {
    res.status(403).json(accountBannedResponse(error));
    return;
  }
  if (error instanceof UsernameChangeLimitError) {
    res.status(429).json({
      code: 429,
      msg: error.message,
      data: { limit: error.limit, remaining: error.remaining },
      success: false,
    });
    return;
  }
  if (respondAuthGuardError(res,error)) return;
  const message = error instanceof Error ? error.message : fallback;
  res.status(400).json(fail(message, 400));
}

import type { Request } from "express";
import type { SendContactCodeMeta } from "../services/emailCodeService";

function deviceKey(identity: DeviceMessageIdentity): string { return authScopeKey("device-identity",identity.kind + ":" + identity.fingerprint); }

function extractSendMeta(req: Request, identity: DeviceMessageIdentity, userId?: string | null, bindDevice=false): SendContactCodeMeta {
  return { deviceId:identity.deviceId, deviceKey:deviceKey(identity), clientIp:getClientIp(req), userAgent:(req.header("user-agent") || "").trim(), userId:userId??null,bindDevice };
}

authRouter.post("/email-code", async (req, res) => {
  try {
    if (!isRecord(req.body)) return res.status(400).json(fail("请求体必须是对象", 400));
    const email = normalizeEmail(req.body.email);
    const purpose = normalizePurpose(req.body.purpose);
    const emailError = validateEmail(email);
    if (emailError) return res.status(400).json(fail(emailError, 400));
    if (!purpose || purpose === "profile_email" || purpose === "profile_phone") return res.status(400).json(fail("验证码用途不正确", 400));

    const matchedUser = (await readUserByEmail(email));
    if (purpose === "register" && matchedUser) {
      return res.status(400).json(fail("该邮箱已注册", 400));
    }
    if (purpose === "reset_password" && !matchedUser) {
      return res.status(404).json(fail("该邮箱尚未注册", 404));
    }

    const identity = await requireAuthDevice(req);
    const creating = !matchedUser && (purpose === "register" || purpose === "login");
    if (creating) await assertCanRegister(identity,undefined,{ip:getClientIp(req),method:purpose});
    const meta = extractSendMeta(req, identity, matchedUser?.id, creating);
    return res.json(ok(await sendEmailCode(email, purpose as EmailCodePurpose, meta), "验证码已发送"));
  } catch (error) {
    handleError(res, error, "验证码发送失败");
  }
});

authRouter.post("/phone-code", async (req, res) => {
  try {
    if (!isRecord(req.body)) return res.status(400).json(fail("请求体必须是对象", 400));
    const phone = normalizePhone(req.body.phone);
    const purpose = normalizePurpose(req.body.purpose);
    const phoneError = validatePhone(phone);
    if (phoneError) return res.status(400).json(fail(phoneError, 400));
    if (!purpose || purpose === "profile_email" || purpose === "profile_phone") return res.status(400).json(fail("验证码用途不正确", 400));
    const matchedUser = (await readUserByPhone(phone));
    if (purpose === "register" && matchedUser) return res.status(400).json(fail("该手机号已注册", 400));
    if (purpose === "reset_password" && !matchedUser) {
      return res.status(404).json(fail("该手机号尚未注册", 404));
    }
    const identity = await requireAuthDevice(req);
    const creating = !matchedUser && (purpose === "register" || purpose === "login");
    if (creating) await assertCanRegister(identity,undefined,{ip:getClientIp(req),method:purpose});
    const meta = extractSendMeta(req, identity, matchedUser?.id, creating);
    return res.json(ok(await sendContactCode("phone", phone, purpose, meta), "验证码已发送"));
  } catch (error) {
    handleError(res, error, "验证码发送失败");
  }
});


authRouter.post("/register", async (req, res) => {
  try {
    if (!isRecord(req.body)) return res.status(400).json(fail("请求体必须是对象", 400));
    const contact = readContact(req.body);
    if ("error" in contact) return res.status(400).json(fail(contact.error, 400));
    const username = normalizeText(req.body.username, 32);
    const password = typeof req.body.password === "string" ? req.body.password : "";
    const code = normalizeText(req.body.code, 16);

    const usernameError = validateLoginUsername(username);
    const passwordError = validatePassword(password);
    if (usernameError) return res.status(400).json(fail(usernameError, 400));
    if (passwordError) return res.status(400).json(fail(passwordError, 400));
    if (!code) return res.status(400).json(fail("验证码不能为空", 400));

    const exists = (await userExistsForRegister(contact.email ?? null, contact.phone ?? null, username));
    if (exists.emailExists) return res.status(400).json(fail("该邮箱已注册", 400));
    if (exists.phoneExists) return res.status(400).json(fail("该手机号已注册", 400));
    if (exists.usernameExists) return res.status(400).json(fail("该登录名已被使用", 400));
    const identity = await requireAuthDevice(req);
    const user = await registerUserWithDevice(identity,getClientIp(req),{
      email:storageEmail(contact),phone:contact.phone,username,passwordHash:bcrypt.hashSync(password,10),
    },()=>verifyContactCode(contact.channel,contact.value,"register",code,deviceKey(identity)),contact.channel);
    if (!user) return res.status(400).json(fail("验证码错误或已过期",400));
    return res.json(ok(await issueToken(user), "注册成功"));
  } catch (error) {
    handleError(res, error, "注册失败");
  }
});

authRouter.post("/login/password", async (req, res) => {
  let auditUserId:string|undefined;
  try {
    if (!isRecord(req.body)) return res.status(400).json(fail("请求体必须是对象", 400));
    const rawIdentifier = normalizeText(req.body.identifier, 254);
    const normalizedPhone = normalizePhone(rawIdentifier);
    const identifier = rawIdentifier.includes("@")
      ? rawIdentifier.toLowerCase()
      : PHONE_RE.test(normalizedPhone) ? normalizedPhone : rawIdentifier;
    const password = typeof req.body.password === "string" ? req.body.password : "";
    if (!identifier || !password) return res.status(400).json(fail("请输入用户名/邮箱和密码", 400));
    const user = (await readUserByIdentifier(identifier));
    auditUserId=user?.id;
    if (!user || !bcrypt.compareSync(password, user.passwordHash)) {
      await recordFailedLogin(req,getClientIp(req),auditUserId,"password","INVALID_CREDENTIALS");
      return res.status(401).json(fail("账号或密码错误", 401));
    }
    return res.json(ok(await loginResult(user,await requireAuthDevice(req),getClientIp(req)), "登录成功"));
  } catch (error) {
    await recordFailedLogin(req,getClientIp(req),auditUserId,"password",error instanceof AccountBannedError?"ACCOUNT_BANNED":error instanceof AuthGuardError?error.errorKey:"AUTH_INTERNAL_ERROR");
    handleError(res, error, "登录失败");
  }
});

authRouter.post("/login/code", async (req, res) => {
  let auditUserId:string|undefined,auditMethod="code";
  try {
    if (!isRecord(req.body)) return res.status(400).json(fail("请求体必须是对象", 400));
    const contact = readContact(req.body);
    const code = normalizeText(req.body.code, 16);
    if ("error" in contact) return res.status(400).json(fail(contact.error, 400));
    if (!code) return res.status(400).json(fail("验证码不能为空", 400));
    const user = contact.channel === "email" ? (await readUserByEmail(contact.value)) : (await readUserByPhone(contact.value));
    auditUserId=user?.id;auditMethod=contact.channel;
    const identity=await requireAuthDevice(req);
    const consume=()=>verifyContactCode(contact.channel,contact.value,"login",code,deviceKey(identity));
    if (user) {
      const verified = await getAppDb().transaction(async tx => {
        const recordId = await consume();
        if (!recordId) return false;
        await associateConsumedVerificationCode(recordId,user.id,identity.deviceId,tx);
        return true;
      });
      if (!verified) {await recordFailedLogin(req,getClientIp(req),auditUserId,auditMethod,"VERIFICATION_CODE_INVALID");return res.status(400).json(fail("验证码错误或已过期",400));}
      return res.json(ok(await loginResult(user,identity,getClientIp(req),contact.channel),"登录成功"));
    }
    const created=await registerUserWithDevice(identity,getClientIp(req),{
      email:storageEmail(contact),phone:contact.phone,username:await autoUsername(contact),passwordHash:bcrypt.hashSync(randomUUID(),10),
    },consume,contact.channel);
    if (!created) return res.status(400).json(fail("验证码错误或已过期",400));
    return res.json(ok(await issueToken(created),"注册并登录成功"));
  } catch (error) {
    await recordFailedLogin(req,getClientIp(req),auditUserId,auditMethod,error instanceof AccountBannedError?"ACCOUNT_BANNED":error instanceof AuthGuardError?error.errorKey:"AUTH_INTERNAL_ERROR");
    handleError(res, error, "登录失败");
  }
});

authRouter.post("/password/change", requireUserJwt, async (req: UserAuthedRequest, res) => {
  try {
    if (!isRecord(req.body)) return res.status(400).json(fail("请求体必须是对象", 400));
    const auth = getUserAuth(req);
    const current = (await readUserById(auth.userId));
    if (!current) return res.status(404).json(fail("用户不存在", 404));
    const currentPassword = typeof req.body.currentPassword === "string" ? req.body.currentPassword : "";
    const newPassword = typeof req.body.newPassword === "string" ? req.body.newPassword : "";
    if (!currentPassword) return res.status(400).json(fail("当前密码不能为空", 400));
    const passwordError = validatePassword(newPassword);
    if (passwordError) return res.status(400).json(fail(passwordError, 400));
    if (currentPassword === newPassword) return res.status(400).json(fail("新密码不能与当前密码相同", 400));
    if (!bcrypt.compareSync(currentPassword, current.passwordHash)) {
      return res.status(400).json(fail("当前密码错误", 400));
    }
    (await updateUserPassword(current.id, bcrypt.hashSync(newPassword, 10)));
    return res.json(ok({ updated: true }, "密码已修改"));
  } catch (error) {
    handleError(res, error, "密码修改失败");
  }
});

authRouter.post("/password/reset", async (req, res) => {
  try {
    if (!isRecord(req.body)) return res.status(400).json(fail("请求体必须是对象", 400));
    const contact = readContact(req.body);
    const code = normalizeText(req.body.code, 16);
    const newPassword = typeof req.body.newPassword === "string" ? req.body.newPassword : "";
    const passwordError = validatePassword(newPassword);
    if ("error" in contact) return res.status(400).json(fail(contact.error, 400));
    if (passwordError) return res.status(400).json(fail(passwordError, 400));
    if (!code) return res.status(400).json(fail("验证码不能为空", 400));
    const user = contact.channel === "email" ? (await readUserByEmail(contact.value)) : (await readUserByPhone(contact.value));
    if (!user) return res.status(404).json(fail("该账号尚未注册", 404));
    const identity = await requireAuthDevice(req);
    const passwordHash = bcrypt.hashSync(newPassword, 10);
    const verified = await getAppDb().transaction(async tx => {
      const recordId = await verifyContactCode(contact.channel, contact.value, "reset_password", code);
      if (!recordId) return false;
      await updateUserPassword(user.id, passwordHash);
      await associateConsumedVerificationCode(recordId,user.id,identity.deviceId,tx);
      return true;
    });
    if (!verified) return res.status(400).json(fail("验证码错误或已过期", 400));
    return res.json(ok({ updated: true }, "密码已重置"));
  } catch (error) {
    handleError(res, error, "密码重置失败");
  }
});

authRouter.post("/refresh", requireUserJwt, async (req: UserAuthedRequest, res) => {
  const auth = getUserAuth(req);
  await touchUserLastLoginAt(auth.userId);
  return res.json(ok(await issueToken({ ...auth.user, ...auth.profile }), "登录已刷新"));
});

authRouter.get("/me", requireUserJwt, async (req: UserAuthedRequest, res) => {
  try {
    const { user, profile } = getUserAuth(req);
    return res.json(ok({ ...user, ...profile, contributorGrowth: await readContributorGrowth(getAppDb(),user.id) }));
  } catch(error) { return handleError(res,error,"账户信息查询失败"); }
});

authRouter.post("/avatar/upload-token", requireUserJwt, async (req: UserAuthedRequest, res) => {
  try {
    if (!isRecord(req.body)) return res.status(400).json(fail("请求体必须是对象", 400));
    const auth = getUserAuth(req);
    const fileName = normalizeText(req.body.fileName, 255);
    const fileSize = Number(req.body.fileSize);
    const mimeType = normalizeText(req.body.mimeType, 64);
    const input = { userId: auth.userId, fileName, fileSize, mimeType };
    return res.json(ok(req.body.uploadProtocol === 2 ? await prepareAccountAvatar(input) : createAccountAvatarUploadToken(input)));
  } catch (error) {
    handleError(res, error, "头像上传凭证获取失败");
  }
});

authRouter.post("/profile/email-code", requireUserJwt, async (req: UserAuthedRequest, res) => {
  try {
    if (!isRecord(req.body)) return res.status(400).json(fail("请求体必须是对象", 400));
    const auth = getUserAuth(req);
    const email = normalizeEmail(req.body.email);
    const emailError = validateEmail(email);
    if (emailError) return res.status(400).json(fail(emailError, 400));
    if (email === auth.user.email) return res.status(400).json(fail("新邮箱不能与当前邮箱相同", 400));
    if ((await readUserByEmail(email))) return res.status(400).json(fail("该邮箱已被注册", 400));
    const meta = extractSendMeta(req, await requireAuthDevice(req), auth.userId);
    return res.json(ok(await sendEmailCode(email, "profile_email", meta), "验证码已发送"));
  } catch (error) {
    handleError(res, error, "验证码发送失败");
  }
});

authRouter.post("/profile/phone-code", requireUserJwt, async (req: UserAuthedRequest, res) => {
  try {
    if (!isRecord(req.body)) return res.status(400).json(fail("请求体必须是对象", 400));
    const auth = getUserAuth(req);
    const phone = normalizePhone(req.body.phone);
    const phoneError = validatePhone(phone);
    if (phoneError) return res.status(400).json(fail(phoneError, 400));
    if (phone === auth.user.phone) return res.status(400).json(fail("新手机号不能与当前手机号相同", 400));
    if ((await readUserByPhone(phone))) return res.status(400).json(fail("该手机号已被注册", 400));
    const meta = extractSendMeta(req, await requireAuthDevice(req), auth.userId);
    return res.json(ok(await sendContactCode("phone", phone, "profile_phone", meta), "验证码已发送"));
  } catch (error) {
    handleError(res, error, "验证码发送失败");
  }
});

authRouter.patch("/profile", requireUserJwt, async (req: UserAuthedRequest, res) => {
  try {
    if (!isRecord(req.body)) return res.status(400).json(fail("请求体必须是对象", 400));
    const auth = getUserAuth(req);
    const current = (await readUserById(auth.userId));
    if (!current) return res.status(404).json(fail("用户不存在", 404));

    const patch: UpdateUserProfileInput = {};
    if ("gender" in req.body) patch.gender = parseAccountGender(req.body.gender);
    if ("birthday" in req.body) patch.birthday = parseAccountBirthday(req.body.birthday);
    if ("bio" in req.body) patch.bio = parseAccountBio(req.body.bio);
    if ("nickname" in req.body) {
      patch.nickname = parseAccountNickname(req.body.nickname);
    }
    if ("username" in req.body) {
      const username = normalizeText(req.body.username, 32);
      const usernameError = validateLoginUsername(username);
      if (usernameError) return res.status(400).json(fail(usernameError, 400));
      if (username !== current.username) {
        const existing = (await readUserByUsername(username));
        if (existing && existing.id !== current.id) return res.status(400).json(fail("该登录名已被使用", 400));
        patch.username = username;
        patch.enforceUsernameDailyLimit = true;
      }
    }

    if ("avatarKey" in req.body) {
      const avatarKey = normalizeText(req.body.avatarKey, 512).replace(/\\/g, "/");
      if (!isValidAccountAvatarKey(current.id, avatarKey)) {
        return res.status(400).json(fail("头像不存在或不属于当前账号", 400));
      }
      patch.avatarKey = avatarKey;
      const avatarSession = normalizeText(req.body.avatarSessionId, 36);
      // iOS 自定义头像统一使用受管上传会话，已有头像和默认头像仍可直接引用。
      if (res.locals.encPlatform === "ios" && avatarKey !== "default" && avatarKey !== current.avatarKey && !avatarSession) {
        return res.status(400).json(fail("更换头像需要有效的上传会话", 400));
      }
      if (avatarSession) patch.avatarFileId = await verifyAccountAvatar(current.id, avatarSession, avatarKey);
    }

    if ("email" in req.body) {
      const email = normalizeEmail(req.body.email);
      const code = normalizeText(req.body.code, 16);
      const emailError = validateEmail(email);
      if (emailError) return res.status(400).json(fail(emailError, 400));
      if (email !== current.email) {
        if (!code) return res.status(400).json(fail("修改邮箱需要验证码", 400));
        const existing = (await readUserByEmail(email));
        if (existing && existing.id !== current.id) return res.status(400).json(fail("该邮箱已被注册", 400));
        const identity = await deviceMessageIdentityFromRequest(req);
        const verified = await getAppDb().transaction(async tx => {
          const recordId = await verifyEmailCode(email, "profile_email", code);
          if (!recordId) return false;
          await associateConsumedVerificationCode(recordId,current.id,identity?.deviceId,tx);
          return true;
        });
        if (!verified) {
          return res.status(400).json(fail("验证码错误或已过期", 400));
        }
        patch.email = email;
      }
    }

    if ("phone" in req.body) {
      const phone = normalizePhone(req.body.phone);
      const code = normalizeText(req.body.code, 16);
      const phoneError = validatePhone(phone);
      if (phoneError) return res.status(400).json(fail(phoneError, 400));
      if (phone !== current.phone) {
        if (!code) return res.status(400).json(fail("修改手机号需要验证码", 400));
        const existing = (await readUserByPhone(phone));
        if (existing && existing.id !== current.id) return res.status(400).json(fail("该手机号已被注册", 400));
        const identity = await deviceMessageIdentityFromRequest(req);
        const verified = await getAppDb().transaction(async tx => {
          const recordId = await verifyContactCode("phone", phone, "profile_phone", code);
          if (!recordId) return false;
          await associateConsumedVerificationCode(recordId,current.id,identity?.deviceId,tx);
          return true;
        });
        if (!verified) {
          return res.status(400).json(fail("验证码错误或已过期", 400));
        }
        patch.phone = phone;
      }
    }

    if (!Object.keys(patch).length) {
      return res.json(ok(await issueToken(current), "资料未变化"));
    }

    const updated = await updateUserProfile(current.id, patch);
    if (updated.avatarKey !== current.avatarKey) {
      await removeAccountAvatar(current.id, current.avatarKey, current.avatar).catch(() => {
        console.warn("[avatar] 原头像对象待清理", current.id);
      });
    }
    if (patch.nickname !== undefined || patch.username !== undefined || patch.avatarKey !== undefined) {
      await bumpOfficialProfileRevisionIfAuthor(current.id)
        .then((res) => {
          if (res.bumped) {
            publishImOfficialProfileUpdated({
              authorEpoch: res.authorEpoch,
              profileRevision: res.profileRevision,
              author: res.author,
            });
          }
        })
        .catch((err) => {
          console.warn("[im] 作者账号资料变更刷新官方版本失败", current.id, err);
        });
    }
    return res.json(ok(await issueToken(updated), "资料已更新"));
  } catch (error) {
    handleError(res, error, "资料更新失败");
  }
});
