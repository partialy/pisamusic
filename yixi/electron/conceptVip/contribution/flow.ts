import { randomUUID } from "node:crypto";
import type { ConceptVipAccount } from "../account/store";
import { buildCookie } from "../account/cookie";

export type Owner = { id:string; generation:number; origin:string };
export type ConsentView = { id:string; userid:string; consentText:string; expiresAt:number; updating?:boolean };
export type SubmissionView = { decision:string; credentialId?:string; submissionId?:string; revision?:number; enabled:boolean };
export type UpdateTarget={credentialId:string;revision:number};
export type JournalEntry={id:string;localRevision:string;consentVersion:string;update?:UpdateTarget};
export interface SubmissionJournal {
  read(owner:Owner,uid:string):JournalEntry|undefined;
  replace(owner:Owner,uid:string,expected:string|undefined,entry:JournalEntry):boolean;
}
export class MissingSubmission extends Error {}
const scope=(o:Owner,uid:string)=>JSON.stringify([o.origin,o.id,uid]);
function memoryJournal():SubmissionJournal{
  const entries=new Map<string,JournalEntry>();
  return {read:(o,u)=>entries.get(scope(o,u)),replace(o,u,expected,entry){
    const k=scope(o,u);if(entries.get(k)?.id!==expected)return false;entries.set(k,entry);return true;
  }};
}
type Capability = {sources?:{source:string;clientLogin?:boolean}[];consentVersion?:string;consentText?:string};
type Request = (owner:Owner,path:string,method:"GET"|"POST",body?:unknown)=>Promise<unknown>;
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
  async prepare(uid:string,reauthorize=false):Promise<ConsentView>{
    const owner=this.owner(), account=this.account(uid);
    if(!account.dfid)throw Error("请先绑定设备");
    const c=capability(await this.request(owner,"/login/capabilities","GET"));
    const previous=this.journal.read(owner,uid);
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
