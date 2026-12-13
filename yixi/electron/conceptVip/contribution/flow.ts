import { randomUUID } from "node:crypto";
import type { ConceptVipAccount } from "../account/store";
import { buildCookie } from "../account/cookie";
import { readSyncState, type SyncState } from "./syncState";
import { canSync, captureRenewal, makePending, pendingBody, validateReceipt, type PendingSync, type RenewalCapture, type RenewalResult, SyncRejected } from "./renewal";

export type Owner = { id:string; generation:number; origin:string };
export type ConsentView = { id:string; userid:string; consentText:string; expiresAt:number; updating?:boolean };
export type SubmissionView = { decision:string; credentialId?:string; submissionId?:string; revision?:number; enabled:boolean };
export type UpdateTarget={credentialId:string;revision:number};
export type JournalEntry={id:string;localRevision:string;consentVersion:string;update?:UpdateTarget;pendingSync?:PendingSync};
export interface SubmissionJournal {
  read(owner:Owner,uid:string):JournalEntry|undefined;
  replace(owner:Owner,uid:string,expected:string|undefined,entry:JournalEntry):boolean;
  hasAnyContribution?(uid:string):boolean;
}
export class MissingSubmission extends Error {}
const scope=(o:Owner,uid:string)=>JSON.stringify([o.origin,o.id,uid]);
function memoryJournal():SubmissionJournal{
  const entries=new Map<string,JournalEntry>();
  return {
    hasAnyContribution:(uid)=>[...entries.keys()].some(k=>JSON.parse(k)[2]===uid),
    read:(o,u)=>entries.get(scope(o,u)),
    replace(o,u,expected,entry){
      const k=scope(o,u);if(entries.get(k)?.id!==expected)return false;entries.set(k,entry);return true;
    },
  };
}
type Capability = {sources?:{source:string;clientLogin?:boolean}[];consentVersion?:string;consentText?:string};
type Request = (owner:Owner,path:string,method:"GET"|"POST"|"PUT",body?:unknown)=>Promise<unknown>;
export type SyncStateView=SyncState & {revokeTicket?:string;enableTicket?:string;pendingSync?:boolean;pendingConflict?:boolean};
export type RenewalContext={capture:RenewalCapture;old:ConceptVipAccount};
export type AutoRenewalPreflight =
  | { status: "not_contributed" }
  | { status: "unverifiable"; reason: string }
  | { status: "server_owned"; credentialId: string; revision: number }
  | { status: "blocked_pending" }
  | { status: "ready"; context: RenewalContext };
type RevokeAttempt={owner:Owner;uid:string;journalId:string;credentialId:string;revision:number;expiresAt:number;forEnable?:boolean;consentVersion?:string;consentText?:string;busy:boolean};
type Attempt = {owner:Owner;userid:string;revision:string;version:string;view:ConsentView;previousId?:string;update?:UpdateTarget;busy:boolean};
const same = (a:Owner,b:Owner)=>a.id===b.id&&a.generation===b.generation&&a.origin===b.origin;
const record = (v:unknown)=>v&&typeof v==="object"&&!Array.isArray(v)?v as Record<string,unknown>:{};
function capability(raw:unknown) {
  const c=raw as Capability;
  if(!c||!Array.isArray(c.sources)||!c.sources.some(s=>s.source==="kg-lite"&&s.clientLogin===true))throw Error("客户端投稿暂未开放");
  if(typeof c.consentVersion!=="string"||!c.consentVersion.trim()||c.consentVersion.length>256||typeof c.consentText!=="string"||!c.consentText.trim())throw Error("授权说明不可用");
  return {version:c.consentVersion,text:c.consentText};
}
function view(raw:unknown):SubmissionView{
  const v=record(raw);
  if(typeof v.decision!=="string"||!["approved","pending","rejected","expired","no_vip"].includes(v.decision))throw Error("投稿结果未确认");
  const id=(s:unknown)=>typeof s==="string"&&/^[a-zA-Z0-9_-]{1,64}$/.test(s)?s:undefined;
  return {decision:v.decision,credentialId:id(v.credentialId),submissionId:id(v.submissionId),
    revision:typeof v.revision==="number"&&Number.isSafeInteger(v.revision)&&v.revision>0?v.revision:undefined,enabled:v.enabled===true};
}
export class ContributionFlow{
  private attempts=new Map<string,Attempt>();
  private revocations=new Map<string,RevokeAttempt>();
  private owner:()=>Owner;
  private account:(uid:string)=>ConceptVipAccount;
  private request:Request;
  private clock:()=>number;
  private journal:SubmissionJournal;
  constructor(owner:()=>Owner,account:(uid:string)=>ConceptVipAccount,request:Request,clock=Date.now,journal=memoryJournal()){
    this.owner=owner;this.account=account;this.request=request;this.clock=clock;this.journal=journal;
  }
  private checked(a:Attempt){
    if(!same(a.owner,this.owner())||this.clock()>=a.view.expiresAt)throw Error("授权会话已失效，请重新确认");
    const account=this.account(a.userid);
    if(account.credentialRevision!==a.revision||!account.dfid)throw Error("本地账号已变更，请重新确认");
    return account;
  }
  private async lookup(owner:Owner,id:string):Promise<SubmissionView|null>{
    if(!/^[a-f0-9-]{36}$/.test(id))throw Error("本地投稿编号无效");
    try{return view(await this.request(owner,"/submissions/"+id,"GET"));}
    catch(e){if(e instanceof MissingSubmission)return null;throw e;}
  }
  async status(uid:string):Promise<SubmissionView|null>{
    const o=this.owner();this.account(uid);
    const previous=this.journal.read(o,uid);
    if(!previous)return null;
    return (await this.lookup(o,previous.id))??{decision:"unknown",enabled:false};
  }
  async syncState(uid:string):Promise<SyncStateView|null>{
    const o=this.owner();this.account(uid);
    const previous=this.journal.read(o,uid);
    if(!previous)return null;
    const prior=await this.lookup(o,previous.id);
    const credentialId=prior?.decision==="approved"?prior.credentialId:previous.update?.credentialId;
    if(!credentialId)return null;
    const state=readSyncState(await this.request(o,"/"+credentialId+"/sync-state","GET"),credentialId);
    if(!same(o,this.owner())||this.journal.read(o,uid)?.id!==previous.id)throw Error("账号或投稿状态已变更");
    const now=this.clock();
    for(const [id,r] of this.revocations)if(!r.busy&&r.expiresAt<=now)this.revocations.delete(id);
    if(previous.pendingSync&&!canSync(state)&&!previous.pendingSync.blocked){
      const latest=this.journal.read(o,uid);
      if(latest?.id===previous.id&&latest.pendingSync?.key===previous.pendingSync.key)this.journal.replace(o,uid,previous.id,{...latest,pendingSync:{...latest.pendingSync,blocked:true}});
    }
    if(state.refreshOwner!=="client"||state.loginMode!=="client_login"){
      let enableTicket:string|undefined;
      if(state.enabled&&state.loginMode==="client_login"&&!state.autoSync&&state.refreshOwner==="server"){
        if(this.revocations.size>=20)throw Error("授权会话过多，请稍后重试");
        enableTicket=randomUUID();
        this.revocations.set(enableTicket,{owner:o,uid,journalId:previous.id,credentialId,revision:state.revision,expiresAt:now+300000,forEnable:true,busy:false});
      }
      return {...state,enableTicket,pendingSync:!!previous.pendingSync,pendingConflict:!!previous.pendingSync};
    }
    if(this.revocations.size>=20)throw Error("授权会话过多，请稍后重试");
    const revokeTicket=randomUUID();
    this.revocations.set(revokeTicket,{owner:o,uid,journalId:previous.id,credentialId,revision:state.revision,expiresAt:now+300000,busy:false});
    return {...state,revokeTicket,pendingSync:!!previous.pendingSync,pendingConflict:!!previous.pendingSync&&(!canSync(state)||previous.pendingSync.blocked===true)};
  }
  cancelRevoke(id:string){const r=this.revocations.get(id);if(r&&!r.busy)this.revocations.delete(id);}
  async prepareEnableSync(ticket:string):Promise<ConsentView>{
    const r=this.revocations.get(ticket);
    if(!r||!r.forEnable||r.busy||r.expiresAt<=this.clock()||!same(r.owner,this.owner()))throw Error("同步授权会话已失效");
    r.busy=true;
    try{
      const c=capability(await this.request(r.owner,"/login/capabilities","GET"));
      if(!same(r.owner,this.owner())||this.journal.read(r.owner,r.uid)?.id!==r.journalId)throw Error("账号或投稿状态已变更");
      r.consentVersion=c.version;
      r.consentText=c.text;
      return {id:ticket,userid:r.uid,consentText:c.text,expiresAt:r.expiresAt,updating:false};
    }finally{r.busy=false;}
  }
  async enableSync(ticket:string,accepted:boolean):Promise<SyncState>{
    const r=this.revocations.get(ticket);
    if(!r||!r.forEnable||accepted!==true||r.busy||r.expiresAt<=this.clock())throw Error("同步授权会话已失效");
    if(!r.consentVersion)throw Error("请先阅读并确认授权说明");
    if(!same(r.owner,this.owner())||this.journal.read(r.owner,r.uid)?.id!==r.journalId)throw Error("账号或投稿状态已变更");
    r.busy=true;
    try{
      const state=readSyncState(await this.request(r.owner,"/"+r.credentialId+"/sync-consent","PUT",{
        expectedRevision:r.revision,enabled:true,consentVersion:r.consentVersion,consentAccepted:true,
      }),r.credentialId);
      if(!state.autoSync||state.refreshOwner!=="client")throw Error("开启本机自动同步未确认，请重新查询");
      this.revocations.delete(ticket);
      return state;
    }finally{r.busy=false;}
  }
  async revokeSync(id:string,accepted:boolean):Promise<SyncState>{
    const r=this.revocations.get(id);
    if(!r||r.forEnable||accepted!==true||r.busy||r.expiresAt<=this.clock())throw Error("撤销授权会话已失效");
    if(!same(r.owner,this.owner())||this.journal.read(r.owner,r.uid)?.id!==r.journalId)throw Error("账号或投稿状态已变更");
    r.busy=true;
    try{
      const state=readSyncState(await this.request(r.owner,"/"+r.credentialId+"/sync-consent","PUT",{expectedRevision:r.revision,enabled:false}),r.credentialId);
      if(state.autoSync||state.refreshOwner!=="server")throw Error("撤销结果未确认，请重新查询");
      const previous=this.journal.read(r.owner,r.uid);
      if(previous?.id===r.journalId&&previous.pendingSync)this.journal.replace(r.owner,r.uid,r.journalId,{...previous,pendingSync:{...previous.pendingSync,blocked:true}});
      this.revocations.delete(id);return state;
    }finally{r.busy=false;}
  }
  async beginRenewal(uid:string,ticket:string):Promise<RenewalContext>{
    const r=this.revocations.get(ticket);
    if(!r||r.uid!==uid||r.busy||r.expiresAt<=this.clock()||!same(r.owner,this.owner()))throw Error("同步授权会话已失效");
    r.busy=true;
    try{
      const previous=this.journal.read(r.owner,uid);
      if(previous?.id!==r.journalId||previous.pendingSync)throw Error("请先处理上一笔同步");
      const old=this.account(uid);
      const state=readSyncState(await this.request(r.owner,"/"+r.credentialId+"/sync-state","GET"),r.credentialId);
      if(state.revision!==r.revision||!same(r.owner,this.owner())||this.journal.read(r.owner,uid)?.id!==r.journalId||
        this.account(uid).credentialRevision!==old.credentialRevision)throw Error("账号或授权状态已变更");
      const capture=captureRenewal(r.owner,old,r.journalId,state,this.clock());
      if(!capture)throw Error("客户端同步未获授权");
      this.revocations.delete(ticket);
      return {capture,old};
    }finally{r.busy=false;}
  }
  async finishRenewal(context:RenewalContext,committedRevision:string):Promise<RenewalResult>{
    const c=context.capture;
    try{
      if(!same(c.owner,this.owner()))return "skipped";
      const current=this.account(c.uid);
      if(current.credentialRevision!==committedRevision)return "skipped";
      const pending=makePending(c,this.owner(),context.old,current,this.clock());
      if(!pending)return "unchanged";
      const previous=this.journal.read(c.owner,c.uid);
      if(previous?.id!==c.journalId||previous.pendingSync)return "conflict";
      if(!this.journal.replace(c.owner,c.uid,c.journalId,{...previous,pendingSync:pending}))return "conflict";
      return await this.sendPending(c.owner,c.uid,c.journalId,pending);
    }catch{return "unconfirmed";}
  }
  private blockPending(o:Owner,uid:string,journalId:string,p:PendingSync):RenewalResult{
    const current=this.journal.read(o,uid);
    if(current?.id===journalId&&current.pendingSync?.key===p.key)this.journal.replace(o,uid,journalId,{...current,pendingSync:{...p,blocked:true}});
    return "conflict";
  }
  private async sendPending(o:Owner,uid:string,journalId:string,p:PendingSync):Promise<RenewalResult>{
    if(p.blocked)return "conflict";
    if(!same(o,this.owner()))return "skipped";
    try{
      const state=readSyncState(await this.request(o,"/"+p.credentialId+"/sync-state","GET"),p.credentialId);
      if(!canSync(state)||state.revision<p.expectedRevision||state.revision>p.expectedRevision+1)return this.blockPending(o,uid,journalId,p);
      const previous=this.journal.read(o,uid);
      if(!same(o,this.owner())||previous?.id!==journalId||previous.pendingSync?.key!==p.key||previous.pendingSync.blocked)return "conflict";
      const current=this.account(uid);
      if(current.credentialRevision!==p.localRevision)return this.blockPending(o,uid,journalId,p);
      const body=pendingBody(p,current);
      validateReceipt(await this.request(o,"/"+p.credentialId+"/sync","POST",body),p);
      const latest=this.journal.read(o,uid);
      if(latest?.id===journalId&&latest.pendingSync?.key===p.key&&!latest.pendingSync.blocked){
        const {pendingSync:_,...next}=latest;this.journal.replace(o,uid,journalId,next);
      }
      return "synced";
    }catch(e){return e instanceof SyncRejected?this.blockPending(o,uid,journalId,p):"unconfirmed";}
  }
  async retryRenewal(ticket:string):Promise<RenewalResult>{
    const r=this.revocations.get(ticket);
    if(!r||r.busy||r.expiresAt<=this.clock()||!same(r.owner,this.owner()))throw Error("同步授权会话已失效");
    r.busy=true;
    try{
      const previous=this.journal.read(r.owner,r.uid);
      if(previous?.id!==r.journalId||!previous.pendingSync||previous.pendingSync.credentialId!==r.credentialId)return "conflict";
      return await this.sendPending(r.owner,r.uid,r.journalId,previous.pendingSync);
    }finally{r.busy=false;this.revocations.delete(ticket);}
  }
  async retryPendingSyncIfAny(uid:string):Promise<RenewalResult|undefined>{
    let o:Owner;
    try{o=this.owner();}catch{return undefined;}
    let previous:JournalEntry|undefined;
    try{previous=this.journal.read(o,uid);}catch{return undefined;}
    const pending=previous?.pendingSync;
    if(!previous||!pending)return undefined;
    if(pending.blocked)return "conflict";
    return await this.sendPending(o,uid,previous.id,pending);
  }
  async beginAutoRenewal(uid:string):Promise<AutoRenewalPreflight>{
    if(this.journal.hasAnyContribution&&!this.journal.hasAnyContribution(uid))return {status:"not_contributed"};
    let o:Owner;
    try{o=this.owner();}catch(e){return {status:"unverifiable",reason:e instanceof Error?e.message:"未登录 Pisa Music"};}
    let previous:JournalEntry|undefined;
    try{previous=this.journal.read(o,uid);}catch(e){return {status:"unverifiable",reason:e instanceof Error?e.message:"无法读取本地投稿记录"};}
    if(!previous){
      return this.journal.hasAnyContribution
        ? {status:"unverifiable",reason:"当前 Pisa 账号未关联此投稿，保守避让"}
        : {status:"not_contributed"};
    }
    if(previous.pendingSync){
      if(previous.pendingSync.blocked)return {status:"blocked_pending"};
      const retried=await this.sendPending(o,uid,previous.id,previous.pendingSync);
      if(retried!=="synced")return {status:"blocked_pending"};
    }
    let prior:SubmissionView|null;
    try{prior=await this.lookup(o,previous.id);}
    catch(e){return {status:"unverifiable",reason:e instanceof Error?e.message:"无法查询投稿状态"};}
    const credentialId=prior?.decision==="approved"?prior.credentialId:previous.update?.credentialId;
    if(!credentialId)return {status:"unverifiable",reason:"未找到已审核凭据"};
    let state:SyncState;
    try{state=readSyncState(await this.request(o,"/"+credentialId+"/sync-state","GET"),credentialId);}
    catch(e){return {status:"unverifiable",reason:e instanceof Error?e.message:"无法查询同步状态"};}
    if(!canSync(state))return {status:"server_owned",credentialId,revision:state.revision};
    const old=this.account(uid);
    const capture=captureRenewal(o,old,previous.id,state,this.clock());
    if(!capture)return {status:"unverifiable",reason:"设备未绑定或同步条件未满足"};
    return {status:"ready",context:{capture,old}};
  }
  async prepare(uid:string,reauthorize=false):Promise<ConsentView>{
    const owner=this.owner(), account=this.account(uid);
    if(!account.dfid)throw Error("请先绑定设备");
    const c=capability(await this.request(owner,"/login/capabilities","GET"));
    const previous=this.journal.read(owner,uid);
    if(previous?.pendingSync&&!previous.pendingSync.blocked)throw Error("上一笔凭据同步尚未确认，请先查询或撤销同步授权");
    let id:string=randomUUID(),update:UpdateTarget|undefined;
    if(previous){
      const prior=await this.lookup(owner,previous.id);
      if(prior?.decision==="pending")throw Error("已有待审投稿，请查询状态");
      if(prior?.decision==="approved"){
        if(!reauthorize)throw Error("已有投稿，请选择重新授权");
        if(!prior.credentialId||!prior.revision)throw Error("无法确认原凭据版本");
        update={credentialId:prior.credentialId,revision:prior.revision};
      }else if(!prior){
        if(previous.localRevision!==account.credentialRevision||previous.consentVersion!==c.version)throw Error("上一笔投稿尚未确认且凭据或授权已变更，请到萤火计划核对");
        id=previous.id;update=previous.update;
      }else if(reauthorize){
        throw Error("请在萤火计划核对已有账号后重新授权");
      }
    }else if(reauthorize){throw Error("当前设备暂无关联投稿");}
    if(!same(owner,this.owner())||this.account(uid).credentialRevision!==account.credentialRevision)throw Error("账号已变更");
    for(const [key,a] of this.attempts)if(a.view.expiresAt<=this.clock()&&!a.busy)this.attempts.delete(key);
    if(this.attempts.size>=20||this.attempts.get(id)?.busy)throw Error("授权会话过多或正在提交");
    const view={id,userid:uid,consentText:c.text,expiresAt:this.clock()+300000,updating:!!update};
    this.attempts.set(view.id,{owner,userid:uid,revision:account.credentialRevision,version:c.version,view,previousId:previous?.id,update,busy:false});
    return view;
  }
  cancel(id:string){const a=this.attempts.get(id);if(a&&!a.busy)this.attempts.delete(id);}
  async submit(id:string,accepted:boolean):Promise<SubmissionView>{
    const a=this.attempts.get(id);
    if(!a||accepted!==true||a.busy)throw Error("请明确确认授权");
    a.busy=true;
    try{
      this.checked(a);
      const c=capability(await this.request(a.owner,"/login/capabilities","GET"));
      if(c.version!==a.version||c.text!==a.view.consentText)throw Error("授权说明已更新，请重新确认");
      const account=this.checked(a);
      const old=this.journal.read(a.owner,a.userid);
      if(old?.pendingSync&&!old.pendingSync.blocked)throw Error("上一笔凭据同步尚未确认");
      const entry={id,localRevision:a.revision,consentVersion:a.version,update:a.update};
      if(old?.id===id){
        if(old.localRevision!==a.revision||old.consentVersion!==a.version||old.update?.credentialId!==a.update?.credentialId||old.update?.revision!==a.update?.revision)throw Error("原投稿凭据已变更");
      }else if(old?.id!==a.previousId||!this.journal.replace(a.owner,a.userid,a.previousId,entry))throw Error("投稿状态已变更，请重新查询");
      const result=view(await this.request(a.owner,"/contribute","POST",{
        source:"kg-lite",loginMode:"client_login",submissionSource:"yixi",
        cookie:buildCookie(account),idempotencyKey:id,consentVersion:a.version,consentAccepted:true,autoSync:false,
        ...(a.update?{updateCredentialId:a.update.credentialId,expectedRevision:a.update.revision}:{})
      }));
      this.attempts.delete(id);
      return result;
    }finally{a.busy=false;}
  }
}
