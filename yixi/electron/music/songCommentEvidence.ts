import { randomUUID } from "node:crypto";
import type { CommentAccountSession } from "./songCommentAccount";
import type { NativeCommentTarget } from "./native/commentWrites";
import type { CommentPage, CommentSource } from "../../src/types/songComments";
import { publicRequestCache } from "../requestCache/cacheManager";

type Entry = { source:CommentSource; song:string; target:NativeCommentTarget; own:boolean; liked:boolean|undefined; expires:number };
const entries = new Map<string,Entry>();
const resources = new Map<string,{id:string; expires:number}>();
const group = (source:CommentSource,song:string) => (source==="kg-lite"?"kg":source)+":"+song;
const key = (session:CommentAccountSession,song:string,root?:string,id?:string) => JSON.stringify([session.source,song,session.revision,root??"",id??""]);
const isId = (value:unknown):value is string => typeof value==="string"&&/^[1-9][0-9]{0,18}$/.test(value);
export function commentEpoch(source:CommentSource,song:string):string {
  return publicRequestCache.resourceEpoch("comment:"+group(source,song));
}
export function invalidateCommentEvidence(source:CommentSource,song:string):void {
  publicRequestCache.bumpResourceEpoch("comment:"+group(source,song),randomUUID());
  for (const [k,v] of entries) if (group(v.source,v.song)===group(source,song)) entries.delete(k);
  for(const k of resources.keys()){const [src,id]=JSON.parse(k) as [CommentSource,string];if(group(src,id)===group(source,song))resources.delete(k);}
}
export function recordCommentEvidence(session:CommentAccountSession,song:string,parent:string|undefined,parentSpecial:string|undefined,page:CommentPage,expectedEpoch:string):boolean {
  if(commentEpoch(session.source,song)!==expectedEpoch)return false;
  const expires=Date.now()+10*60_000;
  const kg=session.source==="kg"||session.source==="kg-lite";
  const root=parent?entries.get(key(session,song,undefined,parent)):undefined;
  if(parent&&(!root||root.expires<Date.now()||(kg&&root.target.specialId!==parentSpecial)))return true;
  if(!parent){const resolved=kg?(isId(page.resourceId)?page.resourceId:undefined):"";
    if(resolved!==undefined)resources.set(key(session,song),{id:resolved,expires});}
  for(const comment of page.items){
    const special=kg?(root?.target.specialId||page.resourceId||comment.specialId):undefined;
    if(kg&&(!isId(special)||(comment.specialId&&comment.specialId!==special)))continue;
    entries.set(key(session,song,parent,comment.id),{source:session.source,song,target:{songId:song,specialId:special,
      rootId:parent||comment.id,commentId:comment.id,replyUser:comment.author,replyContent:comment.content},
      own:comment.ownedByMe===true,liked:comment.likedByMe,expires});
  }
  while(entries.size>2500)entries.delete(entries.keys().next().value!);
  while(resources.size>256)resources.delete(resources.keys().next().value!);
  return true;
}
export function commentResource(session:CommentAccountSession,song:string):string|undefined {
  const value=resources.get(key(session,song));return value&&value.expires>=Date.now()?value.id:undefined;
}
export function verifiedCommentTarget(session:CommentAccountSession,song:string,root:string|undefined,id:string,own:boolean,like:boolean):NativeCommentTarget|undefined{
  const entry=entries.get(key(session,song,root===id?undefined:root,id));
  return entry&&entry.expires>=Date.now()&&(!own||entry.own)&&(!like||entry.liked!==undefined)?entry.target:undefined;
}
