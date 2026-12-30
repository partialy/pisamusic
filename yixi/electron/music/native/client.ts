import { kgSign,kgMid,kgParamsKey,kgCloudKey,kgCloudEncrypt,kgCloudDecrypt,kgCloudRsa,wyEapi,wyWeapi,decodeKrc,newDeviceId,KG_APP_ID,KG_VERSION,KG_PROFILE,KL_PROFILE,type KgProtocolProfile,md5 } from "./protocol";
import { createHash, randomUUID } from "node:crypto";
import { nativePersonalAccount, requireNativeAccountCurrent } from "./personalAccounts";
import { registerKgAccountBinding } from "../../conceptVip/auth/deviceRegistration";
import { diagnosticFetch, MAX_RAW_READ_BYTES } from "../../clientLogs/diagnosticFetch";
import { boundedResponseBody } from "../../clientLogs/httpFailure";
import { createReadStream } from "node:fs";
import { open,stat } from "node:fs/promises";
import { basename,extname } from "node:path";
type Source="kg"|"wy";
type Params=Record<string,string|number>;
let device=newDeviceId();
let mid=kgMid(device);
export function configureNativeDevice(id:string){if(/^[a-f0-9]{32}$/.test(id)){device=id;mid=kgMid(id);}}
export function parseNativeCookie(cookie:string){return Object.fromEntries(cookie.split(/[;\r\n]+/).map(v=>v.trim()).filter(v=>v.indexOf("=")>0).map(v=>[v.slice(0,v.indexOf("=")),v.slice(v.indexOf("=")+1)]));}
const apiError=(message:string,status?:number,httpStatus:number|null=null)=>Object.assign(new Error(message),{status,httpStatus});
const RAW_RESPONSE_SNAPSHOT=Symbol("nativeRawResponse");
type RawResponseSnapshot={text:string;truncated:boolean;url:string;method:string;status:number};
function attachRawSnapshot(value:any,snapshot:RawResponseSnapshot):any{
 if(value&&typeof value==="object"){
  try{Object.defineProperty(value,RAW_RESPONSE_SNAPSHOT,{value:snapshot,enumerable:false,configurable:true});}catch{}
 }
 return value;
}
function readRawSnapshot(value:any):RawResponseSnapshot|undefined{
 return value&&typeof value==="object"?value[RAW_RESPONSE_SNAPSHOT]:undefined;
}
/** HTTP 200 但业务结构/业务码校验失败：将脱敏且限长的响应正文挂在 Error 上供诊断事件收录。 */
function apiResponseError(message:string,response:any,status?:number,httpStatus:number|null=null):Error{
 const error=apiError(message,status,httpStatus);
 const snapshot=readRawSnapshot(response);
 if(snapshot){
  try{
   Object.defineProperty(error,"responseBody",{value:boundedResponseBody(snapshot.text,snapshot.truncated),enumerable:false,configurable:true});
  }catch{}
 }
 return error;
}
async function response(url:URL,options:RequestInit={},timeout=12000,binary=false){
 if(url.protocol!=="https:"||url.username||url.password)throw apiError("不安全的音源地址");
 try{
  const r=await (binary ? fetch : diagnosticFetch)(url,{...options,redirect:"error",signal:AbortSignal.timeout(timeout)});
  if(!r.ok)throw apiError("音源请求失败",r.status,r.status);
  if(r.headers.has("ssa-code"))throw apiError("音源要求安全验证",403,r.status);
  return r;
 }catch(e){if(e instanceof Error&&"status" in e)throw e;throw apiError("音源网络请求失败",502);}
}
async function json(url:URL,options:RequestInit={},privateRead=false):Promise<any>{
 if(privateRead){
  try {
   if(url.protocol!=="https:"||url.username||url.password)throw apiError("不安全的音源地址");
   const r=await fetch(url,{...options,redirect:"error",signal:AbortSignal.timeout(12000)});
   if(!r.ok||r.headers.has("ssa-code"))throw apiError("认证音源请求失败",r.status);
   const reader=r.body?.getReader();if(!reader)throw apiError("音源响应为空");
   const chunks:Uint8Array[]=[];let size=0;
   try{while(true){const {done,value}=await reader.read();if(done)break;size+=value.length;
    if(size>8*1024*1024){await reader.cancel();throw apiError("音源响应过大");}chunks.push(value);}}
   finally{reader.releaseLock();}
   return JSON.parse(Buffer.concat(chunks).toString("utf8"));
  }catch{throw apiError("认证音源请求失败");}
 }
 const r=await response(url,options);
 const raw=await r.text();
 let parsed:any;
 try {parsed=JSON.parse(raw);}
 catch {throw apiError("音源响应无效");}
 const truncated=Buffer.byteLength(raw,"utf8")>MAX_RAW_READ_BYTES;
 return attachRawSnapshot(parsed,{text:truncated?raw.slice(0,MAX_RAW_READ_BYTES):raw,truncated,url:url.toString(),method:options.method??"GET",status:r.status});
}

function kgSession(cookie:string){const c=parseNativeCookie(cookie);return {token:c.token||"",userid:c.userid||"0",dfid:c.dfid||"-",mid:c.KUGOU_API_MID||c.mid||mid,uuid:c.KUGOU_API_GUID||c.uuid||device};}
export async function bindKgPersonalCookie(source:"kg"|"kg-lite",raw:string):Promise<string>{
 if(!raw)return "";
 if(/[\r\n]/.test(raw))throw apiError("Invalid music account cookie");
 const fields=parseNativeCookie(raw),uid=fields.userid,token=fields.token;
 if(!/^[1-9][0-9]{0,29}$/.test(uid??"")||!token||(fields.KUGOU_API_PLATFORM==="lite")!==(source==="kg-lite"))throw apiError("Music account source mismatch");
 const knownGuid=fields.KUGOU_API_GUID||fields.uuid,knownMid=fields.KUGOU_API_MID||fields.mid||fields.kg_mid;
 const guid=knownGuid&&knownMid?knownGuid:randomUUID();
 const candidate={guid,mid:knownGuid&&knownMid?knownMid:kgMid(guid),dfid:knownGuid&&knownMid?(fields.dfid||fields.kg_dfid):undefined};
 const bound=await registerKgAccountBinding(source,uid,token,candidate);
 for(const name of ["dfid","mid","uuid","kg_dfid","kg_mid","KUGOU_API_GUID","KUGOU_API_MID"])delete fields[name];
 return Object.entries({...fields,dfid:bound.dfid!,KUGOU_API_MID:bound.mid,KUGOU_API_GUID:bound.guid}).map(([k,v])=>k+"="+v).join("; ");
}
async function kg(path:string,params:Params,cookie:string|null|undefined=undefined,host="gateway.kugou.com",route?:string,body?:string,clear=false,profile:KgProtocolProfile=KG_PROFILE,kgTid?:number|boolean,privateRead=false){
 if(typeof kgTid==="boolean")privateRead=kgTid;
 if(host!=="kugou.com"&&!host.endsWith(".kugou.com"))throw apiError("Invalid official source host");
 // Existing positional empty strings in public callers mean auto-use personal account.
 // Null explicitly means anonymous (comments with no selected account).
 const session=(!cookie&&cookie!==null)?nativePersonalAccount(profile.source):null;
 const raw=cookie??session?.cookie??"";
 const effectiveCookie=await bindKgPersonalCookie(profile.source,raw||session?.cookie||"");
 const c=kgSession(effectiveCookie),t=Math.floor(Date.now()/1000),authenticated=Boolean(effectiveCookie);
 if(session)requireNativeAccountCurrent(session);
 const p:Params=clear?{...params}:{dfid:c.dfid,mid:c.mid,uuid:authenticated?c.uuid:"-",appid:profile.appid,clientver:profile.clientver,clienttime:t,...params};
 if(authenticated&&!clear)Object.assign(p,{userid:c.userid,token:c.token,dfid:c.dfid,mid:c.mid,uuid:c.uuid});
 let actualBody=body;
 if(authenticated&&body!==undefined){
  const data=JSON.parse(body);
  if(Object.prototype.hasOwnProperty.call(data,"userid"))data.userid=Number.isSafeInteger(Number(c.userid))?Number(c.userid):c.userid;
  for(const k of ["token","mid","dfid","uuid"] as const)if(Object.prototype.hasOwnProperty.call(data,k))data[k]=c[k];
  actualBody=JSON.stringify(data);
 }
 p.signature=kgSign(p,actualBody??"",profile.salt);const url=new URL("https://"+host+path);for(const [k,v] of Object.entries(p))url.searchParams.set(k,String(v));
 const liteHeaders:Record<string,string>=profile.isLite?{"kg-thash":"5d816a0","kg-rec":"1","kg-rf":"B9EDA08A64250DEFFBCADDEE00F8F25F"}:{};
 const result=await json(url,{method:actualBody===undefined?"GET":"POST",body:actualBody,headers:{"User-Agent":"PisaMusic","kg-rc":"1",dfid:c.dfid,mid:c.mid,clienttime:String(p.clienttime??t),...liteHeaders,...(route?{"x-router":route}:{}),...(typeof kgTid!=="number"?{}:{"KG-TID":String(kgTid)}),...(actualBody?{"Content-Type":"application/json"}:{}),...(authenticated?{Cookie:effectiveCookie}:{})}},privateRead||authenticated);
 if(session)requireNativeAccountCurrent(session);
 return result;
}
async function wy(uri:string,data:Record<string,unknown>,cookie:string|null|undefined=undefined,mode:"eapi"|"weapi"="eapi",privateRead=false){
 const session=(!cookie&&cookie!==null)?nativePersonalAccount("wy"):null;
 const effectiveCookie=cookie||session?.cookie||"";
 const c=parseNativeCookie(effectiveCookie),csrf=c.__csrf||"",now=Date.now();
 const header={osver:c.osver||"Microsoft-Windows-10-Professional-build-19045-64bit",deviceId:c.deviceId||device,os:c.os||"pc",appver:c.appver||"3.1.17.204416",versioncode:"140",buildver:String(Math.floor(now/1000)),resolution:"1920x1080",__csrf:csrf,channel:c.channel||"netease",requestId:now+"_0001",...(c.MUSIC_U?{MUSIC_U:c.MUSIC_U}:{}),...(c.MUSIC_A?{MUSIC_A:c.MUSIC_A}:{}),...(c.NMTID?{NMTID:c.NMTID}:{})};
 const h=mode==="weapi"?{...c,__csrf:csrf}:header;
 const payload=mode==="weapi"?wyWeapi({...data,e_r:false,csrf_token:csrf}):wyEapi(uri,{...data,e_r:false,header});
 const result=await json(new URL((mode==="weapi"?"https://music.163.com/weapi/":"https://interfacepc.music.163.com/eapi/")+uri.slice(5)),{method:"POST",body:new URLSearchParams(payload),headers:{"Content-Type":"application/x-www-form-urlencoded",Referer:"https://music.163.com/","User-Agent":"Mozilla/5.0",Cookie:Object.entries(h).map(([k,v])=>encodeURIComponent(k)+"="+encodeURIComponent(String(v))).join("; ")}},privateRead||Boolean(effectiveCookie));
 if(session)requireNativeAccountCurrent(session);return result;
}
function kgOk(r:any){if(r?.status!==1||r?.error_code!==0)throw apiResponseError("酷狗请求失败（"+String(r?.error_code??"未知")+")",r);return r;}
function wyOk(r:any){if(r?.code!==200)throw apiResponseError("网易云请求失败（"+String(r?.code??"未知")+")",r);return r;}
export type KgHotSearchResponse = {status: 1; errcode: 0; data: {timestamp: number; list: {name: string; keywords: {keyword: string; reason: string}[]}[]}};
export function parseKgHotSearch(raw: any): KgHotSearchResponse {
 const code=raw?.errcode ?? raw?.error_code;
 if(raw?.status!==1 || code!==0) throw apiError("酷狗热搜请求失败",typeof code==="number"?code:undefined);
 const rows=[raw?.data?.info,raw?.data?.list,raw?.info].find(Array.isArray) as any[]|undefined;
 if(!rows) throw apiError("酷狗热搜响应结构异常");
 const text=(value:unknown)=>typeof value==="string"?value:"";
 const list=rows.flatMap(group=>{
  if(!group||typeof group!=="object"||Array.isArray(group))return [];
  const keywords=(Array.isArray(group.keywords)?group.keywords:[group]).flatMap((item:any)=>{
   const keyword=(text(item?.keyword).trim()||text(item?.name).trim());
   return keyword?[{keyword,reason:text(item?.reason).trim()}]:[];
  });
  return keywords.length?[{name:text(group.name),keywords}]:[];
 });
 if(rows.length&&!list.length)throw apiError("酷狗热搜响应结构异常");
 return {status:1,errcode:0,data:{timestamp:typeof raw?.data?.timestamp==="number"&&Number.isFinite(raw.data.timestamp)?raw.data.timestamp:0,list}};
}
export async function nativeKgHotSearch(): Promise<KgHotSearchResponse> {
 return parseKgHotSearch(await kg("/api/v3/search/hot_tab",{navid:1,plat:2},"","gateway.kugou.com","msearch.kugou.com"));
}
export async function nativeKgSuggest(keyword: string): Promise<string[]> {
 return parseKgSuggest(await kg("/v2/getSearchTip",{keyword,AlbumTipCount:10,CorrectTipCount:10,MVTipCount:10,MusicTipCount:10,radiotip:1},"","gateway.kugou.com","searchtip.kugou.com"));
}
export function parseKgSuggest(raw: any): string[] {
 const data=kgOk(raw).data;
 if (!Array.isArray(data) && !Array.isArray(data?.lists)) throw apiError("酷狗搜索联想响应结构异常");
 const labels: unknown[] = Array.isArray(data)
  ? data.filter(group=>!(typeof group?.LableName==="string" && group.LableName.trim())).flatMap(group=>Array.isArray(group?.RecordDatas)?group.RecordDatas.map((item:any)=>item?.HintInfo):[])
  : data.lists.map((song:any)=>typeof song?.SongName==="string"?song.SongName+(typeof song.songname_suffix==="string"?song.songname_suffix.trim():""):"");
 return [...new Set(labels.filter((label):label is string=>typeof label==="string").map(label=>label.trim()).filter(Boolean))];
}
export async function nativeSearchKlRaw(keyword:string,page:number,limit:number){
 const r=kgOk(await kg("/v2/search/song",{keyword,page,pagesize:limit,platform:"AndroidFilter",iscorrection:1,privilegefilter:0,area_code:1,dopicfull:1},"","gateway.kugou.com","complexsearch.kugou.com",undefined,false,KL_PROFILE));
 if(!Array.isArray(r.data?.lists))throw apiError("酷狗概念版搜索响应结构异常");
 return r;
}
export async function nativeSearchRaw(source:Source,keyword:string,page:number,limit:number){
 if(source==="kg"){
  const r=kgOk(await kg("/v2/search/song",{keyword,page,pagesize:limit,platform:"AndroidFilter",iscorrection:1,privilegefilter:0,area_code:1,dopicfull:1},"","gateway.kugou.com","complexsearch.kugou.com"));
  if(!Array.isArray(r.data?.lists))throw apiError("酷狗搜索响应结构异常");return r;
 }
 const r=wyOk(await wy("/api/cloudsearch/pc",{s:keyword,type:1,limit,offset:(page-1)*limit,total:true}));
 if(!Array.isArray(r.result?.songs))throw apiError("网易云搜索响应结构异常");
 return {...r,result:{...r.result,songs:r.result.songs.map((s:any)=>({...s,ar:s.ar??s.artists??[],al:s.al??s.album,dt:s.dt??s.duration}))}};
}
export async function nativePlaylistSearch(source:Source,keyword:string,page:number,limit:number){
 if(source==="kg"){
  const r=kgOk(await kg("/v1/search/special",{albumhide:0,iscorrection:1,keyword,nocollect:0,page,pagesize:limit,platform:"AndroidFilter"},"","gateway.kugou.com","complexsearch.kugou.com"));
  if(!Array.isArray(r.data?.lists)||Number(r.data?.page)!==page)throw apiError("酷狗歌单搜索分页响应异常");
  return r;
 }
 const r=wyOk(await wy("/api/cloudsearch/pc",{s:keyword,type:1000,limit,offset:(page-1)*limit,total:true}));
 if(!Array.isArray(r.result?.playlists))throw apiError("网易歌单搜索响应异常");
 return r;
}
export async function nativePlaylistCategories(source:Source){
 if(source==="kg"){
  const r=kgOk(await kg("/pubsongs/v1/get_tags_by_type",{},"","gateway.kugou.com",undefined,JSON.stringify({tag_type:"collection",tag_id:0,source:3})));
  if(!Array.isArray(r.data))throw apiResponseError("酷狗歌单分类响应异常",r);
  return r;
 }
 const r=wyOk(await wy("/api/playlist/catalogue",{}));
 if(!Array.isArray(r.sub))throw apiResponseError("网易歌单分类响应异常",r);
 return r;
}
export async function nativePublicPlaylistDetail(source:Source,id:string){
 if(source==="kg"){
  const r=kgOk(await kg("/v3/get_list_info",{},"","gateway.kugou.com","pubsongs.kugou.com",JSON.stringify({data:[{global_collection_id:id}],userid:0,token:""})));
  const row=r.data?.[0];if(r.data?.length!==1||String(row?.global_collection_id)!==id||row.is_pri!==0||row.is_publish!==1||row.is_drop!==0)throw apiResponseError("歌单身份或公开性未确认",r);return r;
 }
 const r=wyOk(await wy("/api/v6/playlist/detail",{id,n:100000,s:3},null));
 const row=r.playlist;if(String(row?.id)!==id||row.privacy!==0||row.cloudTrackCount!==0)throw apiResponseError("歌单身份或公开性未确认",r);return r;
}
export async function nativePublicPlaylistTracks(source:Source,id:string,offset:number,size:number,verifiedProof?:any){
 if(!Number.isSafeInteger(offset)||offset<0||!Number.isSafeInteger(size)||size<=0||size>200)throw apiError("无效歌单分页");
 const proof=verifiedProof ?? await nativePublicPlaylistDetail(source,id);
 if(source==="kg"){
  const row=proof?.data?.[0];
  if(proof?.data?.length!==1||String(row?.global_collection_id)!==id||row.is_pri!==0||row.is_publish!==1||row.is_drop!==0)throw apiResponseError("歌单身份或公开性未确认",proof);
  const r=kgOk(await kg("/pubsongs/v2/get_other_list_file_nofilt",{area_code:1,begin_idx:offset,plat:1,type:1,mode:1,personal_switch:1,pagesize:size,global_collection_id:id}));
  const d=r.data,rows=d?.songs??d?.info,info=d?.list_info;
  if(d?.begin_idx!==offset||!Array.isArray(rows)||rows.length>size)throw apiResponseError("歌单分页位置异常",r);
  if(info?.global_collection_id&&(String(info.global_collection_id)!==id||info.is_pri!==0||info.is_publish!==1||info.is_drop!==0))throw apiResponseError("歌单身份或公开性变化",r);
  return r;
 }
 const list=proof?.playlist;
 if(String(list?.id)!==id||list.privacy!==0||list.cloudTrackCount!==0)throw apiResponseError("歌单身份或公开性未确认",proof);
 const ids=list?.trackIds?.map((x:any)=>x?.id);
 if(!Array.isArray(ids)||ids.length!==list.trackCount||ids.some((v:any)=>!Number.isSafeInteger(v)||v<=0))throw apiResponseError("歌单完整曲目ID未确认",proof);
 const expected=ids.slice(offset,offset+size);if(!expected.length)return {code:200,songs:[]};
 const r=wyOk(await wy("/api/v3/song/detail",{c:JSON.stringify(expected.map((id:number)=>({id})))},null,"weapi"));
 if(!Array.isArray(r.songs)||r.songs.length!==expected.length||!r.songs.every((s:any,i:number)=>s?.id===expected[i]))throw apiResponseError("歌单曲目ID或顺序异常",r);return r;
}
export async function nativePublicPlaylistList(source:Source,category:string,page:number,size:number,order="hot"){
 if(source==="kg"){
  const t=String(Math.floor(Date.now()/1000));
  const r=kgOk(await kg("/v2/special_recommend",{},"","gateway.kugou.com","specialrec.service.kugou.com",JSON.stringify({appid:KG_APP_ID,mid,clientver:KG_VERSION,platform:"android",clienttime:t,userid:0,module_id:1,page,pagesize:size,key:kgParamsKey(t),special_recommend:{withtag:1,withsong:1,sort:1,ugc:1,is_selected:0,withrecommend:1,area_code:1,categoryid:Number(category)},req_multi:1,retrun_min:5,return_special_falg:1})));
  if(!Array.isArray(r.data?.special_list))throw apiResponseError("歌单推荐分页响应未确认",r);return r;
 }
 const r=wyOk(await wy("/api/playlist/list",{cat:category,order,limit:size,offset:(page-1)*size,total:true},"","weapi"));if(!Array.isArray(r.playlists))throw apiResponseError("歌单分类响应异常",r);return r;
}
export async function nativeKgPublicNewSongs(){
 const r=kgOk(await kg("/musicadservice/container/v1/newsong_publish",{},"","gateway.kugou.com",undefined,JSON.stringify({rank_id:21608,userid:0,page:1,pagesize:30,tags:[]})));if(!Array.isArray(r.data))throw apiResponseError("新歌响应异常",r);return r;
}
export async function nativeWyPublicRecommendations(limit:number,newSongs=false){
 const r=wyOk(await wy(newSongs?"/api/personalized/newsong":"/api/personalized/playlist",newSongs?{type:"recommend",limit,areaId:0}:{limit,total:true,n:1000},"","weapi"));if(!Array.isArray(r.result))throw apiResponseError("推荐响应异常",r);return r;
}
export async function nativeSearchTracks(source:Source,keyword:string,page:number,limit:number){
 return mapNativeSearchTracks(source,await nativeSearchRaw(source,keyword,page,limit));
}
export type NativeSearchTrack={id:string;name:string;singer:string;album:string;durationMs:number;cover:string};
export function mapNativeSearchTracks(source:Source,r:any):NativeSearchTrack[]{

 return (source==="kg"?r.data.lists:r.result.songs).map((s:any)=>source==="kg"?{id:String(s.FileHash??""),name:String(s.SongName??""),singer:String(s.SingerName??""),album:String(s.AlbumName??""),durationMs:Number(s.Duration||0)*1000,cover:String(s.AlbumImage||s.Image||"").replaceAll("{size}","480")}:{id:String(s.id??""),name:String(s.name??""),singer:(s.ar??[]).map((a:any)=>a.name).join("、"),album:String(s.al?.name??""),durationMs:Number(s.dt||0),cover:String(s.al?.picUrl??"")}).filter((s:any)=>s.id&&s.name);
}
export async function nativeKgMixMetadata(id:string){
 const n=Number(id);
 if(!Number.isSafeInteger(n)||n<=0||String(n)!==id)throw apiError("无效混合歌曲ID");
 const r=kgOk(await kg("/kmr/v2/audio",{},"","gateway.kugou.com","openapi.kugou.com",JSON.stringify({data:[{entity_id:n}],fields:"album_info,base,authors.base,audio_info,extra"}),false,KG_PROFILE,238));
 if(!Array.isArray(r.data)||!r.data.some((row:any)=>row?.__status===1&&String(row.base?.album_audio_id)===id))throw apiResponseError("酷狗歌曲元数据ID不一致",r);
 return r;
}
/** 通过精确 hash 查询 KG 歌曲名，供本地改名/缺失标题时补齐评论 MixSongID。 */
export async function nativeKgAudioNameByHash(hash:string):Promise<string|null>{
 const cleanHash=hash.trim().toLowerCase();
 if(!/^[a-f0-9]{32}$/.test(cleanHash))return null;
 const t=Date.now();
 const body=JSON.stringify({
  appid:Number(KG_PROFILE.appid),
  clienttime:t,
  clientver:Number(KG_PROFILE.clientver),
  data:[{hash:cleanHash,audio_id:0}],
  dfid:"-",
  key:kgParamsKey(t),
  mid,
 });
 const r=kgOk(await kg("/v1/audio/audio",{},"","gateway.kugou.com","kmr.service.kugou.com",body,false,KG_PROFILE));
 const matches=(Array.isArray(r.data)?r.data:[]).filter((item:any)=>typeof item?.hash==="string"&&item.hash.trim().toLowerCase()===cleanHash);
 if(matches.length!==1)return null;
 const audioName=typeof matches[0]?.audio_name==="string"?matches[0].audio_name.trim():"";
 return audioName||null;
}
/** Only the anonymous, live-verified public artist/album paths. */
export async function nativePublicArtistRead(source: Source, path: string, params: Record<string, string | number | undefined>) {
  const id = String(params.id ?? ""), page = Number(params.page ?? 1), offset = Number(params.offset ?? 0), size = Number(params.pagesize ?? params.limit ?? 30);
  if (path !== "search" && path !== "cloudsearch" && !/^[1-9][0-9]{0,19}$/.test(id)) throw apiError("无效资源ID");
  if (!Number.isInteger(page) || page < 1 || page > 100000 || !Number.isSafeInteger(offset) || offset < 0 || !Number.isInteger(size) || size < 1 || size > 100) throw apiError("无效分页");
  const fields = "album_id,album_name,publish_date,sizable_cover,intro,language,is_publish,heat,type,quality,authors,exclusive,author_name,trans_param";
  const post = (url: string, body: object, tid: number) => kg(url, {}, "", "gateway.kugou.com", "openapi.kugou.com", JSON.stringify(body), false, KG_PROFILE, tid);
  let r: any;
  if (source === "kg") {
    switch (path) {
      case "search":
        if (params.type !== "author" || !String(params.keywords ?? "").trim()) throw apiError("无效歌手搜索");
        r = kgOk(await kg("/v1/search/author", {albumhide:0,iscorrection:1,keyword:String(params.keywords),nocollect:0,page,pagesize:size,platform:"AndroidFilter"}, "", "gateway.kugou.com", "complexsearch.kugou.com"));
        if (!Array.isArray(r.data?.lists)) throw apiError("歌手搜索响应无效"); break;
      case "artist/detail": return nativeKgArtistMetadata(id);
      case "artist/audios/new":
        r = kgOk(await kg("/openapi/kmr/v2/audio_group/author", {author_id:id,area_code:"all",sort:params.sort==="hot"?1:2,page,pagesize:size,replace_api_version:1,mvdata_need:1,show_audio_honor:1,show_audio_tag:1,replace_need:1}, "", "gateway.kugou.com", undefined, undefined, false, KG_PROFILE, 36));
        if (!Array.isArray(r.data?.songs)) throw apiError("歌手歌曲响应无效"); break;
      case "artist/honour":
        r=kgOk(await kg("/v1/query_singer_honour_detail",{singer_id:id,pagesize:30,page:1},"","h5activity.kugou.com",undefined,"{}"));
        if(!Array.isArray(r.data?.info_list))throw apiError("歌手荣誉响应无效"); break;
      case "artist/albums":
        r=kgOk(await post("/kmr/v1/author/albums",{author_id:id,pagesize:size,page,sort:1,category:1,area_code:"all"},36));
        if (!Array.isArray(r.data)) throw apiError("歌手专辑响应无效"); break;
      case "album/detail":
        r=kgOk(await post("/kmr/v2/albums",{data:[{album_id:id}],is_buy:0,fields},255));
        if (!Array.isArray(r.data)||r.data.length!==1||String(r.data[0]?.album_id)!==id) throw apiError("专辑身份不一致"); break;
      case "album/songs":
        r=kgOk(await post("/v1/album_audio/lite",{album_id:id,is_buy:"",page,pagesize:size},255));
        if(!Array.isArray(r.data?.songs))throw apiError("专辑歌曲响应无效"); break;
      default: throw apiError("未验证的酷狗歌手接口");
    }
  } else {
    switch(path){
      case "cloudsearch":
        if(Number(params.type)!==100||!String(params.keywords??"").trim())throw apiError("无效歌手搜索");
        r=wyOk(await wy("/api/cloudsearch/pc",{s:String(params.keywords),type:100,limit:size,offset,total:true}));
        if(!Array.isArray(r.result?.artists))throw apiError("歌手搜索响应无效"); break;
      case "artist/detail":
        r=wyOk(await wy("/api/artist/head/info/get",{id}));
        if(String(r.data?.artist?.id)!==id)throw apiError("歌手身份不一致"); break;
      case "artist/songs":
        r=wyOk(await wy("/api/v1/artist/songs",{id,private_cloud:"false",work_type:1,order:params.order==="hot"?"hot":"time",offset,limit:size}));
        if(!Array.isArray(r.songs))throw apiError("歌手歌曲响应无效"); break;
      case "artist/album":
        r=wyOk(await wy("/api/artist/albums/"+id,{limit:size,offset,total:true},"","weapi"));
        if(String(r.artist?.id)!==id||!Array.isArray(r.hotAlbums))throw apiError("歌手专辑响应无效"); break;
      case "artist/desc":
        r=wyOk(await wy("/api/artist/introduction",{id},"","weapi"));
        if(!Array.isArray(r.introduction))throw apiError("歌手简介响应无效"); break;
      case "artist/follow/count":
        r=wyOk(await wy("/api/artist/follow/count/get",{id},"","weapi"));
        if(!Number.isFinite(Number(r.data?.fansCnt)))throw apiError("粉丝数响应无效"); break;
      case "album":
        r=wyOk(await wy("/api/v1/album/"+id,{},"","weapi"));
        if(String(r.album?.id)!==id||!Array.isArray(r.songs))throw apiError("专辑身份或曲目不一致"); break;
      default: throw apiError("未验证的网易云歌手接口");
    }
  }
  return r;
}

export async function nativeKgArtistMetadata(id:string){
 if(!/^[1-9][0-9]{0,19}$/.test(id))throw apiError("无效歌手ID");
 const r=kgOk(await kg("/kmr/v3/author",{},"","gateway.kugou.com","openapi.kugou.com",JSON.stringify({author_id:id}),false,KG_PROFILE,36));
 if(String(r.data?.author_id)!==id)throw apiError("酷狗歌手ID不一致");
 return r;
}
export async function nativeWyDetail(id:string){
 if(!Number.isSafeInteger(Number(id))||Number(id)<=0||String(Number(id))!==id)return undefined;
 const r=wyOk(await wy("/api/v3/song/detail",{c:JSON.stringify([{id:Number(id)}])},"","weapi"));
 return r.songs?.find((s:any)=>String(s.id)===id);
}
const KG_QUERY_QUALITIES = [
 "128", "320", "flac", "high",
 "viper_atmos", "viper_clear", "viper_tape", "viper_hifi",
 "dolby", "multichannel", "acappella", "super",
];

export async function nativeKgDownloadQualities(
 hash:string,
 albumId?:string,
 albumAudioId?:string,
 profile:KgProtocolProfile=KG_PROFILE,
):Promise<Array<{quality:string;exists:true;size:number;bitrate?:number;extname?:string}>>{
 const cleanHash=hash.trim().toLowerCase();
 const body=JSON.stringify({
  appid:Number(profile.appid)||1005,
  area_code:"1",
  behavior:"play",
  clientver:String(profile.clientver),
  need_hash_offset:1,
  relate:1,
  qualities:KG_QUERY_QUALITIES,
  resource:[{
   album_audio_id:Number(albumAudioId)||0,
   album_id:albumId||"",
   hash:cleanHash,
   id:0,
   name:"",
   page_id:0,
   type:"audio",
  }],
  token:"",
  userid:"0",
  vip:0,
 });
 const r=kgOk(await kg("/v2/get_res_privilege/lite",{},"","gateway.kugou.com","media.store.kugou.com",body,false,profile));
 const relate=Array.isArray(r.data?.[0]?.relate_goods)?r.data[0].relate_goods:[];
 return relate.flatMap((g:any)=>{
  const q=typeof g?.quality==="string"?g.quality.trim():"";
  const size=Number(g?.info?.filesize??0);
  if(!/^[a-z0-9_]{1,32}$/.test(q)||!Number.isFinite(size)||size<=0)return [];
  const br=Number(g?.info?.bitrate??0);
  const ext=typeof g?.info?.extname==="string"?g.info.extname.trim():"";
  return [{quality:q,exists:true,size,...(br>0?{bitrate:br}:{}),...(ext?{extname:ext}:{}) }];
 });
}
export async function nativeWyDownloadQualities(songId:string){
 const numericId=Number(songId.trim());
 if(!Number.isSafeInteger(numericId)||numericId<=0)return [];
 const r=wyOk(await wy("/api/song/music/detail/get",{songId:numericId}));
 const data=r.data||{};
 const mapping:Array<[string,string]>=[
  ["l","standard"],["m","higher"],["h","exhigh"],["sq","lossless"],["hr","hires"],
  ["je","jyeffect"],["sk","sky"],["db","dolby"],["jm","jymaster"],["vi","vivid"],
 ];
 return mapping.flatMap(([field,quality])=>{
  const obj=data[field];
  const size=Number(obj?.size??0);
  if(!obj||!Number.isFinite(size)||size<=0)return [];
  const br=Number(obj?.br??0);
  return [{quality,exists:true,size,...(br>0?{bitrate:br}:{}) }];
 });
}
export async function nativeKgComments(mixSongId:string,page:number,pageSize:number,specialChildId?:string,parentId?:string,cookie="",lite=false){
 const profile=lite&&cookie?KL_PROFILE:KG_PROFILE;
 if(!parentId){
  return kg("/v1/cmtlist",{code:"fc4be23b4e972707f36b8a828a93ba8a",extdata:mixSongId,mixsongid:mixSongId,p:page,pagesize:pageSize,ver:10,show_classify:0,show_hotword_list:0},cookie||null,"gateway.kugou.com","m.comment.service.kugou.com",undefined,false,profile,Boolean(cookie));
 }
 return kg("/v1/replylist",{code:"fc4be23b4e972707f36b8a828a93ba8a",childrenid:specialChildId||"",tid:parentId,p:page,pagesize:pageSize},cookie||null,"gateway.kugou.com","m.comment.service.kugou.com",undefined,false,profile,Boolean(cookie));
}
export async function nativeWyComments(songId:string,sortType:number,page:number,pageSize:number,cursor?:string,cookie="",parentId?:string){
 if(!parentId){
  const values=parseNativeCookie(cookie);
  values.os="android";
  values.appver="9.6.22";
  const effectiveCookie=Object.entries(values).map(([k,v])=>`${k}=${v}`).join("; ");
  const mappedSort=sortType===1?99:sortType===2?2:3;
  return wy("/api/v2/resource/comments",{threadId:`R_SO_4_${songId}`,pageNo:page,pageSize,sortType:mappedSort,cursor:cursor??""},effectiveCookie,"eapi",Boolean(cookie));
 }
 return wy("/api/resource/comment/floor/get",{threadId:`R_SO_4_${songId}`,parentCommentId:parentId,limit:pageSize,time:cursor?Number(cursor):-1},cookie||null,"eapi",Boolean(cookie));
}
export async function nativeWyCommentAccountId(cookie:string):Promise<string|null>{
 const r=await wy("/api/nuser/account/get",{},cookie||null,"weapi",true);
 const id=r?.account?.id;return r?.code===200&&(typeof id==="string"||Number.isSafeInteger(id))&&/^[1-9][0-9]{0,18}$/.test(String(id))?String(id):null;
}
export async function nativeLyrics(source:Source|"kg-lite",id:string){
 if(source==="wy"){
  const r=wyOk(await wy("/api/song/lyric/v1",{id,cp:false,tv:0,lv:0,rv:0,kv:0,yv:0,ytv:0,yrv:0}));
  return {krc:String(r.yrc?.lyric??""),lrc:String(r.lrc?.lyric??""),tlyric:String(r.tlyric?.lyric??""),romalrc:String(r.romalrc?.lyric??""),ytlrc:String(r.ytlrc?.lyric??""),yromalrc:String(r.yromalrc?.lyric??"")};
 }
 const profile=source==="kg-lite"&&nativePersonalAccount("kg-lite")?KL_PROFILE:KG_PROFILE;
 const lyricCookie=source==="kg-lite"&&profile===KG_PROFILE?null:undefined;
 const r=await kg("/v1/search",{album_audio_id:0,appid:profile.appid,clientver:profile.clientver,duration:0,hash:id,keyword:"",lrctxt:1,man:"no"},lyricCookie,"lyrics.kugou.com",undefined,undefined,true,profile);if(r.status!==200)throw apiError("酷狗歌词检索失败");const candidate=r.candidates?.[0];
 if(!candidate?.id||!candidate.accesskey)return {krc:"",lrc:""};
 const downloadFmt=async(fmt:"krc"|"lrc")=>{
  try{
   const lyric=await kg("/download",{ver:1,client:"android",id:candidate.id,accesskey:candidate.accesskey,fmt,charset:"utf8"},lyricCookie,"lyrics.kugou.com",undefined,undefined,false,profile);
   if(lyric.status!==200||!lyric.content)return "";
   return Number(lyric.contenttype)===0?decodeKrc(lyric.content):Buffer.from(lyric.content,"base64").toString("utf8");
  }catch{return "";}
 };
 const [krc,lrc]=await Promise.all([downloadFmt("krc"),downloadFmt("lrc")]);
 return {krc,lrc};
}
async function kgCloud(path:string,data:unknown,cookie:string){
 const boundCookie=await bindKgPersonalCookie("kg",cookie);const c=kgSession(boundCookie);if(!c.token||c.userid==="0")throw apiError("请先登录酷狗");
 const encrypted=kgCloudEncrypt(data),t=Math.floor(Date.now()/1000);
 const u=new URL("https://mcloudservice.kugou.com"+path);
 for(const [k,v] of Object.entries({clienttime:t,mid:c.mid,key:kgParamsKey(t),clientver:KG_VERSION,appid:KG_APP_ID,p:kgCloudRsa(encrypted.key,c.userid,c.token)}))u.searchParams.set(k,String(v));
 const r=await response(u,{method:"POST",body:new Uint8Array(encrypted.body),headers:{"Content-Type":"application/octet-stream",dfid:c.dfid,mid:c.mid,clienttime:String(t),Cookie:boundCookie}});
 const bytes=Buffer.from(await r.arrayBuffer());let decoded;
 try{decoded=kgCloudDecrypt(bytes,encrypted.key);}catch{try{decoded=JSON.parse(bytes.toString("utf8"));}catch{throw apiError("酷狗云盘响应解密失败");}}
 return kgOk(decoded);
}
export async function nativeCloudRequest(source:Source,path:string,params:Params,cookie:string){
 if(source==="kg"){
  if(!kgSession(cookie).token||!kgSession(cookie).userid)throw apiError("请先登录酷狗");
  if(path==="/user/cloud")return kgCloud("/v1/get_list",{page:String(params.page),pagesize:String(params.pagesize),getkmr:1},cookie);
  if(path==="/user/cloud/url"){
   const hash=String(params.hash).toLowerCase();
   return kgOk(await kg("/bsstrackercdngz/v2/query_musicclound_url",{hash,ssa_flag:"is_fromtrack",version:"20102",ssl:0,album_audio_id:params.album_audio_id??0,pid:20026,audio_id:params.audio_id??0,kv_id:2,key:kgCloudKey(hash),bucket:"musicclound",name:params.name??"",with_res_tag:0},cookie));
  }
  if(path==="/user/cloud/del")return kgCloud("/v1/del_files",{data:String(params.fileid).split(",").map((id,i)=>({kv_id:Number(id)||id,album_audio_id:Number(String(params.album_audio_id??"").split(",")[i])||0}))},cookie);
 }else{
  if(!parseNativeCookie(cookie).MUSIC_U)throw apiError("请先登录网易云");
  if(path==="/user/cloud")return wyOk(await wy("/api/v1/cloud/get",{limit:params.limit,offset:params.offset},cookie,"weapi"));
  if(path==="/song/url")return wyOk(await wy("/api/song/enhance/player/url",{ids:JSON.stringify([String(params.id)]),br:Number(params.br)},cookie));
  if(path==="/user/cloud/del")return wyOk(await wy("/api/cloud/del",{songIds:[params.id]},cookie,"weapi"));
 }
 throw apiError("该云盘操作尚未接入直连");
}

function storageUrl(host:string,path:string,allowed:string[]){
 const u=new URL(host.includes("://")?host:"https://"+host);
 if(u.username||u.password||!allowed.some(x=>u.hostname===x||u.hostname.endsWith("."+x)))throw apiError("上传节点不受信任");
 // Never send user credentials or upload authorization in clear text.
 u.protocol="https:";u.port="";u.pathname=path;u.search="";u.hash="";return u;
}
async function fileHash(file:string,check:()=>void){
 const h=createHash("md5");for await(const chunk of createReadStream(file)){check();h.update(chunk);}
 return h.digest("hex");
}
type UploadMetadata={title:string;artist:string;album:string;durationSec:number;listVer?:string};
export async function nativeCloudUpload(source:Source,file:string,cookie:string,meta:UploadMetadata,check:()=>void){
 check();const before=await stat(file);if(!before.isFile()||before.size<=0||before.size>100*1024*1024)throw apiError("文件大小无效");
 const digest=await fileHash(file,check),name=basename(file),ext=extname(name).slice(1).toLowerCase();
 const verify=async()=>{check();const now=await stat(file);if(now.size!==before.size||now.mtimeMs!==before.mtimeMs||now.ino!==before.ino||now.dev!==before.dev)throw apiError("音频文件已变化");};
 const mime=({flac:"audio/flac",wav:"audio/wav",m4a:"audio/mp4",ogg:"audio/ogg",aac:"audio/aac"} as Record<string,string>)[ext]||"audio/mpeg";
 if(source==="kg"){
  const boundCookie=await bindKgPersonalCookie("kg",cookie);const c=kgSession(boundCookie);if(!c.token||c.userid==="0")throw apiError("请先登录酷狗");
  const bucket="musicclound",base={bucket,filename:digest,version:KG_VERSION,userid:c.userid,token:c.token,dfid:c.dfid,mid:c.mid,uuid:c.uuid,appid:KG_APP_ID,clientver:KG_VERSION};
  async function bss(host:string,path:string,p:Params,auth?:string,body?:Buffer,method="POST"){
   await verify();const u=storageUrl(host,path,["kugou.com","kugou.net"]);const params:Params={...base,...p,clienttime:Math.floor(Date.now()/1000)};params.signature=kgSign(params);
   for(const [k,v] of Object.entries(params))u.searchParams.set(k,String(v));
   return json(u,{method,body:body?new Uint8Array(body):undefined,headers:{...(auth?{Authorization:auth}:{}),...(body?{"Content-Type":"application/octet-stream"}:{})}},true);
  }
  const auth=await bss("gateway.kugou.com","/bsstrackercdngz/v1/upload/auth",{method:"POST",loginType:1,buVerifyCode:md5(String(KG_APP_ID)+bucket+"8ae10344e9738dcb"),extranet:1},undefined,undefined,"GET");
  const authorization=auth.data?.authorization;if(typeof authorization!=="string"||!authorization)throw apiError("酷狗上传授权失败");
  const init=await bss("bssulbig.kugou.com","/v2/multipart/initiate/music",{ssl:1,extendname:ext,authorization},authorization);
  const data=init?.data||{},uploadId=data.upload_id,host=data.external_host;
  let hash=data["x-bss-filename"]||digest;
  if(uploadId){
   if(!host)throw apiError("酷狗上传节点为空");
   const partSize=1024*1024,count=Math.ceil(before.size/partSize),fd=await open(file,"r");
   try{for(let i=0;i<count;i++){
    const part=Buffer.alloc(Math.min(partSize,before.size-i*partSize));
    const {bytesRead}=await fd.read(part,0,part.length,i*partSize);if(bytesRead!==part.length)throw apiError("音频文件已变化");
    kgOk(await bss(host,"/v3/multipart/upload",{authorization,upload_id:uploadId,partnumber:i+1,body_empty:1},authorization,part));
   }}finally{await fd.close();}
   const complete=kgOk(await bss(host,"/v3/multipart/complete",{authorization,upload_id:uploadId,partnumber:count,md5:digest,if_id3:1},authorization));
   hash=complete.data?.["x-bss-filename"]||hash;
  }else if(!data["x-bss-hash"]&&!data["x-bss-filename"])throw apiError("酷狗上传初始化失败");
  await verify();return kgCloud("/v1/add_files",{data:[{name,ext,author_name:meta.artist,hash,hash_std:digest,audio_id:0,bitrate:4,album_audio_id:0,size:before.size,timelen:Math.max(0,Math.floor(meta.durationSec))}],list_ver:Number(meta.listVer)||0},cookie);
 }
 if(!parseNativeCookie(cookie).MUSIC_U)throw apiError("请先登录网易云");
 const bitrate="999000",filename=name.slice(0,-ext.length-1).replace(/[\r\n]/g,"_");
 const uploadStep=async (stage:string,uri:string,data:Record<string,unknown>,mode:"eapi"|"weapi"="eapi")=>{
  check();const r=await wy(uri,data,cookie,mode);if(Number(r?.code)!==200)throw apiError("网易云"+stage+"失败（"+String(r?.code??"未知")+"）",Number(r?.code));return r;
 };
 const checked=await uploadStep("上传检查","/api/cloud/upload/check",{bitrate,ext:"",length:before.size,md5:digest,songId:"0",version:1});
 check();
 const tokenArgs={ext,filename,local:false,nos_product:3,type:"audio",md5:digest};
 const token=(await uploadStep("上传凭证","/api/nos/token/alloc",{...tokenArgs,bucket:""})).result;
 if(!token?.resourceId)throw apiError("网易云上传凭证缺失");
 if(checked.needUpload){
  check();const bucket="jd-musicrep-privatecloud-audio-public";
  const upload=(await uploadStep("存储凭证","/api/nos/token/alloc",{...tokenArgs,bucket},"weapi")).result;
  if(!upload?.objectKey||!upload.token)throw apiError("网易云上传凭证缺失");
  const lbs=await json(new URL("https://wanproxy.127.net/lbs?version=1.0&bucketname="+bucket));
  const u=storageUrl(String(lbs.upload?.[0]||""),"/"+bucket+"/"+encodeURIComponent(upload.objectKey),["127.net","126.net","163.com"]);
  u.search=new URLSearchParams({offset:"0",complete:"true",version:"1.0"}).toString();
  await verify();
  const stream=createReadStream(file);
  try{await response(u,{method:"POST",body:stream as unknown as RequestInit["body"],duplex:"half",headers:{"x-nos-token":String(upload.token),"Content-MD5":digest,"Content-Type":mime,"Content-Length":String(before.size)}} as RequestInit,300000,true);}finally{stream.destroy();}
 }
 await verify();const info=await uploadStep("登记音频","/api/upload/cloud/info/v2",{md5:digest,songid:checked.songId,filename:name,song:meta.title||filename,album:meta.album||"未知专辑",artist:meta.artist||"未知歌手",bitrate,resourceId:token.resourceId});
 check();return uploadStep("发布音频","/api/cloud/pub/v2",{songid:info.songId});
}
