import { createHash, randomUUID } from "node:crypto";
import { diagnosticFetch } from "../clientLogs/diagnosticFetch";
import { dialog } from "electron";
import { nativeCloudRequest,nativeCloudUpload } from "../music/native/client";
import { prepareNativeDevice } from "../music/native/identity";
import { stat, open, rename, unlink } from "node:fs/promises";
import { basename } from "node:path";
import {parseFile} from 'music-metadata';
import { getUserCookie, hasValidKgCredentials, hasValidWyMusicU } from "../cookie/cookieService";
import { getCachedBootstrapSync,getStartupServiceState } from "../system/systemClient";
import { captureAccountLibrary,isCurrentLibrary } from "../account/accountLibraryContext";
import { canMusicSource } from "../../src/musicQuality/musicSourceRuntime";
import type { PersonalCloudSource,PersonalCloudPage,PersonalCloudDeleteResult,PersonalCloudUploadQueue,PersonalCloudUploadAction,PersonalCloudUploadItem } from "../../src/types/personalCloud";
import { parsePersonalCloudPage,firstHttpUrl,type CloudDescriptor } from "./adapter";
const descriptors=new Map<string,{scope:string;source:PersonalCloudSource;row:CloudDescriptor}>();
const ids=new Map<string,string>();
const listVersions=new Map<string,string>();
const activeScopes=new Map<PersonalCloudSource,string>();
import { releaseFeatures } from "../core/releaseFeatures";
export const personalCloudUploadEnabled=()=>releaseFeatures().personalCloudUpload;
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
async function request(ctx:Context,path:string,params:Record<string,string|number>):Promise<any>{
 check(ctx);prepareNativeDevice();
 try{
 const result=await nativeCloudRequest(ctx.source,path,params,ctx.cookie);
 check(ctx);return result;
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
async function resolvePersonalCloudLink(source:string,id:string):Promise<{url:string;ext:string;size:number}> {
 if(source!=="kg"&&source!=="wy")throw new Error("无效云盘音源");
 const ctx=context(source),d=descriptors.get(id);
 if(!d||d.scope!==ctx.scope||d.source!==source)throw new Error("云盘曲目已过期，请刷新列表");
 if(source==="kg"){
  const r=await request(ctx,"/user/cloud/url",d.row.params);
  if(Number(r?.status)===1&&Number(r?.error_code)===0){const data=r.data||r;const url=firstHttpUrl(data.url)||firstHttpUrl(data.backup_url);if(url)return {url,ext:String(data.extName||"mp3"),size:Number(data.fileSize)||0};}
 }else{
  for(const br of d.row.matchType==="unmatched"?[320000,128000,999000]:[999000,320000,128000]){
   const r=await request(ctx,"/song/url",{id:d.row.params.id,br});const item=r?.data?.[0];
   if(Number(r?.code)===200&&Number(item?.code)===200){const url=firstHttpUrl(item.url);if(url)return {url,ext:String(item.type||"mp3"),size:Number(item.size)||0};}
  }
 }
 throw new Error("个人云盘歌曲暂无可用播放地址");
}
export async function resolvePersonalCloudUrl(source:string,id:string):Promise<string>{
 return (await resolvePersonalCloudLink(source,id)).url;
}
function selectedCloudRow(source:PersonalCloudSource,id:string){
 const ctx=context(source),d=descriptors.get(id);
 if(!d||d.source!==source||d.scope!==ctx.scope)throw new Error("云盘曲目已过期，请刷新列表");
 return {ctx,d};
}
async function deleteCloudRow(ctx:Context,id:string,d:{scope:string;source:PersonalCloudSource;row:CloudDescriptor}){
 check(ctx);if(d.scope!==ctx.scope||d.source!==ctx.source||descriptors.get(id)!==d)throw new Error("云盘曲目已变化，请刷新");
 if(ctx.source==="kg"){
  const kv=d.row.params.kv_id;if(!kv||!/^\d+$/.test(kv))throw new Error("缺少云盘文件ID");
  await request(ctx,"/user/cloud/del",{fileid:kv,album_audio_id:d.row.params.album_audio_id||"0"});
 }else{
  const result=await request(ctx,"/user/cloud/del",{id:d.row.params.id});
  if(result.failIds?.some((v:unknown)=>String(v)===d.row.params.id))throw new Error("删除失败");
 }
 check(ctx);descriptors.delete(id);ids.delete(ctx.scope+":"+d.row.key);
}
let deleting=false;
export async function deletePersonalCloudMany(source:PersonalCloudSource,trackIds:string[]):Promise<PersonalCloudDeleteResult>{
 if(deleting)throw new Error("已有删除操作");
 if(!Array.isArray(trackIds)||!trackIds.length||trackIds.length>100||trackIds.some(id=>typeof id!=="string"))throw new Error("请选择本页云盘歌曲");
 const ctx=context(source),unique=[...new Set(trackIds)];
 const targets=unique.map(id=>{const d=descriptors.get(id);if(!d||d.source!==source||d.scope!==ctx.scope)throw new Error("云盘曲目已过期，请刷新");return {id,d};});
 deleting=true;
 try{
  const confirm=await dialog.showMessageBox({type:"warning",title:"删除云盘歌曲",message:targets.length===1?"确认删除 "+targets[0].d.row.song.name+"？":"确认删除 "+targets.length+" 首个人云盘歌曲？",detail:"此操作会删除对应平台的个人云盘文件，不会删除本机文件。",buttons:["取消","删除"],defaultId:0,cancelId:0});
  if(confirm.response!==1)return {cancelled:true,deleted:0,failed:0,notExecuted:targets.length};
  check(ctx);let deleted=0,failed=0;
  for(const {id,d} of targets){
   try{check(ctx);}catch{break;}
   try{await deleteCloudRow(ctx,id,d);deleted++;}
   catch{failed++;try{check(ctx);}catch{break;}}
  }
  return {cancelled:false,deleted,failed,notExecuted:targets.length-deleted-failed};
 }finally{deleting=false;}
}
export async function deletePersonalCloud(source:PersonalCloudSource,id:string):Promise<boolean>{
 const result=await deletePersonalCloudMany(source,[id]);if(result.failed)throw new Error("云盘删除失败");return result.deleted===1;
}
export async function downloadPersonalCloud(source:PersonalCloudSource,id:string):Promise<boolean>{
 const {ctx,d}=selectedCloudRow(source,id);
 if(!canMusicSource(source,"download",getCachedBootstrapSync(),Boolean(getStartupServiceState().localMode)))throw new Error("当前音源下载不可用");
 const link=await resolvePersonalCloudLink(source,id);check(ctx);
 const u=new URL(link.url),allowed=source==="kg"?["kugou.com","kugou.net"]:["126.net","127.net","163.com"];
 if(!["https:","http:"].includes(u.protocol)||u.username||u.password||!allowed.some(v=>u.hostname===v||u.hostname.endsWith("."+v)))throw new Error("云盘下载地址不受信任");
 const ext=/^[a-zA-Z0-9]{1,8}$/.test(link.ext)?link.ext:"mp3",name=(d.row.song.singer+" - "+d.row.song.name).replace(/[\\/:*?"<>|]/g,"_").slice(0,160);
 const selected=await dialog.showSaveDialog({title:"保存个人云盘文件",defaultPath:name+"."+ext});
 if(selected.canceled||!selected.filePath)return false;
 check(ctx);
 const temporary=selected.filePath+"."+randomUUID()+".part",limit=512*1024*1024;
 let created=false;
 try{
  if(link.size>limit)throw new Error("云盘文件过大");
  const res=await diagnosticFetch(String(u),{redirect:"error",signal:AbortSignal.timeout(300000)},fetch,true);
  if(res.status!==200||!res.body||/^(text\/|application\/json)/i.test(res.headers.get("content-type")||""))throw new Error("无效音频响应");
  const declared=Number(res.headers.get("content-length")||0);if(declared>limit)throw new Error("云盘文件过大");
  const file=await open(temporary,"wx");created=true;let bytes=0;
  try{for await(const chunk of res.body as unknown as AsyncIterable<Uint8Array>){
   check(ctx);bytes+=chunk.byteLength;if(bytes>limit)throw new Error("云盘文件过大");await file.writeFile(chunk);
  }}finally{await file.close();}
  check(ctx);
  if(!bytes||(declared>0&&bytes!==declared)||(link.size>0&&bytes!==link.size))throw new Error("云盘文件下载不完整");
  await rename(temporary,selected.filePath);created=false;return true;
 }catch{throw new Error("云盘文件下载失败，请检查网络、账号或保存位置");}
 finally{if(created)await unlink(temporary).catch(()=>{});}
}
type UploadEntry=PersonalCloudUploadItem&{file:string;mtimeMs:number};
type UploadJob={id:string;ctx:Context;state:PersonalCloudUploadQueue["state"];items:UploadEntry[];active:Promise<void>|null};
const uploadJobs=new Map<PersonalCloudSource,UploadJob>();
let selecting=false,activeUpload:UploadJob|null=null;
function uploadSnapshot(job:UploadJob):PersonalCloudUploadQueue{
 return {id:job.id,source:job.ctx.source,state:job.state,draining:Boolean(job.active&&job.state!=="running"),items:job.items.map(({id,name,size,state,message})=>({id,name,size,state,message}))};
}
function assertUploadEnabled(){if(!personalCloudUploadEnabled())throw new Error("云盘上传暂未开放");}
function readUploadJob(source:PersonalCloudSource){
 const ctx=context(source),job=uploadJobs.get(source);return job?.ctx.scope===ctx.scope?job:null;
}
export function getPersonalCloudUploadQueue(source:PersonalCloudSource):PersonalCloudUploadQueue|null{
 if(!personalCloudUploadEnabled())return null;
 try{const job=readUploadJob(source);return job?uploadSnapshot(job):null;}catch{return null;}
}
function startUploadWorker(job:UploadJob){
 if(activeUpload)throw new Error("已有上传任务");
 job.state="running";activeUpload=job;
 const work=Promise.resolve().then(async()=>{
  for(const item of job.items){
   if(job.state!=="running")break;
   try{check(job.ctx);}catch{job.state="cancelled";break;}
   if(item.state!=="pending")continue;
   item.state="uploading";item.message=undefined;
   try{
    const info=await stat(item.file);check(job.ctx);
    if(!info.isFile()||info.size<=0||info.size>100*1024*1024||info.size!==item.size||info.mtimeMs!==item.mtimeMs)throw new Error("文件已变化或大小无效");
    prepareNativeDevice();
    const meta=await parseFile(item.file,{duration:true}).catch(()=>null);check(job.ctx);
    await nativeCloudUpload(job.ctx.source,item.file,job.ctx.cookie,{title:meta?.common.title||item.name,artist:meta?.common.artist||"未知歌手",album:meta?.common.album||"未知专辑",durationSec:Math.floor(meta?.format.duration||0),listVer:listVersions.get(job.ctx.scope)},()=>check(job.ctx));
    check(job.ctx);item.state="uploaded";
   }catch{
    item.state="failed";item.message="上传失败，可能为文件变化、网络或登录状态异常";
    try{check(job.ctx);}catch{job.state="cancelled";break;}
   }
  }
  if(job.state==="running")job.state="completed";
  if(job.state==="cancelled")for(const item of job.items)if(item.state==="pending")item.state="cancelled";
 }).finally(()=>{job.active=null;if(activeUpload===job)activeUpload=null;});
 job.active=work;
}
export async function uploadPersonalCloud(source:PersonalCloudSource):Promise<PersonalCloudUploadQueue|null>{
 assertUploadEnabled();if(selecting||activeUpload)throw new Error("已有上传任务");
 const ctx=context(source),previous=readUploadJob(source);
 if(previous?.state==="paused")throw new Error("请先继续或取消已暂停的上传");
 selecting=true;
 try{
  const selected=await dialog.showOpenDialog({title:"选择要上传到个人云盘的音频文件",properties:["openFile","multiSelections"],filters:[{name:"音频",extensions:["mp3","flac","wav","m4a","ogg","aac"]}]});
  if(selected.canceled)return null;
  check(ctx);
  if(selected.filePaths.length>500)throw new Error("单次最多选择500个文件");
  const items:UploadEntry[]=[];
  for(const file of [...new Set(selected.filePaths)]){
   try{const info=await stat(file);if(!info.isFile()||info.size<=0||info.size>100*1024*1024)continue;items.push({id:randomUUID(),file,name:basename(file),size:info.size,mtimeMs:info.mtimeMs,state:"pending"});}catch{}
  }
  if(!items.length)throw new Error("没有有效的音频文件");
  const omitted=selected.filePaths.length-items.length;
  const confirm=await dialog.showMessageBox({type:"question",title:"确认上传",message:"将 "+items.length+" 个文件上传到 "+(source==="kg"?"酷狗":"网易云")+" 个人云盘？",detail:omitted?"已跳过 "+omitted+" 个无效或超过100MiB的文件。":"文件仅上传到当前选定的个人云盘。",buttons:["取消","上传"],defaultId:0,cancelId:0});
  if(confirm.response!==1)return null;check(ctx);
  const job:UploadJob={id:randomUUID(),ctx,state:"running",items,active:null};
  uploadJobs.set(source,job);startUploadWorker(job);return uploadSnapshot(job);
 }finally{selecting=false;}
}
export function controlPersonalCloudUpload(source:PersonalCloudSource,id:string,action:PersonalCloudUploadAction):PersonalCloudUploadQueue{
 assertUploadEnabled();const job=readUploadJob(source);if(!job||job.id!==id)throw new Error("上传任务已变化");
 if(action==="pause"){if(job.state!=="running")throw new Error("上传未运行");job.state="paused";}
 else if(action==="cancel"){
  if(job.state!=="running"&&job.state!=="paused")throw new Error("任务已结束");
  job.state="cancelled";for(const item of job.items)if(item.state==="pending")item.state="cancelled";
 }else if(action==="resume"){
  if(job.state!=="paused"||job.active||activeUpload||selecting)throw new Error("请等待当前上传结束");
  startUploadWorker(job);
 }else if(action==="retry"){
  if(job.active||activeUpload||selecting||job.state==="running"||job.state==="paused"||!job.items.some(item=>item.state==="failed"))throw new Error("当前不可重试");
  for(const item of job.items)if(item.state==="failed"){item.state="pending";item.message=undefined;}
  startUploadWorker(job);
 }else throw new Error("无效操作");
 return uploadSnapshot(job);
}
