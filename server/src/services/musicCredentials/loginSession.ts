import { createHash, randomUUID } from "node:crypto";
import { getAppDb } from "../../db/appDb";
import { readAppConfig, type BootstrapConfig } from "../../db/configStore";
import type { GatewaySignConfig } from "../gatewaySigner";
import { CredentialAdminError, saveAdminLoginCredential } from "./adminService";
import { LoginUpstreamError, createQr, pollQr, sendSms, verifySms, cookieHeader, type UpstreamSession, type LoginSource } from "./loginUpstream";
import { loginSources, readLoginSettings, writeLoginSettings, validateLoginSettings, type LoginSettings } from "../../db/system/musicCredentialLoginSettingsStore";
/** 网关签名只发送至现有系统音源端点的同源 HTTPS 服务。 */
export function resolveLoginGatewaySign(base: URL, bootstrap: Pick<BootstrapConfig, "endpoints" | "musicSources" | "gatewaySign">): GatewaySignConfig | undefined {
    if (base.protocol !== "https:") return undefined;
    const candidates = [bootstrap.endpoints.kgBaseUrl, bootstrap.endpoints.wyBaseUrl,
        bootstrap.endpoints.msBaseUrl, bootstrap.endpoints.proxyBaseUrl,
        ...Object.values(bootstrap.musicSources?.sources ?? {}).map(s => s.serviceBaseUrl)];
    const trusted = candidates.some(value => {
        try { return !!value && new URL(value).origin === base.origin; } catch { return false; }
    });
    if (!trusted) return undefined;
    const signing = bootstrap.gatewaySign;
    if (!signing?.secret || !signing.as) throw bad("系统音源网关签名未配置", 503);
    return signing;
}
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
function clear(s: Session) { s.jar.clear(); s.key = undefined; s.image = undefined; s.phone = undefined; s.lastCode = undefined; s.candidates = undefined; s.account = undefined; }
function cleanup() { const now = Date.now(); for (const [id, s] of sessions)
    if (s.expiresAt <= now && !s.busy) {
        clear(s);
        sessions.delete(id);
    } for (const [k, t] of smsLimits)
    if (t <= now)
        smsLimits.delete(k); }
const timer = setInterval(cleanup, 30000);
timer.unref();
function dto(s: Session) {
    return {
        sessionId: s.id,
        source: s.source,
        method: s.method,
        state: s.state,
        expiresAt: s.expiresAt,
        qrImage: s.state === "WAIT_SCAN" || s.state === "WAIT_CONFIRM" ? s.image : undefined,
        candidates: s.state === "SELECT_ACCOUNT" ? s.candidates : undefined,
        accountHint: s.account || undefined,
        savedId: s.savedId,
    };
}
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
function upstreamFailure(s: Session, error?: unknown) { clear(s); s.state = "FAILED"; throw bad(error instanceof LoginUpstreamError ? error.message : "音源登录请求失败，请重新登录", 502); }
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
    const base = new URL(settings.baseUrl);
    const signing = base.protocol === "https:" ? resolveLoginGatewaySign(base, (await readAppConfig()).bootstrap) : undefined;
    const s: Session = { id: randomUUID(), owner, source: source as LoginSource, method, base, signing, jar: new Map(), state: "READY", expiresAt: Date.now() + (method === "qr" ? 180000 : 300000), busy: false, lastPoll: 0, attempts: 0 };
    sessions.set(s.id, s);
    try {
        if (method === "qr")
            await locked(s, async () => { await createQr(s); ensureActive(s); });
        return dto(s);
    }
    catch (error) {
        clear(s);
        sessions.delete(s.id);
        throw bad(error instanceof LoginUpstreamError ? error.message : "二维码获取失败，请检查音源登录服务响应格式", 502);
    }
}
export async function getLogin(owner: string, id: string) {
    const s = get(owner, id);
    if (s.method === "qr" && ["WAIT_SCAN", "WAIT_CONFIRM"].includes(s.state) && !s.busy && Date.now() - s.lastPoll >= 1800) {
        await locked(s, async () => { s.lastPoll = Date.now(); try {
            await pollQr(s);
            ensureActive(s);
        }
        catch (error) {
            upstreamFailure(s, error);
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
    catch (error) {
        upstreamFailure(s, error);
    } if (s.state !== "SMS_SENT")
        clear(s); return dto(s); });
}
export async function confirmLoginSms(owner: string, id: string, body: unknown) {
    const s = get(owner, id);
    const input = (body && typeof body === "object" ? body : {}) as { code?: unknown; selectedUserid?: unknown };
    const rawCode = input.code;
    const rawSelected = typeof input.selectedUserid === "string" ? input.selectedUserid.trim() : "";
    if (s.method !== "sms" || (s.state !== "SMS_SENT" && s.state !== "SELECT_ACCOUNT"))
        throw bad("当前会话不支持短信验证");
    const selecting = s.state === "SELECT_ACCOUNT";
    if (selecting) {
        if (!rawSelected || !s.candidates?.some(c => c.userid === rawSelected)) {
            throw bad("请选择有效的候选账号");
        }
    }
    const effectiveCode = typeof rawCode === "string" && rawCode.trim() ? rawCode.trim() : (selecting ? s.lastCode : "");
    if (!effectiveCode || !/^\d{4,8}$/.test(effectiveCode))
        throw bad("请输入有效验证码");
    if (s.attempts >= 5)
        throw bad("验证码尝试次数过多", 429);
    const selectedUserid = selecting ? rawSelected : undefined;
    return locked(s, async () => {
        const previous = new Map(s.jar);
        const prevState = s.state;
        try {
            await verifySms(s, effectiveCode, undefined, selectedUserid);
            ensureActive(s);
            if (s.state === "SELECT_ACCOUNT") {
                return dto(s);
            }
            if (s.state !== "AUTHORIZED") {
                s.attempts++;
            }
        }
        catch {
            s.attempts++;
            if (s.attempts >= 5) {
                clear(s);
                s.state = "FAILED";
            }
            else {
                s.jar = previous;
                s.account = undefined;
                s.state = prevState === "SELECT_ACCOUNT" ? "SELECT_ACCOUNT" : "SMS_SENT";
            }
            throw bad("验证码登录未完成，请检查验证码或改用扫码", 400);
        }
        return dto(s);
    });
}
export async function commitLogin(owner: string, id: string, body: unknown) {
    const s = get(owner, id);
    if (s.state === "SAVED" && s.savedId)
        return { id: s.savedId };
    return locked(s, async () => {
        ensureActive(s);
        if (s.state !== "AUTHORIZED" || !s.account) throw bad("请先完成登录授权");
        const saved = await saveAdminLoginCredential(s.source, cookieHeader(s), s.account, body);
        s.savedId = saved.id;
        clear(s);
        s.state = "SAVED";
        return saved;
    });
}
export function cancelLogin(owner: string, id: string) { const s = get(owner, id); if (s.busy && s.state === "AUTHORIZED")
    throw bad("保存操作进行中", 409); sessions.delete(id); if (!s.busy)
    clear(s); return { canceled: true }; }
