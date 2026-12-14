import { KG_PROFILE, KL_PROFILE, md5, wyWeapi } from "./protocol";

export type CommentWriteAction = "send" | "reply" | "delete";
export type CommentWriteSource = "kg" | "kg-lite" | "wy" | "qq";
export interface NativeCommentTarget {
  songId: string;
  specialId?: string;
  resourceName?: string;
  rootId?: string;
  commentId?: string;
  replyUser?: string;
  replyContent?: string;
}
export interface NativeCommentResult { status: string; commentId?: string; code?: string }
type Wire = { url: URL; init: RequestInit };

const numeric = /^[1-9][0-9]{0,29}$/;
const qqId = /^[^\s\p{Cc}]{1,256}$/u;
const songPool = "fc4be23b4e972707f36b8a828a93ba8a";
function id(value: string | undefined, pattern = numeric): string {
  if (typeof value !== "string" || !pattern.test(value)) throw new Error("评论标识无效");
  return value;
}
function message(value?: string): string {
  const clean = typeof value === "string" ? value.trim() : "";
  if (!clean || [...clean].length > 500) throw new Error("评论内容无效");
  return clean;
}
function cookies(raw: string): Record<string, string> {
  if (/[\r\n]/.test(raw)) throw new Error("账号凭据无效");
  return Object.fromEntries(raw.split(";").flatMap(v => {
    const i = v.indexOf("=");
    return i > 0 ? [[v.slice(0,i).trim(), v.slice(i+1).trim()]] : [];
  }));
}
function required(value?: string): string {
  if (!value?.trim() || value === "-" || /[\r\n;]/.test(value)) throw new Error("请先登录并检查账号设备凭据");
  return value;
}

function deviceField(cookie:Record<string,string>, ...keys:string[]):string {
  const values=[...new Set(keys.map(k=>cookie[k]?.trim()).filter(v=>v&&!["-","null","undefined"].includes(v)))];
  if(values.length!==1)throw new Error("账号设备凭据缺失或冲突");
  return required(values[0]);
}

/** Main-process only. Cookie and signed wire request must never be returned to renderer or logs. */
export function buildNativeCommentWrite(source: CommentWriteSource, rawCookie: string, target: NativeCommentTarget,
  action: CommentWriteAction, content?: string, now = Math.floor(Date.now()/1000)): Wire {
  const c = cookies(rawCookie);
  if (source === "kg" || source === "kg-lite") {
    const profile = source === "kg-lite" ? KL_PROFILE : KG_PROFILE;
    if ((c.KUGOU_API_PLATFORM === "lite") !== profile.isLite) throw new Error("账号协议不匹配");
    const mid = deviceField(c, "mid", "KUGOU_API_MID", "kg_mid");
    const q: Record<string, string> = {
      code: songPool, childrenid: id(target.specialId), kugouid: id(c.userid),
      clienttoken: required(c.token), ver: "6", appid: String(profile.appid),
      clientver: String(profile.clientver), mid, clienttime: String(now),
      uuid: c.uuid || c.KUGOU_API_GUID || "-", dfid: deviceField(c, "dfid", "kg_dfid"),
    };
    id(target.songId);
    if (target.resourceName?.trim()) q.childrenname = target.resourceName;
    let body: string | undefined;
    if (action === "send") {
      q.r = "commentsv3/add";
      body = JSON.stringify({ data: { content: message(content), album_audio_id: target.songId, images: [] } });
    } else if (action === "reply") {
      q.r = "commentsv2/reply";
      q.tid = id(target.rootId);
      const direct = id(target.commentId);
      q.pid = direct === q.tid ? "0" : direct;
      q.is_t = direct === q.tid ? "1" : "0";
      q.content = message(content);
      if (q.is_t === "0" && target.replyUser && target.replyContent && !q.content.includes("//@")) {
        q.content += "//@" + target.replyUser + ":" + target.replyContent;
      }
    } else if (action === "delete") {
      q.r = "commentsv2/delcomment";
      q.cid = id(target.commentId);
      if (target.rootId && target.rootId !== q.cid) q.tid = id(target.rootId);
    } else throw new Error("不支持的评论操作");
    q.key = md5(String(profile.appid) + profile.salt + String(profile.clientver) + String(now) + mid + (body ?? ""));
    const url = new URL("https://gateway.kugou.com/index.php");
    url.search = new URLSearchParams(q).toString();
    const headers: Record<string,string> = {"x-router":"m.comment.service.kugou.com","User-Agent":"PisaMusic","Cookie":rawCookie};
    if (profile.isLite) Object.assign(headers, {"kg-thash":"5d816a0","kg-rec":"1","kg-rf":"B9EDA08A64250DEFFBCADDEE00F8F25F"});
    if (body !== undefined) headers["Content-Type"] = "application/json; charset=UTF-8";
    return { url, init: {method: action === "delete" ? "GET" : "POST", headers,
      ...(action === "delete" ? {} : { body: body ?? "" })} };
  }
  if (source === "wy") {
    required(c.MUSIC_U);
    const payload: Record<string,unknown> = { threadId: "R_SO_4_" + id(target.songId), csrf_token: c.__csrf ?? "" };
    let path: string;
    switch(action) {
      case "send": payload.content = message(content); path = "resource/comments/add"; break;
      case "reply": payload.content = message(content); payload.commentId = id(target.commentId); path = "resource/comments/reply"; break;
      case "delete": payload.commentId = id(target.commentId); path = "resource/comments/delete"; break;
      default: throw new Error("不支持的评论操作");
    }
    return { url: new URL("https://music.163.com/weapi/" + path), init: {
      method:"POST", body: new URLSearchParams(wyWeapi(payload)),
      headers: { "Content-Type":"application/x-www-form-urlencoded", Cookie:rawCookie,
        Referer:"https://music.163.com/", "User-Agent":"Mozilla/5.0" }
    } };
  }
  if (source !== "qq") throw new Error("不支持的音源");
  const uid = id((c.musicid || c.str_musicid || c.uin || c.wxuin || "").replace(/^[oO]?0*/, ""));
  const key = required(c.musickey || c.qm_keyst || c.qqmusic_key || c.music_key);
  let hash = 5381;
  for (let i=0;i<key.length;i++) hash = (hash*33+key.charCodeAt(i))|0;
  const gtk = String(hash & 0x7fffffff);
  const comm = {ct:"24",cv:"4747474",platform:"yqq.json",chid:"0",uin:uid,g_tk:gtk,g_tk_new_20200303:gtk,
    format:"json",inCharset:"utf-8",outCharset:"utf-8",notice:"0",need_new_code:"1"};
  const param: Record<string,unknown> = {};
  let method: string;
  if (action === "send" || action === "reply") {
    method = "AddComment";
    Object.assign(param,{Content:message(content),BizType:1,BizId:id(target.songId)});
    if (action === "reply") param.RepliedCmId = id(target.commentId,qqId);
  } else if(action === "delete") {
    method = "DelComment"; param.CommentId = id(target.commentId,qqId);
  } else throw new Error("不支持的评论操作");
  return {url:new URL("https://u.y.qq.com/cgi-bin/musicu.fcg"),init:{method:"POST",
    headers:{"Content-Type":"application/json","User-Agent":"Mozilla/5.0",
      Cookie:"uin="+uid+"; qqmusic_uin="+uid+"; qm_keyst="+key+"; qqmusic_key="+key},
    body:JSON.stringify({comm,req_0:{module:"music.globalComment.CommentWriteServer",method,param}})}};
}

const record = (v: unknown): Record<string,unknown> => v && typeof v === "object" && !Array.isArray(v) ? v as Record<string,unknown> : {};
const codeOf = (v: unknown) => typeof v === "number" || typeof v === "string" ? String(v) : "";
const identity = (v: unknown, pattern: RegExp): string | undefined => {
  const s = typeof v === "string" ? v : typeof v === "number" && Number.isSafeInteger(v) ? String(v) : "";
  return pattern.test(s) ? s : undefined;
};

export function parseNativeCommentWrite(source: CommentWriteSource, action: CommentWriteAction, input: unknown): NativeCommentResult {
  let data = record(input);
  if (source === "qq") {
    const top = codeOf(data.code);
    if (!top) return {status:"UNKNOWN_OUTCOME"};
    if (top !== "0") return {status:"FAILED",code:top};
    const sub = record(data.req_0), subCode = codeOf(sub.code);
    if (!subCode) return {status:"UNKNOWN_OUTCOME"};
    if (subCode !== "0") return {status:"FAILED",code:subCode};
    data = record(sub.data);
  }
  const code = codeOf(source === "qq" ? data.SubCode : source === "wy" ? data.code : data.error_code ?? data.err_code);
  if (source === "qq" && typeof data.VerifyUrl === "string" && data.VerifyUrl.trim()) return {status:"VERIFICATION_REQUIRED",code};
  if (!code || ((source==="kg"||source==="kg-lite") && code==="0" && !["0","1"].includes(codeOf(data.status)))) return {status:"UNKNOWN_OUTCOME"};
  const success = source === "qq" ? code === "0" : source === "wy" ? code === "200" : code === "0" && codeOf(data.status) === "1";
  if (!success) return {status:"FAILED",code};
  const nested = record(data.data);
  const commentId = source === "qq" ? identity(data.AddedCmId,qqId)
    : source === "wy" ? identity(record(data.comment).commentId ?? nested.commentId,numeric)
      : ["cid","id","cmtid","reply_id"].map(k=>identity(nested[k] ?? data[k],numeric)).find(Boolean);
  if ((action === "send" || action === "reply") && !commentId) return {status:"UNKNOWN_OUTCOME",code};
  return {status:"SUCCESS",commentId,code};
}

/** Dedicated no-fallback path; deliberately does not use diagnostic HTTP logging. */
export async function executeNativeCommentWrite(source: CommentWriteSource, action: CommentWriteAction, wire: Wire,
  fetcher: typeof fetch = fetch): Promise<NativeCommentResult> {
  try {
    const response = await fetcher(wire.url,{...wire.init, redirect:"error",signal:AbortSignal.timeout(12000)});
    if(response.status===401)return {status:"AUTH_REQUIRED"};
    if(response.status===429)return {status:"RATE_LIMITED"};
    if(response.headers.has("ssa-code"))return {status:"VERIFICATION_REQUIRED"};
    if(!response.ok)return {status:"UNKNOWN_OUTCOME",code:String(response.status)};
    const reader = response.body?.getReader();
    if (!reader) return {status:"UNKNOWN_OUTCOME"};
    const chunks: Uint8Array[] = []; let size=0;
    try {
      while(true) {const {done,value}=await reader.read();if(done)break;
        size+=value.length;if(size>1024*1024){await reader.cancel();return {status:"UNKNOWN_OUTCOME"};}
        chunks.push(value);
      }
    } finally {reader.releaseLock();}
    return parseNativeCommentWrite(source,action,JSON.parse(Buffer.concat(chunks).toString("utf8")));
  } catch { return {status:"UNKNOWN_OUTCOME"}; }
}
