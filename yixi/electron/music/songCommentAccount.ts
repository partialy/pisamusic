import { createHmac, randomBytes } from "node:crypto";
import { identityRevision } from "../account/accountIdentity";
import { getUserCookie, hasValidKgCredentials, hasValidWyMusicU } from "../cookie/cookieService";
import { readQqMusicSession } from "../cookie/qqWebLogin";
import { readAccounts } from "../conceptVip/account/store";
import { isPersonalKlExpired } from "../conceptVip/personalAccountService";
import { buildCookie } from "../conceptVip/account/cookie";
import type { CommentWriteSource } from "./native/commentWrites";

const revisionKey = randomBytes(32);
export interface CommentAccountChoice { id: string; nickname: string }
export interface CommentAccountSession { source: CommentWriteSource; userId: string; cookie: string; revision: string }

function revision(source: CommentWriteSource, cookie: string, accountRevision = ""): string {
  return createHmac("sha256", revisionKey)
    .update(JSON.stringify([source, identityRevision(), accountRevision, cookie])).digest("hex");
}
export function listLiteCommentAccounts(): CommentAccountChoice[] {
  return readAccounts("personal").filter(a=>!isPersonalKlExpired(a.userid)).map(a=>({id:a.userid,nickname:a.nickname}));
}

/** Private to main. Do not expose CommentAccountSession or Cookie to preload/renderer. */
export function captureCommentAccount(source: CommentWriteSource, selectedLiteId?: string): CommentAccountSession | null {
  if (source === "kg-lite") {
    const accounts = readAccounts("personal").filter(a=>!isPersonalKlExpired(a.userid));
    const account = selectedLiteId === undefined
      ? (accounts.length===1 ? accounts[0] : undefined)
      : accounts.find(a=>a.userid===selectedLiteId);
    if(!account)return null;
    const cookie=buildCookie(account);
    return {source,userId:account.userid,cookie,revision:revision(source,cookie,account.credentialRevision)};
  }
  if (source === "qq") {
    const s=readQqMusicSession();
    return s ? {source,userId:s.userId,cookie:s.cookie,revision:revision(source,s.cookie)} : null;
  }
  if (source !== "kg" && source !== "wy") return null;
  const cookie=getUserCookie(source);
  if(!cookie||(source==="kg"?!hasValidKgCredentials(cookie):!hasValidWyMusicU(cookie)))return null;
  const uid=cookie.split(";").map(s=>s.trim()).find(s=>/^userid=/i.test(s))?.slice(7)??"";
  return {source,userId:/^[1-9][0-9]{0,29}$/.test(uid)?uid:"",cookie,revision:revision(source,cookie)};
}
export function isCurrentCommentAccount(session: CommentAccountSession): boolean {
  const latest = captureCommentAccount(session.source,session.source==="kg-lite"?session.userId:undefined);
  return latest!==null && latest.revision===session.revision && latest.userId===session.userId && latest.cookie===session.cookie;
}
