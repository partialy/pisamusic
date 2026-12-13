import { createHash, randomUUID } from "node:crypto";
import { existsSync, mkdirSync, readFileSync, writeFileSync, renameSync, unlinkSync } from "node:fs";
import { dirname, join } from "node:path";
import { getAppDataPath } from "../../core/appPaths";
import type { Owner, SubmissionJournal, JournalEntry } from "./flow";

function pathFor(owner:Owner,uid:string){
  const scope=createHash("sha256").update(JSON.stringify([owner.origin,owner.id,uid])).digest("hex");
  return join(getAppDataPath("concept-vip","contributions"),scope+".json");
}
function indexPath(){
  return join(getAppDataPath("concept-vip","contributions"),"contributed-uids.json");
}
function readIndexedUids():string[]{
  const p=indexPath();
  if(!existsSync(p))return [];
  try{
    const raw=JSON.parse(readFileSync(p,"utf8")) as unknown;
    return Array.isArray(raw)?raw.filter((x):x is string=>typeof x==="string"):[];
  }catch{return [];}
}
function recordUid(uid:string){
  const current=readIndexedUids();
  if(current.includes(uid))return;
  const target=indexPath(),tmp=target+"."+randomUUID()+".tmp";
  mkdirSync(dirname(target),{recursive:true});
  try{writeFileSync(tmp,JSON.stringify([...current,uid]),{mode:0o600,flag:"wx"});renameSync(tmp,target);}
  finally{if(existsSync(tmp))unlinkSync(tmp);}
}
function valid(value:unknown):value is JournalEntry {
  if(!value||typeof value!=="object")return false;
  const v=value as JournalEntry;
  return typeof v.id==="string"&&/^[a-f0-9-]{36}$/.test(v.id)&&
    typeof v.localRevision==="string"&&v.localRevision.length>0&&v.localRevision.length<=128&&
    typeof v.consentVersion==="string"&&v.consentVersion.length>0&&v.consentVersion.length<=256&&
    (v.update===undefined||(!!v.update&&typeof v.update.credentialId==="string"&&/^[a-zA-Z0-9_-]{1,64}$/.test(v.update.credentialId)&&Number.isSafeInteger(v.update.revision)&&v.update.revision>0))&&
    (v.pendingSync===undefined||validPending(v.pendingSync));
}
function validPending(p:NonNullable<JournalEntry["pendingSync"]>){return !!p&&typeof p.key==="string"&&/^[a-f0-9-]{36}$/.test(p.key)&&typeof p.credentialId==="string"&&/^[a-zA-Z0-9_-]{1,64}$/.test(p.credentialId)&&Number.isSafeInteger(p.expectedRevision)&&p.expectedRevision>0&&typeof p.localRevision==="string"&&p.localRevision.length>0&&p.localRevision.length<=128&&typeof p.cookieHash==="string"&&/^[a-f0-9]{64}$/.test(p.cookieHash)&&(p.blocked===undefined||typeof p.blocked==="boolean");}
/** Only an opaque idempotency key and version metadata are stored, never credentials. */
export const contributionJournal:SubmissionJournal={
  hasAnyContribution(uid){
    return readIndexedUids().includes(uid);
  },
  read(owner,uid){
    const path=pathFor(owner,uid);
    if(!existsSync(path))return undefined;
    try{const entry:unknown=JSON.parse(readFileSync(path,"utf8"));if(valid(entry)){try{recordUid(uid);}catch{}return entry;}}catch{}
    throw Error("本地投稿记录无法读取，请先到萤火计划核对");
  },
  replace(owner,uid,expected,entry){
    if(this.read(owner,uid)?.id!==expected)return false;
    const target=pathFor(owner,uid),tmp=target+"."+randomUUID()+".tmp";
    mkdirSync(dirname(target),{recursive:true});
    try{writeFileSync(tmp,JSON.stringify(entry),{mode:0o600,flag:"wx"});renameSync(tmp,target);try{recordUid(uid);}catch{}return true;}
    finally{if(existsSync(tmp))unlinkSync(tmp);}
  }
};
