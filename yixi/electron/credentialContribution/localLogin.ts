import { randomUUID } from "node:crypto";
import { createLocalKgLogin } from "./localKgLogin";
import { currentAuthAttempt, onAccountIdentityChanged } from "../account/accountIdentity";
import { SessionCookieJar, resolveProxyEndpointSnapshot, type ProxyLoginSource } from "../login/proxyLoginTransport";
import {
  pollProxyQrLogin,
  sendProxySms,
  startProxyQrLogin,
  verifyProxySms,
  type ProxySourceSession,
} from "../login/proxySourceLogin";
import { getAccountSession, requestSystemWithStatus } from "../system/systemClient";
import { getServiceDiscoverySnapshot } from "../system/serviceDiscovery";
import type { ContributionCapabilities, ContributionStart, ContributionSession } from "../../src/types/credentialContribution";

type LocalSession = {
  view: ContributionSession; input: ContributionStart; owner: string; attempt: ReturnType<typeof currentAuthAttempt>;
  login?: ReturnType<typeof createLocalKgLogin>;
  proxy?: ProxySourceSession;
  controller: AbortController; qrId?: string;
  busy: boolean; cookie?: string; lastCode?: string; expiry?:ReturnType<typeof setTimeout>;
};
const TTL = 5 * 60_000;
const root = "/api/music-credentials";
export const isLocalContributionId = (id: string) => typeof id === "string" && /^local-[a-f0-9-]{36}$/.test(id);
export function localMethodAvailable(caps: ContributionCapabilities, input: ContributionStart) {
  const c = caps.sources.find(x => x.source === input.source);
  return c?.loginModes?.includes("client_login") === true && c.clientMethods?.includes(input.method) === true;
}

export class LocalContributionEngine {
  private active?: LocalSession;
  private startRevision=0;
  constructor(private capabilities: () => Promise<ContributionCapabilities>) {
    onAccountIdentityChanged(event=>{if(event.kind==="identity"){this.startRevision++;if(this.active)this.cancel(this.active.view.sessionId);}});
  }
  private expireAt(s:LocalSession,expiresAt:number){
    if(s.expiry)clearTimeout(s.expiry);
    s.view.expiresAt=expiresAt;
    s.expiry=setTimeout(()=>{
      if(this.active!==s)return;
      this.clear(s);s.view={...s.view,state:"EXPIRED",qrUrl:undefined,candidates:undefined,reason:undefined};
    },Math.max(1,expiresAt-Date.now()));
    s.expiry.unref();
  }
  private clear(s: LocalSession) {
    if(s.expiry)clearTimeout(s.expiry);s.expiry=undefined;
    s.controller.abort();
    s.login?.cancel();
    if (s.proxy) {
      s.proxy.jar.clear();
      s.proxy.upstreamKey = undefined;
      s.proxy.qrImage = undefined;
      s.proxy.qrUrl = undefined;
      s.proxy.phone = undefined;
      s.proxy.authorized = undefined;
    }
    s.cookie=undefined; s.lastCode=undefined;
  }
  private assertOwner(s:LocalSession) {
    const a=getAccountSession();
    if(this.active!==s || s.controller.signal.aborted || !a.loggedIn || !a.token || a.user.id!==s.owner || currentAuthAttempt()!==s.attempt) {
      this.clear(s); if(this.active===s)this.active=undefined; throw Error("当前授权账号已变化");
    }
    return a;
  }
  private find(id:string): LocalSession {
    const s=this.active;
    if(!s||s.view.sessionId!==id)throw Error("授权会话已结束");
    const owner=getAccountSession();
    if(!owner.loggedIn||owner.user.id!==s.owner||currentAuthAttempt()!==s.attempt){this.clear(s);this.active=undefined;throw Error("当前授权账号已变化");}
    if(Date.now()>=s.view.expiresAt && !["COMPLETED","FAILED","ACTION_REQUIRED","EXPIRED"].includes(s.view.state)){
      this.clear(s); s.view={...s.view,state:"EXPIRED",qrUrl:undefined,candidates:undefined};
      // Expired state can be returned once without reading credentials.
    }
    return s;
  }
  private async run(s:LocalSession, job:()=>Promise<ContributionSession>) {
    if(s.busy)return {...s.view};
    s.busy=true;
    try {return await job();} finally{s.busy=false;}
  }
  async start(input:ContributionStart) {
    const owner=getAccountSession(),attempt=currentAuthAttempt(),revision=++this.startRevision;
    if(!owner.loggedIn||!owner.token)throw Error("请先登录 Pisa Music");
    const caps=await this.capabilities();
    if(revision!==this.startRevision||currentAuthAttempt()!==attempt||getAccountSession().user.id!==owner.user.id)throw Error("当前账号已变化");
    if(!localMethodAvailable(caps,input)||caps.consentVersion!==input.consentVersion||input.consentAccepted!==true)throw Error("本地授权未开放或授权说明已更新");
    if(this.active)this.clear(this.active);
    const isKugou = input.source === "kg" || input.source === "kg-lite";
    const proxyEndpoint = isKugou ? undefined : await resolveProxyEndpointSnapshot(input.source as ProxyLoginSource);
    const expiresAt = Date.now() + (input.method === "qr" ? 180_000 : TTL);
    const s: LocalSession = {
      input,
      owner: owner.user.id,
      attempt,
      login: isKugou ? createLocalKgLogin(input.source as "kg" | "kg-lite") : undefined,
      proxy: proxyEndpoint ? {
        source: input.source as ProxyLoginSource,
        method: input.method,
        endpoint: proxyEndpoint,
        jar: new SessionCookieJar(),
        state: "READY",
        attempts: 0,
        expiresAt,
      } : undefined,
      controller: new AbortController(),
      busy: false,
      view: { sessionId: "local-" + randomUUID(), source: input.source, method: input.method, loginMode: "client_login", state: "READY", expiresAt },
    };
    this.active=s;this.expireAt(s,s.view.expiresAt);
    try {
      if(input.method==="qr") {
        if (s.login) {
          const qr=await s.login.qr.start();
          this.assertOwner(s);
          s.qrId=qr.id;s.view={...s.view,state:"WAIT_SCAN",qrUrl:qr.qrUrl,expiresAt:qr.expiresAt};this.expireAt(s,qr.expiresAt);
        } else if (s.proxy) {
          await startProxyQrLogin(s.proxy, s.controller.signal);
          this.assertOwner(s);
          s.view={...s.view,state:"WAIT_SCAN",qrImage:s.proxy.qrImage,qrUrl:s.proxy.qrUrl};
        }
      }
      return {...s.view};
    } catch {this.clear(s);if(this.active===s)this.active=undefined;throw Error("本地授权初始化失败");}
  }
  private async submit(s:LocalSession) {
    this.assertOwner(s);
    s.view={...s.view,state:"VALIDATING",qrUrl:undefined,qrImage:undefined,candidates:undefined,reason:undefined,expiresAt:Date.now()+TTL};this.expireAt(s,s.view.expiresAt);
    try {
      const caps=await this.capabilities();
      this.assertOwner(s);
      if(!localMethodAvailable(caps,s.input)||caps.consentVersion!==s.input.consentVersion) {
        this.clear(s);s.view={...s.view,state:"FAILED",reason:"授权配置已变化，请重新确认"};return {...s.view};
      }
      if(!s.cookie) {
        if (s.login) {
          s.cookie=(await s.login.bind(()=>{this.assertOwner(s);},s.controller.signal)).cookie;
        } else if (s.proxy?.authorized?.cookie) {
          s.cookie = s.proxy.authorized.cookie;
        } else {
          throw Error("未获取到授权凭据");
        }
      }
      const owner=this.assertOwner(s);
      const origin=new URL(getServiceDiscoverySnapshot().apiBaseUrl);
      if(origin.username||origin.password||(origin.protocol!=="https:" && !(origin.protocol==="http:"&&["localhost","127.0.0.1","[::1]"].includes(origin.hostname))))throw Error("投稿需要安全的服务地址");
      const result=await requestSystemWithStatus<NonNullable<ContributionSession["result"]>>(root+"/contribute",{
        method:"POST",token:owner.token,recordFailure:false,signal:AbortSignal.any([s.controller.signal,AbortSignal.timeout(30000)]),maxResponseBytes:512*1024,
        body:{source:s.input.source,loginMode:"client_login",submissionSource:"yixi",clientFlow:"local_v1",cookie:s.cookie,
          consentVersion:s.input.consentVersion,consentAccepted:true,idempotencyKey:s.view.sessionId,
          ...(s.input.updateCredentialId?{updateCredentialId:s.input.updateCredentialId}:{})}
      });
      this.assertOwner(s);
      if(result.body.data&&(result.body.success||result.httpStatus===422)){
        const r=result.body.data;
        s.view={...s.view,state:"COMPLETED",result:{submissionId:r.submissionId,credentialId:r.credentialId,decision:r.decision,reason:r.reason,enabled:r.enabled}};
        this.clear(s);return {...s.view};
      }
      if(result.httpStatus>=400&&result.httpStatus<500){
        s.view={...s.view,state:"FAILED",reason:"投稿未通过，请重新确认授权配置"};
        this.clear(s);return {...s.view};
      }
      throw Error("投稿结果未确认");
    } catch {
      this.assertOwner(s);
      s.view={...s.view,state:"SUBMIT_UNCERTAIN",reason:"设备绑定或投稿结果未确认，可使用原会话重试"};
      return {...s.view};
    }
  }
  async status(id:string, retry=false) {
    const s=this.find(id);
    if(s.view.state==="SUBMIT_UNCERTAIN")return retry?this.run(s,()=>this.submit(s)):{...s.view};
    if(!["WAIT_SCAN","WAIT_CONFIRM"].includes(s.view.state))return {...s.view};
    if(s.login && !s.qrId)return {...s.view};
    return this.run(s,async()=>{
      if (s.login) {
        const q=await s.login.qr.poll(s.qrId!);this.assertOwner(s);
        if(q.state==="completed")return this.submit(s);
        if(q.state==="expired"||q.state==="cancelled"){s.view={...s.view,state:"EXPIRED",qrUrl:undefined};this.clear(s);}
        else s.view={...s.view,state:q.state==="confirming"?"WAIT_CONFIRM":"WAIT_SCAN"};
        return {...s.view};
      }
      if (s.proxy) {
        await pollProxyQrLogin(s.proxy, s.controller.signal);
        this.assertOwner(s);
        if (s.proxy.state === "AUTHORIZED") return this.submit(s);
        if (s.proxy.state === "EXPIRED" || s.proxy.state === "REJECTED" || s.proxy.state === "FAILED") {
          s.view = { ...s.view, state: s.proxy.state, qrImage: undefined, qrUrl: undefined, reason: s.proxy.reason };
          this.clear(s);
        } else {
          s.view = { ...s.view, state: s.proxy.state === "WAIT_CONFIRM" ? "WAIT_CONFIRM" : "WAIT_SCAN" };
        }
      }
      return {...s.view};
    });
  }
  async sendSms(id:string,phone:string){
    const s=this.find(id);
    if(s.view.method!=="sms"||s.view.state!=="READY")throw Error("当前会话不能发送短信");
    return this.run(s,async()=>{
      if (s.login) {
        const r=await s.login.sms.send(phone);this.assertOwner(s);
        if(r.state==="risk_control"){s.view={...s.view,state:"ACTION_REQUIRED",reason:r.message};this.clear(s);}
        else {s.view={...s.view,state:"SMS_SENT",expiresAt:Date.now()+TTL};this.expireAt(s,s.view.expiresAt);}
        return {...s.view};
      }
      if (s.proxy) {
        await sendProxySms(s.proxy, phone, s.controller.signal);
        this.assertOwner(s);
        if (s.proxy.state === "SMS_SENT") {
          s.view = { ...s.view, state: "SMS_SENT", expiresAt: Date.now() + TTL };
          this.expireAt(s, s.view.expiresAt);
        } else {
          s.view = { ...s.view, state: s.proxy.state, reason: s.proxy.reason };
          this.clear(s);
        }
      }
      return {...s.view};
    });
  }
  async verifySms(id:string,code:string,selectedUserid?:string){
    const s=this.find(id);
    if(s.view.method!=="sms"||!["SMS_SENT","SELECT_ACCOUNT"].includes(s.view.state))throw Error("当前会话不能验证短信");
    return this.run(s,async()=>{
      if (s.login) {
        if(s.view.state==="SELECT_ACCOUNT"){
          if(!s.view.candidates?.some(x=>x.userid===selectedUserid)||!s.lastCode)throw Error("请选择有效账号");
        }else{s.lastCode=code;}
        const r=await s.login.sms.verify(s.lastCode!,selectedUserid);this.assertOwner(s);
        if(r.state==="completed"){s.lastCode=undefined;return this.submit(s);}
        if(r.state==="select_account"){s.view={...s.view,state:"SELECT_ACCOUNT",candidates:r.candidates};return {...s.view};}
        s.view={...s.view,state:"ACTION_REQUIRED",reason:r.message};this.clear(s);return {...s.view};
      }
      if (s.proxy) {
        await verifyProxySms(s.proxy, code, s.controller.signal);
        this.assertOwner(s);
        if (s.proxy.state === "AUTHORIZED") return this.submit(s);
        s.view = { ...s.view, state: s.proxy.state, reason: s.proxy.reason };
      }
      return {...s.view};
    });
  }
  cancel(id:string) {
    const s=this.active;if(!s||s.view.sessionId!==id)return {canceled:false};
    this.startRevision++;this.clear(s);this.active=undefined;return {canceled:true};
  }
}
