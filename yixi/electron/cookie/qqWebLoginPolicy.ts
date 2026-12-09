/** Only QQ Music credentials from the user's explicit official-site login. */
export const QQ_WEB_LOGIN_URL = "https://y.qq.com/";
const hosts = new Set(["y.qq.com", "c.y.qq.com", "u.y.qq.com", "i.y.qq.com", "graph.qq.com", "open.weixin.qq.com", "accounts.qq.com", "ptlogin2.qq.com"]);
const musicCookieNames = new Set(["uin", "wxuin", "euin", "encuin", "encryptUin", "encrypt_uin", "musicid", "str_musicid", "userid", "qqmusic_key", "qm_keyst", "musickey", "music_key", "login_type", "loginType", "tmeLoginType", "psrf_qqopenid", "psrf_qqaccess_token", "psrf_qqrefresh_token", "psrf_qqunionid", "psrf_access_token_expiresAt", "psrf_musickey_createtime", "psrf_musickey_refresh", "openid", "unionid", "access_token", "refresh_token", "expired_at", "refresh_key"]);
export function isQqLoginNavigation(value: string): boolean {
  try {
    const url = new URL(value);
    return url.protocol === "https:" && !url.username && !url.password && !url.port &&
      (hosts.has(url.hostname) || url.hostname.endsWith(".ptlogin2.qq.com") || url.hostname.endsWith(".y.qq.com"));
  } catch { return false; }
}
type MusicCookie = { name: string; value: string };
export function pickQqMusicSession(cookies: readonly MusicCookie[]): { cookie: string; userId: string } | null {
  const picked = new Map<string, string>();
  for (const item of cookies) {
    if (!musicCookieNames.has(item.name) || !item.value || item.value.length > 8192 ||
      !/^[\x21\x23-\x2B\x2D-\x3A\x3C-\x5B\x5D-\x7E]+$/.test(item.value)) continue;
    if (!picked.has(item.name)) picked.set(item.name, item.value);
  }
  const loginType=picked.get("login_type");
  const webId=loginType==="2"?picked.get("wxuin"):loginType===undefined?(picked.get("uin")||picked.get("wxuin")):picked.get("uin");
  const userId=normalizeQqId(picked.get("musicid")||webId||picked.get("userid"));
  if(webId&&normalizeQqId(webId)!==userId)return null;
  if(picked.has("str_musicid")&&normalizeQqId(picked.get("str_musicid"))!==userId)return null;
  const key = ["qm_keyst", "qqmusic_key", "musickey", "music_key"].some(k => Boolean(picked.get(k)));
  if (!userId || !key) return null;
  const cookie = [...picked].map(([k, v]) => k + "=" + v).join("; ");
  return cookie.length <= 16384 ? { cookie, userId } : null;
}

export function normalizeQqId(value:unknown):string|null{
 const id=(typeof value==="string"||typeof value==="number")?String(value).replace(/^o?0*/i,""):"";
 return /^\d{1,30}$/.test(id)&&id!=="0"?id:null;
}
export function decodeQqEncryptedId(value:unknown):string|null{
 if(typeof value!=="string")return null;
 try{const decoded=decodeURIComponent(value);return /^[A-Za-z0-9_+*/=\-]{1,128}$/.test(decoded)?decoded:null;}catch{return null;}
}
export function qqCookiePairs(header:string){
 const entries=header.split(";").flatMap(segment=>{const index=segment.indexOf("=");return index>0?[{name:segment.slice(0,index).trim(),value:segment.slice(index+1).trim()}]:[];});
 const clean=new Map<string,string>();
 for(const item of entries){if(musicCookieNames.has(item.name)&&item.value&&item.value.length<=8192&&/^[\x21\x23-\x2B\x2D-\x3A\x3C-\x5B\x5D-\x7E]+$/.test(item.value))clean.set(item.name,item.value);}
 return clean;
}
export function qqEncryptedId(header:string){
 const pairs=qqCookiePairs(header);
 return ["euin","encuin","encryptUin","encrypt_uin"].map(key=>decodeQqEncryptedId(pairs.get(key))).find(Boolean)||null;
}
const refreshFields=[["openid","psrf_qqopenid"],["unionid","psrf_qqunionid"],["access_token","psrf_qqaccess_token"],["refresh_token","psrf_qqrefresh_token"],["expired_at","expired_at"],["refresh_key","refresh_key"]] as const;
export function qqPythonCredential(session:{cookie:string;userId:string}){
 const old=qqCookiePairs(session.cookie);
 const parsed=pickQqMusicSession([...old].map(([name,value])=>({name,value})));
 if(!parsed||parsed.userId!==session.userId)throw new Error("QQ 登录凭据无效");
 const key=old.get("musickey")||old.get("qm_keyst")||old.get("qqmusic_key")||old.get("music_key");
 if(!key)throw new Error("QQ 凭据缺少音乐密钥");
 old.set("musicid",session.userId);old.set("str_musicid",session.userId);old.set("musickey",key);
 for(const [name,alias] of refreshFields){const value=old.get(name)||old.get(alias);if(value)old.set(name,value);}
 return [...old].map(([k,v])=>k+"="+v).join("; ");
}
export function parseQqRenewedCredential(session:{cookie:string;userId:string},data:Record<string,unknown>){
 if(normalizeQqId(data.musicid)!==session.userId||(data.str_musicid&&normalizeQqId(data.str_musicid)!==session.userId))throw new Error("QQ 刷新账号不匹配");
 if(typeof data.musickey!=="string"||!data.musickey||["undefined","null"].includes(data.musickey))throw new Error("QQ 刷新未返回有效凭据");
 const old=qqCookiePairs(qqPythonCredential(session));
 const next=new Map<string,string>([["musicid",session.userId],["str_musicid",session.userId],["musickey",data.musickey]]);
 const webId=old.get("login_type")==="2"?"wxuin":old.has("uin")?"uin":"wxuin";
 if(normalizeQqId(old.get(webId))===session.userId){next.set(webId,old.get(webId)!);if(old.has("login_type"))next.set("login_type",old.get("login_type")!);next.set("qm_keyst",data.musickey);next.set("qqmusic_key",data.musickey);}
 for(const [name,alias] of refreshFields){const raw=data[name];const value=(typeof raw==="string"||typeof raw==="number")?String(raw):old.get(name)||old.get(alias);if(value)next.set(name,value);}
 const euin=decodeQqEncryptedId(data.encryptUin)||decodeQqEncryptedId(data.encrypt_uin)||qqEncryptedId(session.cookie);
 if(euin)next.set("euin",encodeURIComponent(euin));
 const picked=pickQqMusicSession([...next].map(([name,value])=>({name,value})));
 if(!picked||picked.userId!==session.userId||qqCookiePairs(picked.cookie).size!==next.size)throw new Error("QQ 刷新凭据格式无效");
 return picked;
}
