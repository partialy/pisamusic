import { validateContributedCookie } from "./fingerprint";
import { signGatewayUrl, type GatewaySignConfig } from "../gatewaySigner";
export class LoginUpstreamError extends Error {
    constructor(public readonly stage: string, public readonly reason: string, public readonly httpStatus?: number) {
        super("音源登录服务 " + stage + "：" + reason + (httpStatus ? "（HTTP " + httpStatus + "）" : ""));
    }
}
export type LoginSource = "kg" | "wy" | "qq";
export type LoginState = "READY" | "WAIT_SCAN" | "WAIT_CONFIRM" | "SMS_SENT" | "ACTION_REQUIRED" | "AUTHORIZED" | "EXPIRED" | "REJECTED" | "FAILED" | "SAVED";
export type UpstreamSession = {
    source: LoginSource;
    base: URL;
    signing?: GatewaySignConfig;
    jar: Map<string, string>;
    key?: string;
    image?: string;
    phone?: string;
    account?: string;
    state: LoginState;
};
const obj = (v: unknown): Record<string, any> => v && typeof v === "object" && !Array.isArray(v) ? v as Record<string, any> : {};
const str = (v: unknown) => typeof v === "string" ? v : typeof v === "number" && Number.isSafeInteger(v) ? String(v) : "";
const valid = (v: string) => !!v && v !== "undefined" && v !== "null";
export const cookieHeader = (s: UpstreamSession) => Array.from(s.jar, ([k, v]) => k + "=" + v).join("; ");
function pair(s: UpstreamSession, k: string, v: string) { if (!/^[!#$%&'*+.^_\x60|~0-9A-Za-z-]+$/.test(k) || /[;\x00-\x20\x7f-\uffff]/.test(v))
    return; if (v)
    s.jar.set(k, v);
else
    s.jar.delete(k); }
export function captureSetCookies(s: UpstreamSession, lines: string[]) { for (const line of lines) {
    const [first, ...attrs] = line.split(";");
    const at = first.indexOf("=");
    if (at < 1)
        continue;
    const age = attrs.find(a => /^\s*max-age=/i.test(a)), exp = attrs.find(a => /^\s*expires=/i.test(a));
    const expired = age ? Number(age.split("=")[1]) <= 0 : exp ? Date.parse(exp.slice(exp.indexOf("=") + 1)) <= Date.now() : false;
    pair(s, first.slice(0, at).trim(), expired ? "" : first.slice(at + 1).trim());
} }
async function request(s: UpstreamSession, path: string, params: Record<string, string> = {}, post = false, fetcher: typeof fetch = fetch) {
    const url = new URL(path, s.base), headers: Record<string, string> = { "Cache-Control": "no-store", Accept: "application/json" };
    if (s.jar.size)
        headers.Cookie = cookieHeader(s);
    const json = post && s.source !== "qq";
    if (json)
        headers["Content-Type"] = "application/json";
    else
        for (const [k, v] of Object.entries(params))
            url.searchParams.set(k, v);
    const method = post ? "POST" : "GET";
    const body = json ? JSON.stringify(params) : undefined;
    // 仅对已配置的可信网关签名；不向任意直连服务发送签名或密钥。
    const signed = s.signing ? signGatewayUrl(method, url.href, body ?? "", s.signing) : undefined;
    if (signed) Object.assign(headers, signed.headers, { "x-apicache-bypass": "1" });
    let res: Response;
    try {
        res = await fetcher(signed?.url ?? url.href, { method, headers, body, redirect: "error", signal: AbortSignal.timeout(15000) });
    } catch (error) {
        throw new LoginUpstreamError(path, error instanceof Error && error.name === "TimeoutError" ? "请求超时" : "网络请求失败或异常跳转");
    }
    if (!res.ok) {
        await res.body?.cancel();
        throw new LoginUpstreamError(path, res.status === 401 || res.status === 403 ? "上游拒绝访问，请检查网关签名或权限" : "上游请求失败", res.status);
    }
    captureSetCookies(s, res.headers.getSetCookie());
    const reader = res.body?.getReader();
    if (!reader)
        throw new LoginUpstreamError(path, "响应为空");
    const chunks: Uint8Array[] = [];
    let size = 0;
    for (;;) {
        const next = await reader.read();
        if (next.done)
            break;
        size += next.value.byteLength;
        if (size > 1024 * 1024) {
            await reader.cancel();
            throw new LoginUpstreamError(path, "响应过大");
        }
        chunks.push(next.value);
    }
    try { return obj(JSON.parse(Buffer.concat(chunks).toString("utf8"))); }
    catch { throw new LoginUpstreamError(path, "响应不是有效 JSON，请检查 API 地址"); }
}
function image(v: unknown) { const t = str(v); if (!/^data:image\/(png|jpeg|gif);base64,[A-Za-z0-9+/=]+$/.test(t) || t.length > 350000)
    throw Error("invalid QR"); return t; }
export async function createQr(s: UpstreamSession, f?: typeof fetch) {
    if (s.source === "qq") {
        const b = await request(s, "login/qrcode/qq", {}, false, f);
        if (b.code !== 0)
            throw Error("qr");
        s.key = str(obj(b.data).identifier);
        s.image = image(obj(b.data).img);
    }
    else {
        const b = await request(s, "login/qr/key", {}, false, f);
        if (s.source === "kg" ? b.status !== 1 : b.code !== 200)
            throw Error("qr");
        s.key = str(obj(b.data)[s.source === "kg" ? "qrcode" : "unikey"]);
        if (!s.key)
            throw Error("key");
        const c = await request(s, "login/qr/create", { key: s.key, qrimg: "true" }, false, f);
        if (c.code !== 200)
            throw Error("qr");
        s.image = image(obj(c.data)[s.source === "kg" ? "base64" : "qrimg"]);
    }
    if (!s.key)
        throw Error("key");
    s.state = "WAIT_SCAN";
}
function wyCookie(s: UpstreamSession, b: Record<string, any>) { if (typeof b.cookie === "string")
    for (const part of b.cookie.split(";")) {
        const at = part.indexOf("=");
        if (at < 1)
            continue;
        const k = part.slice(0, at).trim();
        if (/^(MUSIC_[A-Za-z0-9_]+|__csrf|NMTID|WNMCID|WEVNSM|os|appver)$/.test(k) && !s.jar.has(k))
            pair(s, k, part.slice(at + 1).trim());
    } }
export function qqCredential(s: UpstreamSession, v: unknown) { const c = obj(v), id = str(c.str_musicid) || str(c.musicid), key = str(c.musickey); if (!/^\d{1,30}$/.test(id) || !valid(key))
    throw Error("credential"); const wx = key.startsWith("W_X"); s.jar.clear(); for (const k of ["openid", "refresh_token", "access_token", "expired_at", "unionid", "refresh_key", "musickeyCreateTime", "keyExpiresIn", "first_login", "bindAccountType", "needRefreshKeyIn", "encryptUin"]) {
    const val = str(c[k]);
    if (valid(val))
        pair(s, k, encodeURIComponent(val));
} for (const [k, val] of Object.entries({ musicid: id, str_musicid: id, musickey: key, qm_keyst: key, qqmusic_key: key, login_type: wx ? "2" : "1", [wx ? "wxuin" : "uin"]: id }))
    pair(s, k, val); }
async function authorize(s: UpstreamSession, f?: typeof fetch) {
    validateContributedCookie(s.source, cookieHeader(s));
    if (s.source === "kg") {
        const expected = s.jar.get("userid");
        const b = await request(s, "user/vip/detail", {}, false, f), id = str(obj(b.data).userid);
        if (b.status !== 1 || Number(b.error_code ?? 0) !== 0 || !id || id !== expected || id !== s.jar.get("userid"))
            throw Error("identity");
        s.account = id;
    }
    else if (s.source === "wy") {
        const b = await request(s, "user/account", {}, false, f), a = obj(b.account), p = obj(b.profile), id = str(a.id), profile = str(p.userId);
        if (b.code !== 200 || !id || a.anonimousUser === true || a.anonymousUser === true || (profile && profile !== id))
            throw Error("identity");
        s.account = id;
    }
    else {
        const b = await request(s, "login/check_expired", {}, false, f);
        if (b.code !== 0 || !(b.data === false || obj(b.data).expired === false))
            throw Error("identity");
        s.account = s.jar.get("musicid");
    }
    validateContributedCookie(s.source, cookieHeader(s));
    s.key = undefined;
    s.image = undefined;
    s.phone = undefined;
    s.state = "AUTHORIZED";
}
export async function pollQr(s: UpstreamSession, f?: typeof fetch) {
    if (!s.key)
        throw Error("key");
    const b = s.source === "qq" ? await request(s, "login/qrcode/qq/status", { identifier: s.key }, false, f) : await request(s, "login/qr/check", { key: s.key }, false, f), d = obj(b.data);
    if (s.source === "kg") {
        if (b.status !== 1)
            throw Error("status");
        if (d.status === 4) {
            for (const k of ["token", "userid"])
                if (valid(str(d[k])))
                    pair(s, k, str(d[k]));
            await authorize(s, f);
        }
        else
            s.state = ({ 0: "EXPIRED", 1: "WAIT_SCAN", 2: "WAIT_CONFIRM" } as Record<number, LoginState>)[d.status] || "FAILED";
    }
    else if (s.source === "wy") {
        if (b.code === 803) {
            wyCookie(s, b);
            await authorize(s, f);
        }
        else
            s.state = ({ 800: "EXPIRED", 801: "WAIT_SCAN", 802: "WAIT_CONFIRM" } as Record<number, LoginState>)[b.code] || "FAILED";
    }
    else {
        if (b.code !== 0)
            throw Error("status");
        if (d.event === 0 && d.done === true) {
            qqCredential(s, d.credential);
            await authorize(s, f);
        }
        else
            s.state = ({ 1: "WAIT_SCAN", 2: "WAIT_CONFIRM", 3: "EXPIRED", 4: "REJECTED" } as Record<number, LoginState>)[d.event] || "FAILED";
    }
}
export async function sendSms(s: UpstreamSession, phone: string, f?: typeof fetch) { const b = await request(s, s.source === "qq" ? "login/phone/authcode" : "captcha/sent", s.source === "kg" ? { mobile: phone } : s.source === "wy" ? { phone, ctcode: "86" } : { phone, country_code: "86" }, true, f), d = obj(b.data); const sent = s.source === "kg" ? b.status === 1 : s.source === "wy" ? b.code === 200 : b.code === 0 && d.event === 0; s.state = sent ? "SMS_SENT" : s.source === "qq" && d.event === 1 ? "ACTION_REQUIRED" : "FAILED"; if (sent)
    s.phone = phone; }
export async function verifySms(s: UpstreamSession, code: string, f?: typeof fetch) { if (!s.phone)
    throw Error("phone"); const b = await request(s, s.source === "qq" ? "login/phone/authorize" : "login/cellphone", s.source === "kg" ? { mobile: s.phone, code } : s.source === "wy" ? { phone: s.phone, countrycode: "86", captcha: code } : { phone: s.phone, auth_code: code }, true, f), d = obj(b.data); if (s.source === "kg" && b.status === 1) {
    for (const k of ["token", "userid", "t1", "vip_type", "vip_token"])
        if (valid(str(d[k])))
            pair(s, k, str(d[k]));
}
else if (s.source === "wy" && b.code === 200)
    wyCookie(s, b);
else if (s.source === "qq" && b.code === 0)
    qqCredential(s, b.data);
else
    throw Error("verification"); await authorize(s, f); }
