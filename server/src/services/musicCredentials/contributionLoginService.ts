import { DEFAULT_CONSENT_TEXT, DEFAULT_CONSENT_VERSION, fireflyPublicConfig } from "../../db/system/fireflyActivitySettingsStore";
import { randomUUID, createHash } from "node:crypto";
import { getAppDb } from "../../db/appDb";
import { readAppConfig } from "../../db/configStore";
import type { PublicUser } from "../../db/userStore";
import {
  contributionLoginSources, readGlobalContributionLoginMode, readLoginSettings, supportsServerContribution,
  supportsClientContribution, type GlobalContributionLoginMode, type LoginSettings,
} from "../../db/system/musicCredentialLoginSettingsStore";
import { CredentialContributeError, contributeUserCredential, readUserCredentialSubmission } from "./contributeService";
import { createQr, pollQr, sendSms, verifySms, cookieHeader, LoginUpstreamError, type LoginSource, type UpstreamSession } from "./loginUpstream";
import { resolveLoginGatewaySign } from "./loginSession";

export const CONTRIBUTION_CONSENT_VERSION = DEFAULT_CONSENT_VERSION;
export const CONTRIBUTION_CONSENT_TEXT = DEFAULT_CONSENT_TEXT;
type Result = Awaited<ReturnType<typeof contributeUserCredential>>;
type Session = UpstreamSession & {
  id: string; userId: string; consentVersion: string; method: "qr" | "sms"; expiresAt: number; busy: boolean;
  lastPoll: number; attempts: number; updateId?: string; result?: Result; submitting: boolean; error?: string;
};
type Deps = {
  settings: (source: LoginSource) => Promise<LoginSettings>;
  signing: (base: URL) => Promise<UpstreamSession["signing"]>;
  submit: (user: PublicUser, input: unknown, consentVersion: string) => Promise<Result>;
  activity?: () => Promise<{consentVersion:string;consentText:string;rulesText?:string}>;
  globalMode?: () => Promise<GlobalContributionLoginMode>;
};
const defaults: Deps = {
  settings: source => readLoginSettings(getAppDb(), source),
  signing: async base => base.protocol === "https:" ? resolveLoginGatewaySign(base, (await readAppConfig()).bootstrap) : undefined,
  activity: () => fireflyPublicConfig(getAppDb()),
  submit: (user,input,consentVersion) => contributeUserCredential(user,input,{ consentVersion, channel:"server_login" }),
  globalMode: async () => (await readGlobalContributionLoginMode(getAppDb())).loginMode,
};
const fail = (message: string, status = 400) => new CredentialContributeError(message, status);
const digest = (s: string) => createHash("sha256").update(s).digest("hex");
const terminal = new Set(["SAVED","FAILED","EXPIRED","REJECTED","ACTION_REQUIRED"]);
const clear = (s: Session) => { s.jar.clear(); s.key = undefined; s.image = undefined; s.phone = undefined; s.lastCode = undefined; s.candidates = undefined; s.account = undefined; };
const dto = (s: Session) => ({
  sessionId: s.id, source: s.source, method: s.method,
  state: s.submitting ? "VALIDATING" : s.state === "SAVED" ? "COMPLETED" : s.state,
  expiresAt: s.expiresAt, qrImage: ["WAIT_SCAN","WAIT_CONFIRM"].includes(s.state) && !s.submitting ? s.image : undefined,
  candidates: s.state === "SELECT_ACCOUNT" ? s.candidates : undefined,
  smsCandidates: s.state === "SELECT_ACCOUNT" ? s.candidates : undefined,
  result: s.result, reason: s.error,
});
export class ContributionLoginSessions {
  private sessions = new Map<string, Session>();
  private rates = new Map<string, number>();
  constructor(private readonly deps: Deps = defaults) {}
  cleanup(now = Date.now()) {
    for (const [id,s] of this.sessions) if (!s.busy && s.expiresAt <= now) { clear(s); this.sessions.delete(id); }
    for (const [key, until] of this.rates) if (until <= now) this.rates.delete(key);
  }
  private async activity() { return this.deps.activity ? this.deps.activity() : {consentVersion:CONTRIBUTION_CONSENT_VERSION,consentText:CONTRIBUTION_CONSENT_TEXT,rulesText:CONTRIBUTION_CONSENT_TEXT}; }
  private async resolveGlobalMode(): Promise<GlobalContributionLoginMode> {
    return this.deps.globalMode ? this.deps.globalMode() : "server_login";
  }
  async capabilities() {
    const loginMode = await this.resolveGlobalMode();
    const sources = await Promise.all(contributionLoginSources.map(async source => {
      const c = await this.deps.settings(source);
      const qr = supportsServerContribution(c, loginMode);
      const sms = qr && c.sms;
      const clientLogin = supportsClientContribution(loginMode, source);
      const loginModes = [...(clientLogin ? ["client_login" as const] : []), ...(qr ? ["server_login" as const] : [])];
      const clientMethods = clientLogin ? ["qr" as const, "sms" as const] : [];
      const remoteMethods = [...(qr ? ["qr" as const] : []), ...(sms ? ["sms" as const] : [])];
      return {
        source, qr, sms, clientLogin, loginModes, clientMethods, remoteMethods,
        defaultLoginMode: loginModes[0] ?? null,
      };
    }));
    return { loginMode, sources, ...await this.activity() };
  }
  private find(userId: string,id: string) {
    this.cleanup(); const s = this.sessions.get(id);
    if (!s || s.userId !== userId) throw fail("登录会话不存在或已过期",404);
    return s;
  }
  private assertActive(s: Session) {
    if (this.sessions.get(s.id) !== s || s.expiresAt <= Date.now()) throw fail("登录会话已过期",410);
  }
  private async available(s: Session) {
    const [c, loginMode] = await Promise.all([this.deps.settings(s.source), this.resolveGlobalMode()]);
    this.assertActive(s);
    if (!supportsServerContribution(c, loginMode) || c.baseUrl !== s.base.href || (s.method === "sms" && !c.sms)) {
      clear(s); s.state = "FAILED"; s.error = "该音源投稿已关闭或配置已更新，请重新获取";
      throw fail(s.error,503);
    }
  }
  private rate(key: string, duration: number) {
    if (this.rates.size >= 16384 || this.rates.has(key)) throw fail("操作太频繁，请稍后重试",429);
    this.rates.set(key, Date.now()+duration);
  }
  private async locked(s: Session, action: () => Promise<void>) {
    if (s.busy) return dto(s);
    s.busy = true;
    try { await action(); }
    finally { s.busy = false; if (this.sessions.get(s.id) !== s) clear(s); }
    return dto(s);
  }
  private safeFailure(s: Session, error: unknown) {
    if (error instanceof CredentialContributeError) {
      s.error = error.message;
    } else if (error instanceof LoginUpstreamError) {
      s.error = error.message;
    } else { s.error = "音源授权或投稿校验失败，请重新授权"; }
    clear(s); s.state = "FAILED";
  }
  async start(user: PublicUser, input: unknown) {
    this.cleanup();
    const b = input as Record<string,unknown> | null;
    const source = b?.source, method = b?.method, updateId = b?.updateCredentialId;
    if ((source !== "kg" && source !== "wy" && source !== "qq" && source !== "kg-lite") || (method !== "qr" && method !== "sms")) throw fail("登录方式无效");
    const consent = await this.activity();
    if (b?.consentVersion !== consent.consentVersion || b?.consentAccepted !== true) throw fail("请阅读并同意最新授权说明");
    if (updateId !== undefined && (typeof updateId !== "string" || !/^[a-zA-Z0-9_-]{1,64}$/.test(updateId))) throw fail("投稿编号无效");
    // 公共接口只接收白名单字段，绝不使用客户端提供的凭据、端点或账号标识。
    if (Object.keys(b!).some(k => !["source","method","consentVersion","consentAccepted","updateCredentialId"].includes(k))) throw fail("请求包含不支持的参数");
    const [c, loginMode] = await Promise.all([this.deps.settings(source), this.resolveGlobalMode()]);
    if (!supportsServerContribution(c, loginMode) || (method === "sms" && !c.sms)) throw fail("该音源投稿暂未开放",503);
        const base = new URL(c.baseUrl);
    let signing: UpstreamSession["signing"];
    try { signing = await this.deps.signing(base); } catch { throw fail("登录服务签名配置无效",503); }
    this.cleanup();
    const owned = [...this.sessions.values()].filter(s => s.userId === user.id);
    const previous = owned.find(s => s.source === source && !terminal.has(s.state));
    if (previous?.submitting) throw fail("投稿正在校验，请稍后查看结果",409);
    if (this.sessions.size >= 256 || owned.length >= 12) throw fail("登录会话过多，请稍后重试",429);
    this.rate("qr:"+digest(user.id+":"+source), 5000);
    if (previous) { this.sessions.delete(previous.id); if (!previous.busy) clear(previous); }
    const s: Session = { id:randomUUID(), userId:user.id, consentVersion:consent.consentVersion, source, method, base, signing, jar:new Map(), state:"READY",
      expiresAt:Date.now()+(method==="qr"?180000:300000), busy:false, lastPoll:0, attempts:0, submitting:false,
      updateId:typeof updateId==="string"?updateId:undefined };
    this.sessions.set(s.id,s);
    if (method === "qr") await this.locked(s,async()=>{
      try { await createQr(s); this.assertActive(s); } catch(error) { this.safeFailure(s,error); }
    });
    return dto(s);
  }
  private async submit(s: Session, user: PublicUser) {
    this.assertActive(s); await this.available(s);
    this.assertActive(s); s.submitting = true;
    try {
      // 唯一可信输入来自服务端独立授权会话。复用原有事务、会员校验及幂等。
      s.result = await this.deps.submit(user,{source:s.source,cookie:cookieHeader(s),idempotencyKey:s.id,updateCredentialId:s.updateId},s.consentVersion);
      s.state = "SAVED";
    } catch(error) { this.safeFailure(s,error); }
    finally { clear(s); s.submitting = false; s.expiresAt = Date.now()+180000; }
  }
  async poll(user: PublicUser,id: string) {
    const s = this.find(user.id,id);
    if (s.submitting || terminal.has(s.state)) return dto(s);
    if (s.busy || Date.now()-s.lastPoll<1800) return dto(s);
    return this.locked(s,async()=>{
      try {
        await this.available(s); s.lastPoll = Date.now();
        if (s.method === "qr" && ["WAIT_SCAN","WAIT_CONFIRM"].includes(s.state)) await pollQr(s);
        this.assertActive(s);
        if (s.state==="AUTHORIZED") await this.submit(s,user);
        else if (terminal.has(s.state)) clear(s);
      } catch(error) { this.safeFailure(s,error); }
    });
  }
  async sms(user: PublicUser,id: string,phone: unknown) {
    const s = this.find(user.id,id);
    if (s.method!=="sms" || s.state!=="READY" || typeof phone!=="string" || !/^1\d{10}$/.test(phone)) throw fail("请输入有效手机号");
    if (s.busy) throw fail("操作进行中",409);
    return this.locked(s,async()=>{
      await this.available(s);
      this.rate("phone:"+digest(s.source+":"+phone),60000);
      this.rate("sms:"+digest(s.source+":"+user.id),60000);
      try { await sendSms(s,phone); this.assertActive(s); if (terminal.has(s.state)) clear(s); }
      catch(error) { this.safeFailure(s,error); }
    });
  }
  async verify(user: PublicUser, id: string, code: unknown, rawSelectedUserid?: unknown) {
    const s = this.find(user.id, id);
    if (s.method !== "sms" || (s.state !== "SMS_SENT" && s.state !== "SELECT_ACCOUNT")) {
      throw fail("当前会话不支持短信验证");
    }
    const selecting = s.state === "SELECT_ACCOUNT";
    const selectedUserid = typeof rawSelectedUserid === "string" ? rawSelectedUserid.trim() : "";
    if (selecting) {
      if (!selectedUserid || !s.candidates?.some(c => c.userid === selectedUserid)) {
        throw fail("请选择有效的候选账号");
      }
    }
    const effectiveCode = typeof code === "string" && code.trim() ? code.trim() : (selecting ? s.lastCode : "");
    if (!effectiveCode || !/^\d{4,8}$/.test(effectiveCode)) throw fail("请输入有效验证码");
    if (s.busy) throw fail("操作进行中", 409);
    if (s.attempts >= 5) throw fail("验证次数过多", 429);
    return this.locked(s, async () => {
      await this.available(s);
      const snapshot = new Map(s.jar);
      const prevState = s.state;
      try {
        await verifySms(s, effectiveCode, undefined, selecting ? selectedUserid : undefined);
        this.assertActive(s);
        if (s.state === "SELECT_ACCOUNT") {
          s.error = undefined;
          return;
        }
        if (s.state !== "AUTHORIZED") {
          s.attempts++;
        }
      }
      catch (error) {
        s.attempts++;
        if (s.attempts >= 5 || this.sessions.get(s.id) !== s) this.safeFailure(s, error);
        else {
          s.jar = snapshot;
          s.state = prevState === "SELECT_ACCOUNT" ? "SELECT_ACCOUNT" : "SMS_SENT";
          s.error = "验证码登录未完成，请检查验证码";
        }
        return;
      }
      s.error = undefined;
      if (s.state === "AUTHORIZED") await this.submit(s, user);
    });
  }
  cancel(userId: string,id: string) {
    const s = this.find(userId,id);
    if (s.submitting || s.state==="SAVED") return dto(s);
    this.sessions.delete(id); if (!s.busy) clear(s);
    return { canceled:true };
  }
}
export const contributionLogin = new ContributionLoginSessions();
const timer = setInterval(()=>contributionLogin.cleanup(),30000); timer.unref();
export async function recoverContributionLogin(user:PublicUser,id:string) {
  try { return await contributionLogin.poll(user,id); }
  catch(error) {
    if (!(error instanceof CredentialContributeError) || error.status!==404) throw error;
    const result=await readUserCredentialSubmission(user.id,id);
    return {sessionId:id,source:result.source,state:"COMPLETED",result,expiresAt:0};
  }
}
