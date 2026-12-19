import { getCachedBootstrapSync,getStartupServiceState } from "../system/systemClient";
import { canMusicSource,getMusicServiceBaseUrl,normalizeMusicServiceBaseUrl } from "../../src/musicQuality/musicSourceRuntime";
import { requestSignedGatewayWithCookie,buildUrl } from "./cookieRequest";
import { qqPythonCredential,qqEncryptedId,parseQqRenewedCredential } from "./qqWebLoginPolicy";
import { objectValue,qqAvatar,parseQqValidity,parseQqVip,parseQqHomepage,parseQqPlaylistOwner,qqResponseData } from "./qqAccountPolicy";
import type { CommonPlaylist } from "../../src/types/song";
import type { QqWebStatus } from "../../src/types/webMusicAccount";
type Session={cookie:string;userId:string};
export type QqAccountRead=(path:string,session:Session,query?:Record<string,number>)=>Promise<unknown>;
export function qqAccountBaseUrl(){
 const bootstrap=getCachedBootstrapSync();
 if(!canMusicSource("qq","accountLogin",bootstrap,Boolean(getStartupServiceState().localMode)))return null;
 const base=getMusicServiceBaseUrl("qq",bootstrap)||normalizeMusicServiceBaseUrl(bootstrap?.endpoints?.msBaseUrl);
 if(!base)return null;
 const url=new URL(base);
 if(url.protocol!=="https:"&&!(url.protocol==="http:"&&["localhost","127.0.0.1","[::1]"].includes(url.hostname)))return null;
 return base;
}
export async function qqAccountRead(path:string,session:Session,query:Record<string,number>={}){
 const base=qqAccountBaseUrl();if(!base)throw new Error("QQ 账号服务未启用");
 const response=await requestSignedGatewayWithCookie<unknown>(buildUrl(base,path,query),{cookie:qqPythonCredential(session),credentialHeader:"X-Music-Credential",privateRequest:true,bypassCache:true});
 return response.data;
}

export async function fetchQqPlaylistCandidates(session: Session, check: () => void, read: QqAccountRead = qqAccountRead) {
  const euin = qqEncryptedId(session.cookie);
  if (!euin) throw new Error("QQ 登录缺少账号标识，请重新登录");
  const candidates = new Map<string, CommonPlaylist>();
  function addPlaylists(data: Record<string, unknown>) {
    if (!Array.isArray(data.playlists)) throw new Error("QQ 歌单列表响应无效");
    const ids: string[] = [];
    for (const raw of data.playlists) {
      const row = objectValue(raw);
      const id = typeof row.id === "string" || Number.isSafeInteger(row.id) ? String(row.id) : "";
      if (!/^[1-9][0-9]{0,19}$/.test(id)) continue;
      ids.push(id);
      const name = typeof row.title === "string" ? row.title.trim() : "";
      if (!name || String(row.invalid) === "true" || String(row.invalid) === "1" || candidates.has(id)) continue;
      const count = Number(row.songnum);
      candidates.set(id, {
        source: "qq", id, name, desc: typeof row.desc === "string" ? row.desc.trim() : "",
        cover: qqAvatar(row.picurl), song_count: Number.isSafeInteger(count) && count > 0 ? count : 0,
        tags: [],
      });
    }
    return ids;
  }

  check();
  const created = qqResponseData(await read("qq/user/" + encodeURIComponent(session.userId) + "/created_songlists", session));
  if (!["true", "1"].includes(String(created.finished))) throw new Error("QQ 自建歌单列表未完整返回");
  addPlaylists(created);
  const pages = new Set<string>();
  for (let page = 1; page <= 500; page++) {
    check();
    const favorites = qqResponseData(await read("qq/user/" + encodeURIComponent(euin) + "/fav/songlists", session, { page, num: 30 }));
    const ids = addPlaylists(favorites);
    const more = String(favorites.hasmore);
    if (more === "0" || more === "false") {
      check();
      return [...candidates.values()];
    }
    if (more !== "1" && more !== "true") throw new Error("QQ 收藏歌单分页响应无效");
    const signature = JSON.stringify(ids);
    if (!ids.length || pages.has(signature)) throw new Error("QQ 收藏歌单分页未完整返回");
    pages.add(signature);
  }
  throw new Error("QQ 收藏歌单超过分页上限");
}
export async function validateQqAccount(session:Session,previous:QqWebStatus,renew:boolean,check:()=>void,read:QqAccountRead=qqAccountRead){
 let candidate=session,refreshed=false;
 const request=async(path:string,s:Session=candidate)=>{check();const result=await read(path,s);check();return result;};
 const optional=async(path:string)=>{try{return await request(path);}catch{check();return null;}};
 const status:QqWebStatus={...previous,source:"qq",hasCookie:true,userId:session.userId,validity:"unchecked",isVip:null,vipExpiresAt:undefined,checkedAt:Date.now()};
 try{
  status.validity=parseQqValidity(await request("qq/login/check_expired"));
  if(renew&&(status.validity==="expired"||status.validity==="valid")){
   try{
    const next=parseQqRenewedCredential(session,qqResponseData(await request("qq/login/refresh_credential")));
    if(parseQqValidity(await request("qq/login/check_expired",next))==="valid"){candidate=next;refreshed=true;status.validity="valid";}
   }catch{check();}
  }
  if(status.validity!=="valid")return {session:candidate,status,refreshed};
  const euin=qqEncryptedId(candidate.cookie);
  const [vip,home]=await Promise.all([optional("qq/user/get_vip_info"),euin?optional("qq/user/"+encodeURIComponent(euin)+"/homepage"):Promise.resolve(null)]);
  Object.assign(status,parseQqVip(vip));
  const profile=euin?parseQqHomepage(home,euin):null;
  const fallback=!profile?.nickname||!profile?.avatar?parseQqPlaylistOwner(await optional("qq/user/"+encodeURIComponent(candidate.userId)+"/created_songlists"),candidate.userId):null;
  status.nickname=profile?.nickname||fallback?.nickname||previous.nickname;
  status.avatar=profile?.avatar||fallback?.avatar||previous.avatar;
 }catch{check();status.validity="unchecked";status.isVip=null;status.vipExpiresAt=undefined;}
 return {session:candidate,status,refreshed};
}
