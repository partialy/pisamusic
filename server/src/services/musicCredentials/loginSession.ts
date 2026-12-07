import { createHash, randomUUID } from "node:crypto";
import { getAppDb } from "../../db/appDb";
import { MusicCredentialStore } from "../../db/musicCredentialStore";
import { CredentialAdminError } from "./adminService";
import { resolveCredentialFingerprint } from "./fingerprint";
import { createQr, pollQr, sendSms, verifySms, cookieHeader, type UpstreamSession, type LoginSource } from "./loginUpstream";
import { loginSources, readLoginSettings, writeLoginSettings, validateLoginSettings, type LoginSettings } from "../../db/system/musicCredentialLoginSettingsStore";
export async function loginCapabilities() {
    return Promise.all(loginSources.map(async source => {
        const settings = await readLoginSettings(getAppDb(), source);
        return { source, qr: !!settings.baseUrl, sms: !!settings.baseUrl && settings.sms };
    }));
}
function requireSource(source: unknown): LoginSource {
    if (source !== "kg" && source !== "wy" && source !== "qq") throw bad("音源无效");
    return source;
}
export async function getLoginConfig(source: unknown) {
    return readLoginSettings(getAppDb(), requireSource(source));
}
export async function saveLoginConfig(source: unknown, body: unknown) {
    const platform = requireSource(source);
    // 校验错误返回中文提示，数据库错误交由统一错误处理。
    let validated: LoginSettings;
    try { validated = validateLoginSettings(body); }
    catch (error) { throw bad(error instanceof Error ? error.message : "登录服务配置无效"); }
    return writeLoginSettings(getAppDb(), platform, validated);
}
type Session = UpstreamSession & {
    id: string;
    owner: string;
    method: "qr" | "sms";
    expiresAt: number;
    busy: boolean;
    lastPoll: number;
    attempts: number;
    savedId?: string;
};
const sessions = new Map<string, Session>(), smsLimits = new Map<string, number>();
const bad = (msg: string, status = 400) => new CredentialAdminError(msg, status);
const hash = (v: string) => createHash("sha256").update(v).digest("hex");
export const loginOwner = (username: string, authorization: string) => hash(username + "\0" + authorization);
function clear(s: Session) { s.jar.clear(); s.key = undefined; s.image = undefined; s.phone = undefined; s.account = undefined; }
function cleanup() { const now = Date.now(); for (const [id, s] of sessions)
    if (s.expiresAt <= now && !s.busy) {
        clear(s);
        sessions.delete(id);
    } for (const [k, t] of smsLimits)
    if (t <= now)
        smsLimits.delete(k); }
const timer = setInterval(cleanup, 30000);
timer.unref();
function dto(s: Session) { return { sessionId: s.id, source: s.source, method: s.method, state: s.state, expiresAt: s.expiresAt, qrImage: s.state === "WAIT_SCAN" || s.state === "WAIT_CONFIRM" ? s.image : undefined, accountHint: s.account ? "****" + s.account.slice(-4) : undefined, savedId: s.savedId }; }
function get(owner: string, id: string) { cleanup(); const s = sessions.get(id); if (!s || s.owner !== owner)
    throw bad("登录会话不存在或已过期", 404); if (s.expiresAt <= Date.now())
    throw bad("登录会话已过期", 410); return s; }
async function locked<T>(s: Session, action: () => Promise<T>) { if (s.busy)
    throw bad("操作进行中，请稍后重试", 409); s.busy = true; try {
    return await action();
}
finally {
    s.busy = false;
    if (s.expiresAt <= Date.now() || sessions.get(s.id) !== s) {
        clear(s);
        sessions.delete(s.id);
    }
} }
function ensureActive(s: Session) { if (s.expiresAt <= Date.now() || sessions.get(s.id) !== s)
    throw bad("登录会话已过期", 410); }
function upstreamFailure(s: Session) { clear(s); s.state = "FAILED"; throw bad("音源登录请求失败，请重新登录", 502); }
export async function startLogin(owner: string, body: unknown, readSettings: (source: LoginSource) => Promise<LoginSettings> = source => readLoginSettings(getAppDb(), source)) {
    cleanup();
    const input = body as {
        source?: unknown;
        method?: unknown;
    } | null, source = input?.source, method = input?.method;
    if ((source !== "kg" && source !== "wy" && source !== "qq") || (method !== "qr" && method !== "sms"))
        throw bad("登录方式无效");
    const settings = await readSettings(source);
    if (!settings.baseUrl || (method === "sms" && !settings.sms))
        throw bad("该登录方式尚未配置或启用", 503);
    if (sessions.size >= 64 || [...sessions.values()].filter(s => s.owner === owner).length >= 6)
        throw bad("登录会话过多，请先关闭其他会话", 429);
    const s: Session = { id: randomUUID(), owner, source: source as LoginSource, method, base: new URL(settings.baseUrl), jar: new Map(), state: "READY", expiresAt: Date.now() + (method === "qr" ? 180000 : 300000), busy: false, lastPoll: 0, attempts: 0 };
    sessions.set(s.id, s);
    try {
        if (method === "qr")
            await locked(s, async () => { await createQr(s); ensureActive(s); });
        return dto(s);
    }
    catch {
        clear(s);
        sessions.delete(s.id);
        throw bad("二维码获取失败，请检查音源登录服务", 502);
    }
}
export async function getLogin(owner: string, id: string) {
    const s = get(owner, id);
    if (s.method === "qr" && ["WAIT_SCAN", "WAIT_CONFIRM"].includes(s.state) && !s.busy && Date.now() - s.lastPoll >= 1800) {
        await locked(s, async () => { s.lastPoll = Date.now(); try {
            await pollQr(s);
            ensureActive(s);
        }
        catch {
            upstreamFailure(s);
        } if (["FAILED", "EXPIRED", "REJECTED"].includes(s.state))
            clear(s); });
    }
    return dto(s);
}
export async function requestLoginSms(owner: string, id: string, body: unknown) {
    const s = get(owner, id), phone = (body as {
        phone?: unknown;
    } | null)?.phone;
    if (s.method !== "sms" || s.state !== "READY" || typeof phone !== "string" || !/^1\d{10}$/.test(phone))
        throw bad("请输入有效手机号并重新创建短信会话");
    const key = hash(s.source + ":" + phone), ownerKey = hash(s.source + ":" + owner);
    if (smsLimits.size >= 4096 || smsLimits.has(key) || smsLimits.has(ownerKey))
        throw bad("验证码发送过于频繁", 429);
    return locked(s, async () => { smsLimits.set(key, Date.now() + 60000); smsLimits.set(ownerKey, Date.now() + 60000); try {
        await sendSms(s, phone);
        ensureActive(s);
    }
    catch {
        upstreamFailure(s);
    } if (s.state !== "SMS_SENT")
        clear(s); return dto(s); });
}
export async function confirmLoginSms(owner: string, id: string, body: unknown) {
    const s = get(owner, id), code = (body as {
        code?: unknown;
    } | null)?.code;
    if (s.method !== "sms" || s.state !== "SMS_SENT" || typeof code !== "string" || !/^\d{4,8}$/.test(code))
        throw bad("请输入有效验证码");
    if (s.attempts >= 5)
        throw bad("验证码尝试次数过多", 429);
    return locked(s, async () => { s.attempts++; const previous = new Map(s.jar); try {
        await verifySms(s, code);
        ensureActive(s);
    }
    catch {
        if (s.attempts >= 5) {
            clear(s);
            s.state = "FAILED";
        }
        else {
            s.jar = previous;
            s.account = undefined;
            s.state = "SMS_SENT";
        }
        throw bad("验证码登录未完成，请检查验证码或改用扫码", 400);
    } return dto(s); });
}
export async function commitLogin(owner: string, id: string, body: unknown) {
    const s = get(owner, id);
    if (s.state === "SAVED" && s.savedId)
        return { id: s.savedId };
    const input = body as {
        name?: unknown;
        priority?: unknown;
    } | null, name = input?.name, priority = input?.priority ?? 0;
    if (s.state !== "AUTHORIZED" || !s.account || typeof name !== "string" || !name.trim() || [...name.trim()].length > 128 || typeof priority !== "number" || !Number.isInteger(priority) || priority < 0 || priority > 100000)
        throw bad("请完成授权并填写有效名称与优先级");
    return locked(s, async () => {
        ensureActive(s);
        const cookie = cookieHeader(s), fingerprint = resolveCredentialFingerprint(s.source, cookie, s.account);
        if (!fingerprint)
            throw bad("账号识别失败");
        const store = new MusicCredentialStore(getAppDb());
        try {
            s.savedId = await store.create({ source: s.source, name: name.trim(), priority, cookie, accountFingerprint: fingerprint, rejectDuplicate: true, enabled: false });
        }
        catch (error) {
            if (error instanceof Error && error.message === "LOGIN_DUPLICATE")
                throw bad("该账号已存在，请勿重复添加", 409);
            throw error;
        }
        clear(s);
        s.state = "SAVED";
        return { id: s.savedId };
    });
}
export function cancelLogin(owner: string, id: string) { const s = get(owner, id); if (s.busy && s.state === "AUTHORIZED")
    throw bad("保存操作进行中", 409); sessions.delete(id); if (!s.busy)
    clear(s); return { canceled: true }; }
