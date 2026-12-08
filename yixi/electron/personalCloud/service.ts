import { createHash, randomUUID } from "node:crypto";
import { app, dialog } from "electron";
import { readFile, stat } from "node:fs/promises";
import { basename, extname } from "node:path";
import {parseFile} from 'music-metadata';
import { getUserCookie, hasValidKgCredentials, hasValidWyMusicU } from "../cookie/cookieService";
import { buildUrl, requestSignedGatewayWithCookie } from "../cookie/cookieRequest";
import { getRuntimeEndpointsCached,getCachedBootstrapSync,getStartupServiceState } from "../system/systemClient";
import { captureAccountLibrary,isCurrentLibrary } from "../account/accountLibraryContext";
import { canMusicSource } from "../../src/musicQuality/musicSourceRuntime";
import type { PersonalCloudSource,PersonalCloudPage,PersonalCloudUploadResult } from "../../src/types/personalCloud";
import { parsePersonalCloudPage,firstHttpUrl,type CloudDescriptor } from "./adapter";
const descriptors=new Map<string,{scope:string;source:PersonalCloudSource;row:CloudDescriptor}>();
const ids=new Map<string,string>();
const listVersions=new Map<string,string>();
const activeScopes=new Map<PersonalCloudSource,string>();
export const personalCloudUploadEnabled=()=>!app.isPackaged;
function context(source:PersonalCloudSource){
 if(source!=="kg"&&source!=="wy")throw new Error("不支持的云盘音源");
 if(!canMusicSource(source,"play",getCachedBootstrapSync(),Boolean(getStartupServiceState().localMode)))throw new Error("当前音源不可用");
 const cookie=getUserCookie(source),account=captureAccountLibrary();
 if(!(source==="kg"?hasValidKgCredentials(cookie):hasValidWyMusicU(cookie)))throw new Error("请先登录对应音乐账号");
 const scope=createHash("sha256").update(JSON.stringify([source,account.scope.accountId,account.scope.deviceIdentity,cookie])).digest("hex");
 const previous=activeScopes.get(source);if(previous&&previous!==scope){for(const [id,d] of descriptors){if(d.source===source){descriptors.delete(id);}}for(const [key,id] of ids){if(!descriptors.has(id))ids.delete(key);}listVersions.delete(previous);}activeScopes.set(source,scope);
 return {source,cookie,scope,account};
}
type Context=ReturnType<typeof context>;
function check(ctx:Context){if(!isCurrentLibrary(ctx.account)||getUserCookie(ctx.source)!==ctx.cookie)throw new Error("账号已变化，请刷新云盘");}
async function request(ctx:Context,path:string,params:Record<string,string|number>,body?:Buffer,contentType?:string):Promise<any>{
 check(ctx);const endpoints=await getRuntimeEndpointsCached();check(ctx);
 try{
 const result=await requestSignedGatewayWithCookie(buildUrl(ctx.source==="kg"?endpoints.kgServer:endpoints.wyServer,path,{...params,timestamp:Date.now()}),{cookie:ctx.cookie,bypassCache:true,privateRequest:true,...(body?{method:"POST" as const,rawBody:body,contentType}: {})});
 check(ctx);return result.data;
 }catch{check(ctx);throw new Error("云盘请求失败，请检查网络或登录状态");}
}
export async function listPersonalCloud(source:PersonalCloudSource,page=1):Promise<PersonalCloudPage>{
 const ctx=context(source);if(!Number.isSafeInteger(page)||page<1||page>1000)throw new Error("页码无效");
 const limit=100;
 const raw=await request(ctx,"/user/cloud",source==="kg"?{page,pagesize:limit}:{limit,offset:(page-1)*limit});
 const parsed=parsePersonalCloudPage(source,raw,page,limit);
 if(parsed.listVer)listVersions.set(ctx.scope,parsed.listVer);
 const songs=parsed.rows.map(row=>{
  const key=ctx.scope+":"+row.key;let id=ids.get(key);if(!id){id="pc:"+source+":"+randomUUID();ids.set(key,id);}
  descriptors.set(id,{scope:ctx.scope,source,row});return {...row.song,id,urlParam:id};
 });
 if(descriptors.size>20000){for(const id of descriptors.keys()){if(descriptors.size<=20000)break;descriptors.delete(id);}for(const [key,id] of ids){if(!descriptors.has(id))ids.delete(key);}}
 return {songs,total:parsed.total,usedBytes:parsed.usedBytes,maxBytes:parsed.maxBytes,hasMore:parsed.hasMore,page};
}
export async function resolvePersonalCloudUrl(source:string,id:string):Promise<string>{
 if(source!=="kg"&&source!=="wy")throw new Error("无效云盘音源");
 const ctx=context(source),d=descriptors.get(id);
 if(!d||d.scope!==ctx.scope||d.source!==source)throw new Error("云盘曲目已过期，请刷新列表");
 if(source==="kg"){
  const r=await request(ctx,"/user/cloud/url",d.row.params);
  if(Number(r?.status)===1&&Number(r?.error_code)===0){const data=r.data||r;const url=firstHttpUrl(data.url)||firstHttpUrl(data.backup_url);if(url)return url;}
 }else{
  for(const br of d.row.matchType==="unmatched"?[320000,128000,999000]:[999000,320000,128000]){
   const r=await request(ctx,"/song/url",{id:d.row.params.id,br});const item=r?.data?.[0];
   if(Number(r?.code)===200&&Number(item?.code)===200){const url=firstHttpUrl(item.url);if(url)return url;}
  }
 }
 throw new Error("个人云盘歌曲暂无可用播放地址");
}
let uploading=false;
export async function uploadPersonalCloud(source:PersonalCloudSource):Promise<PersonalCloudUploadResult>{
 if(!personalCloudUploadEnabled())throw new Error("云盘上传暂未开放");
 if(uploading)throw new Error("已有上传任务");
 uploading=true;
 try{
 const ctx=context(source);
 const selected=await dialog.showOpenDialog({title:"选择要上传到个人云盘的音频文件",properties:["openFile","multiSelections"],filters:[{name:"音频",extensions:["mp3","flac","wav","m4a","ogg","aac"]}]});
 if(selected.canceled)return {cancelled:true,uploaded:0,failed:0};
 check(ctx);
 const confirm=await dialog.showMessageBox({type:'question',title:'确认上传',message:'将 '+selected.filePaths.length+' 个文件上传到 '+(source==='kg'?'酷狗':'网易云')+' 个人云盘？',buttons:['取消','上传'],defaultId:0,cancelId:0});
 if(confirm.response!==1)return {cancelled:true,uploaded:0,failed:0};
 let uploaded=0,failed=0;
 for(const file of selected.filePaths){
  check(ctx);
  try{
   const info=await stat(file);if(!info.isFile()||info.size<=0||info.size>100*1024*1024)throw new Error("文件大小无效");
   const name=basename(file),ext=extname(name).slice(1).toLowerCase(),bytes=await readFile(file);
   if(bytes.length!==info.size)throw new Error("文件已变化");
   const safeName=name.replace(/[\r\n"]/g,"_");
   if(source==="kg"){
    const meta=await parseFile(file,{duration:true}).catch(()=>null);
    const r=await request(ctx,"/user/cloud/upload",{extendname:ext,name,track_name:meta?.common.title||name.slice(0,-ext.length-1),author_name:meta?.common.artist||"未知歌手",auto_match:"true",bitrate:"4",timelen:String(Math.floor(meta?.format.duration||0)),...(listVersions.has(ctx.scope)?{list_ver:listVersions.get(ctx.scope)!}:{})},bytes,"application/octet-stream");
    if(Number(r?.status)!==1||Number(r?.error_code)!==0)throw new Error("上传未成功");
   }else{
    const boundary="----PisaCloud"+randomUUID().replaceAll("-","");
    const mime=({flac:"audio/flac",wav:"audio/wav",m4a:"audio/mp4",ogg:"audio/ogg",aac:"audio/aac"} as Record<string,string>)[ext]||"audio/mpeg";
    const body=Buffer.concat([Buffer.from("--"+boundary+"\r\nContent-Disposition: form-data; name=\"songFile\"; filename=\""+safeName+"\"\r\nContent-Type: "+mime+"\r\n\r\n"),bytes,Buffer.from("\r\n--"+boundary+"--\r\n")]);
    const r=await request(ctx,"/cloud",{},body,"multipart/form-data; boundary="+boundary);
    if(Number(r?.code)!==200)throw new Error("上传未成功");
   }
   uploaded++;
  }catch{check(ctx);failed++;}
 }
 return {cancelled:false,uploaded,failed};
 }finally{uploading=false;}
}
