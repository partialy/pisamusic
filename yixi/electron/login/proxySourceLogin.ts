import { parseQqValidity } from "../cookie/qqAccountPolicy";
import {
  ProxyLoginTransportError,
  SessionCookieJar,
  requestProxyLogin,
  type ProxyEndpointSnapshot,
  type ProxyLoginSource,
} from "./proxyLoginTransport";

export type ProxySessionState =
  | "READY"
  | "WAIT_SCAN"
  | "WAIT_CONFIRM"
  | "SMS_SENT"
  | "ACTION_REQUIRED"
  | "AUTHORIZED"
  | "EXPIRED"
  | "REJECTED"
  | "FAILED";

export type ProxyAuthorizedResult = {
  source: ProxyLoginSource;
  accountId: string;
  cookie: string;
  nickname?: string;
  avatar?: string;
};

export type ProxySourceSession = {
  source: ProxyLoginSource;
  method: "qr" | "sms";
  endpoint: ProxyEndpointSnapshot;
  jar: SessionCookieJar;
  state: ProxySessionState;
  upstreamKey?: string;
  qrImage?: string;
  qrUrl?: string;
  phone?: string;
  cooldownUntil?: number;
  attempts: number;
  expiresAt: number;
  reason?: string;
  authorized?: ProxyAuthorizedResult;
};

const MAX_QR_IMAGE_LEN = 350_000;
const QR_IMAGE_RE = /^data:image\/(png|jpeg|gif);base64,[A-Za-z0-9+/=]+$/;
const INVALID_COOKIE_VALUE_RE = /[;\x00-\x20\x7f-\uffff]/;
const WY_COOKIE_ALLOWLIST = /^(MUSIC_[A-Za-z0-9_]+|__csrf|NMTID|WNMCID|WEVNSM|os|appver)$/;

const obj = (v: unknown): Record<string, unknown> =>
  v && typeof v === "object" && !Array.isArray(v) ? (v as Record<string, unknown>) : {};

const str = (v: unknown): string => {
  if (typeof v === "string") return v;
  if (typeof v === "number" && Number.isSafeInteger(v)) return String(v);
  return "";
};

function validateQrImage(raw: unknown): string {
  const s = str(raw).trim();
  if (!s || s.length > MAX_QR_IMAGE_LEN || !QR_IMAGE_RE.test(s)) {
    throw new Error("登录二维码图片格式无效");
  }
  return s;
}

function validateQrUrl(raw: unknown): string | undefined {
  const s = str(raw).trim();
  if (!s || s.length > 2048) return undefined;
  try {
    const u = new URL(s);
    if (u.protocol !== "https:") return undefined;
    return u.href;
  } catch {
    return undefined;
  }
}

function qqAccountId(value: unknown): string | null {
  if (typeof value !== "string" && !(typeof value === "number" && Number.isSafeInteger(value))) {
    return null;
  }
  const normalized = String(value).trim().replace(/^o/i, "");
  return /^[1-9]\d{0,29}$/.test(normalized) ? normalized : null;
}

/**
 * 与 server/src/services/musicCredentials/qqCredential.ts::serializeQqCredential 保持同契约。
 * 严格以字符串处理长 UID，禁止直接照搬数值型 loginType。
 */
export function serializeQqCredential(value: unknown): { cookie: string; accountId: string } {
  const data = obj(value);
  const strId = data.str_musicid !== undefined ? qqAccountId(data.str_musicid) : null;
  const numId = data.musicid !== undefined ? qqAccountId(data.musicid) : null;
  if (data.str_musicid !== undefined && !strId) throw new Error("QQ 账号标识无效");
  if (data.musicid !== undefined && !numId) throw new Error("QQ 账号标识无效");
  if (strId && numId && strId !== numId) throw new Error("QQ 账号标识不一致");
  const id = strId ?? numId;
  const key = typeof data.musickey === "string" ? data.musickey.trim() : "";
  if (!id || !key || key === "undefined" || key === "null" || INVALID_COOKIE_VALUE_RE.test(key)) {
    throw new Error("QQ 凭据缺少有效密钥");
  }
  const wx = key.startsWith("W_X");
  const pairs: Array<[string, string]> = [
    ["musicid", id],
    ["str_musicid", id],
    ["musickey", key],
    ["qm_keyst", key],
    ["qqmusic_key", key],
    [wx ? "wxuin" : "uin", id],
    ["login_type", wx ? "2" : "1"],
  ];

  const aliases: Array<[string, ...string[]]> = [
    ["openid", "psrf_qqopenid"],
    ["refresh_token", "psrf_qqrefresh_token"],
    ["access_token", "psrf_qqaccess_token"],
    ["unionid", "psrf_qqunionid"],
    ["expired_at", "psrf_access_token_expiresAt"],
    ["refresh_key", "psrf_musickey_refresh"],
  ];
  for (const [name, ...alts] of aliases) {
    const raw = [name, ...alts].map((k) => data[k]).find((v) => v !== undefined && v !== null);
    const val = str(raw).trim();
    if (val && !INVALID_COOKIE_VALUE_RE.test(val)) {
      pairs.push([name, val]);
    }
  }

  const metadata: Array<[string, ...string[]]> = [
    ["musickey_create_time", "musickeyCreateTime"],
    ["key_expires_in", "keyExpiresIn"],
    ["first_login", "firstLogin"],
    ["bind_account_type", "bindAccountType"],
    ["need_refresh_key_in", "needRefreshKeyIn"],
    ["encrypt_uin", "encryptUin", "euin", "encuin"],
  ];
  for (const [name, ...alts] of metadata) {
    const raw = [name, ...alts].map((k) => data[k]).find((v) => v !== undefined && v !== null);
    const val = str(raw).trim();
    if (val && !INVALID_COOKIE_VALUE_RE.test(val)) {
      pairs.push([name, val]);
    }
  }

  const rawSdkLoginType = data.login_type ?? data.loginType;
  const sdkLoginType = str(rawSdkLoginType).trim() || (wx ? "1" : "2");
  if (!INVALID_COOKIE_VALUE_RE.test(sdkLoginType)) {
    pairs.push(["loginType", sdkLoginType]);
  }

  const cookie = pairs.map(([k, v]) => `${k}=${v}`).join("; ");
  if (Buffer.byteLength(cookie, "utf8") > 16384) {
    throw new Error("QQ 凭据长度超限");
  }
  return { cookie, accountId: id };
}

function mergeWyTerminalCookies(jar: SessionCookieJar, body: Record<string, unknown>, setCookies: readonly string[]): void {
  jar.applySetCookies(setCookies, false);
  if (typeof body.cookie === "string") {
    for (const part of body.cookie.split(";")) {
      const at = part.indexOf("=");
      if (at < 1) continue;
      const k = part.slice(0, at).trim();
      const v = part.slice(at + 1).trim();
      if (WY_COOKIE_ALLOWLIST.test(k) && !jar.has(k) && v && v !== "undefined" && v !== "null" && !INVALID_COOKIE_VALUE_RE.test(v)) {
        jar.set(k, v);
      }
    }
  }
  const musicU = jar.get("MUSIC_U");
  if (!musicU || musicU === "undefined" || musicU === "null") {
    throw new Error("未获取到有效的网易云登录凭据");
  }
}

async function verifyWyIdentity(
  session: ProxySourceSession,
  signal?: AbortSignal,
  fetcher?: typeof fetch,
): Promise<ProxyAuthorizedResult> {
  const musicU = session.jar.get("MUSIC_U");
  if (!musicU) throw new Error("缺少 MUSIC_U 凭据");
  const verifyJar = new SessionCookieJar();
  verifyJar.set("MUSIC_U", musicU);
  const res = await requestProxyLogin(session.endpoint, verifyJar, "user/account", {
    method: "GET",
    signal,
    fetcher,
  });
  const account = obj(res.body.account);
  const profile = obj(res.body.profile);
  const accountId = str(account.id).trim();
  const profileId = str(profile.userId).trim();
  if (
    Number(res.body.code) !== 200 ||
    !accountId ||
    account.anonimousUser === true ||
    account.anonymousUser === true ||
    (profileId && profileId !== accountId)
  ) {
    throw new Error("网易云账号身份校验失败");
  }
  const nickname = str(profile.nickname).trim() || undefined;
  const rawAvatar = str(profile.avatarUrl).trim();
  const avatar = rawAvatar.startsWith("http://") ? `https://${rawAvatar.slice(7)}` : rawAvatar || undefined;
  return {
    source: "wy",
    accountId,
    cookie: `MUSIC_U=${musicU}`,
    nickname,
    avatar,
  };
}

async function verifyQqIdentity(
  session: ProxySourceSession,
  accountId: string,
  cookie: string,
  signal?: AbortSignal,
  fetcher?: typeof fetch,
): Promise<ProxyAuthorizedResult> {
  const verifyJar = new SessionCookieJar();
  for (const seg of cookie.split(";")) {
    const at = seg.indexOf("=");
    if (at > 0) verifyJar.set(seg.slice(0, at).trim(), seg.slice(at + 1).trim());
  }
  const res = await requestProxyLogin(session.endpoint, verifyJar, "qq/login/check_expired", {
    method: "GET",
    credentialHeader: "X-Music-Credential",
    signal,
    fetcher,
  });
  if (parseQqValidity(res.body) !== "valid") {
    throw new Error("QQ 音乐登录态校验未通过");
  }
  return {
    source: "qq",
    accountId,
    cookie,
  };
}

export async function startProxyQrLogin(
  session: ProxySourceSession,
  signal?: AbortSignal,
  fetcher?: typeof fetch,
): Promise<void> {
  if (session.source === "wy") {
    const keyRes = await requestProxyLogin(session.endpoint, session.jar, "login/qr/key", {
      method: "GET",
      signal,
      fetcher,
    });
    session.jar.applySetCookies(keyRes.setCookies, false);
    const unikey = str(obj(keyRes.body.data).unikey).trim();
    if (Number(keyRes.body.code) !== 200 || !unikey || unikey.length > 512) {
      throw new Error("获取网易云二维码 key 失败");
    }
    const createRes = await requestProxyLogin(session.endpoint, session.jar, "login/qr/create", {
      method: "GET",
      params: { key: unikey, qrimg: "true" },
      signal,
      fetcher,
    });
    session.jar.applySetCookies(createRes.setCookies, false);
    const data = obj(createRes.body.data);
    if (Number(createRes.body.code) !== 200) {
      throw new Error("创建网易云登录二维码失败");
    }
    session.upstreamKey = unikey;
    session.qrImage = validateQrImage(data.qrimg);
    session.qrUrl = validateQrUrl(data.qrurl);
    session.state = "WAIT_SCAN";
    return;
  }

  const res = await requestProxyLogin(session.endpoint, session.jar, "qq/login/qrcode/qq", {
    method: "GET",
    signal,
    fetcher,
  });
  const data = obj(res.body.data);
  const identifier = str(data.identifier).trim();
  if (Number(res.body.code) !== 0 || !identifier || identifier.length > 512) {
    throw new Error("获取 QQ 音乐二维码失败");
  }
  session.upstreamKey = identifier;
  session.qrImage = validateQrImage(data.img);
  session.qrUrl = undefined;
  session.state = "WAIT_SCAN";
}

export async function pollProxyQrLogin(
  session: ProxySourceSession,
  signal?: AbortSignal,
  fetcher?: typeof fetch,
): Promise<void> {
  if (!session.upstreamKey) {
    throw new Error("二维码会话 key 缺失");
  }
  if (session.source === "wy") {
    const res = await requestProxyLogin(session.endpoint, session.jar, "login/qr/check", {
      method: "GET",
      params: { key: session.upstreamKey },
      signal,
      fetcher,
    });
    const code = Number(res.body.code);
    if (code === 803) {
      mergeWyTerminalCookies(session.jar, res.body, res.setCookies);
      const authorized = await verifyWyIdentity(session, signal, fetcher);
      session.authorized = authorized;
      session.upstreamKey = undefined;
      session.qrImage = undefined;
      session.qrUrl = undefined;
      session.state = "AUTHORIZED";
      return;
    }
    // 非 803 绝不保留 MUSIC_U
    session.jar.applySetCookies(res.setCookies, false);
    session.jar.delete("MUSIC_U");
    if (code === 800) {
      session.state = "EXPIRED";
      session.reason = "二维码已过期，请重新获取";
    } else if (code === 801) {
      session.state = "WAIT_SCAN";
    } else if (code === 802) {
      session.state = "WAIT_CONFIRM";
    } else {
      session.state = "FAILED";
      session.reason = "扫码状态异常，请重试";
    }
    return;
  }

  const res = await requestProxyLogin(session.endpoint, session.jar, "qq/login/qrcode/qq/status", {
    method: "GET",
    params: { identifier: session.upstreamKey },
    signal,
    fetcher,
  });
  if (Number(res.body.code) !== 0) {
    throw new ProxyLoginTransportError("qq/login/qrcode/qq/status", "查询扫码状态失败");
  }
  const data = obj(res.body.data);
  const event = Number(data.event);
  if (event === 0 && data.done === true) {
    const { cookie, accountId } = serializeQqCredential(data.credential);
    const authorized = await verifyQqIdentity(session, accountId, cookie, signal, fetcher);
    session.authorized = authorized;
    session.upstreamKey = undefined;
    session.qrImage = undefined;
    session.qrUrl = undefined;
    session.state = "AUTHORIZED";
    return;
  }
  if (event === 1) {
    session.state = "WAIT_SCAN";
  } else if (event === 2) {
    session.state = "WAIT_CONFIRM";
  } else if (event === 3) {
    session.state = "EXPIRED";
    session.reason = "二维码已过期，请重新获取";
  } else if (event === 4) {
    session.state = "REJECTED";
    session.reason = "已在手机端取消授权";
  } else {
    session.state = "FAILED";
    session.reason = "未知扫码状态，请重新获取二维码";
  }
}

export async function sendProxySms(
  session: ProxySourceSession,
  phone: string,
  signal?: AbortSignal,
  fetcher?: typeof fetch,
): Promise<void> {
  if (!/^1\d{10}$/.test(phone)) {
    throw new Error("请输入有效的 11 位中国大陆手机号");
  }
  if (session.source === "wy") {
    const res = await requestProxyLogin(session.endpoint, session.jar, "captcha/sent", {
      method: "POST",
      params: { phone, ctcode: "86" },
      signal,
      fetcher,
    });
    session.jar.applySetCookies(res.setCookies, false);
    if (Number(res.body.code) === 200) {
      session.phone = phone;
      session.cooldownUntil = Date.now() + 60_000;
      session.state = "SMS_SENT";
      session.reason = undefined;
      return;
    }
    session.state = "ACTION_REQUIRED";
    session.reason = "网易云短信触发风控或发送受限，请改用扫码或网页登录";
    return;
  }

  const res = await requestProxyLogin(session.endpoint, session.jar, "qq/login/phone/authcode", {
    method: "POST",
    params: { phone, country_code: "86" },
    signal,
    fetcher,
  });
  const data = obj(res.body.data);
  const event = Number(data.event);
  if (Number(res.body.code) === 0 && event === 0) {
    session.phone = phone;
    session.cooldownUntil = Date.now() + 60_000;
    session.state = "SMS_SENT";
    session.reason = undefined;
    return;
  }
  if (event === 1) {
    // 严禁透传或自动打开未审查的 data.info URL
    session.state = "ACTION_REQUIRED";
    session.reason = "当前手机号需要官方额外滑块验证，请改用 QQ 扫码或网页登录";
    return;
  }
  session.state = event === 2 ? "ACTION_REQUIRED" : "FAILED";
  session.reason = event === 2 ? "验证码发送过于频繁，请稍后重试或改用扫码" : "发送验证码失败，请重试";
}

export async function verifyProxySms(
  session: ProxySourceSession,
  code: string,
  signal?: AbortSignal,
  fetcher?: typeof fetch,
): Promise<void> {
  if (!session.phone) throw new Error("请先发送短信验证码");
  if (!/^\d{4,8}$/.test(code)) throw new Error("请输入有效验证码");
  if (session.attempts >= 5) {
    session.state = "FAILED";
    session.reason = "验证码错误次数过多，请重新获取";
    throw new Error(session.reason);
  }
  const snap = session.jar.snapshot();
  session.attempts += 1;
  try {
    if (session.source === "wy") {
      const res = await requestProxyLogin(session.endpoint, session.jar, "login/cellphone", {
        method: "POST",
        params: { phone: session.phone, countrycode: "86", captcha: code },
        signal,
        fetcher,
      });
      if (Number(res.body.code) !== 200) {
        throw new Error(str(res.body.message) || "验证码错误或已失效");
      }
      mergeWyTerminalCookies(session.jar, res.body, res.setCookies);
      const authorized = await verifyWyIdentity(session, signal, fetcher);
      session.authorized = authorized;
      session.phone = undefined;
      session.state = "AUTHORIZED";
      session.reason = undefined;
      return;
    }

    const res = await requestProxyLogin(session.endpoint, session.jar, "qq/login/phone/authorize", {
      method: "POST",
      params: { phone: session.phone, auth_code: code },
      signal,
      fetcher,
    });
    if (Number(res.body.code) !== 0) {
      throw new Error("QQ 短信验证码错误或已失效");
    }
    const { cookie, accountId } = serializeQqCredential(res.body.data);
    const authorized = await verifyQqIdentity(session, accountId, cookie, signal, fetcher);
    session.authorized = authorized;
    session.phone = undefined;
    session.state = "AUTHORIZED";
    session.reason = undefined;
  } catch (error) {
    session.jar.restore(snap);
    if (session.attempts >= 5) {
      session.phone = undefined;
      session.state = "FAILED";
      session.reason = "验证码尝试次数过多，请重新开始";
    } else {
      session.state = "SMS_SENT";
      session.reason = error instanceof Error ? error.message : "验证码校验失败，请重试";
    }
    throw error;
  }
}
