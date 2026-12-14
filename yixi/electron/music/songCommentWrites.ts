import { bindKgPersonalCookie } from "./native/client";
import { app } from "electron";
import { captureCommentAccount, isCurrentCommentAccount, listLiteCommentAccounts } from "./songCommentAccount";
import { buildNativeCommentWrite, executeNativeCommentWrite, type NativeCommentTarget } from "./native/commentWrites";
import { commentResource, invalidateCommentEvidence, verifiedCommentTarget } from "./songCommentEvidence";
import { isSongCommentSource, type CommentWriteRequest, type CommentWriteResult } from "../../src/types/songComments";
import { getCachedBootstrapSync, getStartupServiceState } from "../system/systemClient";
import { canMusicSource } from "../../src/musicQuality/musicSourceRuntime";

const inFlight = new Set<string>();
const numeric=/^[1-9][0-9]{0,18}$/;
const actions=new Set(["send","reply","delete"]);
export function listCommentAccounts(){return app.isPackaged ? [] : listLiteCommentAccounts();}

/** Strict main-only entry; renderer supplies identifiers, never target data, ownership, cookies or URLs. */
export async function writePersonalComment(input: CommentWriteRequest): Promise<CommentWriteResult> {
  if(app.isPackaged)return {status:"UNSUPPORTED"};
  if(!input||!isSongCommentSource(input.source)||typeof input.songId!=="string"||!numeric.test(input.songId)||
    typeof input.accountRevision!=="string"||!/^[a-f0-9]{64}$/.test(input.accountRevision)||!actions.has(input.action)||
    (input.selectedLiteId!==undefined&&(input.source!=="kg-lite"||typeof input.selectedLiteId!=="string"||!/^[1-9][0-9]{0,29}$/.test(input.selectedLiteId)))||
    [input.rootId,input.commentId].some(v=>v!==undefined&&(typeof v!=="string"||!/^\S{1,256}$/.test(v)))||
    (input.content!==undefined&&(typeof input.content!=="string"||input.content.length>2000)))return {status:"VALIDATION_ERROR"};
  const {source,songId,action,rootId,commentId,content}=input;
  if(!canMusicSource(source,"play",getCachedBootstrapSync(),Boolean(getStartupServiceState().localMode)))return {status:"UNSUPPORTED"};
  const session=captureCommentAccount(source,input.selectedLiteId);
  if(!session)return {status:"AUTH_REQUIRED"};
  if(session.revision!==input.accountRevision||!isCurrentCommentAccount(session))return {status:"ACCOUNT_CHANGED"};
  const kg=source==="kg"||source==="kg-lite";
  let target:NativeCommentTarget|undefined;
  if(action==="send"){
    if(rootId!==undefined||commentId!==undefined)return {status:"INVALID_TARGET"};
    const specialId=commentResource(session,songId);
    if(specialId===undefined||(kg&&!numeric.test(specialId)))return {status:"INVALID_TARGET"};
    target={songId,specialId:kg?specialId:undefined};
  }else{
    if(!commentId)return {status:"INVALID_TARGET"};
    target=verifiedCommentTarget(session,songId,rootId,commentId,action==="delete");
    if(!target)return {status:action==="delete"?"PERMISSION_DENIED":"INVALID_TARGET"};
  }
  const key=[source,session.revision,songId].join("|");
  if(inFlight.has(key))return {status:"BUSY"};
  inFlight.add(key);
  try{
    let wire:ReturnType<typeof buildNativeCommentWrite>;
    try{wire=buildNativeCommentWrite(source,source==="kg"||source==="kg-lite"?await bindKgPersonalCookie(source,session.cookie):session.cookie,target,action,content);}
    catch{return {status:"VALIDATION_ERROR"};}
    if(!isCurrentCommentAccount(session))return {status:"ACCOUNT_CHANGED"};
    const result=await executeNativeCommentWrite(source,action,wire);
    if(result.status==="SUCCESS"||result.status==="UNKNOWN_OUTCOME")invalidateCommentEvidence(source,songId);
    return isCurrentCommentAccount(session)?result:{status:"ACCOUNT_CHANGED"};
  }finally{inFlight.delete(key);}
}
