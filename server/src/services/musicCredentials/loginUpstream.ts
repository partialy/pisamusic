import { randomUUID } from "node:crypto";
import { validateContributedCookie } from "./fingerprint";
import { qqExpired, serializeQqCredential } from "./qqCredential";
import { parseCookie } from "./cookie";
import { signGatewayUrl, type GatewaySignConfig } from "../gatewaySigner";
export class LoginUpstreamError extends Error {
    constructor(public readonly stage: string, public readonly reason: string, public readonly httpStatus?: number) {
        super("音源登录服务 " + stage + "：" + reason + (httpStatus ? "（HTTP " + httpStatus + "）" : ""));
    }
}
export type LoginSource = "kg" | "wy" | "qq" | "kg-lite";
export type LoginState = "READY" | "WAIT_SCAN" | "WAIT_CONFIRM" | "SMS_SENT" | "SELECT_ACCOUNT" | "ACTION_REQUIRED" | "AUTHORIZED" | "EXPIRED" | "REJECTED" | "FAILED" | "SAVED";
export type SmsAccountCandidate = { userid: string; nickname: string };
export type UpstreamSession = {
    source: LoginSource;
    base: URL;
    signing?: GatewaySignConfig;
    jar: Map<string, string>;
    key?: string;
    image?: string;
    phone?: string;
    lastCode?: string;
    candidates?: SmsAccountCandidate[];
    account?: string;
    state: LoginState;
};
type LoginTransportSession = Pick<UpstreamSession, "base" | "signing" | "jar"> & { source: LoginSource | "kg-lite" };
type CookieJar = Pick<UpstreamSession, "jar">;
type CookieUpdates = Map<string, string | null>;
const COOKIE_NAME = /^[!#$%&'*+.^_\x60|~0-9A-Za-z-]+$/;
const INVALID_COOKIE_VALUE = /[;\x00-\x20\x7f-\uffff]/;
const COOKIE_ATTRIBUTES = new Set(["domain", "path", "expires", "max-age", "samesite", "priority", "secure", "httponly", "partitioned"]);
const KUGOU_AUTH_FIELDS = ["token", "userid", "t1", "vip_type", "vip_token"] as const;
const obj = (v: unknown): Record<string, any> => v && typeof v === "object" && !Array.isArray(v) ? v as Record<string, any> : {};
const str = (v: unknown) => typeof v === "string" ? v : typeof v === "number" && Number.isSafeInteger(v) ? String(v) : "";
const valid = (v: string) => !!v && v !== "undefined" && v !== "null";
export const cookieHeader = (s: CookieJar) => Array.from(s.jar, ([k, v]) => k + "=" + v).join("; ");

function cookiePair(raw: string) {
    const at = raw.indexOf("=");
    if (at < 1) return;
    const name = raw.slice(0, at).trim(), value = raw.slice(at + 1).trim();
    if (COOKIE_NAME.test(name) && !INVALID_COOKIE_VALUE.test(value)) return { name, value };
}

function readSetCookies(lines: readonly string[], updates: CookieUpdates, keepEmpty = true) {
    const now = Date.now();
    for (const line of lines) {
        const [first, ...attrs] = line.split(";");
        const pair = cookiePair(first);
        if (!pair) continue;
        const maxAge = attrs.find(a => /^\s*max-age=/i.test(a))?.replace(/^\s*max-age=/i, "").trim();
        const expires = attrs.find(a => /^\s*expires=/i.test(a))?.replace(/^\s*expires=/i, "");
        const expired = maxAge && /^-?\d+$/.test(maxAge)
            ? Number(maxAge) <= 0
            : expires !== undefined && Date.parse(expires) <= now;
        updates.set(pair.name, expired || (!keepEmpty && !pair.value) ? null : pair.value);
    }
}

function applyCookieUpdates(s: CookieJar, updates: CookieUpdates) {
    for (const [name, value] of updates) {
        if (value === null) s.jar.delete(name);
        else s.jar.set(name, value);
    }
}

export function captureSetCookies(s: CookieJar, lines: readonly string[], keepEmpty = true) {
    const updates: CookieUpdates = new Map();
    readSetCookies(lines, updates, keepEmpty);
    applyCookieUpdates(s, updates);
}

export function mergeKugouResponseCookies(s: CookieJar, body: unknown, lines: readonly string[], includeAuthFields: boolean) {
    const root = obj(body), data = obj(root.data);
    const updates: CookieUpdates = new Map();
    if (includeAuthFields) {
        for (const name of KUGOU_AUTH_FIELDS) {
            const raw = data[name] ?? root[name];
            const value = str(raw);
            if ((valid(value) || (name === "vip_token" && raw === "")) && !INVALID_COOKIE_VALUE.test(value)) {
                updates.set(name, value);
            }
        }
    }
    // JSON 中显式的请求 Cookie 可补充字段，响应头对同名值及过期删除优先。
    for (const field of [root.cookie, data.cookie]) {
        if (typeof field !== "string") continue;
        for (const part of field.split(";")) {
            const pair = cookiePair(part);
            if (pair && !COOKIE_ATTRIBUTES.has(pair.name.toLowerCase())) updates.set(pair.name, pair.value);
        }
    }
    readSetCookies(lines, updates);
    applyCookieUpdates(s, updates);
    return updates;
}

export function mergeKugouLoginCookies(s: CookieJar, body: unknown, setCookies: readonly string[] = []) {
    return mergeKugouResponseCookies(s, body, setCookies, true);
}
const KUGOU_UID_RE = /^[1-9]\d{0,29}$/;
export function parseKugouSmsCandidates(data: unknown): SmsAccountCandidate[] {
    const d = obj(data);
    const rawList = Array.isArray(d.userid_list) ? d.userid_list
        : Array.isArray(d.list) ? d.list
        : Array.isArray(d.accounts) ? d.accounts
        : Array.isArray(d.users) ? d.users
        : [];
    const seen = new Set<string>();
    const result: SmsAccountCandidate[] = [];
    for (const item of rawList) {
        let userid = "";
        let nickname = "";
        if (typeof item === "string" || (typeof item === "number" && Number.isSafeInteger(item))) {
            userid = String(item).trim();
        } else if (item && typeof item === "object") {
            const rec = item as Record<string, unknown>;
            userid = str(rec.userid ?? rec.uid ?? rec.id).trim();
            nickname = str(rec.nickname ?? rec.username ?? rec.name).trim();
        }
        if (!KUGOU_UID_RE.test(userid) || seen.has(userid)) continue;
        seen.add(userid);
        result.push({ userid, nickname: nickname || userid });
    }
    return result;
}

export async function fetchLoginResponse(s: LoginTransportSession, path: string, params: Record<string, string>, post: boolean, fetcher: typeof fetch = fetch) {
    const url = new URL(path, s.base);
    const headers: Record<string, string> = {
        "Cache-Control": "no-store, no-cache, max-age=0",
        Pragma: "no-cache",
        Accept: "application/json",
        "X-ApiCache-Bypass": "1",
    };
    // 非 QQ 源保留时间戳与每请求唯一 UUID nonce 防缓存；QQ 统一由 X-ApiCache-Bypass: 1 控制缓存绕过。
    if (s.source !== "qq") {
        url.searchParams.set("timestamp", Date.now().toString());
        url.searchParams.set("pisa_login_nonce", randomUUID());
    }
    if (s.jar.size) {
        const credentialHeader = s.signing && s.source === "qq" && path === "login/check_expired" ? "X-Music-Credential" : "Cookie";
        headers[credentialHeader] = cookieHeader(s);
    }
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
    if (signed) Object.assign(headers, signed.headers);
    try {
        return await fetcher(signed?.url ?? url.href, { method, headers, body, redirect: s.source === "kg-lite" ? "manual" : "error", signal: AbortSignal.timeout(15000) });
    } catch (error) {
        throw new LoginUpstreamError(path, error instanceof Error && error.name === "TimeoutError" ? "请求超时" : "网络请求失败或异常跳转");
    }
}
async function request(s: UpstreamSession, path: string, params: Record<string, string> = {}, post = false, fetcher: typeof fetch = fetch) {
    const res = await fetchLoginResponse(s, path, params, post, fetcher);
    if (!res.ok) {
        await res.body?.cancel();
        throw new LoginUpstreamError(path, res.status === 401 || res.status === 403 ? "上游拒绝访问，请检查网关签名或权限" : "上游请求失败", res.status);
    }
    const setCookies = res.headers.getSetCookie();
    if (s.source !== "kg" && s.source !== "kg-lite") {
        // WY 仅在终态（803 或短信 200）合并真实凭据；非终态先清理潜在的旧 MUSIC_U，避免旧 Jar 兜底。
        const beforeMusicU = s.jar.get("MUSIC_U");
        captureSetCookies(s, setCookies, false);
        if (s.source === "wy" && path === "login/qr/check" && Number(res.status) === 200) {
            // 暂存后由 body.code 判断是否保留；在 JSON 解析后处理
            if (beforeMusicU === undefined && s.jar.has("MUSIC_U")) {
                // keep for now, validated below
            }
        }
    }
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
    let body;
    try { body = obj(JSON.parse(Buffer.concat(chunks).toString("utf8"))); }
    catch { throw new LoginUpstreamError(path, "响应不是有效 JSON，请检查 API 地址"); }
    if (s.source === "kg-lite") {
        const data = obj(body.data);
        const terminal = Number(body.error_code ?? 0) === 0 &&
            (path === "login/cellphone" && Number(body.status) === 1 ||
             path === "login/qr/check" && Number(data.status ?? body.status) === 4 &&
             (data.status === undefined || body.status === undefined || Number(body.status) === 1));
        // Never authorize from a token left in a previous (non-terminal) response.
        if (terminal) {
            const fresh = { jar: new Map<string, string>() };
            mergeKugouLoginCookies(fresh, body, setCookies);
            validateContributedCookie("kg-lite", cookieHeader(fresh));
            const uid = str(data.userid ?? body.userid);
            if (uid && uid !== fresh.jar.get("userid")) throw Error("identity");
            mergeKugouLoginCookies(s, body, setCookies);
            if (fresh.jar.get("userid") !== s.jar.get("userid")) throw Error("identity");
            validateContributedCookie("kg-lite", cookieHeader(s));
        } else {
            mergeKugouResponseCookies(s, body, setCookies, false);
        }
        if (Buffer.byteLength(cookieHeader(s)) > 16384) throw Error("cookie limit");
    } else if (s.source === "kg") {
        const terminal = Number(body.status) === 1 && Number(body.error_code ?? 0) === 0 &&
            (path === "login/cellphone" || (path === "login/qr/check" && Number(obj(body.data).status) === 4));
        mergeKugouResponseCookies(s, body, setCookies, terminal);
    } else if (s.source === "wy" && path === "login/qr/check" && Number(body.code) !== 803) {
        // 非 803 终态绝不保留任何 MUSIC_U，防止后续误用。
        s.jar.delete("MUSIC_U");
    }
    return body;
}
function image(v: unknown) { const t = str(v); if (!/^data:image\/(png|jpeg|gif);base64,[A-Za-z0-9+/=]+$/.test(t) || t.length > 350000)
    throw Error("invalid QR"); return t; }
export async function createQr(s: UpstreamSession, f?: typeof fetch) {
    if (s.source === "kg-lite") {
        const b = await request(s, "login/qr/key", {}, false, f);
        s.key = str(obj(b.data).qrcode ?? b.qrcode ?? b.key);
        if (!s.key || s.key.length > 2048) throw Error("key");
        const c = await request(s, "login/qr/create", { key: s.key, qrimg: "true" }, false, f);
        s.image = image(obj(c.data).base64 ?? c.qrbase64);
    } else if (s.source === "qq") {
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
function wyCookie(s: UpstreamSession, b: Record<string, any>) {
    if (typeof b.cookie === "string") {
        for (const part of b.cookie.split(";")) {
            const at = part.indexOf("=");
            if (at < 1)
                continue;
            const k = part.slice(0, at).trim();
            const value = part.slice(at + 1).trim();
            if (/^(MUSIC_[A-Za-z0-9_]+|__csrf|NMTID|WNMCID|WEVNSM|os|appver)$/.test(k) && !s.jar.has(k) && value && !INVALID_COOKIE_VALUE.test(value))
                s.jar.set(k, value);
        }
    }
    if (!valid(s.jar.get("MUSIC_U") ?? "")) {
        throw Error("missing MUSIC_U");
    }
}
export function qqCredential(s: UpstreamSession, value: unknown) {
    const cookie = serializeQqCredential(value);
    s.jar = new Map(parseCookie(cookie).map(({ name, value: field }) => [name, field]));
}
async function authorize(s: UpstreamSession, f?: typeof fetch) {
    validateContributedCookie(s.source, cookieHeader(s));
    if (s.source === "kg-lite") {
        // The terminal response has already proven a fresh, internally consistent authorization.
        // Confirm the identity on the independent KL endpoint, not the KG endpoint.
        const expected = s.jar.get("userid");
        const b = await request(s, "user/vip/detail", {}, false, f);
        const id = str(obj(b.data).userid);
        if (Number(b.status) !== 1 || Number(b.error_code ?? 0) !== 0 || !id || id !== expected || id !== s.jar.get("userid")) throw Error("identity");
        s.account = id;
    } else if (s.source === "kg") {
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
        if (qqExpired(200, b) !== false)
            throw Error("identity");
        s.account = s.jar.get("musicid");
    }
    validateContributedCookie(s.source, cookieHeader(s));
    s.key = undefined;
    s.image = undefined;
    s.phone = undefined;
    s.lastCode = undefined;
    s.candidates = undefined;
    s.state = "AUTHORIZED";
}
export async function pollQr(s: UpstreamSession, f?: typeof fetch) {
    if (!s.key)
        throw Error("key");
    const b = s.source === "qq" ? await request(s, "login/qrcode/qq/status", { identifier: s.key }, false, f) : await request(s, "login/qr/check", { key: s.key }, false, f), d = obj(b.data);
    if (s.source === "kg-lite") {
        const nested = d.status, outer = b.status;
        if (Number(b.error_code ?? 0) !== 0 ||
            (nested !== undefined && outer !== undefined && Number(outer) !== 1)) throw Error("status");
        const status = Number(nested ?? outer);
        if (status === 4) await authorize(s, f);
        else s.state = ({ 0: "EXPIRED", 1: "WAIT_SCAN", 2: "WAIT_CONFIRM" } as Record<number, LoginState>)[status] || "FAILED";
    } else if (s.source === "kg") {
        if (Number(b.status) !== 1 || Number(b.error_code ?? 0) !== 0)
            throw Error("status");
        if (Number(d.status) === 4) {
            const uid = str(d.userid ?? b.userid);
            if (uid && uid !== s.jar.get("userid")) throw Error("identity");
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
export async function sendSms(s: UpstreamSession, phone: string, f?: typeof fetch) { const b = await request(s, s.source === "qq" ? "login/phone/authcode" : "captcha/sent", (s.source === "kg" || s.source === "kg-lite") ? { mobile: phone } : s.source === "wy" ? { phone, ctcode: "86" } : { phone, country_code: "86" }, true, f), d = obj(b.data); const sent = (s.source === "kg" || s.source === "kg-lite") ? Number(b.status) === 1 && Number(b.error_code ?? 0) === 0 : s.source === "wy" ? b.code === 200 : b.code === 0 && d.event === 0; s.state = sent ? "SMS_SENT" : s.source === "qq" && d.event === 1 ? "ACTION_REQUIRED" : "FAILED"; if (sent)
    s.phone = phone; }
export async function verifySms(s: UpstreamSession, code: string, f?: typeof fetch, selectedUserid?: string) {
    if (!s.phone)
        throw Error("phone");
    const isKugou = s.source === "kg" || s.source === "kg-lite";
    const params: Record<string, string> = isKugou
        ? { mobile: s.phone, code, ...(selectedUserid ? { userid: selectedUserid } : {}) }
        : s.source === "wy"
        ? { phone: s.phone, countrycode: "86", captcha: code }
        : { phone: s.phone, auth_code: code };
    const b = await request(s, s.source === "qq" ? "login/phone/authorize" : "login/cellphone", params, true, f);
    if (isKugou && !selectedUserid && Number(b.error_code) === 34175) {
        const candidates = parseKugouSmsCandidates(b.data);
        if (!candidates.length) throw Error("verification");
        s.candidates = candidates;
        s.lastCode = code;
        s.state = "SELECT_ACCOUNT";
        return;
    }
    if (isKugou && Number(b.status) === 1 && Number(b.error_code ?? 0) === 0) {
        const uid = str(obj(b.data).userid ?? b.userid);
        if (uid && uid !== s.jar.get("userid")) throw Error("identity");
        if (selectedUserid && uid && uid !== selectedUserid) throw Error("identity");
    }
    else if (s.source === "wy" && b.code === 200)
        wyCookie(s, b);
    else if (s.source === "qq" && b.code === 0)
        qqCredential(s, b.data);
    else
        throw Error("verification");
    await authorize(s, f);
}
