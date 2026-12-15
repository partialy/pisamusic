import { createHash, randomUUID } from "node:crypto";
import { getAppDb } from "../../db/appDb";
import { readAppConfig } from "../../db/configStore";
import { readLoginSettings, validateLoginSettings, writeLoginSettings } from "../../db/system/musicCredentialLoginSettingsStore";
import type { GatewaySignConfig } from "../gatewaySigner";
import { CredentialAdminError, saveAdminLoginCredential } from "./adminService";
import { validateKgLiteCookie } from "./fingerprint";
import { resolveLoginGatewaySign } from "./loginSession";
import { cookieHeader, fetchLoginResponse, LoginUpstreamError, mergeKugouLoginCookies, mergeKugouResponseCookies, parseKugouSmsCandidates, type SmsAccountCandidate } from "./loginUpstream";
import { captureRefreshResponse } from "./refreshResponse";

const SOURCE = "kg-lite";
const QR_TTL_MS = 180_000;
const SMS_TTL_MS = 300_000;
const SAVE_TTL_MS = 300_000;
const MIN_QR_POLL_INTERVAL_MS = 1_800;
const SMS_INTERVAL_MS = 60_000;
const MAX_SMS_ATTEMPTS = 5;
type Method = "qr" | "sms";
type State = "WAIT_SCAN" | "WAIT_CONFIRM" | "SMS_SENT" | "SELECT_ACCOUNT" | "RESULT" | "EXPIRED" | "FAILED";
type Stage = "login/qr/key" | "login/qr/create" | "login/qr/check" | "captcha/sent" | "login/cellphone";
type Step = {
  path: `/${Stage}`;
  status: number | null;
  setCookies: string[];
  json: string | null;
  error?: string;
};
type Session = {
  id: string;
  owner: string;
  source: typeof SOURCE;
  method: Method;
  base: URL;
  signing?: GatewaySignConfig;
  expiresAt: number;
  jar: Map<string, string>;
  busy: boolean;
  lastPollAt: number;
  attempts: number;
  key?: string;
  phone?: string;
  lastCode?: string;
  candidates?: SmsAccountCandidate[];
  account?: string;
  savedId?: string;
};
const sessions = new Map<string, Session>();
const smsLimits = new Map<string, number>();
const digest = (value: string) => createHash("sha256").update(value).digest("hex");

function object(value: unknown): Record<string, unknown> {
  return value && typeof value === "object" && !Array.isArray(value) ? value as Record<string, unknown> : {};
}

function statusOf(value: unknown) {
  return typeof value === "number" || typeof value === "string" ? String(value) : "";
}

function clearAuthorization(s: Session) {
  s.jar.clear();
  s.key = undefined;
  s.phone = undefined;
  s.lastCode = undefined;
  s.candidates = undefined;
  s.account = undefined;
}

function drop(s: Session) {
  sessions.delete(s.id);
  clearAuthorization(s);
}

function cleanup() {
  const now = Date.now();
  for (const s of sessions.values()) {
    if (s.expiresAt <= now && !s.busy) drop(s);
  }
  for (const [key, until] of smsLimits) {
    if (until <= now) smsLimits.delete(key);
  }
}
setInterval(cleanup, 30_000).unref();

export async function getKgLiteLoginSettings() {
  return readLoginSettings(getAppDb(), SOURCE);
}

export async function saveKgLiteLoginSettings(input: unknown) {
  const { baseUrl, sms, clientContributionEnabled, loginMode, defaultLoginMode } = object(input);
  let settings;
  try { settings = validateLoginSettings({ baseUrl, sms, clientContributionEnabled, loginMode, defaultLoginMode }); }
  catch (error) {
    throw new CredentialAdminError(error instanceof Error ? error.message : "概念版登录配置无效");
  }
  return writeLoginSettings(getAppDb(), SOURCE, settings);
}

function lookup(owner: string, id: string, method?: Method) {
  cleanup();
  const s = sessions.get(id);
  if (!s || s.owner !== owner || (method && s.method !== method)) {
    throw new CredentialAdminError("联调会话不存在或已过期", 404);
  }
  return s;
}

function ensureActive(s: Session) {
  if (sessions.get(s.id) !== s || s.expiresAt <= Date.now()) {
    drop(s);
    throw new CredentialAdminError("联调会话已关闭或过期", 410);
  }
}

function snapshot(s: Session, state: State, steps: Step[], qrImage?: string) {
  ensureActive(s);
  const account = state === "RESULT" ? s.account : undefined;
  const result = {
    sessionId: s.id, method: s.method, state, expiresAt: s.expiresAt, steps, cookie: cookieHeader(s), qrImage,
    ...(state === "SELECT_ACCOUNT" && s.candidates ? { candidates: s.candidates } : {}),
    ...(account ? { canSave: true, accountHint: account } : {}),
  };
  if (state === "EXPIRED" || state === "FAILED") drop(s);
  return result;
}

async function request(s: Session, steps: Step[], path: Stage, params: Record<string, string> = {}, post = false) {
  const step: Step = { path: `/${path}`, status: null, setCookies: [], json: null };
  steps.push(step);
  try {
    const response = await fetchLoginResponse(s, path, params, post);
    const raw = await captureRefreshResponse(response);
    step.status = raw.status;
    step.setCookies = raw.setCookies;
    const redirected = raw.status >= 300 && raw.status < 400;
    let value: unknown;
    if (raw.truncated) step.error ??= "响应过大或读取中断，未取得完整 JSON";
    else if (raw.body.trim()) {
      try {
        value = JSON.parse(raw.body);
        step.json = raw.body;
      } catch { step.error ??= "上游响应格式不是 JSON"; }
    }
    if (!redirected && sessions.get(s.id) === s) {
      mergeKugouResponseCookies(s, response.ok ? value : undefined, raw.setCookies, false);
      if (Buffer.byteLength(cookieHeader(s)) > 16_384) {
        s.jar.clear();
        step.error = "会话 Cookie 超出发送上限";
      }
    }
    if (redirected) step.error ??= "上游返回跳转";
    if (!response.ok || step.error) return undefined;
    return object(value);
  } catch (error) {
    step.error = error instanceof LoginUpstreamError ? error.message : "上游响应读取失败";
    return undefined;
  }
}

function qrDataImage(value: unknown) {
  return typeof value === "string" && value.length <= 350_000 && /^data:image\/(png|jpeg|gif);base64,[A-Za-z0-9+/=]+$/.test(value)
    ? value : undefined;
}

function acceptAuthorization(s: Session, body: Record<string, unknown>, step: Step) {
  ensureActive(s);
  // 最后一跳必须实际返回账号授权。前序请求的 Cookie 仅作为设备和会话上下文。
  const terminal = { jar: new Map<string, string>() };
  mergeKugouLoginCookies(terminal, body, step.setCookies);
  const userid = terminal.jar.get("userid");
  if (!userid) return false;
  const bodyId = object(body.data).userid ?? body.userid;
  if (bodyId !== undefined && (
    (typeof bodyId !== "string" && !(typeof bodyId === "number" && Number.isSafeInteger(bodyId))) ||
    String(bodyId).trim() !== userid
  )) return false;
  try {
    validateKgLiteCookie(cookieHeader(terminal));
    const complete = { jar: new Map(s.jar) };
    mergeKugouLoginCookies(complete, body, step.setCookies);
    const cookie = validateKgLiteCookie(cookieHeader(complete));
    if (Buffer.byteLength(cookie) > 16_384 || complete.jar.get("userid") !== userid) return false;
    s.jar = complete.jar;
  } catch { return false; }
  s.account = userid;
  s.key = undefined;
  s.phone = undefined;
  s.lastCode = undefined;
  s.candidates = undefined;
  s.expiresAt = Date.now() + SAVE_TTL_MS;
  return true;
}

function reserveSms(owner: string, phone: string) {
  const keys = ["owner:" + owner, "phone:" + digest(phone)];
  if (smsLimits.size >= 4_096 || keys.some(key => smsLimits.has(key))) {
    throw new CredentialAdminError("验证码发送过于频繁，请稍后再试", 429);
  }
  const until = Date.now() + SMS_INTERVAL_MS;
  for (const key of keys) smsLimits.set(key, until);
}

export async function startKgLiteLogin(owner: string, input: unknown) {
  const { method, phone } = object(input);
  if (method !== "qr" && method !== "sms") throw new CredentialAdminError("请选择登录方式");
  if (method === "sms" && (typeof phone !== "string" || !/^1\d{10}$/.test(phone))) {
    throw new CredentialAdminError("请输入有效的中国大陆手机号");
  }
  const settings = await getKgLiteLoginSettings();
  if (!settings.baseUrl || (method === "sms" && !settings.sms)) {
    throw new CredentialAdminError("请配置并启用该登录方式", 503);
  }
  const base = new URL(settings.baseUrl);
  const signing = base.protocol === "https:" ? resolveLoginGatewaySign(base, (await readAppConfig()).bootstrap) : undefined;
  cleanup();
  if (sessions.size >= 64 || [...sessions.values()].filter(s => s.owner === owner).length >= 4) {
    throw new CredentialAdminError("联调会话过多，请先关闭其他会话", 429);
  }
  if (method === "sms") reserveSms(owner, String(phone));
  const s: Session = {
    id: randomUUID(), owner, source: SOURCE, method, base, signing, jar: new Map(), busy: false, attempts: 0,
    expiresAt: Date.now() + (method === "qr" ? QR_TTL_MS : SMS_TTL_MS), lastPollAt: 0,
  };
  sessions.set(s.id, s);
  const steps: Step[] = [];
  if (method === "sms") {
    s.phone = String(phone);
    const sent = await request(s, steps, "captcha/sent", { mobile: s.phone }, true);
    return snapshot(s, statusOf(sent?.status) === "1" ? "SMS_SENT" : "FAILED", steps);
  }
  const keyReply = await request(s, steps, "login/qr/key");
  const key = object(keyReply?.data).qrcode ?? keyReply?.qrcode ?? keyReply?.key;
  if (typeof key !== "string" || !key || key.length > 2_048) return snapshot(s, "FAILED", steps);
  s.key = key;
  const qrReply = await request(s, steps, "login/qr/create", { key, qrimg: "true" });
  const qrImage = qrDataImage(object(qrReply?.data).base64 ?? qrReply?.qrbase64);
  return snapshot(s, qrImage ? "WAIT_SCAN" : "FAILED", steps, qrImage);
}

async function runStep(s: Session, perform: (steps: Step[]) => Promise<State>) {
  if (s.busy) throw new CredentialAdminError("请求正在处理，请稍后重试", 409);
  s.busy = true;
  const steps: Step[] = [];
  try { return snapshot(s, await perform(steps), steps); }
  finally { s.busy = false; }
}

export function checkKgLiteLogin(owner: string, id: string) {
  const s = lookup(owner, id, "qr");
  const key = s.key;
  if (!key) throw new CredentialAdminError("请先获取二维码");
  if (Date.now() - s.lastPollAt < MIN_QR_POLL_INTERVAL_MS) {
    throw new CredentialAdminError("扫码查询过于频繁", 429);
  }
  return runStep(s, async steps => {
    s.lastPollAt = Date.now();
    const body = await request(s, steps, "login/qr/check", { key });
    if (!body) return "FAILED";
    const code = statusOf(body.error_code);
    const dataStatus = statusOf(object(body.data).status);
    const outerStatus = statusOf(body.status);
    if ((code && code !== "0") || (dataStatus && outerStatus && outerStatus !== "1")) return "FAILED";
    switch (dataStatus || outerStatus) {
      case "0": return "EXPIRED";
      case "1": return "WAIT_SCAN";
      case "2": return "WAIT_CONFIRM";
      case "4": return acceptAuthorization(s, body, steps[steps.length - 1]) ? "RESULT" : "FAILED";
      default: return "FAILED";
    }
  });
}

export function verifyKgLiteLogin(owner: string, id: string, input: unknown) {
  const s = lookup(owner, id, "sms");
  const { code: rawCode, selectedUserid: rawSelected } = object(input);
  const phone = s.phone;
  const selectedUserid = typeof rawSelected === "string" ? rawSelected.trim() : "";
  const selecting = Boolean(s.candidates?.length);
  if (selectedUserid) {
    if (!selecting || !s.candidates?.some(c => c.userid === selectedUserid)) {
      throw new CredentialAdminError("请选择有效的候选账号");
    }
  }
  const code = typeof rawCode === "string" && rawCode.trim() ? rawCode.trim() : (selectedUserid ? s.lastCode : "");
  if (!phone || typeof code !== "string" || !/^\d{4,8}$/.test(code)) {
    throw new CredentialAdminError("请输入有效验证码");
  }
  return runStep(s, async steps => {
    const params: Record<string, string> = { mobile: phone, code, ...(selectedUserid ? { userid: selectedUserid } : {}) };
    const body = await request(s, steps, "login/cellphone", params, true);
    if (body && !selectedUserid && Number(body.error_code) === 34175) {
      const candidates = parseKugouSmsCandidates(body.data);
      if (candidates.length > 0) {
        s.candidates = candidates;
        s.lastCode = code;
        return "SELECT_ACCOUNT";
      }
    }
    s.attempts++;
    if (body && statusOf(body.status) === "1" && (!statusOf(body.error_code) || statusOf(body.error_code) === "0") &&
        acceptAuthorization(s, body, steps[steps.length - 1])) {
      return "RESULT";
    }
    return s.attempts >= MAX_SMS_ATTEMPTS ? "FAILED" : (selectedUserid ? "SELECT_ACCOUNT" : "SMS_SENT");
  });
}

export async function commitKgLiteLogin(owner: string, id: string, body: unknown) {
  const s = lookup(owner, id);
  if (s.savedId) return { id: s.savedId };
  if (s.busy) throw new CredentialAdminError("请求正在处理，请稍后重试", 409);
  if (!s.account) throw new CredentialAdminError("请先完成酷狗概念版登录");
  ensureActive(s);
  s.busy = true;
  try {
    const result = await saveAdminLoginCredential(SOURCE, cookieHeader(s), s.account, body);
    s.savedId = result.id;
    clearAuthorization(s);
    return result;
  } finally { s.busy = false; }
}

export function cancelKgLiteLogin(owner: string, id: string) {
  const s = sessions.get(id);
  if (s?.owner === owner) {
    if (s.busy && s.account) throw new CredentialAdminError("保存操作进行中", 409);
    drop(s);
  }
  return { canceled: true };
}
