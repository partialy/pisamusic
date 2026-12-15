import { decodeQqEncryptedId,normalizeQqId } from "./qqWebLoginPolicy";
import type { WebMusicValidity } from "../../src/types/webMusicAccount";
export function objectValue(value:unknown):Record<string,unknown>{
 return value&&typeof value==="object"&&!Array.isArray(value)?value as Record<string,unknown>:{};
}
export function qqResponseData(value:unknown){
 const body=objectValue(value);
 if(body.code!==0||!body.data||typeof body.data!=="object"||Array.isArray(body.data))throw new Error("QQ 账号响应无效");
 return objectValue(body.data);
}
export function parseQqValidity(value:unknown):WebMusicValidity{
 try{const expired=qqResponseData(value).expired;return expired===true?"expired":expired===false?"valid":"unchecked";}catch{return "unchecked";}
}
function flag(value:unknown):boolean|null{
 if(value===true||value===false)return value;
 if(value===1||value==="1")return true;
 if(value===0||value==="0")return false;
 return null;
}
function endTime(value:unknown):number|undefined{
 if(typeof value==="number"&&Number.isFinite(value)&&value>0)return value<1e12?value*1000:value;
 if(typeof value!=="string")return;
 if(/^\d{10,13}$/.test(value))return endTime(Number(value));
 if(!/^\d{4}-\d{2}-\d{2}[ T]\d{2}:\d{2}:\d{2}(?:Z|[+-]\d{2}:\d{2})?$/.test(value))return;
 const t=Date.parse(value.replace(" ","T")+(/[Zz]$|[+-]\d{2}:\d{2}$/.test(value)?"":"+08:00"));
 return Number.isFinite(t)?t:undefined;
}
export function parseQqVip(value:unknown,now=Date.now()):{isVip:boolean|null;vipExpiresAt?:number}{
 try{
  const data=qqResponseData(value),identity=objectValue(data.identity),svip=flag(data.svip),vip=flag(identity.vip),huge=flag(identity.huge_vip),end=endTime(identity.huge_vip_end);
  const rawEnd=identity.huge_vip_end;
  const malformedEnd=rawEnd!=null&&rawEnd!==""&&rawEnd!==0&&rawEnd!=="0"&&end===undefined;
  const activeHuge=huge===true&&!malformedEnd&&(end===undefined||end>now);
  const isVip=svip===true||vip===true||activeHuge?true:svip===false&&vip===false&&huge===false&&!malformedEnd&&(end===undefined||end<=now)?false:null;
  return {isVip,...(activeHuge&&end!==undefined?{vipExpiresAt:end}:{})};
 }catch{return {isVip:null};}
}
export function qqAvatar(value:unknown){
 if(typeof value!=="string")return "";
 try{const u=new URL(value.startsWith("//")?"https:"+value:value.replace(/^http:/,"https:"));return u.protocol==="https:"&&!u.username&&!u.password&&!u.port&&["qq.com","qlogo.cn","gtimg.cn"].some(h=>u.hostname===h||u.hostname.endsWith("."+h))?u.toString():"";}catch{return "";}
}
function name(value:unknown){return typeof value==="string"?value.trim().slice(0,128):"";}
export function parseQqHomepage(value:unknown,encryptedId:string){
 try{const profile=objectValue(qqResponseData(value).base_info);if(decodeQqEncryptedId(profile.encrypted_uin)!==encryptedId)return null;return {nickname:name(profile.name),avatar:qqAvatar(profile.avatar)};}catch{return null;}
}
export function parseQqPlaylistOwner(value:unknown,userId:string){
 try{const playlists=qqResponseData(value).playlists;let nickname="",avatar="";
  for(const item of Array.isArray(playlists)?playlists:[]){const row=objectValue(item);if(normalizeQqId(row.uin)!==userId)continue;nickname=nickname||name(row.nick);avatar=avatar||qqAvatar(row.avatar);if(nickname&&avatar)break;}
  return {nickname,avatar};
 }catch{return null;}
}
