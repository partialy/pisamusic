import { randomUUID, createHash } from "node:crypto";
import type { ConceptVipAccount } from "../account/store";
import { buildCookie } from "../account/cookie";
import type { Owner } from "./flow";
import { readSyncState, type SyncState } from "./syncState";

export type RenewalCapture={owner:Owner;uid:string;journalId:string;credentialId:string;revision:number;localRevision:string;dfid:string;oldHash:string;expiresAt:number};
export type PendingSync={key:string;credentialId:string;expectedRevision:number;localRevision:string;cookieHash:string;blocked?:boolean};
export type RenewalResult="synced"|"unchanged"|"skipped"|"unconfirmed"|"conflict";
export class SyncRejected extends Error {}
const hash=(value:string)=>createHash("sha256").update(value,"utf8").digest("hex");
const same=(a:Owner,b:Owner)=>a.id===b.id&&a.generation===b.generation&&a.origin===b.origin;
export function canSync(s:SyncState){return s.enabled&&s.autoSync&&s.refreshOwner==="client"&&s.loginMode==="client_login";}
export function captureRenewal(owner:Owner,a:ConceptVipAccount,journalId:string,state:SyncState,now:number):RenewalCapture|null{
  if(!a.dfid||!canSync(state))return null;
  return {owner,uid:a.userid,journalId,credentialId:state.credentialId,revision:state.revision,
    localRevision:a.credentialRevision,dfid:a.dfid,oldHash:hash(buildCookie(a)),expiresAt:now+300000};
}
export function makePending(c:RenewalCapture,owner:Owner,old:ConceptVipAccount,renewed:ConceptVipAccount,now:number):PendingSync|null{
  if(!same(c.owner,owner)||now>=c.expiresAt||old.userid!==c.uid||renewed.userid!==c.uid||old.credentialRevision!==c.localRevision||
    renewed.credentialRevision===c.localRevision||old.dfid!==c.dfid||renewed.dfid!==c.dfid||hash(buildCookie(old))!==c.oldHash)return null;
  const cookieHash=hash(buildCookie(renewed));
  if(cookieHash===c.oldHash)return null;
  return {key:randomUUID(),credentialId:c.credentialId,expectedRevision:c.revision,localRevision:renewed.credentialRevision,cookieHash};
}
export function pendingBody(p:PendingSync,a:ConceptVipAccount){
  if(a.credentialRevision!==p.localRevision||!a.dfid)throw Error("本地凭据已变更，停止重试");
  const cookie=buildCookie(a);
  if(hash(cookie)!==p.cookieHash)throw Error("本地凭据已变更，停止重试");
  return {expectedRevision:p.expectedRevision,idempotencyKey:p.key,cookie};
}
export function validateReceipt(raw:unknown,p:PendingSync){
  const state=readSyncState(raw,p.credentialId),r=raw as Record<string,unknown>;
  if(r.appliedRevision!==p.expectedRevision+1||typeof r.replayed!=="boolean"||state.revision<Number(r.appliedRevision))throw Error("同步回执未确认");
  return state;
}
